package tools.dscode.store;

import tools.dscode.common.reporting.diagnostic.ConsumerMavenTestRunner;
import tools.dscode.engine.runtime.WarmFlags;
import tools.dscode.engine.runtime.WarmProcessFile;
import tools.dscode.launcher.SpineCli;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/**
 * Fast path for {@code store run}. A warm JVM holds the cached classpath and
 * executes with the same engine as a normal run, with {@code pkb_store=true}
 * so feature bytes come from the database. Java glue is fingerprinted by size
 * and modification time. An incremental {@code JavaCompiler} compile keeps the
 * worker and rewrites its fingerprint so the next scenario reloads the class.
 * A wrapper compile or a rebuild stops that worker.
 */
public final class StoreRun {
    public static final String CACHE = "classpath.cache";
    public static final String FINGERPRINT = "glue.fingerprint";
    public static final String WARM = "warm.txt";
    static final String CLASSES_STAMP = "classes.stamp";

    private StoreRun() {
    }

    public record Plan(String fingerprint, boolean compile, boolean restart, List<String> compileCommand) {
        public Plan {
            compileCommand = compileCommand == null ? List.of() : List.copyOf(compileCommand);
        }

        public String line() {
            return "fingerprint=" + fingerprint + " compile=" + compile + " restart=" + restart;
        }
    }

    public record Outcome(int exit, String out, String err, boolean reused, long millis, Plan plan) {
    }

    public static Plan plan(Path project) throws java.io.IOException {
        Path root = root(project);
        String fingerprint = glueFingerprint(root);
        String saved = readIfExists(state(root).resolve(FINGERPRINT));
        boolean compile = saved == null || !diskPart(saved).equals(diskPart(fingerprint));
        boolean alive = workerAlive(root, fingerprint);
        return new Plan(fingerprint, compile, compile || !alive, compileCommand(root));
    }

    public static Outcome execute(Path project, List<String> dashD, boolean dryRun) throws Exception {
        Path root = root(project);
        long started = System.nanoTime();
        Plan plan = plan(root);
        if (dryRun) {
            return new Outcome(0, "dry-run " + plan.line() + "\n", "", false, elapsed(started), plan);
        }
        if (plan.compile()) {
            GlueCompile compiled = compileGlue(root);
            if (compiled.command().isEmpty()) {
                return new Outcome(1, "", "error: glue changed and this project has no mvnw or gradlew\n"
                        + "fix: compile the tests, then run store run again\n", false, elapsed(started), plan);
            }
            if (compiled.exit() != 0) {
                return new Outcome(compiled.exit(), "", "error: glue compile failed\nfix: run the project wrapper and read its log\n",
                        false, elapsed(started), plan);
            }
            Files.createDirectories(state(root));
            String fingerprint = glueFingerprint(root);
            Files.writeString(state(root).resolve(FINGERPRINT), fingerprint, StandardCharsets.UTF_8);
            StoreLog.log(root, "run", "compile", "tool=" + compiled.tool() + " detail=" + oneLine(compiled.detail()));
            if (!compiled.rebuild() && "JavaCompiler".equals(compiled.tool())) retargetWarm(root, fingerprint);
            else stop(root);
            plan = plan(root);
        } else {
            Files.createDirectories(state(root));
            Files.writeString(state(root).resolve(FINGERPRINT), plan.fingerprint(), StandardCharsets.UTF_8);
        }
        if (dbPart(plan.fingerprint()).length() > 0 && (plan.restart() || !Files.isDirectory(classesDir(root)))) {
            try {
                StoreGlueCompiler.compile(root);
            } catch (IllegalStateException failure) {
                String message = failure.getMessage() == null ? "" : failure.getMessage();
                if (message.contains("rebuild")) {
                    List<String> command = compileCommand(root);
                    if (command.isEmpty()) {
                        return new Outcome(1, "", "error: glue changed and this project has no mvnw or gradlew\n"
                                + "fix: compile the tests, then run store run again\n", false, elapsed(started), plan);
                    }
                    GlueCompile rebuilt = rebuildAndRestart(root, new StoreGlueCompiler.IncrementalDecision(
                            "wrapper", command, true, message));
                    if (rebuilt.exit() != 0) {
                        String err = rebuilt.detail().contains("fix:")
                                ? rebuilt.detail() + (rebuilt.detail().endsWith("\n") ? "" : "\n")
                                : "error: glue compile failed\nfix: run the project wrapper and read its log\n";
                        return new Outcome(rebuilt.exit(), "", err, false, elapsed(started), plan);
                    }
                } else {
                    return new Outcome(1, "", message + "\n", false, elapsed(started), plan);
                }
            } catch (Exception failure) {
                return new Outcome(1, "", "error: glue compile failed\nfix: store glue compile\n", false, elapsed(started), plan);
            }
            String updated = glueFingerprint(root);
            Files.writeString(state(root).resolve(FINGERPRINT), updated, StandardCharsets.UTF_8);
            if (!updated.equals(plan.fingerprint())) stop(root);
            plan = new Plan(updated, false, true, plan.compileCommand());
        }
        if (!refreshClasspath(root)) {
            return new Outcome(1, "",
                    "error: Store run has no classpath cache\n"
                            + "fix: run the project wrapper once so the Workbench classpath cache exists, or set pkb_store_run_classpath\n",
                    false, elapsed(started), plan);
        }
        boolean reused = workerAlive(root, Files.readString(state(root).resolve(FINGERPRINT)).trim());
        if (!reused) startWorker(root);
        List<String> properties = StoreLaunch.runProperties(coldUnlessSpine(root, dashD));
        String response = send(root, runRequest(root, properties), Duration.ofMinutes(10));
        int exit = exitCode(response);
        String body = body(response);
        String err = exit != 0 && body.isBlank() ? workerSilence(root, response) : "";
        StoreLog.log(root, "run", "worker", (reused ? "reused " : "started ") + "exit=" + exit);
        return new Outcome(exit, body, err, reused, elapsed(started), plan);
    }

