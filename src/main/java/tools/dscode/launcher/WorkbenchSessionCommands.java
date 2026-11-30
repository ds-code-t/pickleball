package tools.dscode.launcher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import tools.dscode.common.agentfast.CompactReply;
import tools.dscode.common.agentfast.StepTiming;
import tools.dscode.common.coordination.AgentCoordination;
import tools.dscode.common.runtime.ProcessTrees;
import tools.dscode.control.protocol.FailureRecord;
import tools.dscode.control.protocol.OutputFormatter;
import tools.dscode.control.protocol.PickleballLocalLayout;
import tools.dscode.control.protocol.RunView;
import tools.dscode.control.protocol.SecretRedactor;
import tools.dscode.control.protocol.SleepGapMonitor;
import tools.dscode.control.protocol.WindowDriver;
import tools.dscode.control.protocol.Workspace;
import tools.dscode.testengine.WorkspaceSeed;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * One-shot consumer-JVM client for a long-lived headless Workbench CLI session.
 * Maven exec always exits; the controller {@code session} process stays up.
 */
public final class WorkbenchSessionCommands {
    private static final ObjectMapper JSON = new ObjectMapper();
    /** Window open stays on a short fixed wait. Isolate uses {@link SessionHealthWait}. */
    static final Duration OPEN_WINDOW_HEALTH_TIMEOUT = Duration.ofSeconds(60);
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration POLL = Duration.ofMillis(200);

    private WorkbenchSessionCommands() {
    }

    record SessionLaunch(
            Path project,
            String tags,
            String name,
            String example,
            Path logFile,
            Path sessionFile,
            String runId,
            String agentId,
            java.util.List<String> runVars
    ) {
    }

    @FunctionalInterface
    interface DetachedStarter {
        Process start(SessionLaunch launch) throws IOException;
    }

    @FunctionalInterface
    interface UiStarter {
        Process start(Path project, String runId, String agentId) throws IOException;
    }

    public static int run(String[] args, PrintStream out, PrintStream err) {
        return run(args, out, err, WorkbenchSessionCommands::startControllerSession, defaultHttp());
    }

    static int run(
            String[] args,
            PrintStream out,
            PrintStream err,
            DetachedStarter starter
    ) {
        return run(args, out, err, starter, defaultHttp());
    }

    static int run(
            String[] args,
            PrintStream out,
            PrintStream err,
            DetachedStarter starter,
            HttpClient http
    ) {
        return run(args, out, err, starter, http, WorkbenchSessionCommands::startUi);
    }

    static int run(
            String[] args,
            PrintStream out,
            PrintStream err,
            DetachedStarter starter,
            UiStarter uiStarter
    ) {
        return run(args, out, err, starter, defaultHttp(), uiStarter);
    }

    static int run(
            String[] args,
            PrintStream out,
            PrintStream err,
            DetachedStarter starter,
            HttpClient http,
            UiStarter uiStarter
    ) {
        WorkbenchCommandLine.Parsed parsed;
        try {
            parsed = WorkbenchCommandLine.parse(args);
        } catch (IllegalArgumentException failure) {
            err.println(failure.getMessage());
            return 2;
        }
        SessionFlags flags;
        try {
            flags = SessionFlags.parse(args);
        } catch (IllegalArgumentException failure) {
            err.println(failure.getMessage());
            return 2;
        }
        SecretRedactor.noteAssignments(parsed.runVars());
        noteWorkspaceSecrets(parsed);
        RunVarOverrides.publish(parsed.project(), parsed.runVars());
        PrintStream safeOut = OutputFormatter.wrap(out);
        PrintStream safeErr = OutputFormatter.wrap(err);
        try {
            return switch (parsed.command()) {
                case "isolate", "session-start" -> sessionStart(parsed, flags, safeOut, safeErr, starter, http);
                case "execute-step" -> executeStep(parsed, flags, safeOut, safeErr, http);
                case "insert-step", "update-step" -> textCommand(parsed, flags, safeOut, safeErr, http);
                case "open-scenario" -> openScenario(parsed, flags, safeOut, safeErr, http);
                case "example" -> example(parsed, flags, safeOut, safeErr, http);
                case "diagnostic-run" -> diagnosticRun(parsed, flags, safeOut, safeErr, http);
                case "play", "from-here", "pause", "save", "refresh",
                     "session-sync", "worker-start", "worker-restart", "worker-stop" ->
                        postCommand(parsed, flags, safeOut, safeErr, http);
                case "status" -> status(parsed, flags, safeOut, safeErr, http);
                case "events" -> events(parsed, flags, safeOut, safeErr, http);
                case "stop", "kill" -> stop(parsed, flags, safeOut, safeErr, http);
                case "open-window" -> openWindow(parsed, safeOut, safeErr, http, uiStarter);
                case "close-window" -> closeWindow(parsed, safeOut, safeErr, http);
                case "show-run" -> showRun(parsed, safeOut, safeErr, http);
                default -> {
                    safeErr.println("Unknown Workbench session command: " + parsed.command());
                    yield 2;
                }
            };
        } catch (RuntimeException failure) {
            safeErr.println("Workbench " + parsed.command() + " failed: " + WorkbenchCliErrors.explain(failure));
            return 1;
        } finally {
            SecretRedactor.clear();
        }
    }

    private static void noteWorkspaceSecrets(WorkbenchCommandLine.Parsed parsed) {
        if (parsed.project() == null) return;
        String runId = parsed.coordination().runId();
        if (runId == null || runId.isBlank()) return;
        Path workspace = Workspace.directory(parsed.project(), runId);
        if (!Workspace.exists(workspace)) return;
        try {
            SecretRedactor.noteAll(Workspace.readRunVars(workspace));
        } catch (RuntimeException ignored) {
            // The command's own read reports "Workbench <command> failed:".
        }
    }

    static Process startControllerSession(SessionLaunch launch) throws IOException {
        Path controllerJar = PickleballWorkbenchLauncher.extractEmbeddedPayload(launch.project());
        List<String> forwarded = new ArrayList<>();
        forwarded.add("session");
        forwarded.add(launch.project().toString());
        if (launch.tags() != null && !launch.tags().isBlank()) {
            forwarded.add("--tags");
            forwarded.add(launch.tags());
        }
        if (launch.name() != null && !launch.name().isBlank()) {
            forwarded.add("--name");
            forwarded.add(launch.name());
        }
        if (launch.example() != null && !launch.example().isBlank()) {
            forwarded.add("--example");
            forwarded.add(launch.example());
        }
        if (launch.sessionFile() != null) {
            forwarded.add("--session-file");
            forwarded.add(launch.sessionFile().toString());
        }
        if (launch.runId() != null && !launch.runId().isBlank()) {
            forwarded.add("--run-id");
            forwarded.add(launch.runId());
        }
        if (launch.agentId() != null && !launch.agentId().isBlank()) {
            forwarded.add("--agent-id");
            forwarded.add(launch.agentId());
        }
        if (launch.runVars() != null) {
            for (String runVar : launch.runVars()) {
                if (runVar == null || runVar.isBlank()) continue;
                forwarded.add("--runvar");
                forwarded.add(runVar);
            }
        }
        return startDetached(launch.project(), withResolvedStartTimeout(PickleballWorkbenchLauncher.command(
                controllerJar, forwarded.toArray(String[]::new)
        )), launch.logFile());
    }

    private static final ConcurrentHashMap<Long, Thread> LOG_PUMPS = new ConcurrentHashMap<>();

    static Process startDetached(Path project, List<String> command, Path logFile) throws IOException {
        Files.createDirectories(logFile.getParent());
        if (!Files.exists(logFile)) Files.createFile(logFile);
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(project.toFile());
        builder.redirectErrorStream(true);
        builder.redirectOutput(ProcessBuilder.Redirect.PIPE);
        builder.redirectInput(ProcessBuilder.Redirect.PIPE);
        tools.dscode.store.StoreLaunch.forward(builder);
        Process process = builder.start();
        process.getOutputStream().close();
        Thread pump = new Thread(() -> appendLog(process, logFile), "pkb-session-log");
        pump.setDaemon(true);
        pump.start();
        LOG_PUMPS.put(process.pid(), pump);
        process.onExit().whenComplete((done, error) -> {
            try {
                pump.join(2_000);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                LOG_PUMPS.remove(process.pid());
            }
        });
        return process;
    }

    /** The thread that copies the child log. Null after that copy has closed the file. */
    static Thread logPump(long pid) {
        return LOG_PUMPS.get(pid);
    }

