package tools.dscode.launcher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import tools.dscode.browser.PlaywrightCdpLiveTest;
import tools.dscode.browser.PlaywrightConnection;
import tools.dscode.browser.proto.CdpSession;
import tools.dscode.common.agentcontrol.SpineSession;
import tools.dscode.store.StoreTestProcesses;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/** E7 live (fresh Chrome per test): contexts, tabs, history, print, storage, storage-state, downloads, uploads, file dialogs, drop, dialogs. */
class ContextLiveTest {
    static final String PAGE = "<!doctype html><title>ctx</title><input type=file id=f multiple><div id=zone style='width:200px;height:80px'>zone</div>"
            + "<a id=dl href='/dl'>download</a><script>"
            + "window.names='';document.getElementById('f').addEventListener('change',e=>{window.names=[...e.target.files].map(f=>f.name).join(',')});"
            + "const z=document.getElementById('zone');z.addEventListener('dragover',e=>e.preventDefault());"
            + "z.addEventListener('drop',e=>{e.preventDefault();window.dropped=[...e.dataTransfer.files].map(f=>f.name).join(',')+'|'+e.dataTransfer.getData('text/plain')});"
            + "window.dialogs=(ms)=>{setTimeout(()=>{window.c=confirm('sure?');window.p=prompt('name?','x');alert('hi');window.done=1},ms||10);return 1};"
            + "</script>";
    @TempDir
    static Path temp;
    static final List<Process> started = new ArrayList<>();
    static final List<Path> projects = new ArrayList<>();
    static HttpServer server;
    static String base;
    static String endpoint;

    @BeforeAll
    static void serve() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String html = path.equals("/dl") ? "report body"
                    : path.equals("/frames") ? "<!doctype html><title>frames</title><iframe name=\"child\" src=\"/page-child\"></iframe><iframe name=\"blank\" src=\"about:blank\"></iframe>"
                    : path.startsWith("/page") ? "<!doctype html><title>" + path + "</title>"
                    : PAGE;
            byte[] body = html.getBytes(StandardCharsets.UTF_8);
            if (path.equals("/dl")) {
                exchange.getResponseHeaders().add("Content-Type", "text/plain");
                exchange.getResponseHeaders().add("Content-Disposition", "attachment; filename=\"report.txt\"");
            } else exchange.getResponseHeaders().add("Content-Type", "text/html");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @BeforeEach
    void chrome(TestInfo info) throws Exception {
        endpoint = PlaywrightCdpLiveTest.startChrome(temp.resolve("profile-" + info.getTestMethod().orElseThrow().getName()), started);
    }

    @AfterEach
    void stopAll() {
        for (Path project : projects) PwCommandLiveTest.agentIn(project, "browser-events", "--stop");
        projects.clear();
        PlaywrightConnection.closeAll();
        started.forEach(PlaywrightCdpLiveTest::stopChrome);
        started.clear();
    }

    @AfterAll
    static void stop() {
        if (server != null) server.stop(0);
    }

    private static Path project(String name) {
        Path project = temp.resolve(name);
        projects.add(project);
        return project;
    }

    static JsonNode ok(Path project, String... args) throws Exception {
        List<String> all = new ArrayList<>(List.of(args));
        all.add("--target=browser:cdp=" + endpoint);
        return BrowserEventsLiveTest.ok(project, all.toArray(String[]::new));
    }

    static PwCommandLiveTest.Capture run(Path project, String... args) {
        List<String> all = new ArrayList<>(List.of(args));
        all.add("--target=browser:cdp=" + endpoint);
        return PwCommandLiveTest.agentIn(project, all.toArray(String[]::new));
    }

    static String eval(Path project, String expr) throws Exception {
        return ok(project, "pw", "page", "eval", "--expr=" + expr).path("value").asText();
    }

    static void go(Path project, String path) throws Exception {
        ok(project, "pw", "page", "goto", "--url=" + base + path);
    }

    static void handledAlert(Path project, String level) throws Exception {
        row(project, "dialog", r -> "handled".equals(r.path("subkind").asText()) && "alert".equals(r.path("method").asText())
                && level.equals(r.path("level").asText()));
        Thread.sleep(300);
    }

