package tools.dscode.common.agentfast;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.domengine.json.Jsons;
import dev.domengine.session.BrowserSession;
import tools.dscode.common.agentcontrol.AgentControl;
import tools.dscode.common.agentcontrol.AgentDriverHooks;
import tools.dscode.common.composite.CompositeRuntime;
import tools.dscode.control.protocol.AgentEvents;
import tools.dscode.control.protocol.LiveHostFile;
import tools.dscode.launcher.PwCommand;

import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

/**
 * Detached browser host for {@code start}. Binds an ephemeral port, launches Chrome,
 * registers a page driver, and serves {@code GET /health} plus {@code POST /v1/agent/command}.
 * State is {@link LiveHostFile}, not the Workbench worker bridge.
 */
public final class LiveBrowserHost {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final AtomicBoolean WAS_OK = new AtomicBoolean(false);
    private static final AtomicReference<BrowserSession> CHROME = new AtomicReference<>();
    private static final AtomicReference<dev.domengine.session.SessionEvents> EVENTS = new AtomicReference<>();
    private static final AtomicReference<WebDriver> PAGE = new AtomicReference<>();
    private static volatile Path PROJECT = Path.of("");
    private static volatile String SESSION_ID = "";

    /** The browser this host launched. Null when this process is not the host. */
    public static BrowserSession chrome() {
        BrowserSession session = CHROME.get();
        if (session == null || session.isClosed()) return null;
        return session;
    }

    /**
     * CDP event buffer for observe and capture-scenario. The start host uses the
     * live session. Tests may install a buffer when this process is not the host.
     */
    public static dev.domengine.session.SessionEvents events() {
        BrowserSession session = chrome();
        if (session != null) return session.events();
        return EVENTS.get();
    }

    /** Installs or clears the test event buffer. Production code does not call this. */
    public static void useEventsForTests(dev.domengine.session.SessionEvents events) {
        EVENTS.set(events);
    }

    /** Page driver registered for the host. Null outside the host process. */
    public static WebDriver page() {
        return PAGE.get();
    }

    public static String sessionId() {
        return SESSION_ID == null ? "" : SESSION_ID;
    }

    /** Project this host was started with. Empty outside the host process. */
    public static Path project() {
        return PROJECT;
    }