    /** Copies the child output and closes the file when the child ends, so Windows can delete the log. */
    private static void appendLog(Process process, Path logFile) {
        try (InputStream in = process.getInputStream();
             OutputStream file = Files.newOutputStream(logFile, StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
            in.transferTo(file);
        } catch (IOException ignored) {
            // The child ending closes the pipe. A later reader sees the bytes already written.
        }
    }

    /**
     * Starts the Node renderer in a detached pickleball JVM. That process writes
     * {@code attach.json} and stays up. The controller {@code ui} command only
     * prints a line, so it is not the window.
     */
    static Process startUi(Path project, String runId, String agentId) throws IOException {
        Path state = PickleballLocalLayout.workbenchStateRoot(project);
        Files.createDirectories(state);
        Path argFile = state.resolve("renderer.args");
        String classpath = System.getProperty("java.class.path", "");
        if (classpath.isBlank()) {
            throw new IOException("error: the pickleball classpath is empty\nfix: open-window --run-id");
        }
        StringBuilder text = new StringBuilder();
        text.append("-cp\n");
        text.append(quoteArg(classpath)).append('\n');
        text.append("tools.dscode.launcher.WorkbenchRendererHost\n");
        text.append(quoteArg(project.toAbsolutePath().normalize().toString())).append('\n');
        if (runId != null && !runId.isBlank()) text.append(quoteArg("--run-id=" + runId)).append('\n');
        if (agentId != null && !agentId.isBlank()) text.append(quoteArg("--agent-id=" + agentId)).append('\n');
        Files.writeString(argFile, text.toString(), StandardCharsets.UTF_8);
        List<String> command = new ArrayList<>();
        command.add(PickleballWorkbenchLauncher.javaExecutable().toString());
        command.add("@" + argFile.toAbsolutePath().normalize());
        Path logFile = state.resolve("window.log");
        return startDetached(project, command, logFile);
    }

    /** One argument-file token. Slashes avoid treating {@code \} as an escape. */
    private static String quoteArg(String value) {
        String slashed = value == null ? "" : value.replace('\\', '/');
        return "\"" + slashed.replace("\"", "\\\"") + "\"";
    }

    private static int openWindow(
            WorkbenchCommandLine.Parsed parsed,
            PrintStream out,
            PrintStream err,
            HttpClient http,
            UiStarter uiStarter
    ) {
        return presentRun(parsed, out, err, http, uiStarter, true);
    }

    private static int showRun(
            WorkbenchCommandLine.Parsed parsed,
            PrintStream out,
            PrintStream err,
            HttpClient http
    ) {
        return presentRun(parsed, out, err, http, null, false);
    }

    private static int presentRun(
            WorkbenchCommandLine.Parsed parsed,
            PrintStream out,
            PrintStream err,
            HttpClient http,
            UiStarter uiStarter,
            boolean openIfClosed
    ) {
        String runId = parsed.coordination().runId();
        if (runId == null || runId.isBlank()) {
            err.print(WorkbenchCliHelp.usageError("missing --run-id", parsed.command()));
            return 2;
        }
        RunView.Loaded loaded;
        try {
            loaded = RunView.load(parsed.project(), runId);
        } catch (RuntimeException failure) {
            err.println(failure.getMessage());
            return 1;
        }
        out.println("run-id=" + loaded.runId());
        out.println("run-record=" + loaded.recordFile());
        out.println(loaded.recordText());
        for (Path log : loaded.logs()) out.println("log=" + log);
        for (Path report : loaded.reports()) out.println("report=" + report);
        for (Path config : loaded.config()) out.println("config=" + config);
        out.println("Opening the window loads the run you already have. It does not start a test.");

        Optional<SessionState> window = openWindow(parsed.project(), http);
        boolean pointTheWindow = openIfClosed || window.isPresent();
        WindowDriver.Decision decision = null;
        if (pointTheWindow) {
            boolean claim = openIfClosed && parsed.coordination().agentId() != null;
            decision = WindowDriver.show(parsed.project(), runId, parsed.coordination().agentId(), claim);
            out.println("live-run=" + (decision.state().liveRunId() == null ? "" : decision.state().liveRunId()));
            out.println("viewed-run=" + loaded.runId());
            if (decision.readOnly()
                    && parsed.coordination().agentId() != null
                    && decision.state().driverAgent() != null
                    && !decision.state().driverAgent().equals(parsed.coordination().agentId())) {
                out.println("A second agent does not become a second driver of the live session "
                        + decision.state().liveRunId() + ".");
            }
        }
        boolean sharedOpened = false;
        if (window.isEmpty() && openIfClosed) {
            boolean shared = tryShareController(
                    parsed.project(), runId, parsed.coordination().agentId(), http
            );
            if (shared) {
                long sharedDeadline = System.nanoTime() + OPEN_WINDOW_HEALTH_TIMEOUT.toNanos();
                while (System.nanoTime() < sharedDeadline && openWindow(parsed.project(), http).isEmpty()) {
                    sleep(POLL);
                }
                window = openWindow(parsed.project(), http);
                sharedOpened = window.isPresent();
            }
        }
        if (window.isEmpty() && openIfClosed) {
            if (uiStarter == null) {
                err.println("No Workbench window is open. open-window starts it; show-run does not.");
                return 1;
            }
            Path logFile = PickleballLocalLayout.workbenchStateRoot(parsed.project()).resolve("window.log");
            Process process;
            try {
                process = uiStarter.start(parsed.project(), runId, parsed.coordination().agentId());
            } catch (IOException failure) {
                err.println("Could not open the Workbench window: " + failure.getMessage());
                return 1;
            }
            long deadline = System.nanoTime() + OPEN_WINDOW_HEALTH_TIMEOUT.toNanos();
            while (System.nanoTime() < deadline && openWindow(parsed.project(), http).isEmpty()) {
                if (process != null && !process.isAlive() && openWindow(parsed.project(), http).isEmpty()) {
                    err.println("Workbench window exited before it could show the run. See " + logFile);
                    return 1;
                }
                sleep(POLL);
            }
            window = openWindow(parsed.project(), http);
            if (window.isEmpty()) {
                err.println("Workbench window did not become healthy within "
                        + OPEN_WINDOW_HEALTH_TIMEOUT.toSeconds() + "s. See " + logFile);
                return 1;
            }
        }
        if (window.isPresent()) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("op", "show-run");
            body.put("runId", loaded.runId());
            if (parsed.coordination().agentId() != null) body.put("agent", parsed.coordination().agentId());
            boolean driving = decision != null && decision.driving();
            body.put("claim", Boolean.toString(openIfClosed && driving));
            try {
                postJson(http, window.get(), "/commands", body);
            } catch (RuntimeException failure) {
                err.println("Workbench window did not show the run: " + failure.getMessage());
                return 1;
            }
        }
        String driver = decision != null && decision.state().driverAgent() != null
                ? decision.state().driverAgent()
                : "";
        out.println("ACK WINDOW " + (openIfClosed ? "opened" : "shown")
                + " run-id=" + loaded.runId()
                + (decision != null && decision.driving() ? " driver=" + driver : " read-only")
                + (sharedOpened ? " controller=shared" : ""));
        return 0;
    }

    /**
     * A healthy {@code cli-session} already is the controller. {@code playback=OPENING}
     * means that JVM is opening the window. {@code playback=NODE} means the window
     * is the Node renderer, which {@link #startUi} starts in this process.
     */
    static boolean sharesController(SessionState session) {
        return session != null
                && "cli-session".equals(session.mode())
                && session.url() != null
                && !session.url().isBlank()
                && session.pid() > 0;
    }

    private static boolean tryShareController(Path project, String runId, String agentId, HttpClient http) {
        Optional<SessionState> cli = readHealthyFile(sessionFile(project), project, http);
        if (cli.isEmpty() || !sharesController(cli.get())) return false;
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("op", "open-ui");
        if (runId != null && !runId.isBlank()) body.put("runId", runId);
        if (agentId != null && !agentId.isBlank()) body.put("agent", agentId);
        try {
            JsonNode ack = postJson(http, cli.get(), "/commands", body);
            String id = textOr(ack, "id", "");
            if (id.isBlank()) return false;
            for (int attempt = 0; attempt < 8; attempt++) {
                JsonNode view = getJson(http, cli.get(), "/commands/" + id);
                JsonNode result = view == null ? null : view.get("result");
                String playback = textOr(result, "playback", "");
                if ("NODE".equals(playback)) return false;
                if ("OPENING".equals(playback)) return true;
                String status = textOr(view, "status", "");
                if ("FAILED".equals(status) || "SUCCESS".equals(status)) return false;
                sleep(Duration.ofMillis(50));
            }
        } catch (RuntimeException ignored) {
            return false;
        }
        return false;
    }

    private static int closeWindow(
            WorkbenchCommandLine.Parsed parsed,
            PrintStream out,
            PrintStream err,
            HttpClient http
    ) {
        WindowDriver.closeWindow(parsed.project());
        Optional<SessionState> window = openWindow(parsed.project(), http);
        if (window.isPresent()) {
            try {
                postJson(http, window.get(), "/commands", Map.of("op", "close-window"));
            } catch (RuntimeException failure) {
                err.println("Workbench window did not close: " + failure.getMessage());
                return 1;
            }
        }
        out.println("ACK WINDOW closed");
        out.println("The run directory and the short log are unchanged. A headless run keeps going.");
        return 0;
    }

    private static Optional<SessionState> openWindow(Path project, HttpClient http) {
        Optional<SessionState> attached = readHealthyFile(PickleballLocalLayout.attachFile(project), project, http);
        if (attached.isPresent() && "ui-attach".equals(attached.get().mode())) return attached;
        return Optional.empty();
    }

    private static Integer refusedDriver(WorkbenchCommandLine.Parsed parsed, PrintStream err) {
        if (parsed.coordination().runId() != null && !parsed.coordination().runId().isBlank()) return null;
        Optional<String> refused = WindowDriver.refuseSecondDriver(
                parsed.project(), parsed.coordination().agentId()
        );
        if (refused.isPresent()) {
            err.println(refused.get());
            return 1;
        }
        WindowDriver.claimVacant(parsed.project(), parsed.coordination().agentId());
        return null;
    }

    private static void truncateSessionLog(Path logFile) {
        if (logFile == null) return;
        try {
            Path parent = logFile.getParent();
            if (parent != null) Files.createDirectories(parent);
            rotateSessionEvidence(logFile);
            Files.writeString(
                    logFile,
                    "",
                    StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.TRUNCATE_EXISTING,
                    java.nio.file.StandardOpenOption.WRITE
            );
            Path progress = parent == null ? null : parent.resolve(SessionHealthWait.PROGRESS_FILE);
            if (progress != null) Files.deleteIfExists(progress);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not truncate " + logFile, failure);
        }
    }

    /**
     * Keeps the previous isolate's session log and startup progress.
     * The pair moves to {@code <session>/attempts/<n>/} before this start truncates them.
     * {@code n} is {@link AgentCoordination#nextAttempt}, the same count discover uses
     * for {@code <run>/attempts/<n>/diagnostic}.
     */
    static void rotateSessionEvidence(Path logFile) throws IOException {
        if (logFile == null) return;
        Path parent = logFile.getParent();
        if (parent == null) return;
        Path progress = parent.resolve(SessionHealthWait.PROGRESS_FILE);
        boolean log = Files.isRegularFile(logFile) && Files.size(logFile) > 0;
        boolean progressFile = Files.isRegularFile(progress);
        if (!log && !progressFile) return;
        Path attempts = parent.resolve("attempts");
        Path dest = attempts.resolve(Integer.toString(AgentCoordination.nextAttempt(attempts)));
        Files.createDirectories(dest);
        if (log) moveEvidence(logFile, dest.resolve(logFile.getFileName().toString()));
        if (progressFile && Files.isRegularFile(progress)) {
            moveEvidence(progress, dest.resolve(SessionHealthWait.PROGRESS_FILE));
        }
    }

