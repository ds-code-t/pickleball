package tools.dscode.workbench;

import tools.dscode.control.protocol.ControlBridgeBrowserPageResult;
import tools.dscode.control.protocol.ControlBridgeCallResult;
import tools.dscode.control.protocol.ControlBridgeServiceCallResult;
import tools.dscode.control.protocol.ControlBridgeStepOverrideResult;
import tools.dscode.control.protocol.ControlBridgeValueResult;
import tools.dscode.workbench.lease.WorkbenchCallContext;
import tools.dscode.workbench.lease.WorkbenchLeaseHolder;
import tools.dscode.workbench.mcp.WorkbenchAttachServer;
import tools.dscode.workbench.mcp.WorkbenchMcpServer;
import tools.dscode.workbench.sync.WorkbenchManifest;
import tools.dscode.workbench.sync.WorkbenchSynchronizer;
import tools.dscode.control.protocol.PickleballLocalLayout;
import tools.dscode.control.protocol.VerbTiers;
import tools.dscode.control.protocol.WindowDriver;
import tools.dscode.control.protocol.speed.WarmProcess;
import tools.dscode.workbench.ui.WorkbenchUi;
import tools.dscode.workbench.ui.WorkbenchWindowLifecycle;
import tools.dscode.workbench.worker.WorkbenchLiveSession;
import tools.dscode.workbench.worker.WorkbenchWorkerManager;
import tools.dscode.workbench.worker.WorkbenchWorkerStatus;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;

/** Entry point for the standalone Pickleball Workbench controller. */
public final class WorkbenchApplication {

    private WorkbenchApplication() {
    }

    public static void main(String[] args) {
        try {
            WorkbenchRuntimeBoundary.verify();
        } catch (IllegalStateException isolationFailure) {
            System.err.println("Workbench controller isolation failed: " + isolationFailure.getMessage());
            System.exit(1);
            return;
        }

        if (args.length > 0 && "mcp".equals(args[0])) {
            int exitCode = runMcpProcess(args, System.out, System.err);
            if (exitCode != 0) System.exit(exitCode);
            return;
        }

        int exitCode = run(args, System.out, System.err);
        if (exitCode != 0) System.exit(exitCode);
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        if (args.length == 0 || isHelp(args[0])) {
            printUsage(out);
            return 0;
        }
        if (isVersion(args[0])) {
            out.println("Pickleball Workbench " + implementationVersion());
            return 0;
        }

        try {
            return switch (args[0]) {
                case "sync" -> sync(args, out);
                case "status" -> status(args, out);
                case "worker-check" -> workerCheck(args, out);
                case "live-check" -> liveCheck(args, out);
                case "isolate" -> isolate(args, out, err, stdinIsInteractiveTty());
                case "session" -> session(args, out, err);
                case "ui" -> ui(args);
                case "mcp" -> throw new IllegalArgumentException(
                        "error: MCP mode must be launched through the Workbench executable.\n"
                                + "fix: Usage: pickleball-workbench mcp <project> [--tier=human]\n"
                );
                case "export-guidance", "hint", "discover-hint", "discover", "confirm", "plan",
                        "workspace-show", "workspace-edit", "workspace-seed" -> {
                    err.println("Workbench " + args[0]
                            + " runs through PickleballWorkbenchLauncher in the consumer JVM, not this controller JAR.");
                    yield 2;
                }
                default -> {
                    err.println("error: Unknown Workbench command: " + args[0]);
                    err.println("fix: Run with --help for available commands.");
                    yield 2;
                }
            };
        } catch (RuntimeException failure) {
            err.println("Workbench " + args[0] + " failed: " + failure.getMessage());
            return 1;
        }
    }

