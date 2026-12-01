package tools.dscode.workbench.store;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Command lists and human labels for the Store tab.
 * Workbench never opens SQLite. {@link StoreCliForwarder} runs these arguments.
 */
public final class StoreBrowser {
    private static final ObjectMapper JSON = new ObjectMapper();

    private StoreBrowser() {
    }

    public static List<String> files() {
        return List.of("files", "list", "--json");
    }

    public static List<String> features() {
        return List.of("features", "list", "--json");
    }

    public static List<String> scenarios(String feature) {
        List<String> args = new ArrayList<>();
        args.add("scenarios");
        args.add("list");
        if (feature != null && !feature.isBlank()) args.add("--feature=" + feature.trim());
        args.add("--json");
        return List.copyOf(args);
    }

    public static List<String> steps(String feature, String scenario) {
        List<String> args = new ArrayList<>();
        args.add("steps");
        args.add("list");
        if (feature != null && !feature.isBlank()) args.add("--feature=" + feature.trim());
        if (scenario != null && !scenario.isBlank()) args.add("--scenario=" + scenario.trim());
        args.add("--json");
        return List.copyOf(args);
    }

    public static List<String> entities() {
        return List.of("entity", "list");
    }

    public static List<String> entityGet(String type, String id) {
        return List.of("entity", "get", type, id);
    }

    public static List<String> timeline() {
        return List.of("timeline", "--json");
    }

    public static List<String> timeline(
            String from, String to, String tag, String feature, String run, String text,
            String cursor, String before, boolean latest
    ) {
        List<String> args = new ArrayList<>();
        args.add("timeline");
        append(args, "--from=", from);
        append(args, "--to=", to);
        append(args, "--tag=", tag);
        append(args, "--feature=", feature);
        append(args, "--run=", run);
        append(args, "--text=", text);
        append(args, "--cursor=", cursor);
        append(args, "--before=", before);
        if (latest) args.add("--latest");
        args.add("--json");
        return List.copyOf(args);
    }

    public static List<String> query(String entity, String status) {
        return query(entity, status, null, null, null, null, null, null);
    }

    public static List<String> query(
            String entity, String status, String tag, String feature, String run, String text, String from, String to
    ) {
        List<String> args = new ArrayList<>();
        args.add("query");
        append(args, "--entity=", entity);
        append(args, "--status=", status);
        append(args, "--tag=", tag);
        append(args, "--feature=", feature);
        append(args, "--run=", run);
        append(args, "--text=", text);
        append(args, "--from=", from);
        append(args, "--to=", to);
        args.add("--json");
        return List.copyOf(args);
    }

    public static List<String> retain() {
        return List.of("retain");
    }

    public static List<String> history() {
        return List.of("history", "list");
    }

    public static List<String> historyShow(String id) {
        return List.of("history", "show", id);
    }

    public static List<String> conflicts() {
        return List.of("conflicts", "--json");
    }

    public static List<String> sandboxList() {
        return List.of("sandbox", "list", "--json");
    }

    public static List<String> sandboxCreate(String name) {
        return List.of("sandbox", "create", name);
    }

    public static List<String> sandboxDrop(String name) {
        return List.of("sandbox", "drop", name);
    }

    public static List<String> sandboxMerge(String name) {
        return List.of("sandbox", "merge", name, "--json");
    }

    public static List<String> changes() {
        return List.of("changes", "--json");
    }

    public static List<String> withSandbox(List<String> args, String sandbox) {
        if (args == null || args.isEmpty()) return List.of();
        if (sandbox == null || sandbox.isBlank() || "main".equals(sandbox)) return List.copyOf(args);
        String command = args.get(0);
        if ("sandbox".equals(command) || "migrate".equals(command)) {
            return List.copyOf(args);
        }
        List<String> bound = new ArrayList<>(args);
        bound.add("--sandbox=" + sandbox);
        return List.copyOf(bound);
    }

    public static List<String> sandboxNames(String body) {
        List<String> names = new ArrayList<>();
        names.add("main");
        String trimmed = body == null ? "" : body.trim();
        if (!trimmed.startsWith("{")) return List.copyOf(names);
        try {
            JsonNode root = document(JSON.readTree(trimmed));
            JsonNode array = root.get("sandboxes");
            if (array != null && array.isArray()) {
                for (JsonNode node : array) {
                    String name = node.path("name").asText();
                    if (!name.isBlank() && !names.contains(name)) names.add(name);
                }
            }
        } catch (Exception ignored) {
            return List.copyOf(names);
        }
        return List.copyOf(names);
    }