    private static void moveEvidence(Path source, Path dest) throws IOException {
        try {
            Files.move(source, dest, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException failure) {
            Files.move(source, dest);
        }
    }

    private static long loggedBytes(Map<Path, Long> baseline, Path logFile) {
        if (baseline == null || logFile == null) return 0L;
        Long size = baseline.get(logFile.toAbsolutePath().normalize());
        return size == null ? 0L : size;
    }

    /**
     * The forked controller does not inherit launcher {@code -D} properties.
     * Pass the outer timeout the health wait already resolved. The worker
     * derives a strictly shorter inner deadline from that same setting.
     */
    static List<String> withResolvedStartTimeout(List<String> command) {
        if (command == null || command.isEmpty()) return List.of();
        String flag = "-D" + SessionHealthWait.START_TIMEOUT_PROPERTY + "="
                + SessionHealthWait.timeout(Map.of()).toSeconds();
        ArrayList<String> copy = new ArrayList<>(command);
        for (int i = 1; i < copy.size(); i++) {
            String token = copy.get(i);
            if (token != null && token.startsWith("-D" + SessionHealthWait.START_TIMEOUT_PROPERTY + "=")) {
                copy.set(i, flag);
                return List.copyOf(copy);
            }
        }
        copy.add(1, flag);
        return List.copyOf(copy);
    }

    private static int sessionStart(
            WorkbenchCommandLine.Parsed parsed,
            SessionFlags flags,
            PrintStream out,
            PrintStream err,
            DetachedStarter starter,
            HttpClient http
    ) {
        Path project = parsed.project();
        AgentCoordination.Run run = AgentCoordination.begin(
                project,
                AgentCoordination.Request.of(
                        parsed.coordination().runId(),
                        parsed.coordination().agentId(),
                        parsed.coordination().group(),
                        parsed.coordination().sequence(),
                        parsed.coordination().who(),
                        parsed.coordination().why(),
                        "isolate"
                ),
                Instant.now(),
                null,
                false
        );
        Optional<SessionState> existing = readHealthyFile(
                requestedSessionFile(project, flags, run), project, http
        );
        if (existing.isEmpty()) existing = readHealthy(project, http);
        if (existing.isPresent()) {
            SessionState state = existing.get();
            AgentCoordination.logStart(project, run, "isolate");
            out.println("ACK SESSION already-running pid=" + state.pid() + " url=" + state.url());
            out.println("Only one agent drives an open Workbench window. This run stays headless on run-id="
                    + run.runId() + ".");
            return 0;
        }

        String requestedRun = parsed.coordination().runId();
        if (requestedRun != null && !requestedRun.isBlank()
                && !Workspace.exists(Workspace.directory(project, requestedRun.trim()))) {
            String id = requestedRun.trim();
            try {
                WorkspaceSeed.seed(
                        project,
                        id,
                        false,
                        null,
                        null,
                        path -> WorkspaceLaunch.capture(project, path, false, err),
                        err
                );
                if (out != null) out.println("seeded run-id=" + id);
            } catch (RuntimeException failure) {
                String error = "no workspace for run id " + id;
                String detail = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
                String fix = "Run workspace-seed or discover for that run id. " + detail;
                if (err != null) err.print(WorkbenchCliHelp.structured(error, fix));
                finishReason(project, run.runId(), "Session start failed: " + error, out);
                WorkbenchSpeed.release(project);
                return 1;
            }
        }

        Path logFile = run.sessionDirectory().resolve("session.log");
        truncateSessionLog(logFile);
        Map<Path, Long> logBaseline = SessionHealthWait.baselineSizes(project, logFile);
        Path sessionFile = requestedSessionFile(project, flags, run);
        Process process;
        try {
            process = starter.start(new SessionLaunch(
                    project,
                    parsed.tags(),
                    parsed.name(),
                    parsed.example(),
                    logFile,
                    sessionFile,
                    run.runId(),
                    run.agentId(),
                    parsed.runVars()
            ));
        } catch (IOException failure) {
            WorkbenchSpeed.release(project);
            String reason = "Session start failed: " + WorkbenchCliErrors.explain(failure);
            finishReason(project, run.runId(), reason, out);
            throw new IllegalStateException(reason, failure);
        }

        SessionState[] found = new SessionState[1];
        SessionHealthWait.Outcome outcome = SessionHealthWait.waitFor(
                () -> {
                    Optional<SessionState> ready = readHealthyFile(sessionFile, project, http);
                    if (ready.isPresent()) found[0] = ready.get();
                    return ready.isPresent();
                },
                () -> process == null || process.isAlive(),
                project,
                logFile,
                out,
                err,
                SessionHealthWait.timeout(Map.of()),
                SessionHealthWait.progressEvery(),
                POLL,
                logBaseline
        );
        if (outcome.kind() == SessionHealthWait.Kind.HEALTHY && found[0] != null) {
            SessionState state = found[0];
            AgentCoordination.logStart(project, run, "isolate");
            out.println("ACK SESSION pid=" + state.pid() + " url=" + state.url());
            return 0;
        }
        if (outcome.kind() != SessionHealthWait.Kind.TIMED_OUT) {
            String fault = SessionHealthWait.lastFault(logFile, loggedBytes(logBaseline, logFile));
            if (fault != null && err != null) {
                err.print(WorkbenchCliHelp.structured(
                        SessionHealthWait.faultError(fault),
                        SessionHealthWait.faultFix(fault, logFile)
                ));
            } else if (err != null) {
                err.println("Workbench session process exited before becoming healthy. See " + logFile);
            }
            finishReason(project, run.runId(), "Session start failed: the process exited before it was healthy.", out);
            WorkbenchSpeed.release(project);
            return 1;
        }
        destroyTimedOutSession(process, sessionFile, project);
        try {
            AgentCoordination.appendLog(
                    project,
                    Instant.now(),
                    run.agentId(),
                    run.runId(),
                    "startup-timing",
                    "elapsed=" + outcome.elapsedMs() + "ms stage=" + outcome.stage(),
                    run.recordFile()
            );
        } catch (IOException ignored) {
            // The timeout text is already on stderr.
        }
        finishReason(
                project,
                run.runId(),
                "Session start failed: the session did not become healthy (elapsed="
                        + outcome.elapsedMs() + "ms stage=" + outcome.stage() + ").",
                out
        );
        return 1;
    }

    private static int executeStep(
            WorkbenchCommandLine.Parsed parsed,
            SessionFlags flags,
            PrintStream out,
            PrintStream err,
            HttpClient http
    ) {
        String text = flags.text;
        if (flags.quoteWarning != null && !flags.quoteWarning.isBlank()) err.println(flags.quoteWarning);
        if (text == null || text.isBlank()) {
            err.print(WorkbenchCliHelp.usageError("missing gherkin", "execute-step"));
            return 2;
        }
        if (CompositeCommands.pwLine(text)) {
            return CompositeCommands.dispatchPw(parsed.project(), parsed.coordination().runId(), text, out, err);
        }
        Integer refused = refusedDriver(parsed, err);
        if (refused != null) return refused;
        SessionState state = requireSession(parsed, http);
        Map<String, Object> body = commandBody(parsed, flags);
        body.put("text", text);
        return postAndMaybeWait(parsed, state, flags, body, out, err, http);
    }

    private static int textCommand(
            WorkbenchCommandLine.Parsed parsed,
            SessionFlags flags,
            PrintStream out,
            PrintStream err,
            HttpClient http
    ) {
        if (flags.text == null || flags.text.isBlank()) {
            err.print(WorkbenchCliHelp.usageError("missing gherkin", parsed.command()));
            return 2;
        }
        Integer refused = refusedDriver(parsed, err);
        if (refused != null) return refused;
        SessionState state = requireSession(parsed, http);
        return postAndMaybeWait(parsed, state, flags, commandBody(parsed, flags), out, err, http);
    }

    private static int openScenario(
            WorkbenchCommandLine.Parsed parsed,
            SessionFlags flags,
            PrintStream out,
            PrintStream err,
            HttpClient http
    ) {
        boolean featureBlank = flags.feature == null || flags.feature.isBlank();
        boolean nameBlank = parsed.name() == null || parsed.name().isBlank();
        if (featureBlank && nameBlank) {
            err.print(WorkbenchCliHelp.usageError("missing --feature and --name", "open-scenario"));
            return 2;
        }
        Integer refused = refusedDriver(parsed, err);
        if (refused != null) return refused;
        SessionState state = requireSession(parsed, http);
        return postAndMaybeWait(parsed, state, flags, commandBody(parsed, flags), out, err, http);
    }

    private static int example(
            WorkbenchCommandLine.Parsed parsed,
            SessionFlags flags,
            PrintStream out,
            PrintStream err,
            HttpClient http
    ) {
        String selector = parsed.example();
        if (selector == null || selector.isBlank()) selector = flags.text;
        if (selector == null || selector.isBlank()) {
            err.print(WorkbenchCliHelp.usageError("missing --example", "example"));
            return 2;
        }
        Integer refused = refusedDriver(parsed, err);
        if (refused != null) return refused;
        SessionState state = requireSession(parsed, http);
        Map<String, Object> body = commandBody(parsed, flags);
        body.put("example", selector);
        return postAndMaybeWait(parsed, state, flags, body, out, err, http);
    }

    private static int diagnosticRun(
            WorkbenchCommandLine.Parsed parsed,
            SessionFlags flags,
            PrintStream out,
            PrintStream err,
            HttpClient http
    ) {
        String target = diagnosticTarget(parsed, flags, err);
        if (target == null) return 2;
        SessionState state = requireSession(parsed, http);
        Map<String, Object> body = commandBody(parsed, flags);
        body.put("run", target);
        return postAndMaybeWait(parsed, state, flags, body, out, err, http);
    }

    private static String diagnosticTarget(
            WorkbenchCommandLine.Parsed parsed,
            SessionFlags flags,
            PrintStream err
    ) {
        String run = flags.run;
        String runId = parsed.coordination().runId();
        if (run != null && !run.isBlank()) return run;
        if (runId != null && !runId.isBlank()) return runId;
        err.print(WorkbenchCliHelp.usageError("missing --run", "diagnostic-run"));
        err.println("--run is the diagnostic pack. --run-id selects the live session and is the pack when --run is omitted.");
        return null;
    }

    private static int postCommand(
            WorkbenchCommandLine.Parsed parsed,
            SessionFlags flags,
            PrintStream out,
            PrintStream err,
            HttpClient http
    ) {
        Integer refused = refusedDriver(parsed, err);
        if (refused != null) return refused;
        if ("worker-start".equals(parsed.command())) notePauseHold(parsed);
        SessionState state = requireSession(parsed, http);
        return postAndMaybeWait(parsed, state, flags, commandBody(parsed, flags), out, err, http);
    }

    private static Map<String, Object> commandBody(WorkbenchCommandLine.Parsed parsed, SessionFlags flags) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("op", parsed.command());
        if (flags.text != null && !flags.text.isBlank()) body.put("text", flags.text);
        if (flags.id != null && !flags.id.isBlank()) body.put("id", flags.id);
        if (flags.feature != null && !flags.feature.isBlank()) body.put("feature", flags.feature);
        if (parsed.name() != null && !parsed.name().isBlank()) body.put("name", parsed.name());
        if (parsed.example() != null && !parsed.example().isBlank()) body.put("example", parsed.example());
        if (flags.run != null && !flags.run.isBlank()) body.put("run", flags.run);
        if (flags.fromHere != null && !flags.fromHere.isBlank()) body.put("fromHere", flags.fromHere);
        if (flags.stopAfter != null && !flags.stopAfter.isBlank()) body.put("stopAfter", flags.stopAfter);
        if (parsed.coordination().agentId() != null) body.put("agent", parsed.coordination().agentId());
        if (parsed.coordination().runId() != null) body.put("runId", parsed.coordination().runId());
        if ("worker-start".equals(parsed.command()) && pauseHoldRequested(parsed)) body.put("hold", true);
        return body;
    }