    /** Keeps a live worker and records the fingerprint the next run will match. */
    private static void retargetWarm(Path root, String fingerprint) {
        Path file = state(root).resolve(WARM);
        if (!Files.isRegularFile(file)) return;
        try {
            Warm warm = readWarm(file);
            if (ProcessHandle.of(warm.pid()).isEmpty()) return;
            Files.writeString(file,
                    warm.pid() + "\n" + warm.port() + "\n" + fingerprint + "\n",
                    StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            // A warm file that cannot be read starts a new worker.
        }
    }

    private static String oneLine(String detail) {
        if (detail == null || detail.isEmpty()) return "";
        return detail.replace('\r', ' ').replace('\n', ' ').trim();
    }

    public static void stop(Path project) {
        Path root = root(project);
        Path file = state(root).resolve(WARM);
        if (!Files.isRegularFile(file)) return;
        try {
            Warm warm = readWarm(file);
            boolean asked = false;
            try {
                send(root, "STOP\n", Duration.ofSeconds(3));
                asked = true;
            } catch (Exception ignored) {
                // The process may already be gone.
            }
            boolean graceful = asked;
            // Wait for the exit: on Windows a live worker still locks its logs and the project directory.
            ProcessHandle.of(warm.pid()).ifPresent(handle -> {
                if (handle.pid() == ProcessHandle.current().pid()) return;
                if (graceful && awaitExit(handle, 5_000)) return;
                terminate(handle, 10_000);
            });
        } catch (Exception ignored) {
            // Stopping a missing worker is not a run failure.
        }
        try {
            Files.deleteIfExists(file);
        } catch (Exception ignored) {
            // The next start overwrites it.
        }
    }

    public static String glueFingerprint(Path project) throws java.io.IOException {
        Path root = root(project);
        String disk = diskFingerprint(root);
        String database = dbFingerprint(root);
        if (database.isEmpty()) return disk;
        return disk + "+" + database;
    }

    private static String diskFingerprint(Path root) throws java.io.IOException {
        MessageDigest digest = sha256();
        stamp(digest, root, List.of("src/main/java", "src/test/java"), ".java");
        stamp(digest, root, List.of(
                "target/classes",
                "target/test-classes",
                "build/classes/java/main",
                "build/classes/java/test"
        ), ".class");
        return HexFormat.of().formatHex(digest.digest());
    }

    private static String dbFingerprint(Path root) {
        if (!StorePaths.ready(root)) return "";
        try (StoreDatabase database = StoreDatabase.open(root);
             var statement = database.connection().createStatement();
             var rows = statement.executeQuery(
                     "SELECT path, content_hash FROM files WHERE db_edited = 1 AND path LIKE '%.java' ORDER BY path")) {
            MessageDigest digest = sha256();
            boolean any = false;
            while (rows.next()) {
                any = true;
                digest.update(rows.getString(1).getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
                String hash = rows.getString(2);
                digest.update((hash == null ? "" : hash).getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 1);
            }
            return any ? HexFormat.of().formatHex(digest.digest()) : "";
        } catch (Exception failure) {
            return "";
        }
    }

    public static Path workerDirectory(Path project) {
        return state(root(project));
    }

    /** Classpath a cold subprocess uses. The wrapper cache, or `pkb_store_run_classpath`. */
    public static String wrapperClasspath(Path project) throws java.io.IOException {
        return String.join(java.io.File.pathSeparator, classpathEntries(project, false));
    }

    static List<String> classpathEntries(Path project, boolean prependClasses) throws java.io.IOException {
        Path root = root(project);
        List<String> entries = new ArrayList<>();
        String override = System.getProperty("pkb_store_run_classpath");
        if (override != null && !override.isBlank()) {
            for (String part : override.split(java.io.File.pathSeparator)) {
                if (!part.isBlank()) entries.add(part);
            }
        }
        if (entries.isEmpty()) {
            Path workbench = tools.dscode.control.protocol.PickleballLocalLayout.workbenchStateRoot(root).resolve(CACHE);
            if (Files.isRegularFile(workbench)) {
                String text = Files.readString(workbench, StandardCharsets.UTF_8).trim();
                if (text.startsWith("\"") && text.endsWith("\"") && text.length() >= 2) {
                    text = text.substring(1, text.length() - 1);
                }
                for (String part : text.split(java.io.File.pathSeparator)) {
                    if (!part.isBlank()) entries.add(part);
                }
            }
        }
        if (prependClasses && Files.isDirectory(classesDir(root))) {
            entries.add(0, classesDir(root).toAbsolutePath().normalize().toString());
        }
        return entries;
    }

    static String writeClasspath(Path project) throws java.io.IOException {
        Path root = root(project);
        String body = classpathBody(root);
        if (body == null) return null;
        Path file = state(root).resolve(CACHE);
        Files.createDirectories(file.getParent());
        Files.writeString(file, body, StandardCharsets.UTF_8);
        return body;
    }

    /**
     * Rewrites {@code classpath.cache} when the text or the classes directory
     * changes, and stops the worker so the next start loads that classpath.
     * A cache written by a caller is kept when this process cannot build one.
     */
    private static boolean refreshClasspath(Path root) throws java.io.IOException {
        Path cache = state(root).resolve(CACHE);
        Path stampFile = state(root).resolve(CLASSES_STAMP);
        String stamp = classesStamp(classesDir(root));
        String previousStamp = Files.isRegularFile(stampFile) ? Files.readString(stampFile).trim() : "";
        boolean stampChanged = !stamp.equals(previousStamp);
        String body = classpathBody(root);
        if (body == null) {
            if (!Files.isRegularFile(cache)) return false;
            if (stampChanged) {
                Files.writeString(stampFile, stamp + "\n", StandardCharsets.UTF_8);
                stop(root);
            }
            return true;
        }
        String previous = Files.isRegularFile(cache) ? Files.readString(cache) : "";
        if (!previous.equals(body) || stampChanged) {
            Files.createDirectories(cache.getParent());
            Files.writeString(cache, body, StandardCharsets.UTF_8);
            Files.writeString(stampFile, stamp + "\n", StandardCharsets.UTF_8);
            stop(root);
        }
        return true;
    }

    private static String classpathBody(Path root) throws java.io.IOException {
        List<String> runtime = classpathEntries(root, false);
        if (runtime.isEmpty()) return null;
        List<String> entries = classpathEntries(root, true);
        String joined = String.join(java.io.File.pathSeparator, entries);
        if (joined.indexOf(' ') >= 0) joined = "\"" + joined + "\"";
        return joined + "\n";
    }

    private static String classesStamp(Path classes) throws java.io.IOException {
        if (!Files.isDirectory(classes)) return "absent";
        MessageDigest digest = sha256();
        boolean any = false;
        try (var walk = Files.walk(classes)) {
            List<Path> files = walk.filter(Files::isRegularFile)
                    .filter(file -> file.getFileName().toString().endsWith(".class"))
                    .sorted()
                    .toList();
            for (Path file : files) {
                any = true;
                String key = classes.relativize(file).toString().replace('\\', '/');
                digest.update(key.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
                digest.update(Long.toString(Files.size(file)).getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
                digest.update(Long.toString(Files.getLastModifiedTime(file).toMillis()).getBytes(StandardCharsets.UTF_8));
            }
        }
        if (!any) return "empty";
        return HexFormat.of().formatHex(digest.digest());
    }

    /**
     * Compiles changed glue. {@code StoreRun.execute} calls this when the fingerprint changes.
     * When {@code pkb_warm=on} and the spine warm JVM is alive, only files whose source hash changed
     * are compiled with {@code javax.tools.JavaCompiler} into {@code .pickleball/spine/classes}, and the
     * warm loader is reloaded. A missing-symbol diagnostic stops that warm JVM, runs the project wrapper,
     * and starts the warm JVM again. {@code pkb_warm=off} keeps the wrapper compile.
     */
    public static GlueCompile compileGlue(Path project) throws Exception {
        Path root = root(project);
        if (WarmFlags.enabled() && WarmProcessFile.alive(root)) {
            StoreGlueCompiler.IncrementalDecision decision = StoreGlueCompiler.compileChanged(root);
            if (decision.rebuild()) return rebuildAndRestart(root, decision);
            return new GlueCompile(0, decision.tool(), decision.command(), false, decision.detail());
        }
        List<String> command = compileCommand(root);
        if (command.isEmpty()) {
            return new GlueCompile(1, "wrapper", List.of(), false,
                    "error: glue changed and this project has no mvnw or gradlew\nfix: compile the tests, then run store run again");
        }
        int code = compile(root, command);
        String detail = code == 0 ? "wrapper" : "error: glue compile failed\nfix: run the project wrapper and read its log";
        return new GlueCompile(code, "wrapper", command, false, detail);
    }

    /** Result of {@link #compileGlue(Path)}. */
    public record GlueCompile(int exit, String tool, List<String> command, boolean rebuild, String detail) {
        public GlueCompile {
            command = command == null ? List.of() : List.copyOf(command);
            tool = tool == null ? "" : tool;
            detail = detail == null ? "" : detail;
        }

        public String commandLine() {
            return String.join(" ", command);
        }
    }

    /**
     * Stops the warm JVM, runs the wrapper, and starts the warm JVM again.
     * A missing wrapper command or a failed compile does not start it.
     */
    private static GlueCompile rebuildAndRestart(Path root, StoreGlueCompiler.IncrementalDecision decision) throws Exception {
        List<String> command = decision.command().isEmpty() ? compileCommand(root) : decision.command();
        if (command.isEmpty()) {
            return new GlueCompile(1, "wrapper", List.of(), true, decision.detail());
        }
        ByteArrayOutputStream stopErr = new ByteArrayOutputStream();
        int stopped = SpineCli.execute(
                new String[] {"spine", "stop", "--project=" + root.toAbsolutePath().normalize()},
                silent(),
                new PrintStream(stopErr, true, StandardCharsets.UTF_8));
        if (stopped != 0) {
            return new GlueCompile(stopped, "wrapper", command, true, withCli(decision.detail(), stopErr));
        }
        int code = compile(root, command);
        if (code != 0) {
            return new GlueCompile(code, "wrapper", command, true,
                    "error: glue compile failed\nfix: run the project wrapper and read its log");
        }
        Path marker = root.resolve(".pickleball").resolve("spine").resolve("wrapper-compiled");
        Files.createDirectories(marker.getParent());
        Files.writeString(marker, String.join(" ", command), StandardCharsets.UTF_8);
        ByteArrayOutputStream startErr = new ByteArrayOutputStream();
        int started = SpineCli.execute(
                new String[] {"spine", "start", "--project=" + root.toAbsolutePath().normalize()},
                silent(),
                new PrintStream(startErr, true, StandardCharsets.UTF_8));
        if (started != 0) {
            return new GlueCompile(started, "wrapper", command, true, withCli(decision.detail(), startErr));
        }
        String detail = decision.detail()
                + "\nstopped the warm JVM"
                + "\nran the wrapper compile"
                + "\nstarted the warm JVM again";
        return new GlueCompile(0, "wrapper", command, true, detail);
    }

    private static PrintStream silent() {
        return new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);
    }

    private static String withCli(String detail, ByteArrayOutputStream err) {
        String extra = err.toString(StandardCharsets.UTF_8).trim();
        if (extra.isEmpty()) return detail;
        return detail + "\n" + extra;
    }

    public static List<String> compileCommand(Path project) {
        Path root = root(project);
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        if (Files.isRegularFile(root.resolve("pom.xml"))) {
            Path wrapper = root.resolve(windows ? "mvnw.cmd" : "mvnw");
            if (Files.isRegularFile(wrapper)) return List.of(wrapper.toString(), "-q", "test-compile");
            return List.of(windows ? "mvn.cmd" : "mvn", "-q", "test-compile");
        }
        Path gradle = root.resolve(windows ? "gradlew.bat" : "gradlew");
        if (Files.isRegularFile(gradle)) return List.of(gradle.toString(), "testClasses", "--no-daemon");
        if (Files.isRegularFile(root.resolve("build.gradle")) || Files.isRegularFile(root.resolve("build.gradle.kts"))) {
            return List.of(windows ? "gradle.bat" : "gradle", "testClasses", "--no-daemon");
        }
        return List.of();
    }

    public static List<String> selection(String tags, String name, String glue, List<String> rawDashD) {
        List<String> extra = new ArrayList<>();
        if (tags != null && !tags.isBlank()) extra.add("-Dpkb_tags=" + tags);
        if (name != null && !name.isBlank()) extra.add("-Dpkb_name=" + name);
        if (glue != null && !glue.isBlank()) extra.add("-Dpkb_glue=" + glue);
        if (rawDashD != null) {
            for (String token : rawDashD) {
                if (token != null && token.startsWith("-D") && !token.isBlank()) extra.add(token);
            }
        }
        return extra;
    }

    /**
     * {@code store run} stays cold unless the spine warm JVM is already up.
     * An explicit {@code -Dpkb_warm=on} is dropped when {@code warm.json} has no live pid.
     */
    public static List<String> coldUnlessSpine(Path project, List<String> extra) {
        List<String> properties = new ArrayList<>(runProperties(extra));
        if (WarmProcessFile.alive(project)) return List.copyOf(properties);
        properties.removeIf(token -> token.startsWith("-Dpkb_warm=") || token.startsWith("-Dpkb_warm_packages="));
        return List.copyOf(properties);
    }

    public static List<String> runProperties(List<String> extra) {
        List<String> properties = new ArrayList<>();
        if (extra != null) {
            for (String token : extra) {
                if (token == null || !token.startsWith("-D") || token.isBlank()) continue;
                if (token.startsWith("-Dpkb_store=") || token.startsWith("-Djunit.platform.discovery.includeEngines=")) {
                    continue;
                }
                properties.add(token);
            }
        }
        properties.add("-Dpkb_store=true");
        properties.add(ConsumerMavenTestRunner.PLATFORM_CUCUMBER_ENGINE);
        return List.copyOf(properties);
    }

    /**
     * Arguments after the {@code java} executable. The classpath is the raw cache text.
     * {@code \test} stays a backslash and a t; an {@code @} file of that raw text would make it a tab.
     */
    static List<String> workerLaunchArgs(String classpath, String stateDirectory) {
        List<String> args = new ArrayList<>();
        args.add("-cp");
        args.add(classpath == null ? "" : classpath);
        String box = StoreScope.label(StoreScope.current());
        if (!"main".equals(box)) args.add("-Dpkb_store_sandbox=" + box);
        args.add("tools.dscode.store.StoreRunWorker");
        args.add(stateDirectory == null ? "" : stateDirectory);
        return args;
    }

    /** One quoted argument per line. Backslashes are escaped so the launcher keeps them. */
    static String quoteJavaArg(String value) {
        StringBuilder quoted = new StringBuilder("\"");
        String text = value == null ? "" : value;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            switch (ch) {
                case '\\' -> quoted.append("\\\\");
                case '"' -> quoted.append("\\\"");
                case '\n' -> quoted.append("\\n");
                case '\r' -> quoted.append("\\r");
                case '\t' -> quoted.append("\\t");
                default -> quoted.append(ch);
            }
        }
        return quoted.append('"').toString();
    }

    static Path writeLaunchArgs(Path root, List<String> arguments) throws java.io.IOException {
        Path file = state(root).resolve("java.args");
        Files.createDirectories(file.getParent());
        StringBuilder body = new StringBuilder();
        for (String argument : arguments) body.append(quoteJavaArg(argument)).append('\n');
        Files.writeString(file, body.toString(), StandardCharsets.UTF_8);
        return file;
    }

    private static String classpathForLaunch(Path root) throws java.io.IOException {
        String body = Files.readString(state(root).resolve(CACHE), StandardCharsets.UTF_8).trim();
        if (body.length() >= 2 && body.startsWith("\"") && body.endsWith("\"")) {
            body = body.substring(1, body.length() - 1);
        }
        return body;
    }

    private static void startWorker(Path root) throws Exception {
        stop(root);
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        List<String> arguments = workerLaunchArgs(classpathForLaunch(root), state(root).toString());
        Path argsFile = writeLaunchArgs(root, arguments);
        List<String> command = new ArrayList<>();
        command.add(java);
        command.add("@" + argsFile.toAbsolutePath().normalize());
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(root.toFile());
        builder.redirectOutput(state(root).resolve("warm.out.log").toFile());
        builder.redirectError(state(root).resolve("warm.err.log").toFile());
        builder.start();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            if (workerAlive(root, Files.readString(state(root).resolve(FINGERPRINT)).trim())) return;
            Thread.sleep(50);
        }
        String err = "";
        Path log = state(root).resolve("warm.err.log");
        if (Files.isRegularFile(log)) err = Files.readString(log);
        throw new IllegalStateException("warm worker did not start. " + err);
    }

    private static boolean workerAlive(Path root, String fingerprint) {
        Path file = state(root).resolve(WARM);
        if (!Files.isRegularFile(file)) return false;
        try {
            Warm warm = readWarm(file);
            if (!fingerprint.equals(warm.fingerprint())) return false;
            if (ProcessHandle.of(warm.pid()).isEmpty()) return false;
            String pong = send(root, "PING\n", Duration.ofSeconds(2));
            return pong.startsWith("PONG");
        } catch (Exception failure) {
            return false;
        }
    }

    private static String send(Path root, String request, Duration timeout) throws Exception {
        Warm warm = readWarm(state(root).resolve(WARM));
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), warm.port())) {
            socket.setSoTimeout((int) timeout.toMillis());
            PrintWriter writer = new PrintWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8), true);
            writer.print(request);
            writer.flush();
            BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            StringBuilder body = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                body.append(line).append('\n');
                if ("END".equals(line) || "PONG".equals(line) || "BYE".equals(line)) break;
            }
            return body.toString();
        }
    }

    private static String runRequest(Path project, List<String> properties) {
        StringBuilder request = new StringBuilder();
        request.append("RUN\n");
        for (String property : properties) request.append(property).append('\n');
        request.append(".\n");
        request.append(project.toAbsolutePath().normalize()).append('\n');
        return request.toString();
    }

    private static int compile(Path root, List<String> command) throws Exception {
        Process process = new ProcessBuilder(command).directory(root.toFile()).inheritIO().start();
        if (!process.waitFor(20, TimeUnit.MINUTES)) {
            process.destroyForcibly();
            return 1;
        }
        return process.exitValue();
    }

    /** A failed run with no scenario lines includes the worker log so the cause is not an empty exit. */
    private static String workerSilence(Path root, String response) {
        StringBuilder err = new StringBuilder();
        boolean exited = false;
        if (response != null) {
            for (String line : response.split("\\R")) {
                if (line.startsWith("EXIT ")) exited = true;
            }
        }
        if (!exited) {
            err.append("error: store worker closed without EXIT\n");
            err.append("fix: read the worker log under the sandbox worker directory\n");
        } else {
            err.append("error: store run produced no scenario lines\n");
            err.append("fix: store hydrate, then store run --dry-run\n");
        }
        appendTail(err, state(root).resolve("warm.err.log"), "warm.err");
        appendTail(err, state(root).resolve("warm.out.log"), "warm.out");
        return err.toString();
    }

    private static void appendTail(StringBuilder err, Path log, String name) {
        if (!Files.isRegularFile(log)) return;
        try {
            List<String> lines = Files.readAllLines(log, StandardCharsets.UTF_8);
            int from = Math.max(0, lines.size() - 40);
            err.append(name).append(":\n");
            for (int i = from; i < lines.size(); i++) {
                err.append(lines.get(i)).append('\n');
                if (err.length() > 4000) {
                    err.append("...\n");
                    return;
                }
            }
        } catch (java.io.IOException ignored) {
            err.append(name).append(": unreadable\n");
        }
    }

    private static int exitCode(String response) {
        for (String line : response.split("\\R")) {
            if (line.startsWith("EXIT ")) {
                try {
                    return Integer.parseInt(line.substring(5).trim());
                } catch (NumberFormatException failure) {
                    return 1;
                }
            }
        }
        return 1;
    }

    private static String body(String response) {
        StringBuilder body = new StringBuilder();
        boolean seen = false;
        for (String line : response.split("\\R", -1)) {
            if (line.startsWith("EXIT ")) {
                seen = true;
                continue;
            }
            if (!seen || "END".equals(line)) continue;
            body.append(line).append('\n');
        }
        return body.toString();
    }

    private static void stamp(MessageDigest digest, Path root, List<String> directories, String suffix) throws java.io.IOException {
        for (String relative : directories) {
            Path directory = root.resolve(relative);
            if (!Files.isDirectory(directory)) continue;
            try (var walk = Files.walk(directory)) {
                List<Path> files = walk.filter(Files::isRegularFile)
                        .filter(file -> file.getFileName().toString().endsWith(suffix))
                        .sorted()
                        .toList();
                for (Path file : files) {
                    String key = root.relativize(file).toString().replace('\\', '/');
                    digest.update(key.getBytes(StandardCharsets.UTF_8));
                    digest.update((byte) 0);
                    digest.update(Long.toString(Files.size(file)).getBytes(StandardCharsets.UTF_8));
                    digest.update((byte) 0);
                    digest.update(Long.toString(Files.getLastModifiedTime(file).toMillis()).getBytes(StandardCharsets.UTF_8));
                    digest.update((byte) 1);
                }
            }
        }
    }

    private static Warm readWarm(Path file) throws java.io.IOException {
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        if (lines.size() < 3) throw new java.io.IOException("warm file is short");
        long pid = Long.parseLong(lines.get(0).trim());
        int port = Integer.parseInt(lines.get(1).trim());
        return new Warm(pid, port, lines.get(2).trim());
    }

    private static String readIfExists(Path file) throws java.io.IOException {
        if (!Files.isRegularFile(file)) return null;
        String text = Files.readString(file, StandardCharsets.UTF_8).trim();
        return text.isEmpty() ? null : text;
    }

    private static Path state(Path root) {
        return StorePaths.worker(root, StoreScope.label(StoreScope.current()));
    }

    private static Path classesDir(Path root) {
        return StorePaths.classes(root, StoreScope.label(StoreScope.current()));
    }

    private static String diskPart(String fingerprint) {
        if (fingerprint == null) return "";
        int split = fingerprint.indexOf('+');
        return split < 0 ? fingerprint : fingerprint.substring(0, split);
    }

    private static String dbPart(String fingerprint) {
        if (fingerprint == null) return "";
        int split = fingerprint.indexOf('+');
        return split < 0 ? "" : fingerprint.substring(split + 1);
    }

    private static Path root(Path project) {
        return project == null ? Path.of("").toAbsolutePath().normalize() : project.toAbsolutePath().normalize();
    }

    private static long elapsed(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (Exception failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static boolean terminate(ProcessHandle handle, long graceMillis) {
        if (handle == null) return true;
        if (handle.pid() == ProcessHandle.current().pid()) return false;
        if (handle.isAlive()) handle.destroy();
        if (awaitExit(handle, graceMillis)) return true;
        handle.destroyForcibly();
        return awaitExit(handle, 5_000);
    }

    /** Waits on the process object. On Windows {@code isAlive} can flip before the handles close. */
    private static boolean awaitExit(ProcessHandle handle, long millis) {
        if (handle == null) return true;
        try {
            handle.onExit().get(Math.max(0, millis), TimeUnit.MILLISECONDS);
            return true;
        } catch (java.util.concurrent.TimeoutException timedOut) {
            return false;
        } catch (java.util.concurrent.ExecutionException failure) {
            return !handle.isAlive();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            return !handle.isAlive();
        }
    }

    private record Warm(long pid, int port, String fingerprint) {
    }
}