    static JsonNode row(Path project, String kind, Predicate<JsonNode> want) throws Exception {
        long deadline = System.currentTimeMillis() + 10_000;
        List<JsonNode> seen = new ArrayList<>();
        while (System.currentTimeMillis() < deadline) {
            JsonNode reply = BrowserEventsLiveTest.ok(project, "browser-events", "--since=0", "--kinds=" + kind, "--wait-ms=500", "--limit=500");
            JsonNode rows = reply.has("rows") ? reply.get("rows") : reply.path("items");
            for (JsonNode r : rows) {
                seen.add(r);
                if (want.test(r)) return r;
            }
        }
        throw new AssertionError("no " + kind + " row in " + seen);
    }

    @Test
    void covers_command_context_new() throws Exception {
        Path p = project("contexts");
        go(p, "/");
        ok(p, "storage", "--set={\"cookies\":[{\"name\":\"iso\",\"value\":\"default-only\",\"url\":\"" + base + "\"}]}", "--kind=cookies");
        JsonNode made = ok(p, "context-new");
        String context = made.path("id").asText();
        assertEquals("cdp", made.path("via").asText(), made.toString());
        JsonNode tab = ok(p, "tab-new", "--context=" + context, "--url=" + base + "/page-iso");
        String tabId = tab.path("id").asText();
        JsonNode isolated = ok(p, "storage", "--get", "--kind=cookies", "--context=" + context);
        assertEquals(0, isolated.path("cookies").size(), "a cookie set in the default context is absent in the new one: " + isolated);
        assertEquals(1, ok(p, "storage", "--get", "--kind=cookies").path("cookies").size());
        JsonNode list = ok(p, "context-list");
        assertTrue(list.toString().contains(context) && list.toString().contains(tabId), list.toString());
        assertTrue(Files.isDirectory(p.resolve(".pickleball/proto")));
    }

    @Test
    void covers_command_context_list() throws Exception {
        Path p = project("list");
        go(p, "/");
        JsonNode list = ok(p, "context-list");
        assertEquals("default", list.path("contexts").path(0).path("id").asText(), list.toString());
        assertTrue(list.path("contexts").path(0).path("tabs").toString().contains(base), list.toString());
        assertTrue(Files.isDirectory(p.resolve(".pickleball/proto")));
    }

    @Test
    void covers_command_context_close() throws Exception {
        Path p = project("close");
        String context = ok(p, "context-new").path("id").asText();
        ok(p, "tab-new", "--context=" + context, "--url=" + base + "/page-x");
        assertEquals(context, ok(p, "context-close", "--id=" + context).path("id").asText());
        assertFalse(ok(p, "context-list").toString().contains(context));
        PwCommandLiveTest.Capture bad = run(p, "context-close", "--id=default");
        assertEquals(1, bad.code());
        assertTrue(Files.isDirectory(p.resolve(".pickleball/proto")));
    }

    @Test
    void covers_command_tab_new() throws Exception {
        Path p = project("tabs");
        go(p, "/");
        String id = ok(p, "tab-new", "--url=" + base + "/page-two").path("id").asText();
        assertTrue(ok(p, "context-list").toString().contains(id));
        assertEquals("cdp", ok(p, "tab-activate", "--id=" + id).path("via").asText());
        assertTrue(Files.isDirectory(p.resolve(".pickleball/proto")));
    }

    @Test
    void covers_command_tab_activate() throws Exception {
        Path p = project("activate");
        go(p, "/");
        String first = ok(p, "context-list").path("contexts").path(0).path("tabs").path(0).path("id").asText();
        String second = ok(p, "tab-new", "--url=" + base + "/page-b").path("id").asText();
        ok(p, "tab-activate", "--id=" + second);
        ok(p, "tab-activate", "--id=" + first);
        PwCommandLiveTest.Capture missing = run(p, "tab-activate");
        assertEquals(1, missing.code());
        assertTrue(Files.isDirectory(p.resolve(".pickleball/proto")));
    }