    /** Writes `.pickleball/workbench/pause-hold` so the controller JVM keeps the 3600s lease. */
    private static void notePauseHold(WorkbenchCommandLine.Parsed parsed) {
        if (!pauseHoldRequested(parsed) || parsed.project() == null) return;
        try {
            Path file = parsed.project().resolve(".pickleball/workbench/pause-hold");
            java.nio.file.Files.createDirectories(file.getParent());
            java.nio.file.Files.writeString(file, "hold\n");
        } catch (java.io.IOException ignored) {
            // The env var PKB_PAUSE_HOLD still holds the lease inside this JVM.
        }
    }

    private static boolean pauseHoldRequested(WorkbenchCommandLine.Parsed parsed) {
        String[] forwarded = parsed.forwarded();
        if (forwarded != null) {
            for (String token : forwarded) {
                if ("--hold".equals(token) || "--hold=true".equals(token)) return true;
            }
        }
        String env = System.getenv("PKB_PAUSE_HOLD");
        return env != null && ("true".equalsIgnoreCase(env) || "1".equals(env) || "on".equalsIgnoreCase(env));
    }

    private static int postAndMaybeWait(
            WorkbenchCommandLine.Parsed parsed,
            SessionState state,
            SessionFlags flags,
            Map<String, Object> body,
            PrintStream out,
            PrintStream err,
            HttpClient http
    ) {
        JsonNode ack = postJson(http, state, "/commands", body);
        String id = textOr(ack, "id", "");
        String status = textOr(ack, "status", "QUEUED");
        if (flags.text == null || flags.text.isBlank()) {
            out.println("ACK " + id + " " + status);
        } else {
            out.println("ACK " + id + " " + status + " " + flags.text);
        }
        if (flags.ackOnly || !flags.wait) return 0;
        return waitForDone(parsed, http, state, flags, id, out, err);
    }

    private static int status(
            WorkbenchCommandLine.Parsed parsed,
            SessionFlags flags,
            PrintStream out,
            PrintStream err,
            HttpClient http
    ) {
        Optional<SessionState> state = resolveSession(parsed, http);
        if (state.isEmpty()) {
            err.println(unhealthyMessage(parsed.project(), parsed.coordination().runId()));
            return 1;
        }
        String id = flags.id;
        if (id == null || id.isBlank()) {
            SessionState session = state.get();
            if (jsonRequested(parsed)) {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("pid", session.pid());
                body.put("url", session.url());
                body.put("mode", session.mode());
                printJson(out, body);
                return 0;
            }
            out.println("SESSION pid=" + session.pid() + " url=" + session.url() + " mode=" + session.mode());
            printTiming(out, parsed, http, session);
            return 0;
        }
        try {
            JsonNode view = getJson(http, state.get(), "/commands/" + id);
            String status = textOr(view, "status", "");
            if (jsonRequested(parsed)) {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("id", id);
                body.put("status", status);
                if (view.has("result") && !view.get("result").isNull()) {
                    body.put("result", JSON.convertValue(view.get("result"), Object.class));
                }
                printJson(out, body);
                return terminalExit(status);
            }
            out.println(id + " " + status);
            if (view.has("result")) out.println(view.get("result").toString());
            printTiming(out, parsed, http, state.get());
            return terminalExit(status);
        } catch (RuntimeException failure) {
            err.println("DONE " + id + " TIMEOUT");
            recordRunStatus(parsed, out, "TIMEOUT");
            return 1;
        }
    }

    private static int events(
            WorkbenchCommandLine.Parsed parsed,
            SessionFlags flags,
            PrintStream out,
            PrintStream err,
            HttpClient http
    ) {
        if (hasFlag(parsed, "--follow")) return followEvents(parsed, out, err);
        SessionState state = requireSession(parsed, http);
        try {
            JsonNode events = postJson(http, state, "/tools/workbench_events", Map.of());
            boolean hooks = flags != null && flags.hooks;
            List<JsonNode> rows = eventRows(events);
            List<JsonNode> kept = new ArrayList<>();
            for (JsonNode event : rows) {
                if (hooks || isStepOrPhrase(event)) kept.add(event);
            }
            int limit = parsed.coordination().limit() == null ? 20 : parsed.coordination().limit();
            int offset = eventCursor(parsed);
            if (offset > kept.size()) offset = kept.size();
            int end = Math.min(kept.size(), offset + limit);
            List<JsonNode> page = kept.subList(offset, end);
            if (jsonRequested(parsed)) {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("events", page.stream().map(node -> JSON.convertValue(node, Object.class)).toList());
                body.put("matched", kept.size());
                body.put("limit", limit);
                if (end < kept.size()) {
                    body.put("nextCursor", Integer.toString(end));
                    body.put("truncated", "...+" + (kept.size() - end) + " more, use cursor");
                }
                printJson(out, body);
                return 0;
            }
            if (hooks) {
                for (JsonNode event : page) out.println(event.toString());
            } else {
                for (JsonNode event : page) out.println(compactEvent(event));
            }
            if (end < kept.size()) {
                out.println("...+" + (kept.size() - end) + " more, use cursor");
                out.println("nextCursor=" + end);
            }
            out.println(formatReport(
                    timingOf(events, runStarted(parsed), Instant.now(), commandInFlight(http, state)),
                    sleepGaps(http, state)
            ));
            return 0;
        } catch (RuntimeException failure) {
            err.println("Workbench events failed: " + failure.getMessage());
            return 1;
        }
    }

    /**
     * Tails {@code .pickleball/agent-events.jsonl}. No Workbench session is required.
     * Exits 0 on the first match or a completed timeout. Own {@code source=agent} lines stay hidden
     * unless {@code --echo} or {@code --from=any}.
     */
    private static int followEvents(WorkbenchCommandLine.Parsed parsed, PrintStream out, PrintStream err) {
        Path project = parsed.project() == null ? Path.of("").toAbsolutePath().normalize() : parsed.project();
        String until = flagValue(parsed, "--until");
        String type = flagValue(parsed, "--type");
        String timeoutRaw = flagValue(parsed, "--timeout");
        long timeoutSec = 30;
        if (timeoutRaw != null && !timeoutRaw.isBlank()) {
            try {
                timeoutSec = Long.parseLong(timeoutRaw.trim());
            } catch (NumberFormatException failure) {
                err.print(WorkbenchCliHelp.usageError("events --timeout is seconds from 0 to 120", "events"));
                return 2;
            }
        }
        if (timeoutSec < 0 || timeoutSec > 120) {
            err.print(WorkbenchCliHelp.usageError("events --timeout is seconds from 0 to 120", "events"));
            return 2;
        }
        boolean hideEcho = true;
        String echo = flagValue(parsed, "--echo");
        if (hasFlag(parsed, "--echo") && (echo == null || echo.isBlank() || "show".equalsIgnoreCase(echo) || "true".equalsIgnoreCase(echo))) {
            hideEcho = false;
        }
        if ("any".equalsIgnoreCase(flagValue(parsed, "--from"))) hideEcho = false;
        if (echo != null && ("hide".equalsIgnoreCase(echo) || "false".equalsIgnoreCase(echo))) hideEcho = true;
        int after;
        String cursor = flagValue(parsed, "--cursor");
        if (cursor != null && !cursor.isBlank()) {
            try {
                after = Integer.parseInt(cursor.trim());
            } catch (NumberFormatException failure) {
                err.print(WorkbenchCliHelp.usageError("events --cursor is a line number", "events"));
                return 2;
            }
        } else {
            after = tools.dscode.control.protocol.AgentEvents.lineCount(project);
        }
        long started = System.nanoTime();
        tools.dscode.common.agentfast.PushChannel.Hit hit = tools.dscode.common.agentfast.PushChannel.follow(
                project, until, type, timeoutSec * 1000L, hideEcho, after);
        Map<String, Object> body = new LinkedHashMap<>();
        if (hit.event() == null || hit.event().isEmpty()) body.put("events", List.of());
        else body.put("events", List.of(new LinkedHashMap<String, Object>(hit.event())));
        body.put("nextCursor", Integer.toString(hit.next()));
        body.put("elapsedMs", Math.max(0L, (System.nanoTime() - started) / 1_000_000L));
        boolean interrupted = hit.exit() != 0 && Thread.currentThread().isInterrupted();
        int exit = interrupted ? 1 : 0;
        if (interrupted) {
            body.put("error", "events follow interrupted");
        } else if (hit.exit() != 0) {
            body.put("status", "timeout");
            body.put("sentence", "events follow timed out");
        }
        Map<String, String> view = viewArgs(parsed);
        try {
            body = tools.dscode.common.agentfast.StandardView.applyBody(body, view);
            Map<String, Object> stamped = tools.dscode.common.agentfast.AgentEnvelope.apply(
                    body, exit, "events", project, parsed.coordination().runId());
            String printed = JSON.writeValueAsString(stamped);
            if ("lines".equals(view.get("format"))) {
                printed = tools.dscode.common.agentfast.AgentEnvelope.renderLines(printed);
            }
            out.println(QuietWarnings.dropNoise(printed));
        } catch (IllegalArgumentException failure) {
            err.println(WorkbenchCliHelp.structured(failure.getMessage(), "Pass one of the known names").stripTrailing());
            return 2;
        } catch (IOException failure) {
            err.println("Workbench events failed: " + failure.getMessage());
            return 1;
        }
        return exit;
    }

    private static Map<String, String> viewArgs(WorkbenchCommandLine.Parsed parsed) {
        Map<String, String> view = new LinkedHashMap<>();
        for (String name : List.of("format", "fields", "where", "limit", "budget", "group", "priority", "echo")) {
            String value = flagValue(parsed, "--" + name);
            if (value != null && !value.isBlank()) view.put(name, value);
        }
        return view;
    }