    static int runMcpProcess(String[] args, PrintStream protocolOut, PrintStream err) {
        Path project = null;
        try {
            String tier = mcpTier(args, System.getProperty("pkb_mcp_tier"), System.getenv("PKB_MCP_TIER"));
            project = mcpProject(args);
            if (VerbTiers.HUMAN.equals(tier)) err.println("mcp tier=human");
            claimWarm(project);

            // MCP stdio owns the original stdout stream. Redirect ordinary JVM stdout
            // before constructing SDK/controller services so diagnostics cannot corrupt it.
            System.setOut(err);
            CountDownLatch inputClosed = new CountDownLatch(1);
            InputStream input = new EofSignalingInputStream(System.in, inputClosed);
            WorkbenchMcpServer server = new WorkbenchMcpServer(project, input, protocolOut, tier);
            Runtime.getRuntime().addShutdownHook(new Thread(
                    server::close,
                    "pickleball-workbench-mcp-shutdown"
            ));

            try {
                inputClosed.await();
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                err.println("Workbench mcp interrupted.");
                return 1;
            } finally {
                server.close();
            }
            return 0;
        } catch (RuntimeException failure) {
            err.println("Workbench mcp failed: " + failure.getMessage());
            return 1;
        } finally {
            releaseWarm(project);
        }
    }

    private static final class EofSignalingInputStream extends FilterInputStream {
        private final CountDownLatch inputClosed;

        private EofSignalingInputStream(InputStream input, CountDownLatch inputClosed) {
            super(input);
            this.inputClosed = inputClosed;
        }

        @Override
        public int read() throws IOException {
            try {
                return signal(super.read());
            } catch (IOException failure) {
                inputClosed.countDown();
                throw failure;
            }
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            try {
                return signal(super.read(buffer, offset, length));
            } catch (IOException failure) {
                inputClosed.countDown();
                throw failure;
            }
        }

        @Override
        public void close() throws IOException {
            inputClosed.countDown();
            super.close();
        }

        private int signal(int read) {
            if (read < 0) inputClosed.countDown();
            return read;
        }
    }

    private static int sync(String[] args, PrintStream out) {
        Path project = requiredProject(args, "sync");
        try {
            WorkbenchManifest manifest = new WorkbenchSynchronizer().sync(project);
            out.println("Synchronized " + manifest.projectType() + " project: " + manifest.projectRoot());
            out.println("Live output: " + manifest.liveOutput());
            out.println("Fingerprint: " + manifest.fingerprint());
            return 0;
        } catch (RuntimeException failure) {
            String reason = "Sync failed: " + explain(failure);
            System.err.println(reason);
            noteRun(project, flag(args, "--run-id"), reason);
            return 1;
        }
    }

    static String explain(Throwable failure) {
        if (failure == null) return "Sync failed.";
        StringBuilder text = new StringBuilder();
        String message = failure.getMessage();
        text.append(message == null || message.isBlank() ? failure.getClass().getSimpleName() : message);
        Throwable cause = failure.getCause();
        int depth = 0;
        while (cause != null && cause != failure && depth++ < 6) {
            text.append(" caused by ").append(cause.getClass().getSimpleName());
            if (cause.getMessage() != null && !cause.getMessage().isBlank()) {
                text.append(": ").append(cause.getMessage());
            }
            cause = cause.getCause();
        }
        return text.toString();
    }

    static void noteRun(Path project, String runId, String reason) {
        if (project == null || runId == null || runId.isBlank() || reason == null) return;
        Path record = tools.dscode.control.protocol.PickleballLocalLayout.root(project)
                .resolve("runs")
                .resolve(runId.replaceAll("[^A-Za-z0-9._-]", "_"))
                .resolve("record.json");
        if (!java.nio.file.Files.isRegularFile(record)) return;
        try {
            com.fasterxml.jackson.databind.ObjectMapper json = new com.fasterxml.jackson.databind.ObjectMapper();
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> body = json.readValue(record.toFile(), java.util.LinkedHashMap.class);
            body.put("learned", reason);
            body.put("failureSummary", reason);
            json.writerWithDefaultPrettyPrinter().writeValue(record.toFile(), body);
        } catch (java.io.IOException ignored) {
            // The stderr line is still the cause the operator sees.
        }
    }

    private static String flag(String[] args, String name) {
        if (args == null) return null;
        for (int index = 0; index < args.length; index++) {
            String token = args[index];
            if (token == null) continue;
            if (token.startsWith(name + "=")) return token.substring(name.length() + 1);
            if (name.equals(token)) {
                if (index + 1 < args.length && args[index + 1] != null && !args[index + 1].startsWith("--")) return args[index + 1];
                return "";
            }
        }
        return null;
    }

