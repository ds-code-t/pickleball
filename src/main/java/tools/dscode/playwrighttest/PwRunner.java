package tools.dscode.playwrighttest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import tools.dscode.launcher.WorkbenchUiPackager;
import tools.dscode.store.StoreNestedSteps;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Runs the real Playwright Test CLI ({@code @playwright/test/cli.js test}) with the driver-bundle Node and the
 * shipped packages, adds the pickleball reporter with {@code --add-reporter} so the project's own reporters stay,
 * reads the reporter events while it runs, and maps the result to one parent step status. It never runs npm, never
 * uses npx or a PATH Node, and never downloads a browser ({@code PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1}).
 */
public final class PwRunner {
    public static final String TIMEOUT_PROPERTY = "pkb_playwright_timeout";
    public static final String GRACE_PROPERTY = "pkb_playwright_timeout_grace";
    public static final long DEFAULT_TIMEOUT_MS = 2 * 60 * 60 * 1000L;
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS").withZone(ZoneOffset.UTC);

    private PwRunner() {
    }

    /** How the run is attached to pickleball. {@code cap} is the parent step's time limit, or null outside a step. */
    public record Context(Path project, String cdpEndpoint, boolean browserOwned, PwBridge.Executor bridge,
                          StoreNestedSteps store, Map<String, String> env, StepCap cap) {
        public Context(Path project, String cdpEndpoint, boolean browserOwned, PwBridge.Executor bridge,
                       StoreNestedSteps store, Map<String, String> env) {
            this(project, cdpEndpoint, browserOwned, bridge, store, env, null);
        }
    }

    /**
     * The pickleball step's own time limit: {@code pkb_stepMaxTime}, or a shorter {@code timeout_seconds} on the
     * step. The runner is stopped at this limit, so it never runs on under a step that already failed.
     */
    public record StepCap(Duration limit, Instant started, String name) {
        /** The tighter of the two limits, or null when neither applies. A negative limit is unlimited. */
        static StepCap of(Duration runWide, Duration ownStep, Instant started) {
            boolean wide = runWide != null && !runWide.isNegative();
            boolean own = ownStep != null && !ownStep.isNegative();
            if (own && (!wide || ownStep.compareTo(runWide) < 0)) return new StepCap(ownStep, started, "timeout_seconds");
            return wide ? new StepCap(runWide, started, "pkb_stepMaxTime") : null;
        }

        long endsAt() {
            return started.toEpochMilli() + Math.min(limit.toMillis(), Long.MAX_VALUE / 4);
        }

        String label() {
            long millis = limit.toMillis();
            String text = millis % 1000 != 0 ? millis + "ms" : millis % 60_000 != 0 ? millis / 1000 + "s" : millis / 60_000 + "m";
            return name + " (" + text + ")";
        }

        String overBudgetError(long needed, long remaining, String what) {
            return "error: playwright test needs up to " + needed + " ms (its Playwright timeout), more than the "
                    + Math.max(0, remaining) + " ms left of " + label() + " for this step; " + what;
        }

        String reachedError() {
            return "error: the playwright test run reached the pickleball step cap " + label() + " and was stopped";
        }

        String fix() {
            String raise = "pkb_stepMaxTime".equals(name) ? name : name + " (and pkb_stepMaxTime if it is lower)";
            return "fix: raise " + raise + " above the Playwright timeout, or lower the Playwright timeout or globalTimeout, "
                    + "or select fewer tests";
        }
    }

    public record Result(PwRunState.Outcome outcome, PwRunState state, int exitCode, Path runDir, Path log,
                         List<String> artifacts, List<String> notes, List<String> command) {
        public String status() {
            return outcome.status();
        }
    }