    private static boolean hasFlag(WorkbenchCommandLine.Parsed parsed, String name) {
        String[] args = parsed == null ? null : parsed.forwarded();
        if (args == null || name == null) return false;
        for (String token : args) {
            if (name.equals(token) || (token != null && token.startsWith(name + "="))) return true;
        }
        return false;
    }

    private static String flagValue(WorkbenchCommandLine.Parsed parsed, String name) {
        String[] args = parsed == null ? null : parsed.forwarded();
        if (args == null || name == null) return null;
        for (int index = 0; index < args.length; index++) {
            String token = args[index];
            if (token == null) continue;
            if (token.startsWith(name + "=")) return token.substring(name.length() + 1);
            if (name.equals(token) && index + 1 < args.length && args[index + 1] != null && !args[index + 1].startsWith("-")) {
                return args[index + 1];
            }
        }
        return null;
    }

    private static int stop(
            WorkbenchCommandLine.Parsed parsed,
            SessionFlags flags,
            PrintStream out,
            PrintStream err,
            HttpClient http
    ) {
        Integer refused = refusedDriver(parsed, err);
        if (refused != null) return refused;
        WorkbenchSpeed.release(parsed.project());
        Optional<SessionState> state = resolveSession(parsed, http);
        if (state.isEmpty()) {
            out.println("ACK SESSION already-stopped");
            finishRequestedRun(parsed, out, "STOPPED");
            return 0;
        }
        SessionState session = state.get();
        boolean watched = "ui-attach".equals(session.mode());
        if (flags.force) {
            killTree(session.pid());
            deleteSessionFile(session.stateFile());
            out.println("ACK SESSION killed pid=" + session.pid());
            finishRequestedRun(parsed, out, "STOPPED");
            return 0;
        }
        try {
            postJson(http, session, "/commands", Map.of("op", "stop"));
        } catch (RuntimeException failure) {
            if (watched) {
                err.println("Workbench stop failed: " + failure.getMessage());
                return 1;
            }
        }
        if (watched) {
            out.println("ACK SESSION playback-stopped pid=" + session.pid());
            finishRequestedRun(parsed, out, "STOPPED");
            return 0;
        }
        long deadline = System.nanoTime() + Duration.ofSeconds(8).toNanos();
        while (System.nanoTime() < deadline) {
            if (readHealthyFile(session.stateFile(), parsed.project(), http).isEmpty() && !pidAlive(session.pid())) {
                out.println("ACK SESSION stopped pid=" + session.pid());
                finishRequestedRun(parsed, out, "STOPPED");
                return 0;
            }
            sleep(POLL);
        }
        ProcessHandle.of(session.pid()).ifPresent(ProcessHandle::destroy);
        sleep(Duration.ofMillis(400));
        if (pidAlive(session.pid())) ProcessHandle.of(session.pid()).ifPresent(ProcessHandle::destroyForcibly);
        deleteSessionFile(session.stateFile());
        out.println("ACK SESSION killed pid=" + session.pid());
        finishRequestedRun(parsed, out, "STOPPED");
        return 0;
    }

    private static boolean jsonRequested(WorkbenchCommandLine.Parsed parsed) {
        String[] args = parsed == null ? null : parsed.forwarded();
        if (args == null) return false;
        for (String arg : args) {
            if ("--json".equals(arg)) return true;
        }
        return false;
    }

    private static void printJson(PrintStream out, Object value) {
        try {
            out.println(JSON.writeValueAsString(value));
        } catch (IOException failure) {
            throw new IllegalStateException("Could not write JSON.", failure);
        }
    }

    private static void destroyTimedOutSession(Process process, Path sessionFile, Path project) {
        if (process != null) {
            ProcessHandle handle;
            List<ProcessHandle> descendants;
            try {
                handle = process.toHandle();
            } catch (RuntimeException ignored) {
                handle = null;
            }
            if (handle != null) {
                try {
                    descendants = handle.descendants().toList();
                } catch (RuntimeException ignored) {
                    descendants = List.of();
                }
            } else {
                descendants = List.of();
            }
            try {
                process.destroy();
            } catch (RuntimeException ignored) {
                // Already gone.
            }
            sleep(Duration.ofMillis(400));
            for (int index = descendants.size() - 1; index >= 0; index--) {
                try {
                    descendants.get(index).destroyForcibly();
                } catch (RuntimeException ignored) {
                    // The child can exit between the snapshot and the kill.
                }
            }
            try {
                process.destroyForcibly();
            } catch (RuntimeException ignored) {
                // Already gone.
            }
            if (handle != null) ProcessTrees.killTree(handle);
        }
        deleteSessionFile(sessionFile);
        WorkbenchSpeed.release(project);
    }

    private static void killTree(long pid) {
        ProcessHandle.of(pid).ifPresent(ProcessTrees::killTree);
    }

    private static void deleteSessionFile(Path stateFile) {
        try {
            Files.deleteIfExists(stateFile);
        } catch (IOException ignored) {
            // Disposable session state.
        }
    }

    private static void finishRequestedRun(WorkbenchCommandLine.Parsed parsed, PrintStream out, String status) {
        String runId = parsed.coordination().runId();
        if (runId == null || runId.isBlank()) return;
        AgentCoordination.finish(
                parsed.project(),
                runId,
                parsed.coordination().learned(),
                status,
                Instant.now(),
                out
        );
    }

    private static int waitForDone(
            WorkbenchCommandLine.Parsed parsed,
            HttpClient http,
            SessionState state,
            SessionFlags flags,
            String id,
            PrintStream out,
            PrintStream err
    ) {
        long startedNs = System.nanoTime();
        try {
        String last = "";
        int transientFailures = 0;
        long deadline = waitDeadline(parsed, flags);
        while (true) {
            if (System.nanoTime() > deadline) {
                return timedOut(parsed, id, out, err, true);
            }
            JsonNode view;
            try {
                if (!pidAlive(state.pid()) && readHealthyFile(state.stateFile(), state.project(), http).isEmpty()) {
                    return timedOut(parsed, id, out, err, false);
                }
                view = getJson(http, state, "/commands/" + id);
                transientFailures = 0;
            } catch (RuntimeException failure) {
                if (transientHttp(failure) && transientFailures < TRANSIENT_HTTP_RETRIES) {
                    transientFailures++;
                    sleep(POLL);
                    continue;
                }
                return timedOut(parsed, id, out, err, false);
            }
            String status = textOr(view, "status", "");
            if ("STILL_WORKING".equals(status) || "RUNNING".equals(status) || "QUEUED".equals(status)) {
                if (!status.equals(last)) {
                    out.println("STILL_WORKING " + id);
                    last = status;
                }
                sleep(POLL);
                continue;
            }
            if ("TIMEOUT".equals(status)) {
                return timedOut(parsed, id, out, err, true);
            }
            out.println("DONE " + id + " " + status);
            if (view.has("result") && !view.get("result").isNull()) {
                JsonNode resultNode = view.get("result");
                String rendered = resultNode.toString();
                tools.dscode.control.protocol.NoopNotice.warnIfPresent(rendered, err);
                String reportRun = parsed.coordination().runId();
                if (reportRun == null || reportRun.isBlank()) reportRun = id;
                tools.dscode.control.protocol.NoopNotice.noteReport(parsed.project(), reportRun, rendered);
                String errorLine = textOr(resultNode, "text", "");
                if (errorLine.startsWith("error:")) out.println(errorLine);
                long elapsed = Math.max(0L, (System.nanoTime() - startedNs) / 1_000_000L);
                if ("SUCCESS".equals(status)) {
                    out.println(CompactReply.withElapsed(CompactReply.shrinkText(parsed.project(), "step", rendered), elapsed));
                } else {
                    out.println(CompactReply.withElapsed(
                            CompactReply.shrinkText(parsed.project(), "step", failureJson(flags.text, resultNode)),
                            elapsed
                    ));
                }
            }
            return terminalExit(status);
        }
        } finally {
            StepTiming.note(parsed.project(), id, Math.max(0L, (System.nanoTime() - startedNs) / 1_000_000L));
        }
    }

    private static final int TRANSIENT_HTTP_RETRIES = 2;

    private static long waitDeadline(WorkbenchCommandLine.Parsed parsed, SessionFlags flags) {
        long now = System.nanoTime();
        long deadline = Long.MAX_VALUE;
        if (flags.stepTimeoutSeconds != null) {
            deadline = now + Duration.ofSeconds(flags.stepTimeoutSeconds).toNanos();
        }
        if (flags.runTimeoutSeconds != null) {
            long runDeadline = now + Duration.ofSeconds(flags.runTimeoutSeconds).toNanos();
            Instant started = runStarted(parsed);
            if (started != null) {
                long remainingMillis = Duration.between(Instant.now(), started.plusSeconds(flags.runTimeoutSeconds)).toMillis();
                runDeadline = remainingMillis <= 0 ? now - 1 : now + Duration.ofMillis(remainingMillis).toNanos();
            }
            deadline = Math.min(deadline, runDeadline);
        }
        return deadline;
    }

    private static boolean transientHttp(RuntimeException failure) {
        String message = failure.getMessage() == null ? "" : failure.getMessage();
        if (message.startsWith("HTTP 502") || message.startsWith("HTTP 503") || message.startsWith("HTTP 504")) {
            return true;
        }
        if (failure.getCause() instanceof IOException) return true;
        return message.contains("Connection") || message.contains("timed out") || message.contains("reset");
    }

    private static int timedOut(
            WorkbenchCommandLine.Parsed parsed,
            String id,
            PrintStream out,
            PrintStream err,
            boolean stepStillRunning
    ) {
        err.println("DONE " + id + " TIMEOUT");
        if (stepStillRunning) {
            err.println("The step is still running. Use stop --force.");
        }
        recordRunStatus(parsed, out, "TIMEOUT");
        return 1;
    }

    private static void recordRunStatus(WorkbenchCommandLine.Parsed parsed, PrintStream out, String status) {
        String runId = parsed.coordination().runId();
        if (runId == null || runId.isBlank()) return;
        try {
            AgentCoordination.finish(
                    parsed.project(),
                    runId,
                    parsed.coordination().learned(),
                    status,
                    Instant.now(),
                    out
            );
        } catch (RuntimeException ignored) {
            // A missing run record must not hide the TIMEOUT line.
        }
    }

    private static int terminalExit(String status) {
        return "SUCCESS".equals(status) ? 0 : 1;
    }

    private static SessionState requireSession(WorkbenchCommandLine.Parsed parsed, HttpClient http) {
        return resolveSession(parsed, http).orElseThrow(() -> new IllegalStateException(
                unhealthyMessage(parsed.project(), parsed.coordination().runId())
        ));
    }