    private static int status(String[] args, PrintStream out) {
        Path project = requiredProject(args, "status");
        WorkbenchManifest manifest = WorkbenchManifest.read(project);
        out.println("Project: " + manifest.projectRoot());
        out.println("Type: " + manifest.projectType());
        out.println("Synchronized: " + manifest.synchronizedAt());
        out.println("Live output: " + manifest.liveOutput());
        out.println("Dependencies: " + manifest.dependencyClasspath().size());
        out.println("Fingerprint: " + manifest.fingerprint());
        return 0;
    }

    private static int ui(String[] args) {
        IsolateArgs parsed = projectCommandArgs(args, "ui");
        System.out.println("The Node renderer is started by the pickleball launcher (pickleball ui " + parsed.project() + ").");
        return 0;
    }

    static int isolate(String[] args, PrintStream out, PrintStream err, boolean interactiveStdin) {
        IsolateArgs parsed = projectCommandArgs(args, "isolate");
        Map<String, String> workerProperties;
        try {
            workerProperties = new java.util.LinkedHashMap<>(tools.dscode.workbench.discover.LastDiscoverSnapshot.workerSystemProperties(
                    parsed.project(), parsed.tags(), parsed.name(), parsed.example(), parsed.runVars(), err, parsed.runId()
            ));
            workerProperties.put("pkb_run_purpose", "workbench-isolate");
        } catch (RuntimeException failure) {
            err.println(failure.getMessage());
            err.println("Workbench CLI isolate failed.");
            return 1;
        }

        boolean once = Boolean.getBoolean("pickleball.workbench.isolate.once");
        if (!once && !interactiveStdin) {
            err.println("Controller isolate holds a paused worker on an interactive TTY.");
            err.println("Maven-exec isolate through PickleballWorkbenchLauncher starts a detached headless CLI session instead.");
            err.println("While testing for yourself, stay headless. Do not open the GUI for your own testing.");
            return 2;
        }
        claimWarm(parsed.project());

        try {
            WorkbenchSynchronizer.syncOverlapped(parsed.project());
            try (WorkbenchLiveSession live = new WorkbenchLiveSession(parsed.project(), workerProperties)) {
                WorkbenchWorkerStatus started = live.start();
                requireInteractiveWorker(started, "isolate");
                out.println("Workbench isolate worker: pid=" + started.pid()
                        + " scenario=" + started.scenarioId());
                printReplayedRunVars(out, workerProperties);
                out.println("Isolate stays one paused scenario. While testing for yourself, stay headless.");
                if (once) {
                    requireCleanStop(live.stop());
                    return 0;
                }
                try {
                    System.in.read();
                } catch (IOException ignored) {
                    // stdin closed; stop the worker
                }
                requireCleanStop(live.stop());
            }
            return 0;
        } catch (RuntimeException failure) {
            err.println("Workbench CLI isolate failed: " + failure.getMessage());
            return 1;
        } finally {
            releaseWarm(parsed.project());
        }
    }


    static int session(String[] args, PrintStream out, PrintStream err) {
        IsolateArgs parsed = projectCommandArgs(args, "session");
        Map<String, String> workerProperties;
        try {
            workerProperties = new LinkedHashMap<>(tools.dscode.workbench.discover.LastDiscoverSnapshot.workerSystemProperties(
                    parsed.project(), parsed.tags(), parsed.name(), parsed.example(), parsed.runVars(), err, parsed.runId()
            ));
        } catch (RuntimeException failure) {
            err.println(failure.getMessage());
            return 1;
        }
        if (parsed.runId() != null && !parsed.runId().isBlank()) {
            workerProperties.put("pkb_run_id", parsed.runId());
        }
        if (parsed.agentId() != null && !parsed.agentId().isBlank()) {
            workerProperties.put("pkb_agent_id", parsed.agentId());
        }
        workerProperties.put("pkb_run_purpose", "workbench-session");
        claimWarm(parsed.project());

        CountDownLatch done = new CountDownLatch(1);
        AtomicBoolean stopping = new AtomicBoolean();
        WorkbenchController controller = null;
        WorkbenchAttachServer server = null;
        try {
            WorkbenchSynchronizer.syncOverlapped(parsed.project());
            controller = new WorkbenchController(parsed.project(), workerProperties);
            WorkbenchController live = controller;
            WorkbenchCallContext.runAs(WorkbenchLeaseHolder.AGENT, () -> {
                live.requestControl("cli-session");
                WorkbenchWorkerStatus started = live.startWorker();
                requireInteractiveWorker(started, "session");
            });
            Runnable stop = () -> {
                if (!stopping.compareAndSet(false, true)) return;
                try {
                    WorkbenchCallContext.runAs(WorkbenchLeaseHolder.AGENT, live::stopWorker);
                } catch (RuntimeException ignored) {
                    // Best-effort worker stop on session shutdown.
                }
                releaseWarm(parsed.project());
                done.countDown();
            };
            Path stateFile = parsed.sessionFile() == null
                    ? WorkbenchAttachServer.cliSessionStateFile(parsed.project())
                    : parsed.sessionFile();
            server = WorkbenchAttachServer.startCliSession(controller, parsed.project(), stop, stateFile);
            Runtime.getRuntime().addShutdownHook(new Thread(stop, "pickleball-workbench-session-shutdown"));
            out.println("Workbench CLI session: pid=" + ProcessHandle.current().pid()
                    + " url=" + server.url());
            out.println("State: " + server.stateFile());
            printReplayedRunVars(out, workerProperties);
            try {
                done.await();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                err.println("Workbench session interrupted.");
                return 1;
            }
            return 0;
        } catch (RuntimeException failure) {
            err.println("Workbench CLI session failed: " + failure.getMessage());
            return 1;
        } finally {
            if (server != null) server.close();
            if (controller != null) controller.close();
            releaseWarm(parsed.project());
        }
    }

