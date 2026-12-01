package tools.dscode.playwrighttest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import tools.dscode.engine.EngineOptions;
import tools.dscode.engine.PickleballEngine;
import tools.dscode.engine.model.RunResult;
import tools.dscode.engine.model.ScenarioResult;
import tools.dscode.engine.model.StepResult;
import tools.dscode.store.StorePlaywrightCatalog;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * {@code store playwright list|refresh|run|show|put|enable}. Workbench, MCP, and Gradle forward here.
 * {@code run} writes one pickleball step ({@code When I run playwright test ...}) and runs it through
 * {@link PickleballEngine}, so the result, run history, and nested steps are the same as any other run.
 * {@code show} and {@code put} read and write the spec file bytes as they are: no Gherkin rewrite and no
 * {@code store feature put}. {@code put} then refreshes the {@code --list} catalog.
 */
public final class PwStoreCli {
    private static final ObjectMapper JSON = new ObjectMapper();

    private PwStoreCli() {
    }

    public static String usage() {
        return """
                Usage: store playwright list [--refresh] [--file=<path>] [--name=<text>] [--project-name=<name>] [--json]
                       store playwright refresh [--config=<file>]
                       store playwright run [--key=<testKey> | --file=<path> [--line=<n>]] [--project-name=<name>] [--grep=<regex>]
                                            [--tag=@x] [--workers=<n>] [--headed] [--last-failed] [--verbose] [--trace=<mode>] [--all]
                       store playwright show <path>
                       store playwright put <path> (--text=<source> | --file=<local file>)
                       store playwright enable <testKey|path|folder> --on|--off
                """;
    }

    public static int execute(Path project, List<String> tokens, PrintStream out, PrintStream err) {
        String action = tokens.size() > 1 && !tokens.get(1).startsWith("--") ? tokens.get(1).toLowerCase(Locale.ROOT) : "list";
        try {
            return switch (action) {
                case "list" -> list(project, tokens, out, err);
                case "refresh" -> refresh(project, tokens, out, err);
                case "run" -> run(project, tokens, out, err);
                case "show" -> show(project, tokens, out, err);
                case "put" -> put(project, tokens, out, err);
                case "enable" -> enable(project, tokens, out, err);
                case "help" -> {
                    out.print(usage());
                    yield 0;
                }
                default -> {
                    err.println("error: unknown store playwright command: " + action);
                    err.println("fix: store playwright help");
                    yield 2;
                }
            };
        } catch (IllegalStateException | IllegalArgumentException failure) {
            printFailure(err, failure.getMessage(), "store playwright help");
            return 1;
        }
    }

    private static int list(Path project, List<String> tokens, PrintStream out, PrintStream err) throws IllegalStateException {
        if (flag(tokens, "--refresh")) {
            int refreshed = refresh(project, tokens, null, err);
            if (refreshed != 0) return refreshed;
        }
        List<StorePlaywrightCatalog.Entry> entries;
        try {
            entries = StorePlaywrightCatalog.entries(project, option(tokens, "--file="));
        } catch (java.sql.SQLException failure) {
            printFailure(err, "error: " + failure.getMessage(), "store playwright refresh");
            return 1;
        }
        String name = option(tokens, "--name=");
        String projectName = option(tokens, "--project-name=");
        List<StorePlaywrightCatalog.Entry> kept = new ArrayList<>();
        for (StorePlaywrightCatalog.Entry entry : entries) {
            if (name != null && !entry.titlePath().toLowerCase(Locale.ROOT).contains(name.toLowerCase(Locale.ROOT))) continue;
            if (projectName != null && !entry.project().equals(projectName)) continue;
            kept.add(entry);
        }
        if (flag(tokens, "--json")) {
            ArrayNode array = JSON.createArrayNode();
            for (StorePlaywrightCatalog.Entry entry : kept) {
                ObjectNode node = array.addObject();
                node.put("key", entry.key());
                node.put("path", entry.filePath());
                node.put("titlePath", entry.titlePath());
                node.put("title", entry.title());
                node.put("project", entry.project());
                node.put("line", entry.line());
                node.put("column", entry.column());
                node.put("tags", entry.tags());
                node.put("config", entry.configPath());
                node.put("enabled", entry.enabled());
                node.put("listTitle", entry.listTitle());
            }
            ObjectNode root = JSON.createObjectNode();
            root.set("tests", array);
            out.println(root);
        } else {
            out.println("playwright tests " + kept.size());
            for (StorePlaywrightCatalog.Entry entry : kept) {
                out.println(entry.listTitle() + (entry.enabled() ? "" : "  enabled=0") + "  key=" + entry.key().substring(0, 12));
            }
        }
        return 0;
    }

