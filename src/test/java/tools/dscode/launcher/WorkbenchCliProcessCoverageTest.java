package tools.dscode.launcher;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import tools.dscode.common.agentcontrol.SpineSession;
import tools.dscode.control.protocol.ControlProtocol;
import tools.dscode.control.protocol.SessionDescriptor;
import tools.dscode.control.protocol.SessionDescriptorWriter;
import tools.dscode.store.StoreTestProcesses;
import tools.dscode.testsupport.PortableProcess;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real launcher processes. The classpath is this test JVM, so agent commands
 * run the same main class a consumer {@code java -jar} hops into.
 */
class WorkbenchCliProcessCoverageTest {
    @TempDir
    Path temp;

    @Test
    void hcrRunPreparesAnIndependentConsumerRetest() throws Exception {
        Path project = Files.createDirectory(temp.resolve("consumer project"));
        Run run = launch("hcr", "run", "--project=" + project);
        assertEquals(0, run.exit, run.err);
        assertTrue(run.out.contains("## S0 \u2014") && run.out.contains("## M0 \u2014"), run.out);
        assertTrue(run.out.contains("http://127.0.0.1:8765/manual.html"), run.out);
        Path runs = project.resolve(".pickleball/hcr");
        Path prepared;
        try (var entries = Files.list(runs)) {
            prepared = entries.findFirst().orElseThrow();
        }
        assertTrue(run.out.contains("--directory '" + prepared.resolve("site") + "'"), run.out);
        assertTrue(run.out.contains(prepared.resolve("scoreboard.md").toString()), run.out);
        assertTrue(Files.readString(prepared.resolve("PKB-HCR.md")).contains(prepared.toString()));
        String scoreboard = Files.readString(prepared.resolve("scoreboard.md"));
        for (String expected : List.of("## S0", "## M0", "## Run", "## Results", "HCR-01", "HCR-75")) {
            assertTrue(scoreboard.contains(expected), expected);
        }
        for (String name : List.of("manual.html", "manual.js", "data.json", "data.txt", "sw.js")) {
            assertTrue(Files.size(prepared.resolve("site").resolve(name)) > 0, name);
        }
        String manual = Files.readString(prepared.resolve("site/manual.html"));
        assertTrue(manual.contains("<button id=\"go\" style=\"position:absolute;top:1rem;right:10%\">Go</button>"),
                "Go must move horizontally when the viewport is resized");
        String index = Files.readString(prepared.resolve("site/index.html"));
        assertTrue(index.contains("<title>HCR Home</title>"), index);
        assertTrue(index.contains("href=\"manual.html\""), index);
        String loading = Files.readString(prepared.resolve("site/loading.html"));
        assertTrue(loading.contains("frames:") && loading.contains("name=\"mid\"")
                && loading.contains("Mid Only"), loading);
        assertTrue(loading.contains("shadow:") && loading.contains("attachShadow({mode: 'open'})")
                && loading.contains("Shadow Only"), loading);
        for (String name : List.of("a.txt", "b.txt", "guide-steps.json", "helper-notes.md")) {
            assertTrue(Files.isRegularFile(prepared.resolve(name)), name);
        }
        Path notes = prepared.resolve("agent-notes.md");
        Files.writeString(notes, "evidence");
        Run rerun = launchFrom(project, "hcr", "run");
        assertEquals(0, rerun.exit, rerun.err);
        try (var entries = Files.list(runs)) {
            assertEquals(2, entries.count());
        }
        assertEquals("evidence", Files.readString(notes));
    }

    @Test
    void hcrRunIsDiscoverableInHelp() throws Exception {
        Run help = launch("help", "hcr");
        assertEquals(0, help.exit, help.err);
        assertTrue(help.out.contains("hcr run"), help.out);
        Run catalog = launch("help");
        assertEquals(0, catalog.exit, catalog.err);
        assertTrue(catalog.out.contains("hcr run"), catalog.out);
    }