    public static List<String> status() {
        return List.of("status");
    }

    public static List<String> hydrate(boolean force) {
        return force ? List.of("hydrate", "--force") : List.of("hydrate");
    }

    public static List<String> extract(boolean force) {
        return force ? List.of("extract", "--force") : List.of("extract");
    }

    /** Catalogued Playwright tests. {@code file} is an exact spec path, {@code name} is part of a title. */
    public static List<String> playwrightList(String name, String file, String project) {
        List<String> args = new ArrayList<>(List.of("playwright", "list", "--json"));
        if (name != null && !name.isBlank()) args.add("--name=" + name.trim());
        if (file != null && !file.isBlank()) args.add("--file=" + file.trim());
        if (project != null && !project.isBlank()) args.add("--project-name=" + project.trim());
        return List.copyOf(args);
    }

    /** One catalogued test by key, else a spec file, else every enabled test; the last two can name a project. */
    public static List<String> playwrightRun(String key, String file, String project) {
        List<String> args = new ArrayList<>(List.of("playwright", "run"));
        if (key != null && !key.isBlank()) {
            args.add("--key=" + key);
            return List.copyOf(args);
        }
        if (file != null && !file.isBlank()) args.add("--file=" + file.trim());
        if (project != null && !project.isBlank()) args.add("--project-name=" + project.trim());
        return List.copyOf(args);
    }

    public static List<String> playwrightRefresh() {
        return List.of("playwright", "refresh");
    }

    public static List<String> playwrightShow(String path) {
        return List.of("playwright", "show", path);
    }

    public static List<String> playwrightPut(String path, Path file) {
        return List.of("playwright", "put", path, "--file=" + file.toAbsolutePath().normalize());
    }

    /** One catalog row of {@code store playwright list --json}. */
    public record PlaywrightRow(String key, String path, int line, String label) {
    }

    public static List<PlaywrightRow> playwrightRows(String body) {
        List<PlaywrightRow> rows = new ArrayList<>();
        try {
            for (JsonNode test : document(JSON.readTree(body == null ? "" : body.trim())).path("tests")) {
                String path = test.path("path").asText();
                int line = test.path("line").asInt();
                String project = test.path("project").asText();
                String label = path + ":" + line + (project.isBlank() ? "" : "  [" + project + "]")
                        + "  " + test.path("titlePath").asText()
                        + (test.path("enabled").asBoolean(true) ? "" : "  (off)");
                rows.add(new PlaywrightRow(test.path("key").asText(), path, line, label));
            }
        } catch (Exception failure) {
            return List.of();
        }
        return List.copyOf(rows);
    }

    public static List<String> run(boolean dryRun) {
        return dryRun ? List.of("run", "--dry-run") : List.of("run");
    }

    public static List<String> featureShow(String path) {
        return List.of("features", "show", path, "--json");
    }

    public static List<String> fileShow(String path) {
        return List.of("files", "show", path, "--json");
    }

    public static List<String> featurePut(String path, Path file) {
        return List.of("feature", "put", path, "--file=" + file.toAbsolutePath().normalize());
    }

    public static List<String> entityPut(String type, String id, String version, Path payloadFile) {
        List<String> args = new ArrayList<>();
        args.add("entity");
        args.add("put");
        args.add(type);
        args.add(id);
        if (version != null && !version.isBlank()) args.add("--version=" + version.trim());
        args.add("--payload-file=" + payloadFile.toAbsolutePath().normalize());
        return List.copyOf(args);
    }

    public static List<String> categoryList() {
        return List.of("category", "list", "--json");
    }

    public static List<String> categoryShow(String id) {
        return List.of("category", "show", "--id=" + id.trim(), "--json");
    }

    public static List<String> categoryPut(String id, Path file) {
        return List.of("category", "put", "--id=" + id.trim(), "--file=" + file.toAbsolutePath().normalize(), "--json");
    }

    public static List<String> categoryRemove(String id) {
        return List.of("category", "remove", "--id=" + id.trim(), "--confirm", "--json");
    }

    public static List<String> filePut(String path, Path file) {
        return List.of("file", "put", "--path=" + path.trim(), "--file=" + file.toAbsolutePath().normalize(), "--json");
    }