    private static int refresh(Path project, List<String> tokens, PrintStream out, PrintStream err) {
        List<String> extra = new ArrayList<>();
        String config = option(tokens, "--config=");
        if (config != null) extra.add("--config=" + config);
        PwCatalog.Listed listed = PwCatalog.refresh(project, extra);
        if (!listed.error().isBlank() && listed.entries().isEmpty()) {
            err.println(listed.error());
            if (!listed.error().contains("\nfix:")) err.println("fix: store playwright refresh after fixing playwright.config");
            return 1;
        }
        if (out != null) out.println("playwright catalog refreshed tests=" + listed.entries().size());
        return 0;
    }

    private static int run(Path project, List<String> tokens, PrintStream out, PrintStream err) {
        StringBuilder step = new StringBuilder("I run playwright tests");
        String key = option(tokens, "--key=");
        if (key != null) {
            StorePlaywrightCatalog.Entry entry = find(project, key);
            if (entry == null) {
                printFailure(err, "error: no catalogued playwright test has key " + key, "store playwright list --refresh");
                return 1;
            }
            step.append(' ').append(quote(entry.filePath())).append(" at line ").append(entry.line());
            if (!entry.project().isBlank()) step.append(" in project ").append(quote(entry.project()));
        } else {
            String file = option(tokens, "--file=");
            if (file != null) {
                step.append(' ').append(quote(file.replace('\\', '/')));
                String line = option(tokens, "--line=");
                if (line != null) step.append(" at line ").append(line);
            } else if (!flag(tokens, "--all")) {
                List<String> enabled = enabledFilters(project);
                if (enabled == null) {
                    printFailure(err, "error: store playwright run needs --key, --file, or --all",
                            "store playwright list, then store playwright run --key=<key>");
                    return 2;
                }
                for (String filter : enabled) step.append(' ').append(quote(filter));
            }
            String projectName = option(tokens, "--project-name=");
            if (projectName != null) step.append(" in project ").append(quote(projectName));
        }
        String grep = option(tokens, "--grep=");
        if (grep != null) step.append(" matching ").append(quote(grep));
        String tag = option(tokens, "--tag=");
        if (tag != null) step.append(" tagged ").append(tag);
        String workers = option(tokens, "--workers=");
        if (workers != null) step.append(" with ").append(workers).append(" workers");
        if (flag(tokens, "--headed")) step.append(" headed");
        if (flag(tokens, "--last-failed")) step.append(" last failed");
        if (flag(tokens, "--verbose")) step.append(" verbose");
        String trace = option(tokens, "--trace=");
        step.append(" with trace ").append(trace == null ? "retain-on-failure" : trace);
        String feature = "Feature: Playwright Test\n  Scenario: " + step.substring("I run ".length()).replace('\n', ' ')
                + "\n    When " + step + "\n";
        String previousTrack = System.getProperty("pkb_store_track");
        if (previousTrack == null || previousTrack.isBlank()) System.setProperty("pkb_store_track", "true");
        // --project is where the tests run and where the run history is recorded, whatever the working directory is.
        String previousProject = System.getProperty("pkb_store_project");
        System.setProperty("pkb_store_project", project.toAbsolutePath().normalize().toString());
        RunResult result;
        try {
            result = PickleballEngine.run(feature, EngineOptions.of().project(project).scenario(""));
        } finally {
            if (previousTrack == null) System.clearProperty("pkb_store_track");
            if (previousProject == null) System.clearProperty("pkb_store_project");
            else System.setProperty("pkb_store_project", previousProject);
        }
        for (ScenarioResult scenario : result.scenarios()) {
            out.println("scenario " + scenario.status() + " " + scenario.name());
            for (StepResult row : scenario.steps()) {
                out.println("step " + row.status() + " " + row.text());
                if (!row.message().isBlank()) err.println(row.message());
            }
        }
        return switch (result.status()) {
            case PASSED, SKIPPED -> 0;
            default -> 1;
        };
    }

