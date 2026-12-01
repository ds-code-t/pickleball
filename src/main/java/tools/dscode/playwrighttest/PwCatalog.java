package tools.dscode.playwrighttest;

import tools.dscode.store.StorePlaywrightCatalog;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * The Playwright Test catalog, discovered the way Playwright Test discovers it: the real CLI with {@code --list}
 * against the project's {@code playwright.config.*}, so {@code testDir}, {@code testMatch}, {@code testIgnore},
 * {@code projects}, and {@code grep} in the config all apply. The pickleball reporter's {@code onBegin} supplies
 * path, title path, project, line, column, and tags; the list output format is not parsed. Rows go to the store
 * table {@code playwright_tests}, keeping each test's enabled flag across refreshes.
 */
public final class PwCatalog {
    private PwCatalog() {
    }

    public record Listed(int exitCode, List<StorePlaywrightCatalog.Entry> entries, String error, Path log) {
    }

    /** Lists the tests the config selects. Extra arguments are Playwright CLI arguments (a config, a project, ...). */
    public static Listed list(Path project, List<String> extra) {
        Path root = project.toAbsolutePath().normalize();
        PwPackages.Located packages = PwPackages.locate();
        Path node = PwPackages.node();
        Path cli = PwRunner.projectCli(root, packages);
        Path dir = root.resolve(".pickleball").resolve("playwright-test").resolve("catalog");
        Path events = dir.resolve("list-events.jsonl");
        Path log = dir.resolve("list.log");
        List<String> command = new ArrayList<>(List.of(node.toString(), cli.toString(), "test", "--list"));
        if (extra != null) command.addAll(extra);
        command.add("--reporter=" + packages.reporter());
        try {
            Files.createDirectories(dir);
            Files.deleteIfExists(events);
            ProcessBuilder builder = new ProcessBuilder(command);
            builder.directory(root.toFile());
            PwRunner.environment(builder.environment(), packages, cli, events, dir, new PwOptions(), null,
                    new PwRunner.Context(root, null, false, null, null, Map.of()), null);
            builder.redirectErrorStream(true);
            builder.redirectOutput(log.toFile());
            Process process = builder.start();
            if (!process.waitFor(5, java.util.concurrent.TimeUnit.MINUTES)) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                return new Listed(-1, List.of(), "error: playwright test --list did not finish in 5 minutes\nfix: check playwright.config", log);
            }
            PwRunState state = new PwRunState();
            if (Files.isRegularFile(events)) {
                try (Stream<String> lines = Files.lines(events, StandardCharsets.UTF_8)) {
                    lines.forEach(state::accept);
                }
            }
            if (!state.begun) {
                String tail = Files.isRegularFile(log) ? Files.readString(log, StandardCharsets.UTF_8) : "";
                String detail = PwRunState.firstLine(tail.isBlank() ? (state.errors.isEmpty() ? "" : state.errors.get(0)) : tail);
                return new Listed(process.exitValue(), List.of(), "error: playwright test --list did not list tests"
                        + (detail.isBlank() ? "" : ": " + detail) + "\nfix: check that playwright.config.* loads; see " + log, log);
            }
            Path configDir = state.configFile.isBlank() ? root : Path.of(state.configFile).getParent();
            List<StorePlaywrightCatalog.Entry> entries = new ArrayList<>();
            for (PwRunState.TestInfo test : state.tests().values()) {
                entries.add(new StorePlaywrightCatalog.Entry(
                        PwRunState.relative(test.file(), root), String.join(" › ", test.titles()), test.title(),
                        test.project(), test.line(), test.column(), String.join(" ", test.tags()),
                        PwRunState.relative(state.configFile, root), configDir == null ? "" : PwRunState.relative(configDir.toString(), root),
                        true));
            }
            String error = state.errors.isEmpty() ? "" : "error: " + PwRunState.firstLine(state.errors.get(0));
            return new Listed(process.exitValue(), entries, error, log);
        } catch (IOException failure) {
            return new Listed(-1, List.of(), "error: playwright test --list could not run: " + failure.getMessage()
                    + "\nfix: check the driver-bundle Node and the project folder", log);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new Listed(-1, List.of(), "error: playwright test --list was interrupted\nfix: run it again", log);
        }
    }

    /** Lists and stores the catalog. Returns the listing; the store keeps each test's enabled flag. */
    public static Listed refresh(Path project, List<String> extra) {
        Listed listed = list(project, extra);
        if (listed.error().isBlank() || !listed.entries().isEmpty()) {
            try {
                StorePlaywrightCatalog.replace(project, listed.entries());
            } catch (java.sql.SQLException failure) {
                return new Listed(listed.exitCode(), listed.entries(), "error: the catalog could not be stored: " + failure.getMessage()
                        + "\nfix: store status", listed.log());
            }
        }
        return listed;
    }

    /** True when the project has a {@code playwright.config.*} at its root. */
    public static boolean configured(Path project) {
        for (String ext : new String[] {"ts", "js", "mts", "mjs", "cts", "cjs"}) {
            if (Files.isRegularFile(project.resolve("playwright.config." + ext))) return true;
        }
        return false;
    }
}