    public static List<String> fileDelete(String path) {
        return List.of("file", "delete", "--path=" + path.trim(), "--confirm", "--json");
    }

    public static List<String> glueList() {
        return List.of("glue", "list", "--json");
    }

    public static List<String> glueShow(String path) {
        return List.of("glue", "show", "--path=" + path.trim(), "--json");
    }

    public static List<String> gluePut(String path, Path file) {
        return List.of("glue", "put", "--path=" + path.trim(), "--file=" + file.toAbsolutePath().normalize(), "--json");
    }

    public static List<String> glueRemove(String path) {
        return List.of("glue", "remove", "--path=" + path.trim(), "--confirm", "--json");
    }

    public static List<String> scenarioAdd(String feature, String name, Path file) {
        return List.of("feature", "scenario-add", "--feature=" + feature.trim(), "--name=" + name.trim(),
                "--file=" + file.toAbsolutePath().normalize(), "--json");
    }

    public static List<String> scenarioModify(String feature, String scenario, Path file) {
        return List.of("feature", "scenario-modify", "--feature=" + feature.trim(), "--scenario=" + scenario.trim(),
                "--file=" + file.toAbsolutePath().normalize(), "--json");
    }

    public static List<String> scenarioDelete(String feature, String scenario) {
        return List.of("feature", "scenario-delete", "--feature=" + feature.trim(), "--scenario=" + scenario.trim(),
                "--confirm", "--json");
    }

    public static List<String> stepAdd(String feature, String scenario, Path file) {
        return List.of("feature", "step-add", "--feature=" + feature.trim(), "--scenario=" + scenario.trim(),
                "--file=" + file.toAbsolutePath().normalize(), "--json");
    }

    public static List<String> stepModify(String feature, String scenario, String step, Path file) {
        return List.of("feature", "step-modify", "--feature=" + feature.trim(), "--scenario=" + scenario.trim(),
                "--step=" + step.trim(), "--file=" + file.toAbsolutePath().normalize(), "--json");
    }

    public static List<String> stepDelete(String feature, String scenario, String step) {
        return List.of("feature", "step-delete", "--feature=" + feature.trim(), "--scenario=" + scenario.trim(),
                "--step=" + step.trim(), "--confirm", "--json");
    }

    /**
     * Store and domengine JSON is an agent envelope. The previous object is the one {@code items} entry.
     * A body that is not that envelope is unchanged.
     */
    public static JsonNode document(JsonNode root) {
        if (root != null && root.isObject()
                && root.path("v").asInt(-1) == 1
                && root.has("op")
                && root.has("items")
                && root.get("items").isArray()
                && root.get("items").size() == 1
                && root.get("items").get(0).isObject()) {
            return root.get("items").get(0);
        }
        return root;
    }

    /** Human lines for a CLI body. JSON becomes labels. Other text is kept. */
    public static List<String> labels(String body) {
        String trimmed = body == null ? "" : body.trim();
        if (trimmed.isEmpty()) return List.of("none");
        if (!trimmed.startsWith("{")) return textLabels(trimmed);
        try {
            JsonNode root = document(JSON.readTree(trimmed));
            if (root.has("files") && root.get("files").isArray()) return arrayLabels(root.get("files"), StoreBrowser::fileLabel, "Files");
            if (root.has("features") && root.get("features").isArray()) return arrayLabels(root.get("features"), StoreBrowser::featureLabel, "Features");
            if (root.has("steps") && root.get("steps").isArray()) return arrayLabels(root.get("steps"), StoreBrowser::stepLabel, "Steps");
            if (root.has("scenarios") && root.get("scenarios").isArray() && !root.has("text")) {
                return arrayLabels(root.get("scenarios"), StoreBrowser::scenarioLabel, "Scenarios");
            }
            if (root.has("conflicts") && root.get("conflicts").isArray()) return arrayLabels(root.get("conflicts"), StoreBrowser::conflictLabel, "Conflicts");
            if (root.has("items") && root.get("items").isArray()) return arrayLabels(root.get("items"), StoreBrowser::itemLabel, "Items");
            if (root.has("path") && root.has("sourceType")) return List.of(fileLabel(root));
            if (root.has("path") && root.has("name")) return List.of(featureLabel(root));
            if (root.has("database")) return List.of(statusLabel(root));
            return List.of(trimmed);
        } catch (Exception failure) {
            return List.of(trimmed);
        }
    }