    public static Result run(PwOptions options, Context context) {
        Path project = context.project().toAbsolutePath().normalize();
        PwPackages.Located packages = PwPackages.locate();
        Path node = PwPackages.node();
        Path cli = projectCli(project, packages);
        List<String> notes = new ArrayList<>();
        String endpoint = context.cdpEndpoint() == null || context.cdpEndpoint().isBlank() ? null : context.cdpEndpoint().trim();
        if (endpoint != null) {
            if (options.workers != null && options.workers != 1) notes.add("workers=" + options.workers + " replaced by 1: the pickleball browser is shared");
            options.workers = 1;
            if (options.shard != null) notes.add("shard " + options.shard + " dropped: the pickleball browser is shared");
            options.shard = null;
        } else if (options.workers == null) {
            Integer parallel = parallel();
            if (parallel != null) {
                options.workers = parallel;
                notes.add("workers=" + parallel + " from pkb_parallel (Playwright process workers)");
            }
        }
        String runKey = context.store() != null ? context.store().runId() + "-" + STAMP.format(Instant.now()) : STAMP.format(Instant.now());
        Path runDir = project.resolve(".pickleball").resolve("playwright-test").resolve(sanitize(runKey));
        Path events = runDir.resolve("events.jsonl");
        Path log = runDir.resolve("runner.log");
        try {
            Files.createDirectories(runDir);
            Files.deleteIfExists(events);
            Files.createFile(events);
        } catch (IOException failure) {
            throw new IllegalStateException("error: could not create " + runDir + ": " + failure.getMessage()
                    + "\nfix: make the project's .pickleball folder writable", failure);
        }
        String userNodeOptions = System.getenv("NODE_OPTIONS");
        if (userNodeOptions != null && !userNodeOptions.isBlank()) {
            notes.add("NODE_OPTIONS from the environment is not passed to the Playwright runner");
        }
        List<String> command = new ArrayList<>();
        command.add(node.toString());
        command.add(cli.toString());
        command.add("test");
        command.addAll(options.arguments());
        command.add("--add-reporter=" + packages.reporter());
        PwRunState state = new PwRunState();
        PwRecorder recorder = new PwRecorder(context.store(), project, runDir, options.verbose, state,
                context.store() == null ? runKey : context.store().stepExecId());
        long started = System.currentTimeMillis();
        long configured = longSetting(TIMEOUT_PROPERTY, DEFAULT_TIMEOUT_MS);
        long grace = longSetting(GRACE_PROPERTY, 60_000L);
        long known = options.globalTimeoutMs != null && options.globalTimeoutMs > 0 ? options.globalTimeoutMs
                : options.timeoutMs != null && options.timeoutMs > 0 ? options.timeoutMs * ((options.retries == null ? 0 : options.retries) + 1L) : 0;
        long allowed = Math.max(configured, known + grace);
        if (allowed > configured) notes.add("parent timeout raised to " + allowed + " ms so it exceeds the Playwright timeouts");
        StepCap cap = context.cap();
        // Stop just short of the cap, so this run reports why before the step watchdog does.
        long capDeadline = cap == null ? Long.MAX_VALUE
                : cap.endsAt() - Math.min(500L, Math.max(0, cap.endsAt() - started) / 20);
        if (cap != null) {
            long remaining = cap.endsAt() - started;
            long global = options.globalTimeoutMs == null ? 0 : options.globalTimeoutMs;
            if (remaining <= 0 || global > remaining) {
                String error = global > remaining
                        ? cap.overBudgetError(global, remaining, "it failed before the runner started")
                        : "error: no time is left of " + cap.label() + " for this step; it failed before the runner started";
                return refused(error, cap.fix(), state, runDir, log, command, notes);
            }
        }
        long deadline = Math.min(started + allowed, capDeadline);
        long overBudget = 0;
        long overBudgetRemaining = 0;
        boolean timedOut = false;
        int exit;
        Map<String, String> builderEnv;
        PwBridge bridge = null;
        try {
            if (context.bridge() != null) bridge = PwBridge.start(configured);
            ProcessBuilder builder = new ProcessBuilder(command);
            builder.directory(project.toFile());
            environment(builder.environment(), packages, cli, events, runDir, options, endpoint, context, bridge);
            builder.redirectErrorStream(true);
            builder.redirectOutput(log.toFile());
            if (context.store() != null) context.store().log(null, "playwright", "run " + String.join(" ", options.arguments()));
            builderEnv = builder.environment();
            Process process = builder.start();
            long offset = 0;
            ByteArrayOutputStream partial = new ByteArrayOutputStream();
            boolean budgetSet = false;
            while (true) {
                offset = drain(events, offset, partial, state, recorder);
                if (!budgetSet && state.begun) {
                    budgetSet = true;
                    long playwright = budget(state, options);
                    long remaining = cap == null ? Long.MAX_VALUE : cap.endsAt() - System.currentTimeMillis();
                    if (playwright > remaining && !state.tests.isEmpty() && bounded(state, options)) {
                        overBudget = playwright;
                        overBudgetRemaining = remaining;
                        kill(process);
                        break;
                    }
                    long raised = Math.min(started + playwright + grace, capDeadline);
                    if (raised > deadline) {
                        deadline = raised;
                        notes.add("parent timeout raised to " + (raised - started) + " ms so it exceeds the Playwright timeouts");
                    }
                }
                if (!process.isAlive()) break;
                if (System.currentTimeMillis() > deadline) {
                    timedOut = true;
                    kill(process);
                    break;
                }
                if (bridge != null) bridge.serveOne(context.bridge(), 50);
                else Thread.sleep(50);
            }
            process.waitFor();
            exit = process.exitValue();
            drain(events, offset, partial, state, recorder);
            if (partial.size() > 0) feed(partial.toString(StandardCharsets.UTF_8), state, recorder);
        } catch (IOException failure) {
            throw new IllegalStateException("error: could not start playwright test: " + failure.getMessage()
                    + "\nfix: check that the driver-bundle Node at " + node + " can run", failure);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("error: the playwright test run was interrupted\nfix: run the step again", interrupted);
        } finally {
            if (bridge != null) bridge.close();
        }
        if (!state.begun) state.appendStderr(tail(log));
        PwRunState.Outcome outcome = state.decide(exit, timedOut, deadline - started, options.failOnFlaky, options.passWithNoTests);
        if (overBudget > 0) {
            outcome = outcome.failedWith(cap.overBudgetError(overBudget, overBudgetRemaining, "the runner was stopped"), cap.fix());
        } else if (timedOut && deadline == capDeadline) {
            outcome = outcome.failedWith(cap.reachedError(), cap.fix());
        }
        List<String> artifacts = new ArrayList<>(recorder.artifacts());
        Path report = htmlReport(state, project, builderEnv, started);
        String html = report == null ? null : recorder.recorded(keepReport(report, runDir, notes));
        if (html != null) {
            artifacts.add(html);
            if (context.store() != null) context.store().artifact(null, "playwright-html", html);
        }
        String logPath = recorder.recorded(log);
        if (context.store() != null) {
            context.store().artifact(null, "log", logPath);
            context.store().log(null, "playwright", "run " + outcome.status() + " tests=" + outcome.total() + " passed=" + outcome.passed()
                    + " failed=" + outcome.failed() + " skipped=" + outcome.skipped() + " flaky=" + outcome.flaky());
            for (String note : notes) context.store().log(null, "playwright", note);
        }
        writeSummary(runDir, outcome, exit, command, notes, artifacts, state);
        return new Result(outcome, state, exit, runDir, log, artifacts, notes, command);
    }