    @Test
    void mcpHelpDescribesHumanTier() throws Exception {
        Run help = launch("help", "mcp");
        assertEquals(0, help.exit, help.err);
        assertTrue(help.out.contains("mcp <project> [--tier=human]"), help.out);
        assertTrue(help.out.contains("--tier=human lists only human-tier tools and refuses control-tier calls."), help.out);
        assertTrue(help.out.contains("workbench_snap") && help.out.contains("workbench_chat_read"), help.out);
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void hintResolveAndQuotingRunAsProcesses() throws Exception {
        Path resources = temp.resolve("src/test/resources");
        Files.createDirectories(resources);
        Files.writeString(resources.resolve("pickleball.properties"),
                "pkb_browser=CHROME_HEADLESS\npkb_name=caf\u00e9\npkb_configpath=wd-file:configs\n",
                StandardCharsets.UTF_8);
        SpineSession.create(temp, "agent-1");

        Run hint = launch("hint", temp.toString());
        assertEquals(0, hint.exit, hint.err);
        assertTrue(hint.out.contains("NEXT: run discover"), hint.out);
        assertTrue(hint.out.contains("caf\u00e9") || hint.out.contains("pkb_name"), hint.out);
        assertTrue(hint.out.contains("Dry-run resolve"));

        Run resolved = launch("resolve-runvars", temp.toString());
        assertEquals(0, resolved.exit, resolved.err);
        assertTrue(resolved.out.contains("sealed=false"), resolved.out);
        assertTrue(resolved.out.contains("wd-file:configs"), resolved.out);
        assertFalse(resolved.out.contains("NEXT: run discover"));

        Run quoting = launch("discover", temp.toString(), "--tags=@a", "and", "@b");
        assertEquals(2, quoting.exit, quoting.err);
        assertTrue(quoting.err.contains("quoting"), quoting.err);

        Path guidance = temp.resolve("guidance");
        Run exported = launch("export-guidance", guidance.toString());
        assertEquals(0, exported.exit, exported.err);
        assertTrue(Files.isRegularFile(guidance.resolve("AGENT-GUIDE.md")));
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void forwardedSyncFailsClosedWithoutTheEmbeddedController() throws Exception {
        Run sync = launch("sync", temp.toString());
        assertEquals(1, sync.exit, sync.err);
        assertTrue(sync.err.contains(ControlProtocol.EMBEDDED_WORKBENCH_RESOURCE)
                || sync.err.contains("Could not launch"), sync.err);
        assertFalse(Files.isDirectory(temp.resolve("target")));
    }

    @Test
    @Timeout(value = 90, unit = TimeUnit.SECONDS)
    void concurrentHintsDoNotShareStdout() throws Exception {
        Path one = temp.resolve("one");
        Path two = temp.resolve("two");
        Files.createDirectories(one.resolve("src/test/resources"));
        Files.createDirectories(two.resolve("src/test/resources"));
        Files.writeString(one.resolve("src/test/resources/pickleball.properties"), "pkb_browser=EDGE\n");
        Files.writeString(two.resolve("src/test/resources/pickleball.properties"), "pkb_browser=CHROME\n");
        SpineSession.create(one, "agent-1");
        SpineSession.create(two, "agent-1");
        AtomicReference<Run> left = new AtomicReference<>();
        AtomicReference<Run> right = new AtomicReference<>();
        Thread first = new Thread(() -> left.set(launchUnchecked("hint", one.toString())));
        Thread second = new Thread(() -> right.set(launchUnchecked("hint", two.toString())));
        first.start();
        second.start();
        first.join(60_000);
        second.join(60_000);
        assertFalse(first.isAlive());
        assertFalse(second.isAlive());
        assertEquals(0, left.get().exit, left.get().err);
        assertEquals(0, right.get().exit, right.get().err);
        assertTrue(left.get().out.contains("pkb_browser=EDGE"), left.get().out);
        assertTrue(right.get().out.contains("pkb_browser=CHROME"), right.get().out);
        assertFalse(left.get().out.contains("pkb_browser=CHROME"), left.get().out);
        assertFalse(right.get().out.contains("pkb_browser=EDGE"), right.get().out);
    }

    @Test
    void corruptWorkspaceIsReportedInsteadOfAPassedRun() throws Exception {
        Path workspace = temp.resolve(".pickleball/runs/stale-1/workspace");
        Files.createDirectories(workspace);
        Files.writeString(workspace.resolve("runvars.properties"), "pkb_glue=\\uZZZZ\n", StandardCharsets.UTF_8);
        SpineSession.create(temp, "agent-1");
        Run show = launch("workspace-show", temp.toString(), "--run-id=stale-1");
        assertEquals(1, show.exit, show.out + show.err);
        String reported = show.err + show.out;
        assertTrue(reported.contains("Workbench workspace-show failed:"), reported);
        assertTrue(reported.contains("Could not read"), reported);
        assertTrue(reported.contains("Malformed \\uxxxx encoding."), reported);
        assertFalse(reported.contains("present=false"), reported);
    }

    @Test
    @Timeout(value = 90, unit = TimeUnit.SECONDS)
    void consumerProjectCellsRunAsProcesses() throws Exception {
        Path consumer = Path.of("maven-consumer-project").toAbsolutePath().normalize();
        assertTrue(Files.isRegularFile(consumer.resolve("mvnw")), consumer.toString());
        assertTrue(Files.isRegularFile(consumer.resolve("src/test/resources/pickleball.properties")));
        SpineSession.ensure(consumer);

        Run hint = launch("hint", consumer.toString());
        assertEquals(0, hint.exit, hint.err);
        assertTrue(hint.out.contains("Dry-run resolve"), hint.out);
        assertTrue(hint.out.contains("NEXT: run discover"), hint.out);

        Run resolved = launch("resolve-runvars", consumer.toString());
        assertEquals(0, resolved.exit, resolved.err);
        assertTrue(resolved.out.contains("sealed=false"), resolved.out);
        assertFalse(resolved.out.contains("NEXT: run discover"), resolved.out);

        Run quoting = launch("discover", consumer.toString(), "--tags=@a", "and", "@b");
        assertEquals(2, quoting.exit, quoting.err);
        assertTrue(quoting.err.contains("quoting"), quoting.err);

        Run listed = launch("session", "list", "--json", consumer.toString());
        assertEquals(0, listed.exit, listed.err);
        assertTrue(listed.out.trim().startsWith("["), listed.out);

        Run missingInfo = launch("session", "info", "--json", consumer.toString());
        assertEquals(2, missingInfo.exit, missingInfo.err);
        assertEquals(List.of("error: missing sessionId", "fix: help session-info"),
                missingInfo.err.stripTrailing().lines().toList());
        assertTrue(WorkbenchCliHelp.forTopic("session-info").contains("Usage: session info"));

        for (String verb : List.of("play", "from-here", "pause")) {
            Run player = launch(verb, consumer.toString());
            assertEquals(1, player.exit, verb + " " + player.err);
            assertTrue(player.err.contains("No healthy Workbench session"), player.err);
        }

        AtomicReference<Run> left = new AtomicReference<>();
        AtomicReference<Run> right = new AtomicReference<>();
        Thread first = new Thread(() -> left.set(launchUnchecked("hint", consumer.toString())));
        Thread second = new Thread(() -> right.set(launchUnchecked("resolve-runvars", consumer.toString())));
        first.start();
        second.start();
        first.join(60_000);
        second.join(60_000);
        assertFalse(first.isAlive());
        assertFalse(second.isAlive());
        assertEquals(0, left.get().exit, left.get().err);
        assertEquals(0, right.get().exit, right.get().err);
        assertTrue(left.get().out.contains("NEXT: run discover"), left.get().out);
        assertFalse(right.get().out.contains("NEXT: run discover"), right.get().out);
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void staleExpectAndProviderFlagsRunAsProcesses() throws Exception {
        Path workspace = temp.resolve(".pickleball/runs/stale-2/workspace");
        Files.createDirectories(workspace);
        Files.writeString(workspace.resolve("runvars.properties"), "pkb_browser=CHROME_HEADLESS\n", StandardCharsets.UTF_8);
        SpineSession.create(temp, "agent-1");
        String before = Files.readString(workspace.resolve("runvars.properties"));
        Run stale = launch("workspace-edit", temp.toString(), "--run-id=stale-2", "--expect=not-the-fingerprint", "--runvar=pkb_browser=EDGE");
        assertEquals(3, stale.exit, stale.err);
        assertTrue(stale.err.contains("Nothing was written"), stale.err);
        assertEquals(before, Files.readString(workspace.resolve("runvars.properties")));

        Instant started = Instant.parse("2026-10-29T18:00:00Z");
        SessionDescriptor off = new SessionDescriptor(
                "proc-off", "run-off", temp.resolve("workspace").toString(), "chrome",
                null, null, List.of(), SessionDescriptor.State.RUNNING, started, started, null, null
        );
        SessionDescriptor on = new SessionDescriptor(
                "proc-on", "run-on", temp.resolve("workspace").toString(), "chrome",
                "127.0.0.1:9222", null, List.of(), SessionDescriptor.State.RUNNING, started, started,
                temp.resolve("composite").toString(), "comp-proc"
        );
        SessionDescriptorWriter.publish(temp, off, true);
        SessionDescriptorWriter.publish(temp, on, true);
        Run offInfo = launch("session", "info", "proc-off", temp.toString());
        Run onInfo = launch("session", "info", "proc-on", "--json", temp.toString());
        assertEquals(0, offInfo.exit, offInfo.err);
        assertEquals(0, onInfo.exit, onInfo.err);
        assertFalse(offInfo.out.contains("comp-proc"), offInfo.out);
        assertTrue(onInfo.out.contains("compositeSessionDir"), onInfo.out);
        assertTrue(onInfo.out.contains("comp-proc"), onInfo.out);
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void failureIgnoreWrapperExitZeroStillFailsTheProcess() throws Exception {
        Path features = temp.resolve("src/test/resources/features");
        Files.createDirectories(features);
        Files.writeString(features.resolve("one.feature"), """
                @boom
                Feature: One
                  Scenario: It fails
                    Given one
                """, StandardCharsets.UTF_8);
        Files.writeString(temp.resolve("pom.xml"), "<project/>\n");
        PortableProcess.platformScript(temp.resolve("mvnw"), """
                #!/bin/sh
                run_id=""
                for arg in "$@"; do
                  case "$arg" in
                    -Dpkb_run_id=*) run_id="${arg#-Dpkb_run_id=}" ;;
                  esac
                done
                if [ -z "$run_id" ]; then
                  echo "missing pkb_run_id" >&2
                  exit 1
                fi
                dir=".pickleball/runs/$run_id/diagnostic/$run_id"
                mkdir -p "$dir"
                printf '%s\\n' "{\\"runId\\":\\"$run_id\\",\\"outcome\\":\\"FAILED\\",\\"counts\\":{\\"failed\\":1,\\"errors\\":0}}" > "$dir/run-index.json"
                exit 0
                """, """
                @echo off\r
                setlocal EnableExtensions EnableDelayedExpansion\r
                set "run_id="\r
                :loop\r
                if "%~1"=="" goto done\r
                set "arg=%~1"\r
                if "!arg:~0,13!"=="-Dpkb_run_id=" set "run_id=!arg:~13!"\r
                shift /1\r
                goto loop\r
                :done\r
                if not defined run_id (\r
                  echo missing pkb_run_id 1>&2\r
                  exit /b 1\r
                )\r
                set "dir=.pickleball\\runs\\!run_id!\\diagnostic\\!run_id!"\r
                mkdir "!dir!" 2>nul\r
                >"!dir!\\run-index.json" echo({"runId":"!run_id!","outcome":"FAILED","counts":{"failed":1,"errors":0}}\r
                exit /b 0\r
                """);
        SpineSession.create(temp, "agent-1");

        Run discover = launch("discover", temp.toString(), "--tags=@boom", "--run-id=ignore-proc");
        assertEquals(1, discover.exit, discover.out + discover.err);
        assertTrue(discover.out.contains("summary status=FAILED"), discover.out + discover.err);
        String record = Files.readString(temp.resolve(".pickleball/runs/ignore-proc/record.json"));
        assertTrue(record.contains("FAILED"), record);
        assertFalse(record.contains("\"status\" : \"PASSED\"") || record.contains("\"status\": \"PASSED\""), record);
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void quotingPathsTagsAndNonAsciiSurviveTheProcess() throws Exception {
        Path project = temp.resolve("My Projects");
        Files.createDirectories(project.resolve("src/test/resources"));
        Files.writeString(project.resolve("pom.xml"), "<project/>\n");
        SpineSession.create(project, "agent-1");
        Path wrapper = project.resolve("mvnw.cmd");
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        if (windows) {
            // cmd.exe runs mvnw.cmd as a batch file. shift /1 keeps %0 as the script.
            Files.writeString(wrapper, """
                    @echo off\r
                    setlocal EnableExtensions\r
                    set "here=%~dp0"\r
                    :loop\r
                    if "%~1"=="" exit /b 0\r
                    >>"%here%argv.txt" echo(%~1\r
                    shift /1\r
                    goto loop\r
                    """);
        } else {
            Files.writeString(wrapper, """
                    #!/bin/sh
                    printf '%s\\n' "$@" > argv.txt
                    exit 0
                    """);
            wrapper.toFile().setExecutable(true);
        }
        Files.writeString(project.resolve("src/test/resources/pickleball.properties"),
                "pkb_name=caf\u00e9\npkb_configpath=wd-file:C:\\\\Users\\\\Dan\\\\My Projects\\\\configs\n",
                StandardCharsets.UTF_8);

        Run resolved = launch("resolve-runvars", project.toString());
        assertEquals(0, resolved.exit, resolved.err);
        assertTrue(resolved.out.contains("caf\u00e9"), resolved.out);
        assertTrue(resolved.out.contains("My Projects"), resolved.out);

        Run split = launch("plan", project.toString(), "--tags=@a", "and", "not", "@b");
        assertEquals(2, split.exit, split.err);
        assertTrue(split.err.contains("Tag quoting error: the --tags expression was split"), split.err);

        Run expression = launch("discover", project.toString(), "--tags=@a and @b or not @c", "--run-id=quote-1");
        assertTrue(expression.exit != 2, expression.out + expression.err);
        assertFalse(expression.err.contains("Tag quoting error"), expression.err);
        String argv = Files.readString(project.resolve("argv.txt"));
        assertTrue(argv.contains("-Dpkb_tags=@a and @b or not @c"), argv);
        assertFalse(argv.lines().anyMatch(line -> line.equals("and") || line.equals("or") || line.equals("not")), argv);
        assertTrue(argv.lines().anyMatch(line -> line.contains("My Projects")), argv);
    }

    private static Run launchUnchecked(String... args) {
        try {
            return launch(args);
        } catch (Exception failure) {
            return new Run(-1, "", failure.toString());
        }
    }

    private static Run launch(String... args) throws Exception {
        return launchFrom(null, args);
    }

    private static Run launchFrom(Path directory, String... args) throws Exception {
        List<String> command = new ArrayList<>();
        command.add("-cp");
        command.add(System.getProperty("java.class.path"));
        command.add("tools.dscode.launcher.PickleballWorkbenchLauncher");
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(StoreTestProcesses.java(command))
                .directory(directory == null ? null : directory.toFile())
                .redirectErrorStream(false)
                .start();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Thread stdout = pump(process.getInputStream(), out);
        Thread stderr = pump(process.getErrorStream(), err);
        boolean finished = process.waitFor(45, TimeUnit.SECONDS);
        if (!finished) {
            process.destroyForcibly();
        }
        stdout.join(5_000);
        stderr.join(5_000);
        return new Run(
                finished ? process.exitValue() : -1,
                out.toString(StandardCharsets.UTF_8),
                err.toString(StandardCharsets.UTF_8)
        );
    }

    private static Thread pump(java.io.InputStream input, ByteArrayOutputStream target) {
        Thread thread = new Thread(() -> {
            try (input) {
                input.transferTo(target);
            } catch (Exception ignored) {
                // The process ending closes the pipe.
            }
        });
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private record Run(int exit, String out, String err) {
    }
}