    /** Feature or file text for the editor. Binary files return an empty string. */
    public static String editableText(String body) {
        String trimmed = body == null ? "" : body.trim();
        if (!trimmed.startsWith("{")) return body == null ? "" : body;
        try {
            JsonNode root = document(JSON.readTree(trimmed));
            if (root.has("text")) {
                return root.get("text").isNull() ? "" : root.get("text").asText();
            }
            return body;
        } catch (Exception failure) {
            return body == null ? "" : body;
        }
    }

    public static boolean binary(String body) {
        String trimmed = body == null ? "" : body.trim();
        if (!trimmed.startsWith("{")) return false;
        try {
            JsonNode root = document(JSON.readTree(trimmed));
            return root.has("text") && root.get("text").isNull();
        } catch (Exception failure) {
            return false;
        }
    }

    private static List<String> arrayLabels(JsonNode array, java.util.function.Function<JsonNode, String> label, String name) {
        if (array == null || !array.isArray() || array.isEmpty()) return List.of(name + ": none");
        List<String> lines = new ArrayList<>();
        for (JsonNode node : array) lines.add(label.apply(node));
        return lines;
    }

    private static String fileLabel(JsonNode node) {
        return node.path("path").asText()
                + "  " + node.path("sourceType").asText()
                + "  edited=" + (node.path("edited").asBoolean() ? "yes" : "no")
                + "  bytes=" + node.path("bytes").asInt();
    }

    private static String featureLabel(JsonNode node) {
        int scenarios = node.has("scenarioCount") ? node.path("scenarioCount").asInt() : node.path("scenarios").asInt();
        return node.path("path").asText()
                + "  " + node.path("name").asText()
                + "  scenarios=" + scenarios;
    }

    private static String scenarioLabel(JsonNode node) {
        return node.path("path").asText()
                + "  " + node.path("ord").asInt()
                + "  " + node.path("keyword").asText()
                + "  " + node.path("name").asText();
    }

    private static String stepLabel(JsonNode node) {
        return node.path("path").asText()
                + "  " + node.path("scenario").asText()
                + "  " + node.path("ord").asInt()
                + "  " + node.path("keyword").asText()
                + "  " + node.path("text").asText();
    }

    private static String conflictLabel(JsonNode node) {
        String message = node.path("message").asText();
        if (!message.isBlank()) return message;
        return node.path("kind").asText() + " " + node.path("path").asText();
    }

    private static String itemLabel(JsonNode node) {
        String id = node.path("id").asText();
        String path = node.path("path").asText();
        if (id.isBlank()) return path;
        if (path.isBlank() || path.equals(id)) return id;
        return id + "  " + path;
    }

    private static String statusLabel(JsonNode node) {
        StringBuilder line = new StringBuilder();
        line.append("database ").append(node.path("database").asText());
        if (node.has("files")) line.append("  files=").append(node.path("files").asInt());
        if (node.has("scenarios")) line.append("  scenarios=").append(node.path("scenarios").asInt());
        if (node.has("conflicts")) line.append("  conflicts=").append(node.path("conflicts").asInt());
        if (node.has("skipped")) line.append("  skipped=").append(node.path("skipped").asInt());
        if (node.has("error")) line.append("  ").append(node.path("error").asText());
        return line.toString();
    }

    private static List<String> textLabels(String text) {
        String[] lines = text.split("\\R");
        List<String> labels = new ArrayList<>();
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            String[] parts = line.split(" ");
            if (parts.length == 3 && parts[2].chars().allMatch(Character::isDigit)) {
                labels.add("Entity " + parts[0] + " " + parts[1] + " version " + parts[2]);
            } else if ("entities".equals(parts[0]) && parts.length == 2) {
                labels.add("Entities: " + ("0".equals(parts[1]) ? "none" : parts[1]));
            } else if ("runs".equals(parts[0]) && parts.length == 2) {
                labels.add("Runs: " + ("0".equals(parts[1]) ? "none" : parts[1]));
            } else if (line.startsWith("run ")) {
                labels.add("Run " + line.substring(4));
            } else {
                labels.add(line);
            }
        }
        return labels.isEmpty() ? List.of("none") : labels;
    }

    private static void append(List<String> args, String prefix, String value) {
        if (value == null || value.isBlank()) return;
        args.add(prefix + value.trim());
    }
}