    /** A run that failed before the runner was launched. */
    private static Result refused(String error, String fix, PwRunState state, Path runDir, Path log,
                                  List<String> command, List<String> notes) {
        PwRunState.Outcome outcome = new PwRunState.Outcome("FAILED", 0, 0, 0, 0, 0, 0, error, fix);
        try {
            Files.writeString(log, error + "\n" + fix + "\n", StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            // The step failure still carries the error and the fix.
        }
        writeSummary(runDir, outcome, -1, command, notes, List.of(), state);
        return new Result(outcome, state, -1, runDir, log, List.of(), notes, command);
    }

    /** False when Playwright sets no limit (timeout 0 and no globalTimeout), so there is no budget to compare. */
    private static boolean bounded(PwRunState state, PwOptions options) {
        if (options.globalTimeoutMs != null && options.globalTimeoutMs > 0 || state.globalTimeout > 0) return true;
        if (options.timeoutMs != null) return options.timeoutMs > 0;
        return state.maxTestTimeout > 0;
    }

    /** The project's own {@code @playwright/test} when it is the pinned version, else the shipped one. */
    static Path projectCli(Path project, PwPackages.Located packages) {
        Path local = project.resolve("node_modules").resolve("@playwright").resolve("test");
        Path manifest = local.resolve("package.json");
        if (!Files.isRegularFile(manifest)) return packages.cli();
        String version;
        try {
            version = JSON.readTree(Files.readString(manifest, StandardCharsets.UTF_8)).path("version").asText("");
        } catch (IOException failure) {
            version = "";
        }
        if (!WorkbenchUiPackager.PLAYWRIGHT_VERSION.equals(version)) {
            throw new IllegalStateException("error: this project has its own node_modules/@playwright/test " + version
                    + " and pickleball runs " + WorkbenchUiPackager.PLAYWRIGHT_VERSION + "; two versions cannot load in one run\n"
                    + "fix: pin @playwright/test to " + WorkbenchUiPackager.PLAYWRIGHT_VERSION
                    + " in the project, or remove it from node_modules (pickleball ships it)");
        }
        return local.resolve("cli.js");
    }

    static void environment(Map<String, String> env, PwPackages.Located packages, Path cli, Path events, Path runDir,
                            PwOptions options, String endpoint, Context context, PwBridge bridge) throws IOException {
        env.put("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1");
        env.put("PLAYWRIGHT_HTML_OPEN", "never");
        env.remove("NO_COLOR");
        env.put("FORCE_COLOR", "0");
        env.put("PKB_PW_ROOT", packages.root().toString());
        env.put("PKB_PW_EVENTS", events.toString());
        env.put("PKB_PW_ATTACH", runDir.resolve("bodies").toString());
        env.put("PKB_PW_TEST_MODULE", cli.getParent().toString());
        String nodePath = env.getOrDefault("NODE_PATH", "");
        env.put("NODE_PATH", nodePath.isBlank() ? packages.modules().toString()
                : packages.modules() + java.io.File.pathSeparator + nodePath);
        Path vars = runDir.resolve("vars.json");
        ObjectNode json = JSON.createObjectNode();
        options.vars.forEach(json::put);
        Files.writeString(vars, json.toString(), StandardCharsets.UTF_8);
        env.put("PKB_VARS_FILE", vars.toString());
        env.remove("PKB_VARS");
        if (endpoint != null) {
            env.put("PKB_CDP_ENDPOINT", endpoint);
            env.put("PKB_BROWSER_OWNED", context.browserOwned() ? "1" : "0");
        } else {
            env.remove("PKB_CDP_ENDPOINT");
            env.remove("PKB_BROWSER_OWNED");
        }
        if (bridge != null) {
            env.put("PKB_BRIDGE_URL", bridge.url());
            env.put("PKB_BRIDGE_TOKEN", bridge.token());
        }
        if (context.env() != null) env.putAll(context.env());
        // The runner's NODE_OPTIONS is pickleball's alone: the hook that resolves the shipped packages. Playwright's
        // workers need it. The user's NODE_OPTIONS is neither passed on nor added to.
        env.put("NODE_OPTIONS", "--import=" + packages.hook().toUri());
    }

    private static long drain(Path events, long offset, ByteArrayOutputStream partial, PwRunState state, PwRecorder recorder)
            throws IOException {
        long size = Files.size(events);
        if (size <= offset) return offset;
        byte[] bytes;
        try (RandomAccessFile file = new RandomAccessFile(events.toFile(), "r")) {
            file.seek(offset);
            bytes = new byte[(int) Math.min(Integer.MAX_VALUE - 16, size - offset)];
            file.readFully(bytes);
        }
        int start = 0;
        for (int i = 0; i < bytes.length; i++) {
            if (bytes[i] != '\n') continue;
            partial.write(bytes, start, i - start);
            feed(partial.toString(StandardCharsets.UTF_8), state, recorder);
            partial.reset();
            start = i + 1;
        }
        partial.write(bytes, start, bytes.length - start);
        return offset + bytes.length;
    }

    private static void feed(String line, PwRunState state, PwRecorder recorder) {
        JsonNode event = state.accept(line);
        if (event != null) recorder.accept(event);
    }

    static long budget(PwRunState state, PwOptions options) {
        if (options.globalTimeoutMs != null && options.globalTimeoutMs > 0) return options.globalTimeoutMs;
        if (state.globalTimeout > 0) return state.globalTimeout;
        long perTest = options.timeoutMs != null && options.timeoutMs > 0 ? options.timeoutMs
                : (state.maxTestTimeout <= 0 ? 30_000 : state.maxTestTimeout);
        int retries = options.retries != null ? options.retries : state.maxRetries;
        int workers = Math.max(1, state.workers);
        long rounds = Math.max(1, (state.tests.size() + workers - 1) / workers);
        return perTest * (retries + 1L) * rounds;
    }

    private static void kill(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
        try {
            process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * The {@code index.html} this run's HTML reporter wrote, or null. The folder follows Playwright's own rule:
     * {@code PLAYWRIGHT_HTML_OUTPUT_DIR} or {@code PLAYWRIGHT_HTML_REPORT} (from the working directory), else the
     * reporter's {@code outputFolder} (from the config folder), else {@code playwright-report} beside the nearest
     * {@code package.json} at or above the config folder, else in the working directory.
     */
    static Path htmlReport(PwRunState state, Path project, Map<String, String> env, long started) {
        try {
            String configured = null;
            for (String[] reporter : state.reporters) {
                if ("html".equals(reporter[0])) configured = reporter[1];
            }
            if (configured == null) return null;
            Path configDir = state.configFile == null || state.configFile.isBlank()
                    ? project : Path.of(state.configFile).getParent();
            Path folder = null;
            for (String key : List.of("PLAYWRIGHT_HTML_OUTPUT_DIR", "PLAYWRIGHT_HTML_REPORT")) {
                String value = env.get(key);
                if (folder == null && value != null && !value.isEmpty()) folder = project.resolve(value);
            }
            if (folder == null && !configured.isBlank()) folder = configDir.resolve(configured);
            if (folder == null) {
                Path base = configDir;
                while (base != null && !Files.exists(base.resolve("package.json"))) base = base.getParent();
                folder = (base == null ? project : base).resolve("playwright-report");
            }
            Path index = folder.resolve("index.html").toAbsolutePath().normalize();
            if (!Files.isRegularFile(index) || Files.getLastModifiedTime(index).toMillis() + 2000 < started) return null;
            return index;
        } catch (IOException | RuntimeException failure) {
            return null;
        }
    }

    /**
     * Copies the report folder under the run folder, because the next run replaces the original. Returns the copied
     * {@code index.html}, or the original when the folder holds the run folder or the copy fails.
     */
    private static Path keepReport(Path index, Path runDir, List<String> notes) {
        Path source = index.getParent();
        if (runDir.startsWith(source)) return index;
        Path target = runDir.resolve("playwright-report");
        try (var walk = Files.walk(source)) {
            for (Path from : walk.toList()) {
                Path to = target.resolve(source.relativize(from));
                if (Files.isDirectory(from)) Files.createDirectories(to);
                else Files.copy(from, to, StandardCopyOption.REPLACE_EXISTING);
            }
            return target.resolve("index.html");
        } catch (IOException failure) {
            notes.add("the HTML report was not copied into the run folder: " + failure.getMessage());
            return index;
        }
    }

    private static void writeSummary(Path runDir, PwRunState.Outcome outcome, int exit, List<String> command,
                                     List<String> notes, List<String> artifacts, PwRunState state) {
        try {
            ObjectNode summary = JSON.createObjectNode();
            summary.put("status", outcome.status());
            summary.put("exitCode", exit);
            summary.put("total", outcome.total());
            summary.put("passed", outcome.passed());
            summary.put("failed", outcome.failed());
            summary.put("skipped", outcome.skipped());
            summary.put("flaky", outcome.flaky());
            summary.put("playwright", state.version());
            if (!outcome.error().isBlank()) summary.put("error", outcome.error());
            if (!outcome.fix().isBlank()) summary.put("fix", outcome.fix());
            summary.set("arguments", JSON.valueToTree(command.subList(2, command.size())));
            summary.set("notes", JSON.valueToTree(notes));
            summary.set("artifacts", JSON.valueToTree(artifacts));
            Files.writeString(runDir.resolve("summary.json"), summary.toPrettyString(), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException ignored) {
        }
    }

    private static String tail(Path log) {
        try {
            String text = Files.readString(log, StandardCharsets.UTF_8);
            return text.length() > 4000 ? text.substring(text.length() - 4000) : text;
        } catch (IOException | RuntimeException failure) {
            return "";
        }
    }

    static Integer parallel() {
        String value = PwPackages.setting("pkb_parallel");
        if (value == null) {
            try {
                Object resolved = tools.dscode.common.variables.RunVars.resolveFromVarsOrDefault("pkb_parallel", null);
                value = resolved == null ? null : String.valueOf(resolved).trim();
            } catch (RuntimeException | LinkageError ignored) {
                value = null;
            }
        }
        if (value == null || !value.matches("\\d+")) return null;
        int parallel = Integer.parseInt(value);
        return parallel > 0 ? parallel : null;
    }

    static long longSetting(String key, long fallback) {
        String value = PwPackages.setting(key);
        if (value == null || !value.matches("\\d+")) return fallback;
        return Long.parseLong(value);
    }

    private static String sanitize(String text) {
        return text.replaceAll("[^A-Za-z0-9._-]+", "_");
    }
}