    /** {@code file:line} for every enabled test when some are disabled, an empty list when all are enabled, null when none are catalogued. */
    private static List<String> enabledFilters(Path project) {
        List<StorePlaywrightCatalog.Entry> entries;
        try {
            entries = StorePlaywrightCatalog.entries(project, null);
        } catch (java.sql.SQLException failure) {
            return null;
        }
        if (entries.isEmpty()) return null;
        boolean anyOff = entries.stream().anyMatch(entry -> !entry.enabled());
        if (!anyOff) return List.of();
        List<String> filters = new ArrayList<>();
        for (StorePlaywrightCatalog.Entry entry : entries) {
            String filter = entry.filePath() + ":" + entry.line();
            if (entry.enabled() && !filters.contains(filter)) filters.add(filter);
        }
        if (filters.isEmpty()) throw new IllegalStateException("error: every catalogued playwright test is turned off\n"
                + "fix: store playwright enable <testKey|path> --on");
        return filters;
    }

    private static StorePlaywrightCatalog.Entry find(Path project, String key) {
        try {
            for (StorePlaywrightCatalog.Entry entry : StorePlaywrightCatalog.entries(project, null)) {
                if (entry.key().equals(key) || entry.key().startsWith(key) && key.length() >= 8) return entry;
            }
        } catch (java.sql.SQLException ignored) {
            return null;
        }
        return null;
    }

    private static int show(Path project, List<String> tokens, PrintStream out, PrintStream err) {
        Path file = specPath(project, positional(tokens));
        try {
            // The bytes themselves: a forwarding window reads this stream as UTF-8, whatever the console code page is.
            byte[] bytes = Files.readAllBytes(file);
            out.write(bytes, 0, bytes.length);
            out.flush();
            return 0;
        } catch (IOException failure) {
            printFailure(err, "error: could not read " + file + ": " + failure.getMessage(), "store playwright list");
            return 1;
        }
    }

    private static int put(Path project, List<String> tokens, PrintStream out, PrintStream err) {
        Path file = writableSpecPath(project, positional(tokens));
        String text = option(tokens, "--text=");
        String from = option(tokens, "--file=");
        try {
            byte[] bytes;
            if (text != null) bytes = text.getBytes(StandardCharsets.UTF_8);
            else if (from != null) bytes = Files.readAllBytes(Path.of(from));
            else {
                printFailure(err, "error: store playwright put needs --text or --file", "store playwright put <path> --file=<local file>");
                return 2;
            }
            if (file.getParent() != null) Files.createDirectories(file.getParent());
            Files.write(file, bytes);
        } catch (IOException failure) {
            printFailure(err, "error: could not write " + file + ": " + failure.getMessage(), "check the file is writable");
            return 1;
        }
        out.println("playwright spec saved " + project.relativize(file).toString().replace('\\', '/'));
        if (!PwCatalog.configured(project)) return 0;
        PwCatalog.Listed listed = PwCatalog.refresh(project, List.of());
        if (!listed.error().isBlank() && listed.entries().isEmpty()) {
            err.println(listed.error());
            return 1;
        }
        out.println("playwright catalog refreshed tests=" + listed.entries().size());
        return 0;
    }