    @Test
    @Timeout(90)
    void batchRunsFiniteBrowserProtocolCommands() throws Exception {
        Path p = project("batch-protocol");
        SpineSession.create(p, "batch-test");
        go(p, "/");
        go(p, "/page-b");
        var json = new ObjectMapper();
        List<List<String>> commands = List.of(
                List.of("page-history", "--back"),
                List.of("aria-snap"),
                List.of("emulate", "--viewport=640x480"),
                List.of("drop", "--selector=#zone", "--data=text/plain:batch drop"),
                List.of("emulate", "--show"));
        StringBuilder rows = new StringBuilder();
        for (List<String> command : commands) {
            var argv = new ArrayList<>(command);
            argv.add("--project=" + p);
            argv.add("--target=browser:cdp=" + endpoint);
            rows.append(json.writeValueAsString(argv)).append('\n');
        }
        Path input = Files.writeString(p.resolve("batch.ndjson"), rows);
        Path diagnostics = p.resolve("batch.stderr");
        Process batch = new ProcessBuilder(StoreTestProcesses.java(List.of("-cp",
                System.getProperty("java.class.path"), PickleballWorkbenchLauncher.class.getName(),
                "batch", "--file=" + input)))
                .directory(p.toFile()).redirectError(diagnostics.toFile()).start();
        try (var stdout = batch.inputReader(StandardCharsets.UTF_8)) {
            List<String> replies = stdout.lines().toList();
            String errors = Files.readString(diagnostics, StandardCharsets.UTF_8);
            assertEquals(commands.size(), replies.size(), errors);
            for (int i = 0; i < replies.size(); i++) {
                JsonNode reply = json.readTree(replies.get(i));
                assertEquals(commands.get(i).getFirst(), reply.path("op").asText());
                assertTrue(reply.path("ok").asBoolean(), replies.get(i) + " " + errors);
            }
            assertEquals(0, batch.waitFor(), errors);
            assertTrue(replies.get(1).contains("download"), replies.get(1));
            assertTrue(replies.get(4).contains("640"), replies.get(4));
        } finally {
            batch.destroyForcibly();
        }
        assertEquals("|batch drop", eval(p, "window.dropped"));
    }

    @Test
    void covers_command_page_history() throws Exception {
        Path p = project("history");
        go(p, "/page-a");
        go(p, "/page-b");
        ok(p, "page-history", "--back");
        Thread.sleep(400);
        assertEquals("/page-a", eval(p, "location.pathname"));
        ok(p, "page-history", "--forward");
        Thread.sleep(400);
        assertEquals("/page-b", eval(p, "location.pathname"));
        ok(p, "page-history", "--reload=hard");
        assertTrue(Files.isDirectory(p.resolve(".pickleball/proto")));
    }

    @Test
    void covers_command_print() throws Exception {
        Path p = project("print");
        go(p, "/");
        JsonNode printed = ok(p, "print", "--out=out/page.pdf");
        byte[] pdf = Files.readAllBytes(p.resolve("out/page.pdf"));
        assertTrue(pdf.length > 500 && new String(pdf, 0, 5, StandardCharsets.US_ASCII).equals("%PDF-"), printed.toString());
    }

    @Test
    void covers_command_storage() throws Exception {
        Path p = project("storage");
        go(p, "/");
        ok(p, "storage", "--set={\"cookies\":[{\"name\":\"sid\",\"value\":\"cookie-secret-1\",\"url\":\"" + base + "\"}],\"local\":{\"lk\":\"lv\"},\"session\":{\"sk\":\"sv\"},"
                + "\"idb\":{\"appdb\":{\"items\":{\"one\":\"first\"}}},\"opfs\":{\"note.txt\":\"opfs text\"}}");
        JsonNode got = ok(p, "storage", "--get");
        assertEquals("[redacted]", got.path("cookies").path(0).path("value").asText(), got.toString());
        assertFalse(got.toString().contains("cookie-secret-1"));
        assertEquals("lv", got.path("local").path("lk").asText(), got.toString());
        assertEquals("sv", got.path("session").path("sk").asText(), got.toString());
        assertEquals("first", got.path("idb").path("appdb").path("items").path("one").asText(), got.toString());
        assertEquals("opfs text", got.path("opfs").path("note.txt").asText(), got.toString());
        JsonNode revealed = ok(p, "storage", "--get", "--kind=cookies", "--reveal");
        assertEquals("cookie-secret-1", revealed.path("cookies").path(0).path("value").asText());
        assertFalse(Files.readString(p.resolve(".pickleball/logs/proto-" + java.time.LocalDate.now() + ".log")).contains("cookie-secret-1"));
        ok(p, "storage", "--clear");
        JsonNode empty = ok(p, "storage", "--get");
        assertEquals(0, empty.path("cookies").size(), empty.toString());
        assertEquals(0, empty.path("local").size());
        assertEquals(0, empty.path("session").size());
        assertEquals(0, empty.path("idb").size(), empty.toString());
        assertEquals(0, empty.path("opfs").size(), empty.toString());
    }

