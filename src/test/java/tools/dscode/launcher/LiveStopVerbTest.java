package tools.dscode.launcher;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.domengine.session.BrowserSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import tools.dscode.common.agentcontrol.HumanLock;
import tools.dscode.control.protocol.LiveHostFile;
import tools.dscode.control.protocol.LiveSessionAttach;
import tools.dscode.control.protocol.VerbArgs;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * HCR teardown: {@code live-stop} (all forms, both launchers) exited 2 {@code unknown verb live-stop} although help
 * lists it and S0 teardown needs it. Both launchers run verbs through {@link VerbDispatch}.
 */
class LiveStopVerbTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path project;

    @AfterEach
    void stop() {
        ConsumerReadyCommands.stopQuiet(project);
    }

    private record Capture(int code, String out, String err) {
    }

    private Capture agent(String... argv) {
        Map<String, String> flags = new LinkedHashMap<>();
        flags.put("project", project.toString());
        String[] withProject = new String[argv.length + 1];
        System.arraycopy(argv, 0, withProject, 0, argv.length);
        withProject[argv.length] = project.toString();
        flags.put(VerbArgs.ARGV, VerbArgs.encode(withProject));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = VerbDispatch.run(argv[0], flags, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Capture(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    private void newSession() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int code = WorkbenchAgentCommands.run(new String[]{"spine", "session", "new", project.toString()},
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8));
        assertEquals(0, code, out.toString(StandardCharsets.UTF_8));
    }

    @Test
    void covers_command_live_stop() throws Exception {
        newSession();
        for (String[] form : new String[][]{{"live-stop"}, {"live-stop", "--all"}}) {
            Capture stopped = agent(form);
            assertFalse(stopped.err().contains("unknown verb"), String.join(" ", form) + ": " + stopped.err());
            assertEquals(0, stopped.code(), stopped.out() + stopped.err());
            assertTrue(stopped.out().contains("stopped="), stopped.out());
        }
    }

    @Test
    void covers_command_live_start() throws Exception {
        newSession();
        Capture started = agent("live-start");
        assertEquals(2, started.code(), started.out() + started.err());
        assertTrue(started.err().contains("start requires --url and --browser"), started.err());
    }

    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    void liveStopStopsTheStartedBrowser() throws Exception {
        assumeTrue(BrowserSession.findChrome() != null, "skipped: chrome is not on PATH");
        newSession();
        Path page = project.resolve("p.html");
        Files.writeString(page, "<!doctype html><title>stop</title><button>Go</button>");
        Capture started = agent("start", "--url=" + page.toUri(), "--browser=chrome-headless");
        assertEquals(0, started.code(), started.out() + started.err());
        assertTrue(started.out().contains("navigated=true"), started.out());
        Path logs = project.resolve(".pickleball/logs");
        String hostLog = Files.readString(logs.resolve("live-browser.log"));
        for (String stage : new String[]{"hostPrepareMs", "browserLaunchMs", "firstPageMs",
                "preloadAndNavigateMs", "controlEngineJoinMs", "surfaceReadyMs"}) {
            assertTrue(java.util.regex.Pattern.compile(stage + "=\\d+").matcher(hostLog).find(), hostLog);
        }
        String cliLog = Files.readString(logs.resolve("consumer-cli.log"));
        assertTrue(cliLog.contains("hostHealthWaitMs="), cliLog);
        Capture stopped = agent("live-stop");
        assertEquals(0, stopped.code(), stopped.out() + stopped.err());
        assertTrue(stopped.out().contains("stopped=true"), stopped.out() + stopped.err());
        Capture again = agent("live-stop");
        assertTrue(again.out().contains("stopped=false"), "nothing left to stop: " + again.out());
    }

    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    void standaloneStopAllClosesHeadedBrowserAndHost() throws Exception {
        newSession();
        Path page = project.resolve("timing.html");
        Files.writeString(page, "<!doctype html><title>stop timing</title><button>Go</button>");
        long startMs = cli(new String[]{"start", "--url=" + page.toUri(), "--browser=chrome", "--headed"});
        var host = LiveHostFile.read(project).orElseThrow();
        var hostProcess = ProcessHandle.of(host.pid()).orElseThrow();
        var chromeProcess = ProcessHandle.of(host.chromePid()).orElseThrow();
        try {
            long firstAriaMs = cli(new String[]{"aria-snap"});
            long secondAriaMs = cli(new String[]{"aria-snap"});
            long stopMs = cli(new String[]{"live-stop", "--all"});
            System.out.printf("Headed CLI wall: start=%d ms, aria=%d/%d ms, stopAll=%d ms%n",
                    startMs, firstAriaMs, secondAriaMs, stopMs);
            assertFalse(hostProcess.isAlive());
            assertFalse(chromeProcess.isAlive());
            assertTrue(LiveHostFile.read(project).isEmpty());
        } finally {
            tools.dscode.browser.proto.ProtoClient.stop(project);
        }
    }

    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    void separateCdpAndPwClientsReuseTheLiveConnectionUntilStop() throws Exception {
        Path page = project.resolve("reuse.html");
        Files.writeString(page, "<!doctype html><title>reuse</title>");
        newSession();
        String[] start = {"start", "--url=" + page.toUri(), "--browser=chrome-headless"};
        String[] cdp = {"cdp", "--method=Browser.getVersion"};
        String[] pw = {"pw", "page", "title"};
        cli(start);
        long coldMs = cli(cdp);
        long warmMs = cli(pw);
        System.out.println("Playwright separate CLI calls: cold cdp=" + coldMs + " ms, warm pw=" + warmMs + " ms");
        assertEquals(1, playwrightConnects(), "cdp and pw should share the first Playwright attach");
        cli(new String[]{"pw", "screenshot", "--out=reuse.png",
                "--target=browser:cdp=" + PwCommand.liveEndpoint(project)});
        assertTrue(Files.size(project.resolve("reuse.png")) > 100, "output is relative to the CLI working directory");
        assertEquals(1, playwrightConnects(), "an explicit endpoint for the same browser shares the attachment");
        var live = LiveSessionAttach.start(project).orElseThrow();
        HumanLock.lock(project, null, "owner");
        try {
            var refused = LiveSessionAttach.post(live.bridge(), "playwright-command", Map.of(), java.util.List.of(cdp),
                    project, "", "");
            assertEquals(2, refused.exit(), refused.bodyJson());
            assertTrue(JSON.readTree(refused.bodyJson()).path("err").asText().contains("human-locked"), refused.bodyJson());
        } finally {
            HumanLock.unlock(project, null);
        }
        long firstHost = LiveHostFile.read(project).orElseThrow().pid();
        cli(new String[]{"live-stop"});
        assertFalse(ProcessHandle.of(firstHost).map(ProcessHandle::isAlive).orElse(false), "live-stop ended the Playwright owner");
        cli(start);
        cli(pw);
        cli(cdp);
        assertEquals(2, playwrightConnects(), "the replacement live browser needs exactly one new attach");
    }

    private long cli(String[] argv) throws Exception {
        var args = new java.util.ArrayList<>(java.util.List.of("-cp", System.getProperty("java.class.path"),
                PickleballWorkbenchLauncher.class.getName()));
        args.addAll(java.util.List.of(argv));
        args.add(project.toString());
        Path output = Files.createTempFile(project, "client-", ".log");
        var builder = new ProcessBuilder(tools.dscode.store.StoreTestProcesses.java(args))
                .directory(project.toFile()).redirectErrorStream(true).redirectOutput(output.toFile());
        builder.environment().put("PKB_BROWSER_LOG", "playwright");
        builder.environment().put("PKB_BROWSER_LOG_DIR", project.resolve("browser-logs").toString());
        builder.environment().put("PKB_JOURNAL", "off");
        long start = System.nanoTime();
        Process child = builder.start();
        try {
            assertTrue(child.waitFor(45, TimeUnit.SECONDS), () -> String.join(" ", argv) + " timed out");
            String reply = Files.readString(output);
            assertEquals(0, child.exitValue(), reply);
            if ("pw".equals(argv[0]) && "title".equals(argv[2])) assertTrue(reply.contains("\"title\":\"reuse\""), reply);
            if ("cdp".equals(argv[0])) assertTrue(reply.contains("Chrome/"), reply);
            if ("aria-snap".equals(argv[0])) assertTrue(reply.contains("button") && reply.contains("Go"), reply);
            return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        } finally {
            if (child.isAlive()) child.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
        }
    }

    private long playwrightConnects() throws Exception {
        try (var files = Files.list(project.resolve("browser-logs"))) {
            long count = 0;
            for (Path file : files.toList()) {
                try (var lines = Files.lines(file)) {
                    count += lines.filter(line -> line.contains(" playwright connectOverCDP ")).count();
                }
            }
            return count;
        }
    }
}