    static Optional<SessionState> resolveSession(WorkbenchCommandLine.Parsed parsed, HttpClient http) {
        String runId = parsed.coordination().runId();
        if (runId != null && !runId.isBlank()) {
            Path file = AgentCoordination.runDirectory(parsed.project(), runId)
                    .resolve("session")
                    .resolve("cli-session.json");
            return readHealthyFile(file, parsed.project(), http);
        }
        List<SessionState> live = liveRunSessions(parsed.project(), http);
        if (live.size() > 1) {
            StringBuilder message = new StringBuilder("Several live sessions. Pass --run-id.");
            for (SessionState state : live) {
                message.append(System.lineSeparator()).append("run-id=").append(runIdOf(state));
            }
            throw new IllegalStateException(message.toString());
        }
        if (live.size() == 1) return Optional.of(live.getFirst());
        return readHealthy(parsed.project(), http);
    }

    private static List<SessionState> liveRunSessions(Path project, HttpClient http) {
        Path runs = project.resolve(".pickleball").resolve("runs");
        if (!Files.isDirectory(runs)) return List.of();
        List<Path> children = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(runs)) {
            for (Path child : stream) children.add(child);
        } catch (IOException failure) {
            return List.of();
        }
        children.sort(Comparator.comparing(path -> path.getFileName().toString()));
        List<SessionState> live = new ArrayList<>();
        for (Path child : children) {
            if (!Files.isDirectory(child)) continue;
            Path file = child.resolve("session").resolve("cli-session.json");
            readHealthyFile(file, project, http).ifPresent(live::add);
        }
        return live;
    }

    private static String runIdOf(SessionState state) {
        if (state == null || state.stateFile() == null) return "";
        Path session = state.stateFile().getParent();
        Path run = session == null ? null : session.getParent();
        if (run == null || run.getFileName() == null) return "";
        return run.getFileName().toString();
    }

    private static String failureJson(String received, JsonNode result) {
        Map<String, Object> raw = new LinkedHashMap<>();
        if (result != null && result.isObject()) {
            @SuppressWarnings("unchecked")
            Map<String, Object> converted = JSON.convertValue(result, Map.class);
            if (converted != null) raw.putAll(converted);
        }
        FailureRecord record = FailureRecord.fromWorker(raw);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("text", received == null ? "" : received);
        String phrase = record == null ? null : record.phrase();
        if ((phrase == null || phrase.isBlank()) && received != null && !received.isBlank()) phrase = received;
        String message = record == null ? null : record.message();
        String stack = record == null ? null : record.stackHead();
        if (phrase != null) body.put("phrase", phrase);
        if (message != null) body.put("message", message);
        if (stack != null) body.put("stackHead", stack);
        if (record != null && record.cause() != null) body.put("cause", record.cause());
        copyFailureField(body, result, "code");
        copyFailureField(body, result, "cause");
        copyFailureField(body, result, "valueText");
        JsonNode nestedFailure = result == null ? null : result.get("failureJson");
        if (nestedFailure != null && nestedFailure.isObject()) {
            copyFailureField(body, nestedFailure, "code");
            copyFailureField(body, nestedFailure, "cause");
            copyFailureField(body, nestedFailure, "valueText");
            if (!body.containsKey("message")) copyFailureField(body, nestedFailure, "message");
        }
        Object copiedCause = body.get("cause");
        if (copiedCause instanceof String causeText) {
            String shortened = FailureRecord.displayCause(causeText);
            if (shortened != null) body.put("cause", shortened);
        }
        try {
            return JSON.writeValueAsString(body);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not write JSON.", failure);
        }
    }

    private static void copyFailureField(Map<String, Object> body, JsonNode node, String field) {
        if (body == null || node == null || field == null || body.containsKey(field)) return;
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) return;
        String text = value.asText("");
        if (text.isBlank()) return;
        body.put(field, text);
    }

    private static List<JsonNode> eventRows(JsonNode events) {
        JsonNode array = events;
        if (events != null && events.isObject()) {
            if (events.has("events") && events.get("events").isArray()) array = events.get("events");
            else if (events.has("result") && events.get("result").isArray()) array = events.get("result");
            else array = null;
        }
        if (array == null || !array.isArray()) return List.of();
        List<JsonNode> rows = new ArrayList<>();
        array.forEach(rows::add);
        return rows;
    }

    private static boolean isStepOrPhrase(JsonNode event) {
        if (event == null || !event.isObject()) return false;
        if (present(event, "stepText") || present(event, "phraseText") || present(event, "phrase")) return true;
        String hook = firstText(event, "hook", "type", "kind");
        if (hook == null) return present(event, "text") && looksLikeStep(event.get("text").asText(""));
        String upper = hook.toUpperCase(Locale.ROOT);
        if (upper.contains("STEP") || upper.contains("PHRASE")) return true;
        return "step".equalsIgnoreCase(hook) || "phrase".equalsIgnoreCase(hook);
    }

    private static boolean looksLikeStep(String text) {
        String trimmed = text == null ? "" : text.strip();
        return trimmed.startsWith("Given ") || trimmed.startsWith("When ") || trimmed.startsWith("Then ")
                || trimmed.startsWith("And ") || trimmed.startsWith("But ");
    }

    private static boolean present(JsonNode event, String field) {
        JsonNode value = event.get(field);
        return value != null && !value.isNull() && !value.asText("").isBlank();
    }

    static String compactEvent(JsonNode event) {
        String phrase = firstText(event, "phraseText", "phrase");
        String step = firstText(event, "stepText", "step", "text");
        String line;
        if (phrase != null && (step == null || phrase.equals(step))) line = "phrase " + phrase;
        else if (step != null) line = "step " + step;
        else if (phrase != null) line = "phrase " + phrase;
        else line = "step";
        String outcome = eventOutcome(event);
        if (outcome != null) line = line + " " + outcome;
        String id = eventCommandId(event);
        if (id != null) line = line + " id=" + id;
        return line;
    }

    /** FailureRecord wins. A Java method signature is not an outcome. */
    private static String eventOutcome(JsonNode event) {
        if (event == null || !event.isObject()) return null;
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> body = JSON.convertValue(event, Map.class);
            FailureRecord record = FailureRecord.fromWorker(body);
            if (record != null && record.substantive()) return "FAILED";
        } catch (RuntimeException ignored) {
            // A field that is not a failure map is not an outcome.
        }
        String status = outcomeToken(firstText(event, "status", "outcome"));
        if (status == null && event.has("result") && event.get("result").isObject()) {
            status = outcomeToken(firstText(event.get("result"), "status", "outcome"));
        }
        if (status == null) status = outcomeToken(firstText(event, "signature"));
        return status;
    }

    private static String outcomeToken(String raw) {
        if (raw == null || raw.isBlank()) return null;
        return switch (raw.strip().toUpperCase(Locale.ROOT)) {
            case "SUCCESS", "PASSED", "OK" -> "PASSED";
            case "FAILED", "ERROR", "FAILURE", "ERRORED" -> "FAILED";
            default -> null;
        };
    }

    /** Execute-step command id when the event has one, otherwise the event sequence. */
    private static String eventCommandId(JsonNode event) {
        String command = firstText(event, "commandId", "command-id", "command_id");
        if (command != null) return command;
        if (event == null) return null;
        JsonNode sequence = event.get("sequence");
        if (sequence == null || sequence.isNull()) return null;
        String text = sequence.asText("").strip();
        return text.isEmpty() ? null : text;
    }

    private static int eventCursor(WorkbenchCommandLine.Parsed parsed) {
        String cursor = null;
        String[] args = parsed == null ? null : parsed.forwarded();
        if (args != null) {
            for (int index = 0; index < args.length; index++) {
                String token = args[index];
                if (token == null) continue;
                if (token.startsWith("--cursor=")) cursor = token.substring("--cursor=".length());
                else if ("--cursor".equals(token) && index + 1 < args.length) cursor = args[index + 1];
            }
        }
        if (cursor == null || cursor.isBlank()) return 0;
        try {
            int value = Integer.parseInt(cursor.trim());
            return Math.max(0, value);
        } catch (NumberFormatException failure) {
            return 0;
        }
    }

    static Optional<SessionState> readHealthy(Path project, HttpClient http) {
        Optional<SessionState> attached = readHealthyFile(PickleballLocalLayout.attachFile(project), project, http);
        if (attached.isPresent() && "ui-attach".equals(attached.get().mode())) {
            return attached;
        }
        return readHealthyFile(sessionFile(project), project, http);
    }

    private static Optional<SessionState> readHealthyFile(Path file, Path project, HttpClient http) {
        if (!Files.isRegularFile(file)) return Optional.empty();
        try {
            JsonNode root = JSON.readTree(file.toFile());
            SessionState state = SessionState.from(project, file, root);
            if (!pidAlive(state.pid())) return Optional.empty();
            JsonNode health = getJson(http, state, "/health");
            if (!"ok".equals(textOr(health, "status", ""))) return Optional.empty();
            return Optional.of(state);
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    private static void printTiming(
            PrintStream out,
            WorkbenchCommandLine.Parsed parsed,
            HttpClient http,
            SessionState state
    ) {
        JsonNode events = null;
        try {
            events = postJson(http, state, "/tools/workbench_events", Map.of());
        } catch (RuntimeException ignored) {
            // Elapsed time still prints from the run record when the event feed is down.
        }
        out.println(formatReport(
                timingOf(events, runStarted(parsed), Instant.now(), commandInFlight(http, state)),
                sleepGaps(http, state)
        ));
    }

    static String unhealthyMessage(Path project, String runId) {
        return "No healthy Workbench session. Run isolate / session-start, or use the window that is already open. ("
                + unhealthyReason(project, runId) + ")";
    }

    static String unhealthyReason(Path project, String runId) {
        Path file = sessionFileFor(project, runId);
        if (Files.isRegularFile(file)) {
            Long pid = readPid(file);
            if (pid == null) return "missing-session-file";
            if (!pidAlive(pid)) return "crashed";
            return "still-starting";
        }
        if (runId == null || runId.isBlank()) return "never-started";
        Path record = AgentCoordination.runDirectory(project, runId).resolve(AgentCoordination.RECORD_FILE);
        if (!Files.isRegularFile(record)) return "never-started";
        try {
            JsonNode node = JSON.readTree(record.toFile());
            String status = node.path("status").asText("");
            String stopped = node.path("stoppedAt").asText("");
            boolean running = "RUNNING".equalsIgnoreCase(status) && (stopped.isBlank() || "null".equals(stopped));
            return running ? "still-starting" : "missing-session-file";
        } catch (IOException failure) {
            return "missing-session-file";
        }
    }

    private static Path sessionFileFor(Path project, String runId) {
        if (runId != null && !runId.isBlank()) {
            return AgentCoordination.runDirectory(project, runId).resolve("session").resolve("cli-session.json");
        }
        Path attach = PickleballLocalLayout.attachFile(project);
        if (Files.isRegularFile(attach)) return attach;
        return sessionFile(project);
    }

    private static Long readPid(Path file) {
        try {
            JsonNode root = JSON.readTree(file.toFile());
            if (!root.has("pid")) return null;
            long pid = root.path("pid").asLong(0L);
            return pid <= 0 ? null : pid;
        } catch (IOException failure) {
            return null;
        }
    }

    private static Instant runStarted(WorkbenchCommandLine.Parsed parsed) {
        String runId = parsed.coordination().runId();
        if (runId == null || runId.isBlank()) return null;
        Path record = AgentCoordination.runDirectory(parsed.project(), runId).resolve(AgentCoordination.RECORD_FILE);
        if (!Files.isRegularFile(record)) return null;
        try {
            String started = JSON.readTree(record.toFile()).path("startedAt").asText("");
            if (started.isBlank()) return null;
            return Instant.parse(started);
        } catch (Exception ignored) {
            return null;
        }
    }

    static String formatReport(Timing timing, List<SleepGapMonitor.Gap> gaps) {
        String step = timing.stepRunning ? Long.toString(timing.elapsedStepMs) : "idle";
        String status = timing.stepRunning ? "running" : "idle";
        return "status=" + status
                + System.lineSeparator() + "elapsed-run-ms=" + timing.elapsedRunMs
                + System.lineSeparator() + "elapsed-step-ms=" + step
                + System.lineSeparator() + formatSleepGaps(gaps);
    }

    static String formatSleepGaps(List<SleepGapMonitor.Gap> gaps) {
        if (gaps == null || gaps.isEmpty()) return "sleep-gap=none";
        StringBuilder text = new StringBuilder();
        for (SleepGapMonitor.Gap gap : gaps) {
            if (!text.isEmpty()) text.append(System.lineSeparator());
            text.append("sleep-gap=").append(gap.gapMs()).append("ms at ").append(gap.detectedAt());
        }
        return text.toString();
    }

    private static List<SleepGapMonitor.Gap> sleepGaps(HttpClient http, SessionState state) {
        try {
            JsonNode health = getJson(http, state, "/health");
            JsonNode array = health == null ? null : health.get("sleepGaps");
            if (array == null || !array.isArray()) return List.of();
            List<SleepGapMonitor.Gap> gaps = new ArrayList<>();
            for (JsonNode node : array) {
                String detected = node.path("detectedAt").asText("");
                long gapMs = node.path("gapMs").asLong(-1);
                if (detected.isBlank() || gapMs < 0) continue;
                try {
                    gaps.add(new SleepGapMonitor.Gap(Instant.parse(detected), gapMs));
                } catch (RuntimeException ignored) {
                    // A bad record does not hide the rest.
                }
            }
            return gaps;
        } catch (RuntimeException ignored) {
            return List.of();
        }
    }

    static final class Timing {
        final long elapsedRunMs;
        final long elapsedStepMs;
        final boolean stepRunning;

        Timing(long elapsedRunMs, long elapsedStepMs, boolean stepRunning) {
            this.elapsedRunMs = elapsedRunMs;
            this.elapsedStepMs = elapsedStepMs;
            this.stepRunning = stepRunning;
        }
    }

    static Timing timingOf(JsonNode events, Instant runStarted, Instant now) {
        return timingOf(events, runStarted, now, false);
    }

    /**
     * A step is running only while a session command is in flight.
     * An open {@code BEFORE_STEP} with nothing queued is idle: isolate parks there.
     */
    static Timing timingOf(JsonNode events, Instant runStarted, Instant now, boolean commandInFlight) {
        Instant clock = now == null ? Instant.now() : now;
        List<Mark> marks = eventMarks(events);
        Instant origin = runStarted;
        if (origin == null) {
            for (Mark mark : marks) {
                if (mark.at != null) {
                    origin = mark.at;
                    break;
                }
            }
        }
        long runMs = origin == null ? 0 : Math.max(0, Duration.between(origin, clock).toMillis());
        Instant stepAt = null;
        for (Mark mark : marks) {
            if (mark.step && mark.at != null) stepAt = mark.at;
        }
        long stepMs = stepAt == null ? 0 : Math.max(0, Duration.between(stepAt, clock).toMillis());
        boolean running = commandInFlight;
        return new Timing(runMs, stepMs, running);
    }

    /** {@code /health} {@code running} is true only while a command is in flight. */
    private static boolean commandInFlight(HttpClient http, SessionState state) {
        try {
            JsonNode health = getJson(http, state, "/health");
            return health != null && health.path("running").asBoolean(false);
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private record Mark(Instant at, boolean step, boolean opens, boolean closes, String text) {
    }

    private static List<Mark> eventMarks(JsonNode events) {
        JsonNode array = events;
        if (events != null && events.isObject()) {
            if (events.has("events") && events.get("events").isArray()) array = events.get("events");
            else if (events.has("result") && events.get("result").isArray()) array = events.get("result");
            else array = null;
        }
        if (array == null || !array.isArray()) return List.of();
        List<Mark> marks = new ArrayList<>();
        for (JsonNode event : array) {
            Instant at = parseInstant(firstText(event, "timestamp", "time", "at"));
            String stepText = firstText(event, "stepText", "step", "text");
            String phrase = firstText(event, "phraseText", "phrase");
            String hook = firstText(event, "hook", "type", "kind");
            boolean step = (stepText != null && !stepText.isBlank())
                    || (hook != null && hook.toUpperCase(Locale.ROOT).contains("STEP"));
            String upper = hook == null ? "" : hook.toUpperCase(Locale.ROOT);
            boolean closes = upper.contains("AFTER_STEP") || "EXECUTE_STEP".equals(upper);
            boolean opens = !closes && upper.contains("BEFORE_STEP");
            String text = ((stepText == null ? "" : stepText) + " " + (phrase == null ? "" : phrase)).trim();
            marks.add(new Mark(at, step, opens, closes, text));
        }
        return marks;
    }

    private static String firstText(JsonNode node, String... fields) {
        if (node == null) return null;
        for (String field : fields) {
            JsonNode value = node.get(field);
            if (value != null && !value.isNull() && !value.asText("").isBlank()) return value.asText();
        }
        return null;
    }

    private static Instant parseInstant(String text) {
        if (text == null || text.isBlank()) return null;
        try {
            return Instant.parse(text.trim());
        } catch (RuntimeException ignored) {
            try {
                return Instant.ofEpochMilli(Long.parseLong(text.trim()));
            } catch (RuntimeException again) {
                return null;
            }
        }
    }

    /**
     * {@code --session-file} overrides the per-run state file. The same path is
     * what the controller is told to write and what this process waits on.
     */
    private static Path requestedSessionFile(Path project, SessionFlags flags, AgentCoordination.Run run) {
        if (flags == null || flags.sessionFile == null || flags.sessionFile.isBlank()) {
            return run.sessionStateFile();
        }
        Path requested = Path.of(flags.sessionFile);
        return (requested.isAbsolute() ? requested : project.resolve(requested)).normalize();
    }

    static Path sessionFile(Path project) {
        return PickleballLocalLayout.cliSessionState(project);
    }

    private static boolean pidAlive(long pid) {
        return ProcessHandle.of(pid).map(ProcessHandle::isAlive).orElse(false);
    }

    private static JsonNode postJson(HttpClient http, SessionState state, String path, Object body) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(state.url() + path))
                    .timeout(HTTP_TIMEOUT)
                    .header("Authorization", "Bearer " + state.token())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(JSON.writeValueAsString(body)))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 400) {
                throw new IllegalStateException("HTTP " + response.statusCode() + " " + response.body());
            }
            return JSON.readTree(response.body().isBlank() ? "{}" : response.body());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while calling Workbench session.", interrupted);
        } catch (IOException failure) {
            throw new IllegalStateException(failure.getMessage(), failure);
        }
    }

    private static JsonNode getJson(HttpClient http, SessionState state, String path) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(state.url() + path))
                    .timeout(HTTP_TIMEOUT)
                    .GET();
            if (!"/health".equals(path)) {
                builder.header("Authorization", "Bearer " + state.token());
            }
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 400) {
                throw new IllegalStateException("HTTP " + response.statusCode() + " " + response.body());
            }
            return JSON.readTree(response.body().isBlank() ? "{}" : response.body());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while calling Workbench session.", interrupted);
        } catch (IOException failure) {
            throw new IllegalStateException(failure.getMessage(), failure);
        }
    }

    private static String textOr(JsonNode node, String field, String fallback) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() ? fallback : value.asText(fallback);
    }

    private static void finishReason(Path project, String runId, String reason, PrintStream out) {
        try {
            AgentCoordination.finish(project, runId, reason, "FAILED", java.time.Instant.now(), out);
        } catch (RuntimeException ignored) {
            // The session error is already printed.
        }
    }

    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration.toMillis());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for Workbench session.");
        }
    }

    private static HttpClient defaultHttp() {
        return tools.dscode.control.protocol.speed.ExitHttpClients.track(HttpClient.newBuilder().connectTimeout(HTTP_TIMEOUT).build());
    }

    record SessionState(Path project, String url, String token, long pid, String mode, Path stateFile) {
        static SessionState from(Path project, Path stateFile, JsonNode root) {
            return new SessionState(
                    project.toAbsolutePath().normalize(),
                    root.path("url").asText(""),
                    root.path("token").asText(""),
                    root.path("pid").asLong(0L),
                    root.path("mode").asText(""),
                    stateFile
            );
        }
    }

    static final class SessionFlags {
        /**
         * Flags this parser recognizes beyond {@link WorkbenchCommandLine#MAJOR_FLAGS}.
         * {@code --session-file} is the state file session launch forwards to the controller.
         */
        static final List<String> MAJOR_FLAGS = WorkbenchCliFlags.SESSION;
        final String text;
        final String id;
        final String feature;
        final String run;
        final String fromHere;
        final String stopAfter;
        final String sessionFile;
        final boolean ackOnly;
        final boolean wait;
        final boolean force;
        final boolean hooks;
        final Long stepTimeoutSeconds;
        final Long runTimeoutSeconds;
        final String quoteWarning;

        private SessionFlags(
                String text,
                String id,
                String feature,
                String run,
                String fromHere,
                String stopAfter,
                String sessionFile,
                boolean ackOnly,
                boolean wait,
                boolean force,
                boolean hooks,
                Long stepTimeoutSeconds,
                Long runTimeoutSeconds,
                String quoteWarning
        ) {
            this.text = text;
            this.id = id;
            this.feature = feature;
            this.run = run;
            this.fromHere = fromHere;
            this.stopAfter = stopAfter;
            this.sessionFile = sessionFile;
            this.ackOnly = ackOnly;
            this.wait = wait;
            this.force = force;
            this.hooks = hooks;
            this.stepTimeoutSeconds = stepTimeoutSeconds;
            this.runTimeoutSeconds = runTimeoutSeconds;
            this.quoteWarning = quoteWarning;
        }

        static SessionFlags parse(String[] args) {
            String text = null;
            String id = null;
            String feature = null;
            String run = null;
            String fromHere = null;
            String stopAfter = null;
            String sessionFile = null;
            boolean ackOnly = false;
            boolean wait = true;
            boolean force = false;
            boolean hooks = false;
            Long stepTimeoutSeconds = null;
            Long runTimeoutSeconds = null;
            String textFile = null;
            String textB64 = null;
            String absorb = null;
            List<String> words = new ArrayList<>();
            if (args == null) {
                return new SessionFlags(null, null, null, null, null, null, null, false, true, false, false, null, null, null);
            }
            boolean textFromFlag = false;
            for (int index = 1; index < args.length; index++) {
                String token = args[index];
                if (token == null) continue;
                if (token.startsWith("--text=")) {
                    text = token.substring("--text=".length());
                    textFromFlag = true;
                    absorb = null;
                    continue;
                }
                if ("--text".equals(token) && index + 1 < args.length) {
                    text = args[++index];
                    textFromFlag = true;
                    absorb = null;
                    continue;
                }
                if (token.startsWith("--text-file=")) {
                    textFile = token.substring("--text-file=".length());
                    absorb = null;
                    continue;
                }
                if ("--text-file".equals(token) && index + 1 < args.length) {
                    textFile = args[++index];
                    absorb = null;
                    continue;
                }
                if (token.startsWith("--text-b64=")) {
                    textB64 = token.substring("--text-b64=".length());
                    absorb = null;
                    continue;
                }
                if ("--text-b64".equals(token) && index + 1 < args.length) {
                    textB64 = args[++index];
                    absorb = null;
                    continue;
                }
                if ("--hooks".equals(token)) {
                    hooks = true;
                    absorb = null;
                    continue;
                }
                if (token.startsWith("--id=")) {
                    id = token.substring("--id=".length());
                    absorb = null;
                    continue;
                }
                if ("--id".equals(token) && index + 1 < args.length) {
                    id = args[++index];
                    absorb = null;
                    continue;
                }
                if ("--ack-only".equals(token)) {
                    ackOnly = true;
                    wait = false;
                    absorb = null;
                    continue;
                }
                if ("--wait".equals(token)) {
                    wait = true;
                    absorb = null;
                    continue;
                }
                if ("--no-wait".equals(token)) {
                    wait = false;
                    absorb = null;
                    continue;
                }
                if ("--force".equals(token)) {
                    force = true;
                    absorb = null;
                    continue;
                }
                if (token.startsWith("--step-timeout=") || "--step-timeout".equals(token)) {
                    String value = token.startsWith("--step-timeout=")
                            ? token.substring("--step-timeout=".length())
                            : (index + 1 < args.length ? args[++index] : null);
                    stepTimeoutSeconds = positiveSeconds(value, "--step-timeout");
                    absorb = null;
                    continue;
                }
                if (token.startsWith("--run-timeout=") || "--run-timeout".equals(token)) {
                    String value = token.startsWith("--run-timeout=")
                            ? token.substring("--run-timeout=".length())
                            : (index + 1 < args.length ? args[++index] : null);
                    runTimeoutSeconds = positiveSeconds(value, "--run-timeout");
                    absorb = null;
                    continue;
                }
                if (token.startsWith("--stop-after=")) {
                    stopAfter = token.substring("--stop-after=".length());
                    absorb = "stopAfter";
                    continue;
                }
                if ("--stop-after".equals(token) && index + 1 < args.length) {
                    stopAfter = args[++index];
                    absorb = "stopAfter";
                    continue;
                }
                if (token.startsWith("--feature=")) {
                    feature = token.substring("--feature=".length());
                    absorb = null;
                    continue;
                }
                if ("--feature".equals(token) && index + 1 < args.length) {
                    feature = args[++index];
                    absorb = null;
                    continue;
                }
                if (token.startsWith("--run=")) {
                    run = token.substring("--run=".length());
                    absorb = null;
                    continue;
                }
                if ("--run".equals(token) && index + 1 < args.length) {
                    run = args[++index];
                    absorb = null;
                    continue;
                }
                if (token.startsWith("--from-here=")) {
                    fromHere = token.substring("--from-here=".length());
                    absorb = null;
                    continue;
                }
                if ("--from-here".equals(token) && index + 1 < args.length) {
                    fromHere = args[++index];
                    absorb = null;
                    continue;
                }
                if (token.startsWith("--session-file=")) {
                    sessionFile = token.substring("--session-file=".length()).trim();
                    if (sessionFile.isBlank()) {
                        throw new IllegalArgumentException(WorkbenchCliHelp.usageError("--session-file needs a path", "--session-file"));
                    }
                    absorb = null;
                    continue;
                }
                if ("--session-file".equals(token)) {
                    String value = index + 1 < args.length ? args[++index] : null;
                    if (value == null || value.isBlank()) {
                        throw new IllegalArgumentException(WorkbenchCliHelp.usageError("--session-file needs a path", "--session-file"));
                    }
                    sessionFile = value.trim();
                    absorb = null;
                    continue;
                }
                if (token.startsWith("--tags=") || token.startsWith("--name=")) {
                    absorb = null;
                    continue;
                }
                if (("--tags".equals(token) || "--name".equals(token)) && index + 1 < args.length) {
                    index++;
                    absorb = null;
                    continue;
                }
                if (token.startsWith("--example=")) {
                    absorb = null;
                    while (index + 1 < args.length && isSelectorTail(args[index + 1])) {
                        index++;
                    }
                    continue;
                }
                if ("--example".equals(token) && index + 1 < args.length) {
                    index++;
                    absorb = null;
                    while (index + 1 < args.length && isSelectorTail(args[index + 1])) {
                        index++;
                    }
                    continue;
                }
                if (absorb != null && !token.startsWith("-") && !looksLikeProject(token)) {
                    if ("stopAfter".equals(absorb)) stopAfter = stopAfter + " " + token;
                    continue;
                }
                if (token.startsWith("-")) continue;
                if (looksLikeProject(token)) continue;
                words.add(token);
            }
            if (textFile != null && !textFile.isBlank()) {
                text = readTextFile(textFile);
                textFromFlag = false;
            } else if (textB64 != null && !textB64.isBlank()) {
                text = decodeText(textB64);
                textFromFlag = false;
            }
            if (text == null && !words.isEmpty()) {
                if ("status".equals(args[0]) && words.size() == 1) {
                    id = words.getFirst();
                } else {
                    text = String.join(" ", words);
                    if ("status".equals(args[0]) && id == null && words.size() == 1) id = words.getFirst();
                }
            }
            String warning = null;
            if (textFromFlag && args.length > 0 && "execute-step".equals(args[0])) {
                warning = quoteStripWarning(text, words);
            }
            return new SessionFlags(
                    text, id, feature, run, fromHere, stopAfter, sessionFile, ackOnly, wait, force, hooks,
                    stepTimeoutSeconds, runTimeoutSeconds, warning
            );
        }

        /**
         * Non-fatal. Quoting through a shell or mvnw is not fixed; the warning
         * points at {@code --text-b64} and {@code --text-file}.
         */
        static String quoteStripWarning(String text, List<String> leftover) {
            if (text == null) return null;
            int quotes = 0;
            for (int index = 0; index < text.length(); index++) {
                if (text.charAt(index) == '"') quotes++;
            }
            boolean unbalanced = quotes % 2 == 1;
            boolean truncated = leftover != null && !leftover.isEmpty();
            boolean unquoted = quotes == 0;
            if (!unbalanced && !truncated && !unquoted) return null;
            return "WARNING: execute-step --text looks quote-stripped or truncated. "
                    + "Pass the step with --text-b64 or --text-file. Quoting through mvnw is not fixed.";
        }

        private static String readTextFile(String path) {
            try {
                String text = Files.readString(Path.of(path), StandardCharsets.UTF_8);
                text = text.replace("\r\n", "\n").replace('\r', '\n');
                if (text.endsWith("\n")) text = text.substring(0, text.length() - 1);
                return text;
            } catch (IOException failure) {
                throw new IllegalArgumentException(WorkbenchCliHelp.usageError(
                        "--text-file could not be read: " + path, "--text-file"
                ));
            }
        }

        private static String decodeText(String encoded) {
            try {
                byte[] bytes = Base64.getMimeDecoder().decode(encoded.trim());
                return new String(bytes, StandardCharsets.UTF_8);
            } catch (IllegalArgumentException failure) {
                throw new IllegalArgumentException(WorkbenchCliHelp.usageError(
                        "--text-b64 is not base64", "--text-b64"
                ));
            }
        }

        private static Long positiveSeconds(String value, String label) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(WorkbenchCliHelp.usageError(
                        label + " requires a positive number of seconds", label
                ));
            }
            try {
                long seconds = Long.parseLong(value.trim());
                if (seconds <= 0) {
                    throw new IllegalArgumentException(WorkbenchCliHelp.usageError(
                        label + " requires a positive number of seconds", label
                ));
                }
                return seconds;
            } catch (NumberFormatException failure) {
                throw new IllegalArgumentException(label + " must be a whole number of seconds: " + value);
            }
        }

        private static boolean isSelectorTail(String token) {
            return token != null && !token.startsWith("-") && !looksLikeProject(token);
        }

        private static boolean looksLikeProject(String token) {
            if (token == null || token.isBlank()) return false;
            if (".".equals(token) || "..".equals(token)) return true;
            if (token.contains("/") || token.contains("\\")) return true;
            String lower = token.toLowerCase(Locale.ROOT);
            if (lower.startsWith("-d")) return true;
            return Files.isDirectory(Path.of(token));
        }
    }
}
