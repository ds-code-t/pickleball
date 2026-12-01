package tools.dscode.workbench.store;

import tools.dscode.control.protocol.PickleballArtifactLocator;
import tools.dscode.control.protocol.PickleballLocalLayout;
import tools.dscode.workbench.launch.ConsumerClasspath;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Workbench action that only forwards to the Pickleball {@code store} CLI.
 * This module does not link Store classes. The published jar stays thin:
 * the child JVM is {@code java -cp} on the resolved consumer classpath.
 */
public final class StoreCliForwarder {
    private StoreCliForwarder() {
    }

    public record Result(int exit, String out, String err, List<String> command) {
    }

    /** Stderr (else stdout) plus the exit code, for the Tracking and Store tables. */
    public static String visibleFailure(Result result) {
        String err = result == null || result.err() == null ? "" : result.err().trim();
        String out = result == null || result.out() == null ? "" : result.out().trim();
        int exit = result == null ? 1 : result.exit();
        String message = !err.isEmpty() ? err : out;
        if (message.isEmpty()) message = "exit " + exit;
        String exitText = "exit " + exit;
        if (exit != 0 && !message.contains(exitText)) message = message + " (" + exitText + ")";
        return message;
    }

    public static Result run(Path project, List<String> storeArgs) {
        Path root = project == null ? Path.of("").toAbsolutePath().normalize() : project.toAbsolutePath().normalize();
        return run(root, storeArgs, locateJar(root).orElse(null));
    }

    public static Result run(Path project, List<String> storeArgs, Path jar) {
        Path root = project == null ? Path.of("").toAbsolutePath().normalize() : project.toAbsolutePath().normalize();
        if (jar == null || !Files.isRegularFile(jar)) {
            return new Result(
                    1,
                    "",
                    "error: pickleball jar was not found\nfix: Set -Dpkb.pickleball.jar or publish the jar.\n",
                    List.of()
            );
        }
        List<String> command = command(jar, root, storeArgs);
        // The child's streams are read as UTF-8 below; without these a Windows child writes the console code page.
        List<String> launch = new ArrayList<>(command);
        launch.addAll(1, List.of("-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8"));
        ProcessBuilder builder = new ProcessBuilder(launch);
        builder.directory(root.toFile());
        try {
            Process process = builder.start();
            ByteArrayOutputStream stdout = new ByteArrayOutputStream();
            ByteArrayOutputStream stderr = new ByteArrayOutputStream();
            Thread outThread = new Thread(() -> transfer(process.getInputStream(), stdout), "store-out");
            Thread errThread = new Thread(() -> transfer(process.getErrorStream(), stderr), "store-err");
            outThread.start();
            errThread.start();
            int exit = process.waitFor();
            outThread.join();
            errThread.join();
            return new Result(
                    exit,
                    stdout.toString(StandardCharsets.UTF_8),
                    stderr.toString(StandardCharsets.UTF_8),
                    List.copyOf(command)
            );
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            return new Result(1, "", "error: Store forward was interrupted\n", command);
        } catch (Exception failure) {
            return new Result(1, "", "error: " + failure.getMessage() + "\n", command);
        }
    }

    /** The process command. Tests assert this list without starting a JVM. */
    public static List<String> command(Path jar, Path project, List<String> storeArgs) {
        Path root = project == null ? Path.of("").toAbsolutePath().normalize() : project.toAbsolutePath().normalize();
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.add("-cp");
        command.add(ConsumerClasspath.joined(root, jar));
        command.add(ConsumerClasspath.MAIN_CLASS);
        command.add("store");
        if (storeArgs != null) {
            for (String arg : storeArgs) {
                if (arg != null && !arg.isBlank()) command.add(arg);
            }
        }
        command.add("--project=" + root.toAbsolutePath().normalize());
        return List.copyOf(command);
    }

    private static Optional<Path> locateJar(Path project) {
        String property = System.getProperty("pkb.pickleball.jar");
        if (property == null || property.isBlank()) property = System.getenv("PKB_PICKLEBALL_JAR");
        if (property != null && !property.isBlank()) {
            Path given = Path.of(property);
            if (Files.isRegularFile(given)) return Optional.of(given);
        }
        Optional<PickleballLocalLayout.CurrentPointer> current =
                PickleballLocalLayout.readCurrent(PickleballLocalLayout.root(project));
        PickleballArtifactLocator.Repositories repositories = PickleballArtifactLocator.Repositories.discover();
        if (current.isPresent() && current.get().usable()) {
            Optional<Path> pinned = PickleballArtifactLocator.find(current.get().pickleballVersion(), repositories);
            if (pinned.isPresent()) return pinned;
        }
        return PickleballArtifactLocator.findLatest(repositories).map(PickleballArtifactLocator.Located::jar);
    }

    private static void transfer(java.io.InputStream input, ByteArrayOutputStream output) {
        try (input) {
            input.transferTo(output);
        } catch (Exception ignored) {
            // The exit code still reports the forward.
        }
    }
}
