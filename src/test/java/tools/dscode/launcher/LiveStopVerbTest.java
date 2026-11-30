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

    /**
     * HCR-1129c slowdowns: after the host killed Chrome, profile release on Windows still started PowerShell and a
     * CIM process query (about 0.5 s here, more on a loaded consumer PC) because Java cannot read Windows command
     * lines. Chrome's delete-on-close {@code lockfile} is gone once the browser exits, so the query is skipped.
     * The live host records its own process starts, so the check does not depend on catching a short process.
     * No Chrome or Edge process may still name the profile afterward.
     */
    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    void standaloneStopDoesNotQueryWindowsProcessesAfterChromeExits() throws Exception {
        assumeTrue(System.getProperty("os.name").startsWith("Windows"), "Windows profile release");
        assumeTrue(BrowserSession.findChrome() != null, "skipped: chrome is not on PATH");
        newSession();
        Path page = project.resolve("stop-query.html");
        Files.writeString(page, "<!doctype html><title>stop query</title><button>Go</button>");
        Path recordings = Files.createDirectories(project.resolve("process-starts"));
        Path settings = recordings.resolve("process-start.jfc");
        Files.writeString(settings, """
                <?xml version="1.0" encoding="UTF-8"?>
                <configuration version="2.0">
                  <event name="jdk.ProcessStart"><setting name="enabled">true</setting></event>
                </configuration>
                """);
        String recordStarts = "-XX:StartFlightRecording=settings=" + settings.toAbsolutePath()
                + ",filename=" + recordings.toAbsolutePath().resolve("jvm-%p.jfr") + ",dumponexit=true";
        cli(new String[]{"start", "--url=" + page.toUri(), "--browser=chrome-headless"},
                Map.of("JAVA_TOOL_OPTIONS", recordStarts));
        var host = LiveHostFile.read(project).orElseThrow();
        Path profile = project.resolve(".pickleball/live-browser").resolve(host.sessionId()).resolve("profile");
        var hostProcess = ProcessHandle.of(host.pid()).orElseThrow();
        var chromeProcess = ProcessHandle.of(host.chromePid()).orElseThrow();
        long stopMs = cli(new String[]{"live-stop", "--all"});
        assertTrue(hostProcess.onExit().get(10, TimeUnit.SECONDS) != null);
        assertFalse(chromeProcess.isAlive());
        Path hostRecording = recordings.resolve("jvm-" + host.pid() + ".jfr");
        assertTrue(Files.size(hostRecording) > 0, "the host wrote its recording on exit");
        java.util.List<String> started = jdk.jfr.consumer.RecordingFile.readAllEvents(hostRecording).stream()
                .map(event -> event.getString("command")).toList();
        assertTrue(started.stream().anyMatch(command -> command.contains("taskkill")), "the host stopped Chrome: " + started);
        java.util.List<String> powershell = started.stream()
                .filter(command -> command.toLowerCase(java.util.Locale.ROOT).startsWith("powershell")).toList();
        System.out.println("Headless CLI live-stop --all wall: " + stopMs + " ms; host PowerShell starts: " + powershell.size());
        assertTrue(powershell.isEmpty(), "the host started PowerShell after Chrome exited: " + powershell);
        assertTrue(chromeNaming(profile).isEmpty(), "a Chrome process still names the profile");
    }

    /** The CIM query the old release path ran, from the test, to prove nothing still names the profile. */
    private static java.util.List<String> chromeNaming(Path profile) throws Exception {
        String script = "$n=$env:PKB_PROFILE; Get-CimInstance Win32_Process -Filter 'Name = ''chrome.exe'' OR Name = ''msedge.exe''' | "
                + "Where-Object { $_.CommandLine -and $_.CommandLine.ToLowerInvariant().Contains($n.ToLowerInvariant()) } | "
                + "ForEach-Object { $_.ProcessId }";
        ProcessBuilder builder = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-Command", script)
                .redirectError(ProcessBuilder.Redirect.DISCARD);
        builder.environment().put("PKB_PROFILE", profile.toAbsolutePath().toString());
        Process query = builder.start();
        String text = new String(query.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(query.waitFor(20, TimeUnit.SECONDS), "process query timed out");
        return text.lines().map(String::trim).filter(line -> !line.isEmpty()).toList();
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

    /**
     * HCR-1129c: {@code live-stop} leaves the protocol host running, still attached to the stopped Chrome. The next
     * {@code start} opened a new Chrome, and {@code aria-snap} (and every other protocol verb) failed with
     * {@code TargetClosedError} until {@code browser-events --stop}. A host whose loopback CDP port is closed is now
     * replaced on the live {@code start} browser.
     */
    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void ariaSnapAfterRestartUsesTheNewBrowser() throws Exception {
        assumeTrue(BrowserSession.findChrome() != null, "skipped: chrome is not on PATH");
        newSession();
        Path page = project.resolve("restart.html");
        Files.writeString(page, "<!doctype html><title>restart</title><button>Go</button>");
        String[] start = {"start", "--url=" + page.toUri(), "--browser=chrome-headless"};
        try {
            cli(start);
            cli(new String[]{"aria-snap"});
            long firstProtoHost = tools.dscode.browser.proto.ProtoClient.running(project).path("pid").asLong();
            cli(new String[]{"live-stop", "--all"});
            cli(start);
            long ariaMs = cli(new String[]{"aria-snap"});
            System.out.println("aria-snap after live-stop and start: " + ariaMs + " ms");
            var host = tools.dscode.browser.proto.ProtoClient.running(project);
            assertTrue(host != null && host.path("pid").asLong() != firstProtoHost, "the stale protocol host was replaced");
            assertEquals(PwCommand.liveEndpoint(project), host.path("cdp").asText(), "bound to the new browser");
            cli(new String[]{"aria-snap"});
            assertEquals(host.path("pid").asLong(), tools.dscode.browser.proto.ProtoClient.running(project).path("pid").asLong(),
                    "a host on a live browser is reused");
        } finally {
            tools.dscode.browser.proto.ProtoClient.stop(project);
        }
    }

    private long cli(String[] argv) throws Exception {
        return cli(argv, Map.of());
    }

    private long cli(String[] argv, Map<String, String> env) throws Exception {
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
        builder.environment().putAll(env);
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