    private static int enable(Path project, List<String> tokens, PrintStream out, PrintStream err) {
        String target = positional(tokens);
        boolean on = flag(tokens, "--on");
        boolean off = flag(tokens, "--off");
        if (on == off) {
            printFailure(err, "error: store playwright enable needs --on or --off", "store playwright enable <testKey|path> --on");
            return 2;
        }
        try {
            int changed = StorePlaywrightCatalog.setEnabled(project, target, on);
            out.println("playwright tests enabled=" + (on ? 1 : 0) + " changed=" + changed);
            return changed > 0 ? 0 : 1;
        } catch (java.sql.SQLException failure) {
            printFailure(err, "error: " + failure.getMessage(), "store playwright refresh");
            return 1;
        }
    }

    static Path specPath(Path project, String relative) {
        if (relative == null || relative.isBlank()) throw new IllegalArgumentException("error: a spec path is required\nfix: store playwright show e2e/example.spec.ts");
        Path root = project.toAbsolutePath().normalize();
        Path file = root.resolve(relative).normalize();
        if (!file.startsWith(root)) throw new IllegalArgumentException("error: " + relative + " is outside the project\nfix: use a project-relative path");
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".feature")) {
            throw new IllegalArgumentException("error: " + relative + " is a feature file\nfix: use store feature put for Gherkin");
        }
        return file;
    }

    /** Playwright Test's default testMatch: {@code **}{@code /*.@(spec|test).?(c|m)[jt]s?(x)}. */
    private static final Pattern DEFAULT_SPEC = Pattern.compile(".+\\.(spec|test)\\.[cm]?[jt]sx?");
    private static final Pattern SCRIPT = Pattern.compile(".+\\.[cm]?[jt]sx?");

    /**
     * The path {@code put} may write: a file the catalog would accept. That is a name Playwright's default
     * testMatch selects, or a JavaScript or TypeScript file the project's own testMatch already put in the catalog.
     * Anything else is refused before a byte is written.
     */
    static Path writableSpecPath(Path project, String relative) {
        Path file = specPath(project, relative);
        Path root = project.toAbsolutePath().normalize();
        String path = root.relativize(file).toString().replace('\\', '/');
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        boolean dependency = ("/" + path.toLowerCase(Locale.ROOT)).contains("/node_modules/");
        if (!dependency && (DEFAULT_SPEC.matcher(name).matches() || SCRIPT.matcher(name).matches() && catalogued(root, path))) {
            return file;
        }
        throw new IllegalArgumentException("error: " + relative + " is not a Playwright spec file, so it was not written\n"
                + "fix: save a *.spec.* or *.test.* JavaScript or TypeScript file, or a file your playwright.config testMatch "
                + "already put in the catalog (store playwright list --refresh)");
    }

    private static boolean catalogued(Path project, String path) {
        try {
            return StorePlaywrightCatalog.entries(project, path).stream().anyMatch(entry -> entry.filePath().equals(path));
        } catch (java.sql.SQLException failure) {
            return false;
        }
    }

    private static String positional(List<String> tokens) {
        for (int i = 2; i < tokens.size(); i++) {
            if (!tokens.get(i).startsWith("--")) return tokens.get(i);
        }
        return null;
    }

    private static String option(List<String> tokens, String prefix) {
        for (String token : tokens) {
            if (token.startsWith(prefix)) {
                String value = token.substring(prefix.length());
                return value.isBlank() ? null : value;
            }
        }
        return null;
    }

    private static boolean flag(List<String> tokens, String name) {
        return tokens.contains(name) || tokens.contains(name + "=true");
    }

    private static String quote(String text) {
        return text.matches("[A-Za-z0-9_./:@\\-]+") ? text : '"' + text.replace("\"", "") + '"';
    }

    private static void printFailure(PrintStream err, String message, String fix) {
        String text = message == null ? "error: failed" : message;
        err.println(text.startsWith("error:") ? text : "error: " + text);
        if (!text.contains("\nfix:")) err.println("fix: " + fix);
    }
}