    @Test
    void storageClearPreservesReservedKeysUnlessExplicitlyIncluded() throws Exception {
        Path p = project("storage-clear");
        go(p, "/");
        ok(p, "storage", "--set={\"local\":{\"pkb-dock\":\"dock\",\"pkb-ui\":\"ui\",\"lk\":\"lv\"}}");
        ok(p, "storage", "--clear", "--kind=local");
        JsonNode local = ok(p, "storage", "--get", "--kind=local").path("local");
        assertEquals("dock", local.path("pkb-dock").asText(), local.toString());
        assertEquals("ui", local.path("pkb-ui").asText(), local.toString());
        assertFalse(local.has("lk"), local.toString());
        ok(p, "storage", "--clear", "--kind=local", "--include-pkb");
        assertEquals(0, ok(p, "storage", "--get", "--kind=local").path("local").size());
    }

    @Test
    void covers_command_storage_state() throws Exception {
        Path p = project("state");
        go(p, "/");
        ok(p, "storage", "--set={\"cookies\":[{\"name\":\"sid\",\"value\":\"keep-me\",\"url\":\"" + base + "\"}],\"local\":{\"theme\":\"dark\"}}");
        JsonNode saved = ok(p, "storage-state", "--save=state/session.json");
        Path file = p.resolve("state/session.json");
        assertOwnerOnly(file);
        assertFalse(saved.toString().contains("keep-me"));
        JsonNode state = BrowserEventsLiveTest.JSON.readTree(file.toFile());
        assertEquals("keep-me", state.path("cookies").path(0).path("value").asText());
        assertEquals("dark", state.path("origins").path(0).path("localStorage").path(0).path("value").asText(), state.toString());
        assertFalse(Files.readString(p.resolve(".pickleball/logs/proto-" + java.time.LocalDate.now() + ".log")).contains("keep-me"));
        ok(p, "storage", "--clear", "--kind=cookies,local");
        ok(p, "storage-state", "--load=state/session.json");
        JsonNode back = ok(p, "storage", "--get", "--kind=cookies,local", "--reveal");
        assertEquals("keep-me", back.path("cookies").path(0).path("value").asText(), back.toString());
        assertEquals("dark", back.path("local").path("theme").asText(), back.toString());
        String context = ok(p, "context-new", "--storage-state=state/session.json").path("id").asText();
        assertEquals("keep-me", ok(p, "storage", "--get", "--kind=cookies", "--reveal", "--context=" + context).path("cookies").path(0).path("value").asText());
    }

    @Test
    void covers_command_downloads() throws Exception {
        Path p = project("downloads");
        ok(p, "browser-events", "--start");
        go(p, "/");
        Path downloadDir = p.toAbsolutePath().resolve("dl");
        Path callerRelative = Path.of("").toAbsolutePath().relativize(downloadDir);
        JsonNode set = ok(p, "downloads", "--dir=" + callerRelative);
        assertEquals(downloadDir, Path.of(set.path("dir").asText()));
        assertEquals("cdp", set.path("via").asText(), set.toString());
        ok(p, "pw", "locator", "click", "--selector=#dl");
        JsonNode waited = ok(p, "downloads", "--wait", "--timeout=10000");
        assertTrue(waited.path("waited").asBoolean(), waited.toString());
        long deadline = System.currentTimeMillis() + 5000;
        while (!Files.isRegularFile(p.resolve("dl/report.txt")) && System.currentTimeMillis() < deadline) Thread.sleep(100);
        assertEquals("report body", Files.readString(p.resolve("dl/report.txt")));
        row(p, "download", r -> "completed".equals(r.path("subkind").asText()) && r.path("text").asText().endsWith("report.txt"));
        assertEquals(1, ok(p, "downloads", "--list").path("downloads").size());
    }

    @Test
    void uploadViaCdpAndPlaywright() throws Exception {
        Path p = project("upload");
        Files.createDirectories(p);
        Files.writeString(p.resolve("a.txt"), "A");
        Files.writeString(p.resolve("b.txt"), "B");
        go(p, "/");
        JsonNode cdp = ok(p, "upload", "--selector=#f", "--file=a.txt,b.txt", "--via=cdp");
        assertEquals("cdp", cdp.path("via").asText(), cdp.toString());
        assertEquals("a.txt,b.txt", eval(p, "window.names"));
        go(p, "/");
        JsonNode pw = ok(p, "upload", "--selector=#f", "--file=b.txt", "--via=playwright");
        assertEquals("playwright", pw.path("via").asText(), pw.toString());
        assertEquals("b.txt", eval(p, "window.names"));
        PwCommandLiveTest.Capture missing = run(p, "upload", "--selector=#f", "--file=nope.txt", "--via=cdp");
        assertEquals(1, missing.code());
        assertTrue(missing.err().contains("no file nope.txt"), missing.err());
    }