    private static void claimWarm(Path project) {
        if (project == null) return;
        WarmProcess.claim(PickleballLocalLayout.workbenchStateRoot(project), ProcessHandle.current().pid());
    }

    private static void releaseWarm(Path project) {
        if (project == null) return;
        WarmProcess.release(PickleballLocalLayout.workbenchStateRoot(project));
    }

    private static void printReplayedRunVars(PrintStream out, Map<String, String> workerProperties) {
        out.println("workspace=" + (workerProperties == null ? null : workerProperties.get("pkb_workspace")));
    }

    static boolean stdinIsInteractiveTty() {
        if (System.console() == null) return false;
        try {
            ProcessBuilder builder = new ProcessBuilder("sh", "-c", "test -t 0");
            builder.redirectInput(ProcessBuilder.Redirect.INHERIT);
            builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
            builder.redirectError(ProcessBuilder.Redirect.DISCARD);
            Process process = builder.start();
            if (!process.waitFor(2, java.util.concurrent.TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return false;
            }
            return process.exitValue() == 0;
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception ignored) {
            return true;
        }
    }

    record IsolateArgs(
            Path project,
            String tags,
            String name,
            String example,
            Path sessionFile,
            String runId,
            String agentId,
            java.util.List<String> runVars
    ) {
    }

    static IsolateArgs projectCommandArgs(String[] args, String command) {
        if (args.length < 2 || args[1].isBlank() || args[1].startsWith("-")) {
            throw new IllegalArgumentException(
                    "error: missing project\nfix: Usage: pickleball-workbench " + command
                            + " <project> [--tags <expr>] [--name <expr>] [--example <rows>]"
                            + " [--runvar key=value]"
                            + " [--session-file <path>] [--run-id <id>] [--agent-id <id>]\n"
            );
        }
        String tags = null;
        String name = null;
        String example = null;
        String sessionFile = null;
        String runId = null;
        String agentId = null;
        java.util.List<String> runVars = new java.util.ArrayList<>();
        boolean absorbName = false;
        boolean absorbExample = false;
        for (int index = 2; index < args.length; index++) {
            String token = args[index];
            if (token.startsWith("--tags=")) {
                tags = token.substring("--tags=".length());
            } else if ("--tags".equals(token) && index + 1 < args.length) {
                tags = args[++index];
            } else if (token.startsWith("--name=")) {
                name = token.substring("--name=".length());
                absorbName = true;
                absorbExample = false;
            } else if ("--name".equals(token) && index + 1 < args.length) {
                name = args[++index];
                absorbName = true;
                absorbExample = false;
            } else if (token.startsWith("--example=")) {
                String value = token.substring("--example=".length());
                example = value.isBlank() ? null : value;
                absorbExample = example != null;
                absorbName = false;
            } else if ("--example".equals(token) && index + 1 < args.length) {
                String value = args[++index];
                example = value == null || value.isBlank() ? null : value;
                absorbExample = example != null;
                absorbName = false;
            } else if (token.startsWith("--runvar=")) {
                String value = token.substring("--runvar=".length()).trim();
                if (value.isBlank() || !value.contains("=")) {
                    throw new IllegalArgumentException("error: --runvar requires key=value.\nfix: Pass --runvar key=value.\n");
                }
                runVars.add(value);
                absorbName = false;
                absorbExample = false;
            } else if ("--runvar".equals(token) && index + 1 < args.length) {
                String value = args[++index];
                if (value == null || value.isBlank() || !value.contains("=")) {
                    throw new IllegalArgumentException("error: --runvar requires key=value.\nfix: Pass --runvar key=value.\n");
                }
                runVars.add(value.trim());
                absorbName = false;
                absorbExample = false;
            } else if (token.startsWith("--session-file=")) {
                sessionFile = token.substring("--session-file=".length());
                absorbName = false;
                absorbExample = false;
            } else if ("--session-file".equals(token) && index + 1 < args.length) {
                sessionFile = args[++index];
                absorbName = false;
                absorbExample = false;
            } else if (token.startsWith("--run-id=")) {
                runId = token.substring("--run-id=".length());
                absorbName = false;
                absorbExample = false;
            } else if ("--run-id".equals(token) && index + 1 < args.length) {
                runId = args[++index];
                absorbName = false;
                absorbExample = false;
            } else if (token.startsWith("--agent-id=") || token.startsWith("--agent=")) {
                agentId = token.substring(token.indexOf('=') + 1);
                absorbName = false;
                absorbExample = false;
            } else if (("--agent-id".equals(token) || "--agent".equals(token)) && index + 1 < args.length) {
                agentId = args[++index];
                absorbName = false;
                absorbExample = false;
            } else if (absorbExample && example != null && !token.startsWith("-")) {
                example = example + " " + token;
            } else if (absorbName && name != null && !token.startsWith("-")) {
                name = name + " " + token;
            }
        }
        return new IsolateArgs(
                Path.of(args[1]),
                tags,
                name,
                example,
                sessionFile == null || sessionFile.isBlank() ? null : Path.of(sessionFile),
                runId == null || runId.isBlank() ? null : runId.trim(),
                agentId == null || agentId.isBlank() ? null : agentId.trim(),
                java.util.List.copyOf(runVars)
        );
    }

    private static int workerCheck(String[] args, PrintStream out) {
        Path project = requiredProject(args, "worker-check");
        try (WorkbenchWorkerManager workers = new WorkbenchWorkerManager(project)) {
            WorkbenchWorkerStatus first = workers.startInteractive();
            requireInteractiveWorker(first, "initial");
            out.println("Worker started: pid=" + first.pid() + " scenario=" + first.scenarioId());

            WorkbenchWorkerStatus second = workers.restartInteractive();
            requireInteractiveWorker(second, "restarted");
            if (first.pid().equals(second.pid())) {
                throw new IllegalStateException("Restart did not create a fresh consumer JVM.");
            }
            out.println("Worker restarted without build: pid=" + second.pid() + " scenario=" + second.scenarioId());

            requireCleanStop(workers.stop());
            out.println("Worker stopped gracefully with exit=0.");
        }
        return 0;
    }

    private static int liveCheck(String[] args, PrintStream out) {
        Path project = requiredProject(args, "live-check");
        try (WorkbenchLiveSession live = new WorkbenchLiveSession(
                project,
                Map.of("pkb_browser", "CHROME_HEADLESS")
        )) {
            WorkbenchWorkerStatus started = live.start();
            requireInteractiveWorker(started, "live");
            out.println("Live worker: pid=" + started.pid() + " scenario=" + started.scenarioId());

            requireSuccess(live.executeStep("CONTROL API TEST STEP"), "consumer Gherkin step");

            requireSuccess(
                    live.mappingPut("OVERRIDE", "workbenchLiveValue", "first"),
                    "initial mapping write"
            );
            requireValue(live.mappingGet("OVERRIDE", "workbenchLiveValue"), "first", "mapping read");
            requireValue(live.mappingResolve("<workbenchLiveValue>"), "first", "mapping resolution");
            requireSuccess(
                    live.executeStep(", ensure \"<workbenchLiveValue>\" equals \"first\""),
                    "mapped Gherkin assertion"
            );

            ControlBridgeServiceCallResult service = live.serviceCall("%health-full-url");
            if (!"SUCCESS".equals(service.status())
                    || service.evidence() == null
                    || !Integer.valueOf(200).equals(service.evidence().statusCode())) {
                throw new IllegalStateException("Live service-call control did not return HTTP 200.");
            }

            requireSuccess(live.executeStep("navigate to: URL.home"), "browser navigation step");
            ControlBridgeBrowserPageResult page = live.browserPage();
            if (!"SUCCESS".equals(page.status())
                    || page.page() == null
                    || page.page().pageSource() == null
                    || !page.page().pageSource().contains("Pickleball Test Lab")) {
                throw new IllegalStateException("Live browser evidence did not contain the consumer home page.");
            }

            requireStepOverrideSuccess(
                    live.compileStepOverride(
                            "workbench-live-generated",
                            "^WORKBENCH LIVE OVERRIDE ([A-Za-z]+)$",
                            overrideSource("first-")
                    ),
                    "first Step Override compilation"
            );
            requireSuccess(
                    live.executeStep("WORKBENCH LIVE OVERRIDE alpha"),
                    "first override-only execution"
            );
            requireValue(
                    live.mappingGet("OVERRIDE", "workbenchStepOverrideValue"),
                    "first-alpha",
                    "first Step Override effect"
            );

            requireStepOverrideSuccess(
                    live.compileStepOverride(
                            "workbench-live-generated",
                            "^WORKBENCH LIVE OVERRIDE ([A-Za-z]+)$",
                            overrideSource("second-")
                    ),
                    "replacement Step Override compilation"
            );
            requireSuccess(
                    live.executeStep("WORKBENCH LIVE OVERRIDE beta"),
                    "replacement override-only execution"
            );
            requireValue(
                    live.mappingGet("OVERRIDE", "workbenchStepOverrideValue"),
                    "second-beta",
                    "replacement Step Override effect"
            );
            if (live.stepOverrides().size() != 1) {
                throw new IllegalStateException("Workbench did not retain exactly one replacement Step Override.");
            }
            if (!live.removeStepOverride("workbench-live-generated")) {
                throw new IllegalStateException("Workbench could not remove the generated Step Override.");
            }
            requireStatus(
                    live.executeStep("WORKBENCH LIVE OVERRIDE gamma"),
                    "FAILED",
                    "override removal fallback"
            );

            requireSuccess(
                    live.mappingPut("OVERRIDE", "workbenchLiveValue", "second"),
                    "second mapping write"
            );
            requireSuccess(
                    live.executeStep(", ensure \"<workbenchLiveValue>\" equals \"second\""),
                    "second mapped Gherkin assertion"
            );

            WorkbenchWorkerStatus after = live.status();
            requireInteractiveWorker(after, "post-operation");
            if (!Objects.equals(started.pid(), after.pid())
                    || !Objects.equals(started.runtimeId(), after.runtimeId())
                    || !Objects.equals(started.scenarioId(), after.scenarioId())) {
                throw new IllegalStateException("Live operations did not remain on one persistent worker context.");
            }

            out.println("Raw Gherkin, mapping, service-call, browser, and Step Override operations reused one worker.");
            out.println("Persistent context: pid=" + after.pid() + " runtime=" + after.runtimeId());

            requireCleanStop(live.stop());
            out.println("Live worker stopped gracefully with exit=0.");
        }
        return 0;
    }

    private static String overrideSource(String prefix) {
        return """
                package tools.dscode.workbench.generated;
                import tools.dscode.control.api.MappingControl;
                import tools.dscode.control.override.StepOverrideContext;
                import tools.dscode.control.override.StepOverrideHandler;

                public final class {{CLASS_NAME}} implements StepOverrideHandler {
                    public Object execute(StepOverrideContext context) {
                        MappingControl.put(
                            "OVERRIDE",
                            "workbenchStepOverrideValue",
                            "%s" + context.captures().getFirst()
                        );
                        return null;
                    }
                }
                """.formatted(prefix);
    }

    private static void requireStepOverrideSuccess(
            ControlBridgeStepOverrideResult result,
            String label
    ) {
        if (result == null || !"SUCCESS".equals(result.status()) || result.override() == null) {
            throw new IllegalStateException(label + " failed" + failureDetail(
                    result == null ? null : result.status(),
                    result == null || result.error() == null ? null : result.error().type(),
                    result == null || result.error() == null ? null : result.error().message()
            ));
        }
    }

    private static void requireSuccess(ControlBridgeCallResult result, String label) {
        requireStatus(result, "SUCCESS", label);
    }

    private static void requireStatus(
            ControlBridgeCallResult result,
            String expectedStatus,
            String label
    ) {
        if (result == null || !expectedStatus.equals(result.status())) {
            throw new IllegalStateException(label + " failed" + failureDetail(
                    result == null ? null : result.status(),
                    result == null || result.error() == null ? null : result.error().type(),
                    result == null || result.error() == null ? null : result.error().message()
            ));
        }
    }

    private static void requireSuccess(ControlBridgeValueResult result, String label) {
        if (result == null || !"SUCCESS".equals(result.status())) {
            throw new IllegalStateException(label + " failed" + failureDetail(
                    result == null ? null : result.status(),
                    result == null || result.error() == null ? null : result.error().type(),
                    result == null || result.error() == null ? null : result.error().message()
            ));
        }
    }

    private static String failureDetail(String status, String type, String message) {
        StringBuilder detail = new StringBuilder(" with status ").append(status == null ? "null" : status);
        if (type != null && !type.isBlank()) detail.append("; ").append(type);
        if (message != null && !message.isBlank()) detail.append(": ").append(message);
        return detail.append('.').toString();
    }

    private static void requireValue(ControlBridgeValueResult result, String expected, String label) {
        requireSuccess(result, label);
        String actual = result.value() == null ? null : result.value().text();
        if (!Objects.equals(expected, actual)) {
            throw new IllegalStateException(label + " expected '" + expected + "' but was '" + actual + "'.");
        }
    }

    private static void requireCleanStop(WorkbenchWorkerStatus stopped) {
        if (stopped.running()) {
            throw new IllegalStateException("Worker remained active after bounded shutdown.");
        }
        if (stopped.exitCode() == null || stopped.exitCode() != 0) {
            throw new IllegalStateException("Anchor worker exited with code " + stopped.exitCode() + ".");
        }
    }

    private static void requireInteractiveWorker(WorkbenchWorkerStatus status, String label) {
        if (!status.running() || !status.paused() || status.pid() == null || status.scenarioId() == null) {
            throw new IllegalStateException("The " + label + " worker did not reach a paused interactive anchor.");
        }
    }

    /** Blank means the full catalog. {@code human} is the only filter. The flag wins over the property and the env. */
    static String mcpTier(String[] args, String property, String env) {
        boolean flagged = false;
        String flaggedValue = "";
        if (args != null) {
            for (int i = 1; i < args.length; i++) {
                String arg = args[i] == null ? "" : args[i];
                String value = null;
                if (arg.startsWith("--tier=")) value = arg.substring("--tier=".length());
                else if ("--tier".equals(arg)) value = i + 1 < args.length ? args[++i] : "";
                if (value != null) {
                    flagged = true;
                    flaggedValue = value.trim();
                }
            }
        }
        String chosen;
        if (flagged) chosen = flaggedValue;
        else if (property != null && !property.isBlank()) chosen = property.trim();
        else if (env != null && !env.isBlank()) chosen = env.trim();
        else chosen = "";
        if (!flagged && (chosen.isEmpty() || "all".equals(chosen))) return "";
        if ("all".equals(chosen)) return "";
        if (VerbTiers.HUMAN.equals(chosen)) return VerbTiers.HUMAN;
        throw new IllegalArgumentException(
                "error: unknown MCP tier " + chosen + ".\n"
                        + "fix: Pass --tier=human or omit --tier. pkb_mcp_tier and PKB_MCP_TIER use the same values.\n"
        );
    }

    static Path mcpProject(String[] args) {
        List<String> positionals = new ArrayList<>();
        if (args != null) {
            for (int i = 1; i < args.length; i++) {
                String arg = args[i] == null ? "" : args[i];
                if (arg.startsWith("--tier=")) continue;
                if ("--tier".equals(arg)) {
                    i++;
                    continue;
                }
                positionals.add(arg);
            }
        }
        if (positionals.size() != 1 || positionals.get(0).isBlank()) {
            throw new IllegalArgumentException(
                    "error: missing project\nfix: Usage: pickleball-workbench mcp <project> [--tier=human]\n"
            );
        }
        return Path.of(positionals.get(0));
    }

    private static Path requiredProject(String[] args, String command) {
        if (args.length != 2 || args[1].isBlank()) {
            throw new IllegalArgumentException(
                    "error: missing project\nfix: Usage: pickleball-workbench " + command + " <project>\n"
            );
        }
        return Path.of(args[1]);
    }

    private static boolean isHelp(String value) {
        return "help".equals(value) || "--help".equals(value) || "-h".equals(value);
    }

    private static boolean isVersion(String value) {
        return "version".equals(value) || "--version".equals(value) || "-V".equals(value);
    }

    private static String implementationVersion() {
        String version = WorkbenchApplication.class.getPackage().getImplementationVersion();
        return version == null || version.isBlank() ? "development" : version;
    }

    private static void printUsage(PrintStream out) {
        out.println("Pickleball Workbench");
        out.println();
        out.println("Usage:");
        out.println("  java -cp <thin-jar>:<resolved-libs> tools.dscode.workbench.WorkbenchApplication sync <project>");
        out.println("  java -cp <thin-jar>:<resolved-libs> tools.dscode.workbench.WorkbenchApplication status <project>");
        out.println("  java -cp <thin-jar>:<resolved-libs> tools.dscode.workbench.WorkbenchApplication worker-check <project>");
        out.println("  java -cp <thin-jar>:<resolved-libs> tools.dscode.workbench.WorkbenchApplication live-check <project>");
        out.println("  java -cp <thin-jar>:<resolved-libs> tools.dscode.workbench.WorkbenchApplication isolate <project> [--tags <expr>] [--name <expr>] [--example <rows>]");
        out.println("  java -cp <thin-jar>:<resolved-libs> tools.dscode.workbench.WorkbenchApplication session <project> [--tags <expr>] [--name <expr>] [--example <rows>] [--session-file <path>] [--run-id <id>] [--agent-id <id>]");
        out.println("  java -cp <thin-jar>:<resolved-libs> tools.dscode.workbench.WorkbenchApplication mcp <project> [--tier=human]");
        out.println("  java -cp <thin-jar>:<resolved-libs> tools.dscode.workbench.WorkbenchApplication ui <project>");
        out.println("  java -cp <thin-jar>:<resolved-libs> tools.dscode.workbench.WorkbenchApplication --version");
        out.println();
        out.println("Agent-facing Discover/hint/export-guidance/confirm run through PickleballWorkbenchLauncher.");
        out.println("sync uses the selected project wrapper and materializes versioned .pickleball/v/<version>/workbench state (legacy .pickleball/workbench when current.json is absent).");
        out.println("worker-check starts, restarts, and gracefully stops direct consumer workers without rebuilding.");
        out.println("live-check exercises raw Gherkin, Step Override, and live runtime operations on one persistent worker.");
        out.println("isolate holds a paused worker from the last Discover snapshot when stdin is an interactive TTY, or when pickleball.workbench.isolate.once is set.");
        out.println("session is the headless long-lived CLI controller: sync, start the Discover-snapshot worker, and serve 127.0.0.1 HTTP plus the same session commands the window uses. State is .pickleball/v/<version>/workbench/cli-session.json when current.json is complete, unless --session-file names that run's own session file. --run-id and --agent-id are copied onto the worker as pkb_run_id and pkb_agent_id. Two headless sessions do not share one session file.");
        out.println("Consumer agents start session through PickleballWorkbenchLauncher isolate/session-start (detached) when testing for themselves. Do not open the GUI for your own testing. Open it with open-window --run-id to show a person a run you already have. That does not start a second test. Close it with close-window when you are done showing it. While testing for yourself, stay headless. When a window is already open, only one agent drives the live run. Other agents stay headless or attach read-only.");
        out.println("mcp serves the same Workbench services over protocol-only stdio; optional host wiring, not an agent setup step. --tier=human lists only human-tier tools. Omit --tier for the full catalog. pkb_mcp_tier and PKB_MCP_TIER do the same when the flag is absent.");
        out.println("ui does not open a window. pickleball ui starts the Node renderer in the pickleball JVM. This controller process does not spawn Node and does not launch Swing.");
    }
}