    /** Target id of the page socket. Empty when this process has no page. */
    public static String pageTargetId() {
        BrowserSession session = chrome();
        if (session == null) return "";
        try {
            JsonNode own = session.connection().call("Target.getTargetInfo", Jsons.object(), Duration.ofSeconds(2));
            return own.path("targetInfo").path("targetId").asText("");
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    /** Append host stdout and stderr to the project log without a parent redirect. */
    private static void attachLog(Path project) {
        try {
            Path logFile = project.resolve(".pickleball/logs/live-browser.log");
            Files.createDirectories(logFile.getParent());
            var file = Files.newOutputStream(logFile, java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.APPEND);
            var both = new java.io.PrintStream(file, true, StandardCharsets.UTF_8);
            System.setOut(both);
            System.setErr(both);
        } catch (IOException failure) {
            // Keep the host available if its project log cannot be opened.
        }
    }

    private LiveBrowserHost() {
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("pkb_composite", "on");
        if (args.length < 6) {
            System.err.println("error: live browser host needs project, id, url, browser, token, headed");
            System.exit(2);
            return;
        }
        Path project = Path.of(args[0]);
        PROJECT = project;
        attachLog(project);
        System.err.println("host pid=" + ProcessHandle.current().pid());
        PushChannel.bind(project);
        String id = args[1];
        SESSION_ID = id;
        String pageUrl = args[2];
        String browser = args[3];
        String token = args[4];
        boolean headed = Boolean.parseBoolean(args[5]);
        String binary = args.length >= 7 ? args[6] : "";
        String size = args.length >= 8 ? args[7] : "";
        List<String> extra = new ArrayList<>();
        if (size != null && !size.isBlank()) {
            String normalized = size.trim().toLowerCase(java.util.Locale.ROOT).replace('x', ',');
            extra.add("--window-size=" + normalized);
        }
        Files.deleteIfExists(project.resolve(".pickleball").resolve("live-browser").resolve(id).resolve("args.txt"));
        CountDownLatch stopped = new CountDownLatch(1);
        HttpServer server = bindLoopback();
        int port = server.getAddress().getPort();
        HttpServer listening = server;
        server.createContext("/health", exchange -> health(exchange, token, headed, CHROME.get(), project, id));
        server.createContext("/v1/agent/command", exchange -> command(exchange, token, project, id));
        server.createContext("/v1/stop", exchange -> {
            if (!authorized(exchange, token)) return;
            send(exchange, 200, Map.of("stopped", true));
            stopped.countDown();
        });
        server.setExecutor(HostLanes.httpExecutor());
        server.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> release(project, CHROME.get(), listening)));
        int code = 0;
        try {
            System.err.println("browser=" + browser + " headed=" + headed);
            pruneProfiles(project, id);
            writeStage(project, id, "launching");
            System.err.println("stage=launching");
            System.err.flush();
            Path profile = project.resolve(".pickleball").resolve("live-browser").resolve(id).resolve("profile");
            Files.createDirectories(profile);
            System.err.println("start-timing session=" + id + " hostPrepareMs="
                    + ManagementFactory.getRuntimeMXBean().getUptime());
            long launchStarted = System.nanoTime();
            BrowserSession session = BrowserSession.launch(
                    id, "about:blank", headed, true, profile, List.of(), extra,
                    binary == null || binary.isBlank() ? null : binary
            );
            long firstPageStarted = System.nanoTime();
            System.err.println("start-timing session=" + id + " browserLaunchMs="
                    + TimeUnit.NANOSECONDS.toMillis(firstPageStarted - launchStarted));
            CHROME.set(session);
            armSurface(session);
            boolean navigated = true;
            String navError = "";
            if (pageUrl != null && !pageUrl.isBlank() && !"about:blank".equals(pageUrl)) {
                try {
                    var params = Jsons.object();
                    params.put("url", pageUrl);
                    JsonNode result = session.connection().call("Page.navigate", params, Duration.ofSeconds(15));
                    String errorText = result == null ? "" : result.path("errorText").asText("");
                    if (!errorText.isBlank()) {
                        navigated = false;
                        navError = errorText;
                    }
                } catch (RuntimeException failure) {
                    navigated = false;
                    navError = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
                }
            }
            long attachStarted = System.nanoTime();
            boolean pageAttached = attachPage(session);
            System.err.println("start-timing session=" + id + " firstPageMs="
                    + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - firstPageStarted)
                    + " preloadAndNavigateMs=" + TimeUnit.NANOSECONDS.toMillis(attachStarted - firstPageStarted));
            long pid = ProcessHandle.current().pid();
            String base = "http://127.0.0.1:" + port;
            LiveHostFile.write(project, new LiveHostFile.Host(
                    base, token, port, pid, session.pid, id, headed, browser, navigated, navError, pageAttached,
                    startMillis(ProcessHandle.current()), startMillis(ProcessHandle.of(session.pid).orElse(null))
            ));
            writeStage(project, id, "healthy");
            if (!navigated) System.err.println("error: navigation failed: " + navError);
            stopped.await();
        } catch (Exception failure) {
            writeStage(project, id, "failed");
            String message = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
            System.err.println("error: " + message);
            System.err.flush();
            code = 1;
        } finally {
            release(project, CHROME.get(), server);
        }
        if (code != 0) System.exit(code);
    }

    private static void writeStage(Path project, String id, String stage) {
        if (project == null || id == null || id.isBlank()) return;
        try {
            Path file = project.resolve(".pickleball").resolve("live-browser").resolve(id).resolve("stage.txt");
            Files.createDirectories(file.getParent());
            Files.writeString(file, stage == null ? "" : stage);
        } catch (IOException ignored) {
            // The log line is the other copy of this stage.
        }
    }

    /** Removes old {@code live-browser/<id>} directories. {@code keepId} null removes every id directory. */
    public static void pruneProfiles(Path project, String keepId) {
        if (project == null) return;
        Path root = project.resolve(".pickleball").resolve("live-browser");
        if (!Files.isDirectory(root)) return;
        try (Stream<Path> children = Files.list(root)) {
            for (Path child : children.toList()) {
                if (!Files.isDirectory(child)) continue;
                if (keepId != null && keepId.equals(String.valueOf(child.getFileName()))) continue;
                deleteTree(child);
            }
        } catch (IOException ignored) {
            // A leftover profile does not keep the browser up.
        }
    }

    /** Preload the surface runtime so the next document has {@code __pkbUi} in {@code pkb-surface}. */
    private static void armSurface(BrowserSession session) {
        if (session == null) return;
        try {
            session.connection().call("Page.enable", Jsons.object(), Duration.ofSeconds(5));
            com.fasterxml.jackson.databind.node.ObjectNode preload = Jsons.object();
            preload.put("source", tools.dscode.browser.SurfaceAssets.script("pkb-runtime"));
            preload.put("worldName", "pkb-surface");
            session.connection().call("Page.addScriptToEvaluateOnNewDocument", preload, Duration.ofSeconds(5));
        } catch (RuntimeException ignored) {
            // A page that cannot take the preload still serves CDP verbs.
        }
    }

    /** Evaluate the runtime on the current document. {@code watchUntil} then runs without a fallback. */
    private static void installSurfaceNow(BrowserSession session) {
        if (session == null) return;
        try {
            long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (System.nanoTime() < deadline) {
                com.fasterxml.jackson.databind.node.ObjectNode ready = Jsons.object();
                ready.put("expression", "document.readyState");
                ready.put("returnByValue", true);
                JsonNode state = session.connection().call("Runtime.evaluate", ready, Duration.ofSeconds(2));
                if ("complete".equals(state.path("result").path("value").asText())) break;
                Thread.sleep(50);
            }
            JsonNode frames = session.connection().call("Page.getFrameTree", Jsons.object(), Duration.ofSeconds(5));
            String frame = frames.path("frameTree").path("frame").path("id").asText("");
            if (frame.isBlank()) return;
            com.fasterxml.jackson.databind.node.ObjectNode world = Jsons.object();
            world.put("frameId", frame);
            world.put("worldName", "pkb-surface");
            world.put("grantUniveralAccess", true);
            JsonNode created = session.connection().call("Page.createIsolatedWorld", world, Duration.ofSeconds(5));
            int context = created.path("executionContextId").asInt(0);
            if (context <= 0) return;
            com.fasterxml.jackson.databind.node.ObjectNode eval = Jsons.object();
            eval.put("expression", tools.dscode.browser.SurfaceAssets.script("pkb-runtime"));
            eval.put("contextId", context);
            eval.put("returnByValue", true);
            session.connection().call("Runtime.evaluate", eval, Duration.ofSeconds(5));
        } catch (RuntimeException ignored) {
            // Event-mode wait reports a missing watcher instead of hiding it.
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static boolean attachPage(BrowserSession session) {
        try {
            LiveChromeDriver driver = new LiveChromeDriver(session);
            PAGE.set(driver);
            AgentDriverHooks.host(true);
            try {
                AgentDriverHooks.ready(driver);
            } finally {
                AgentDriverHooks.host(false);
            }
            long joinStarted = System.nanoTime();
            CompositeRuntime.joinBrowser(session.cdp);
            long surfaceStarted = System.nanoTime();
            installSurfaceNow(session);
            System.err.println("start-timing session=" + SESSION_ID + " controlEngineJoinMs="
                    + TimeUnit.NANOSECONDS.toMillis(surfaceStarted - joinStarted)
                    + " surfaceReadyMs=" + TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - surfaceStarted));
            session.connection().addEventListener(event -> {
                if (!"Page.loadEventFired".equals(event.path("method").asText(""))) return;
                Thread replay = new Thread(() -> {
                    for (int attempt = 0; attempt < 8; attempt++) {
                        try {
                            Thread.sleep(150);
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                        try {
                            AgentControl.replayAfterNavigation();
                        } catch (RuntimeException ignored) {
                            // The next attempt runs after the new document is ready.
                        }
                    }
                }, "pkb-surface-replay");
                replay.setDaemon(true);
                replay.start();
            });
            return true;
        } catch (RuntimeException failure) {
            System.err.println("error: page attach " + failure.getMessage());
            AgentDriverHooks.host(false);
            AgentDriverHooks.template(null);
            return false;
        }
    }

    private static HttpServer bindLoopback() throws IOException {
        HttpServer server = null;
        for (int attempt = 0; attempt < 8; attempt++) {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            if (server.getAddress().getPort() != 8765) return server;
            server.stop(0);
        }
        return server;
    }

    private static void release(Path project, BrowserSession session, HttpServer server) {
        PAGE.set(null);
        PwCommand.closeLive();
        try {
            AgentDriverHooks.releaseHost();
        } catch (RuntimeException ignored) {
            // Chrome close still runs.
        }
        if (session != null) {
            try {
                session.close();
            } catch (RuntimeException ignored) {
                // The process is already leaving.
            }
        }
        LiveHostFile.delete(project);
        if (server != null) {
            try {
                server.stop(0);
            } catch (RuntimeException ignored) {
                // The socket is already closed.
            }
        }
    }

    private static void health(
            HttpExchange exchange,
            String token,
            boolean headed,
            BrowserSession session,
            Path project,
            String sessionId
    ) throws IOException {
        if (!authorized(exchange, token)) return;
        boolean chromeAlive = session != null && session.pid > 0
                && ProcessHandle.of(session.pid).map(ProcessHandle::isAlive).orElse(false);
        boolean cdpOk = false;
        boolean probed = false;
        String reason = "";
        int waits = HostLanes.waits();
        if (!chromeAlive) {
            cdpOk = false;
            reason = "browser_lost";
        } else if (waits > 0) {
            // Doctor's client budget is 2s. A probe would sit on the CDP lock the wait holds.
            cdpOk = true;
            reason = "wait";
        } else if (cdpAnswers(session, Duration.ofMillis(HostLanes.commandBusy() ? 200 : 400))) {
            cdpOk = true;
            probed = true;
        } else if (HostLanes.commandBusy()) {
            cdpOk = true;
            reason = "command";
        } else if (cdpAnswers(session, Duration.ofSeconds(2))) {
            cdpOk = true;
            probed = true;
        } else {
            reason = "browser_lost";
        }
        boolean ok = chromeAlive && cdpOk;
        if (ok) {
            WAS_OK.set(true);
        } else {
            noteLost(project, sessionId);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", ok ? "ok" : "down");
        body.put("page", ok ? "attached" : "absent");
        body.put("headed", headed);
        body.put("chromePid", session == null ? 0 : session.pid);
        body.put("waits", waits);
        if (session != null && session.socket() != null && !session.socket().isBlank()) body.put("cdp", session.socket());
        if (!ok) body.put("reason", reason.isBlank() ? "browser_lost" : reason);
        else if (waits > 0) body.put("reason", "wait");
        String frame = "top";
        int placed = 0;
        if (ok && probed && session != null) {
            try {
                String id = TargetVerb.mainFrame(session.connection());
                if (id != null && !id.isBlank()) frame = id;
            } catch (RuntimeException ignored) {
                frame = "top";
            }
        }
        WebDriver page = PAGE.get();
        if (probed && page instanceof JavascriptExecutor) {
            try {
                Object raw = tools.dscode.common.composite.ElementOperations.script(page, "return document.querySelectorAll('[data-pkb-id]').length");
                if (raw instanceof Number number) placed = number.intValue();
            } catch (RuntimeException ignored) {
                placed = 0;
            }
        }
        body.put("frame", frame);
        body.put("placed", placed);
        send(exchange, 200, body);
    }

    private static long startMillis(ProcessHandle handle) {
        if (handle == null) return 0L;
        return handle.info().startInstant().map(Instant::toEpochMilli).orElse(0L);
    }

    private static boolean chromeAlive(BrowserSession session) {
        return session != null && session.pid > 0
                && ProcessHandle.of(session.pid).map(ProcessHandle::isAlive).orElse(false);
    }

    /** Appends {@code browser_lost} once, on the first true-to-false health transition. */
    private static void noteLost(Path project, String sessionId) {
        if (WAS_OK.compareAndSet(true, false)) {
            AgentEvents.append(project, "browser_lost", sessionId);
        }
    }

    /** Browser domain on a browser socket, or a page-domain call when the socket is already the page. */
    private static boolean cdpAnswers(BrowserSession session) {
        return cdpAnswers(session, Duration.ofSeconds(2));
    }

    private static boolean cdpAnswers(BrowserSession session, Duration timeout) {
        if (session == null) return false;
        Duration budget = timeout == null ? Duration.ofSeconds(2) : timeout;
        try {
            session.connection().call("Browser.getVersion", Jsons.object(), budget);
            return true;
        } catch (RuntimeException browserDomain) {
            try {
                var params = Jsons.object();
                params.put("expression", "1");
                params.put("returnByValue", true);
                session.connection().call("Runtime.evaluate", params, budget);
                return true;
            } catch (RuntimeException ignored) {
                return false;
            }
        }
    }

    /**
     * These verbs park until a person answers or a timeout. They must not occupy
     * the command lane, or doctor, snap, find, and act stall behind the sleep.
     */
    private static boolean blocksLane(String op, Map<String, String> args) {
        if ("ask-and-wait".equals(op) && asyncAsked(args)) return false;
        if ("ui-poll".equals(op)) {
            String wait = args == null ? null : args.get("wait");
            if (wait == null || wait.isBlank()) return false;
            try {
                return Double.parseDouble(wait.trim()) > 0;
            } catch (NumberFormatException failure) {
                return false;
            }
        }
        return "ask-and-wait".equals(op) || "answer-wait".equals(op) || "wait-any".equals(op)
                || "chat-turn".equals(op) || "chat_wait".equals(op)
                || "wait".equals(op) || "wait-for".equals(op) || "watch".equals(op);
    }

    private static boolean asyncAsked(Map<String, String> args) {
        if (args == null) return false;
        String value = args.get("async");
        return "true".equalsIgnoreCase(value) || "1".equals(value);
    }

    /**
     * Chat and catalog reads do not need the page. They still run after Chrome
     * dies so the caller can see the one {@code browser_lost} row. Page verbs
     * are refused here; a later CDP failure must not be rewritten into the same
     * error, or this gate would be untestable.
     */
    private static final Set<String> EVENTS_WITHOUT_PAGE = Set.of(
            "chat-poll", "chat_wait", "chat-send", "chat-history", "chat-turn", "chat-read", "ui-poll", "ui-catalog"
    );

    private static void command(HttpExchange exchange, String token, Path project, String sessionId) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            send(exchange, 405, Map.of("error", "POST"));
            return;
        }
        if (!authorized(exchange, token)) return;
        JsonNode request = JSON.readTree(exchange.getRequestBody());
        String op = request.path("op").asText("");
        BrowserSession session = CHROME.get();
        if (!chromeAlive(session)) {
            noteLost(project, sessionId);
            if ("playwright-command".equals(op)) PwCommand.closeLive();
            if (!EVENTS_WITHOUT_PAGE.contains(op)) {
                send(exchange, 200, lostCommand());
                return;
            }
        }
        Map<String, String> args = new LinkedHashMap<>();
        JsonNode rawArgs = request.get("args");
        if (rawArgs != null && rawArgs.isObject()) {
            rawArgs.fields().forEachRemaining(entry -> args.put(entry.getKey(), entry.getValue().asText("")));
        }
        List<String> extra = new ArrayList<>();
        JsonNode rawExtra = request.get("extraArgs");
        if (rawExtra != null && rawExtra.isArray()) rawExtra.forEach(node -> extra.add(node.asText("")));
        if ("playwright-command".equals(op)) {
            playwrightCommand(exchange, project, session, args, extra);
            return;
        }
        FallbackLog.beginRun(request.path("runId").asText(""));
        boolean waiting = blocksLane(op, args);
        if (waiting) HostLanes.enterWait();
        AgentControl.Result result;
        try {
            if (waiting) {
                result = AgentControl.execute(
                        project,
                        request.path("runId").asText(""),
                        op,
                        args,
                        extra,
                        request.path("agentId").asText("")
                );
            } else {
                List<String> posted = extra;
                result = HostLanes.onCommand(() -> AgentControl.execute(
                        project,
                        request.path("runId").asText(""),
                        op,
                        args,
                        posted,
                        request.path("agentId").asText("")
                ));
            }
        } finally {
            if (waiting) HostLanes.leaveWait();
        }
        Map<String, Object> payload = new LinkedHashMap<>(result.body());
        Object error = payload.get("error");
        String errorText = error == null ? "" : String.valueOf(error);
        if ((errorText.contains("unknown handle") || errorText.contains("no live browser")) && !cdpAnswers(session)) {
            noteLost(project, sessionId);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("exit", result.exit());
        body.put("body", payload);
        send(exchange, 200, body);
    }

    private static void playwrightCommand(HttpExchange exchange, Path project, BrowserSession session,
                                          Map<String, String> args, List<String> argv) throws IOException {
        String endpoint = PwCommand.profileEndpoint(session.profile);
        String requested = args.getOrDefault("endpoint", "");
        if (endpoint == null || (!requested.isEmpty() && !requested.equals(endpoint))) {
            send(exchange, 200, lostCommand());
            return;
        }
        var out = new java.io.ByteArrayOutputStream();
        var err = new java.io.ByteArrayOutputStream();
        int code = PwCommand.runLive(argv.toArray(String[]::new), project,
                Path.of(args.getOrDefault("cwd", project.toString())), endpoint,
                new java.io.PrintStream(out, true, java.nio.charset.StandardCharsets.UTF_8),
                new java.io.PrintStream(err, true, java.nio.charset.StandardCharsets.UTF_8));
        send(exchange, 200, Map.of("exit", code, "body", Map.of(
                "out", out.toString(java.nio.charset.StandardCharsets.UTF_8),
                "err", err.toString(java.nio.charset.StandardCharsets.UTF_8))));
    }

    private static Map<String, Object> lostCommand() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("exit", 1);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("ok", false);
        payload.put("error", "no live browser");
        body.put("body", payload);
        return body;
    }

    private static boolean authorized(HttpExchange exchange, String token) throws IOException {
        String header = exchange.getRequestHeaders().getFirst("Authorization");
        if (header != null && header.equals("Bearer " + token)) return true;
        send(exchange, 401, Map.of("error", "unauthorized"));
        return false;
    }

    private static void send(HttpExchange exchange, int status, Object body) throws IOException {
        byte[] bytes = JSON.writeValueAsBytes(body);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            List<Path> paths = walk.sorted(Comparator.reverseOrder()).toList();
            for (Path path : paths) {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // The next start tries again.
                }
            }
        } catch (IOException ignored) {
            // The next start tries again.
        }
    }
}