    @Test
    void fileDialogRowAndAnswer() throws Exception {
        Path p = project("filedialog");
        Files.createDirectories(p);
        Files.writeString(p.resolve("pick.txt"), "P");
        ok(p, "browser-events", "--start");
        go(p, "/");
        JsonNode armed = ok(p, "upload", "--on-dialog", "--file=pick.txt");
        assertTrue(armed.path("onDialog").asBoolean(), armed.toString());
        go(p, "/");
        ok(p, "pw", "locator", "click", "--selector=#f");
        row(p, "file-dialog", r -> "opened".equals(r.path("subkind").asText()));
        row(p, "file-dialog", r -> "answered".equals(r.path("subkind").asText()));
        long deadline = System.currentTimeMillis() + 5000;
        while (!"pick.txt".equals(eval(p, "window.names")) && System.currentTimeMillis() < deadline) Thread.sleep(100);
        assertEquals("pick.txt", eval(p, "window.names"));
    }

    @Test
    void covers_command_drop() throws Exception {
        Path p = project("drop");
        Files.createDirectories(p);
        Files.writeString(p.resolve("d.txt"), "D");
        go(p, "/");
        JsonNode dropped = ok(p, "drop", "--selector=#zone", "--file=d.txt");
        assertEquals("cdp", dropped.path("via").asText(), dropped.toString());
        assertEquals("d.txt|", eval(p, "window.dropped"));
        ok(p, "drop", "--selector=#zone", "--data=text/plain:hello drop");
        assertEquals("|hello drop", eval(p, "window.dropped"));
        go(p, "/");
        ok(p, "drop", "--selector=#zone", "--file=d.txt", "--via=playwright");
        assertTrue(eval(p, "window.dropped").startsWith("d.txt"), "Playwright Locator.drop");
    }

    @Test
    void covers_command_dialogs() throws Exception {
        Path p = project("dialogs");
        go(p, "/");
        assertEquals("accept", ok(p, "dialogs", "--policy=accept").path("policy").asText());
        // The dialogs open after the eval's own Playwright client has gone, as it does when the CLI process exits: a
        // Playwright client with no dialog listener auto-dismisses any dialog it sees (see docs/browser-events.md).
        eval(p, "window.done=0,window.dialogs(1500)");
        tools.dscode.browser.PlaywrightConnection.closeAll();
        handledAlert(p, "accept");
        assertEquals("true|x", eval(p, "window.c+'|'+window.p"), "accept: confirm true, prompt default");
        row(p, "dialog", r -> "opened".equals(r.path("subkind").asText()));
        ok(p, "dialogs", "--policy=dismiss");
        eval(p, "window.done=0,window.dialogs(1500)");
        tools.dscode.browser.PlaywrightConnection.closeAll();
        handledAlert(p, "dismiss");
        assertEquals("false|null", eval(p, "window.c+'|'+window.p"));
        ok(p, "dialogs", "--policy=prompt:Ann");
        eval(p, "window.done=0,window.dialogs(1500)");
        tools.dscode.browser.PlaywrightConnection.closeAll();
        handledAlert(p, "prompt");
        assertEquals("true|Ann", eval(p, "window.c+'|'+window.p"));
        String log = Files.readString(p.resolve(".pickleball/logs/proto-" + java.time.LocalDate.now() + ".log"));
        assertTrue(log.contains("dialogs policy=prompt"), "policy change logged");
        assertFalse(log.contains("Ann"), "prompt text is not logged");
        PwCommandLiveTest.Capture bad = run(p, "dialogs", "--policy=maybe");
        assertEquals(1, bad.code());
    }

    /**
     * PKB-HCR-62: aria-snap and ws-route attach the host's own Playwright client. A Playwright client with no dialog
     * listener auto-dismisses dialogs, so `ask` closed as dismissed and `prompt:Ann` failed with No dialog is showing.
     * The dialogs policy now wins over that attached session.
     */
    @Test
    void dialogsPolicyWinsOverTheHostPlaywrightSession() throws Exception {
        Path p = project("dialogs-pw-attached");
        go(p, "/");
        assertEquals("prompt", ok(p, "dialogs", "--policy=prompt:Ann", "--via=cdp").path("policy").asText());
        ok(p, "aria-snap");
        ok(p, "ws-route", "--match=*/never-a-socket", "--rules=[]");
        eval(p, "window.done=0,window.c=null,window.p=null,window.dialogs(1500)");
        tools.dscode.browser.PlaywrightConnection.closeAll();
        handledAlert(p, "prompt");
        assertEquals("true|Ann", eval(p, "window.c+'|'+window.p"), "prompt:Ann answered by the policy, not dismissed by Playwright");
        JsonNode rows = BrowserEventsLiveTest.ok(p, "browser-events", "--since=0", "--kinds=dialog", "--limit=500");
        assertFalse(rows.toString().contains("unanswered"), rows.toString());
    }

    @Test
    void dialogsPolicyWinsWithDirectPlaywrightStillAttached() throws Exception {
        Path p = project("dialogs-direct-pw");
        go(p, "/");
        assertEquals("prompt", ok(p, "dialogs", "--policy=prompt:Ann").path("policy").asText());
        ok(p, "aria-snap");
        ok(p, "ws-route", "--match=*/never-a-socket", "--rules=[]");
        eval(p, "setTimeout(()=>{window.answer=prompt('name?','x')},500)");
        row(p, "dialog", r -> "prompt".equals(r.path("method").asText())
                && List.of("handled", "unanswered").contains(r.path("subkind").asText()));
        assertEquals("Ann", eval(p, "String(window.answer)"));

        assertEquals("ask", ok(p, "dialogs", "--policy=ask").path("policy").asText());
        try (CdpSession person = CdpSession.connect(endpoint)) {
            String pageSession = person.page(base).sessionId;
            person.send(pageSession, "Page.enable", Map.of());
            eval(p, "setTimeout(()=>alert('ask-probe'),500)");
            JsonNode opened = row(p, "dialog", r -> "opened".equals(r.path("subkind").asText())
                    && "ask-probe".equals(r.path("text").asText()));
            Thread.sleep(300);
            person.send(pageSession, "Page.handleJavaScriptDialog", Map.of("accept", true));
            JsonNode closed = row(p, "dialog", r -> r.path("seq").asLong() > opened.path("seq").asLong()
                    && "closed".equals(r.path("subkind").asText()));
            assertEquals("accepted", closed.path("text").asText(), closed.toString());
        }
    }

    /** r2 bug 8 (HCR-62): an alert left open by --policy=ask had no answer; navigate then timed out. */
    @Test
    void dialogsAnswerClosesTheDialogAskLeftOpen() throws Exception {
        Path p = project("dialogs-answer-open");
        go(p, "/");
        assertEquals("ask", ok(p, "dialogs", "--policy=ask").path("policy").asText());
        eval(p, "setTimeout(()=>{alert('ask-open'); window.after='closed'},300)");
        JsonNode opened = row(p, "dialog", r -> "opened".equals(r.path("subkind").asText())
                && "ask-open".equals(r.path("text").asText()));
        Thread.sleep(300);
        JsonNode answered = ok(p, "dialogs", "--answer=accept");
        assertEquals("alert", answered.path("answered").asText(), answered.toString());
        JsonNode closed = row(p, "dialog", r -> r.path("seq").asLong() > opened.path("seq").asLong()
                && "closed".equals(r.path("subkind").asText()));
        assertEquals("accepted", closed.path("text").asText(), closed.toString());
        assertEquals("closed", eval(p, "String(window.after)"));
        go(p, "/");
        ok(p, "dialogs", "--policy=default");
    }

    @Test
    void tabNewStaysOffTheProtocolTargetUnlessActivate() throws Exception {
        Path p = project("tab-activate-default");
        go(p, "/");
        String first = ok(p, "context-list").path("contexts").path(0).path("tabs").path(0).path("id").asText();
        JsonNode background = ok(p, "tab-new", "--url=" + base + "/page-bg");
        assertFalse(background.path("activate").asBoolean(), background.toString());
        assertEquals(first, background.path("protocolTarget").asText(), background.toString());
        assertFalse(first.equals(background.path("id").asText()), background.toString());
        assertTrue(ok(p, "context-list").toString().contains(background.path("id").asText()), background.toString());
        JsonNode front = ok(p, "tab-new", "--url=" + base + "/page-front", "--activate=true");
        assertTrue(front.path("activate").asBoolean(), front.toString());
        assertEquals(front.path("id").asText(), front.path("protocolTarget").asText(), front.toString());
        assertTrue(ok(p, "context-list").toString().contains(front.path("id").asText()));
    }

    @Test
    void tabsListIncludesBackgroundAndActivatedPages() throws Exception {
        Path p = project("tabs-list");
        go(p, "/page-first");
        String first = ok(p, "context-list").path("contexts").path(0).path("tabs").path(0).path("id").asText();
        String context = ok(p, "context-new").path("id").asText();
        String second = ok(p, "tab-new", "--context=" + context, "--url=" + base + "/page-second").path("id").asText();
        // Target creation returns before the background document publishes its title.
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        JsonNode contexts = ok(p, "context-list").path("contexts");
        while (!contexts.toString().contains("\"title\":\"/page-second\"") && System.nanoTime() < deadline) {
            Thread.sleep(50);
            contexts = ok(p, "context-list").path("contexts");
        }
        assertTrue(contexts.toString().contains("\"title\":\"/page-second\""), contexts.toString());
        assertTabRows(p, first, second, first);
        ok(p, "tab-activate", "--id=" + second);
        assertTabRows(p, first, second, second);
    }

    private static void assertTabRows(Path p, String first, String second, String active) throws Exception {
        JsonNode listed = ok(p, "tabs");
        JsonNode rows = listed.path("handles");
        assertEquals(2, rows.size(), listed.toString());
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (JsonNode row : rows) {
            String id = row.path("handle").asText();
            assertTrue(seen.add(id), listed.toString());
            assertTrue(first.equals(id) || second.equals(id), row.toString());
            String path = first.equals(id) ? "/page-first" : "/page-second";
            assertEquals(base + path, row.path("url").asText(), row.toString());
            assertEquals(path, row.path("title").asText(), row.toString());
            assertTrue(row.path("selected").isBoolean(), row.toString());
            assertEquals(active.equals(id), row.path("selected").asBoolean(), row.toString());
        }
    }

    @Test
    void frameListOnALivePageReportsSameOrigin() throws Exception {
        Path p = project("frames");
        go(p, "/frames");
        JsonNode listed = ok(p, "frame", "--list");
        JsonNode frames = listed.path("frames");
        assertTrue(frames.isArray() && frames.size() >= 2, listed.toString());
        boolean top = false;
        boolean child = false;
        boolean blank = false;
        for (JsonNode row : frames) {
            assertFalse(row.path("id").asText().isBlank(), row.toString());
            assertTrue(row.has("name") && row.has("url") && row.has("sameOrigin"), row.toString());
            String url = row.path("url").asText();
            String name = row.path("name").asText();
            if (row.path("parentId").asText().isBlank()) {
                assertTrue(row.path("sameOrigin").asBoolean(), row.toString());
                top = true;
            }
            if ("child".equals(name) || url.contains("/page-child")) {
                assertTrue(row.path("sameOrigin").asBoolean(), row.toString());
                child = true;
            }
            if ("blank".equals(name) || "about:blank".equals(url)) {
                assertFalse(row.path("sameOrigin").asBoolean(), row.toString());
                blank = true;
            }
        }
        assertTrue(top && child && blank, listed.toString());
    }

    /** POSIX keeps {@code rw-------}. Windows keeps a DACL whose only reader is the file owner. */
    static void assertOwnerOnly(Path file) throws java.io.IOException {
        if (Files.getFileAttributeView(file, PosixFileAttributeView.class) != null) {
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)), "owner-only");
            return;
        }
        AclFileAttributeView aclView = Files.getFileAttributeView(file, AclFileAttributeView.class);
        assertNotNull(aclView, "owner-only");
        UserPrincipal owner = Files.getOwner(file);
        boolean ownerCanRead = false;
        for (AclEntry entry : aclView.getAcl()) {
            if (entry.type() != AclEntryType.ALLOW) continue;
            if (!entry.permissions().contains(AclEntryPermission.READ_DATA)) continue;
            if (!entry.principal().equals(owner)) {
                fail("owner-only: " + entry.principal().getName() + " can read " + file);
            }
            ownerCanRead = true;
        }
        assertTrue(ownerCanRead, "owner can read " + file);
    }
}
