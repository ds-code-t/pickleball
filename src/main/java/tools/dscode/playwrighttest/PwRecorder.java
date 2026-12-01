package tools.dscode.playwrighttest;

import com.fasterxml.jackson.databind.JsonNode;
import tools.dscode.store.StoreNestedSteps;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Turns pickleball reporter events into nested run-history rows under the parent pickleball step.
 *
 * <p>One row per selected test, named the way {@code --list} prints it. With retries, one row per attempt under the
 * test. {@code test.step} and hook steps always appear, nested with {@code TestStep.parent}. {@code expect},
 * {@code pw:api}, and fixture steps appear only in verbose mode, except a failing one, which always appears as a leaf.
 * Attachments are copied under the run folder and linked to the test row and the parent step. Playwright's final
 * outcome sets the test row status; a flaky test says {@code flaky} in its detail.</p>
 */
final class PwRecorder {
    private static final Set<String> ALWAYS = Set.of("test.step", "hook");

    private final StoreNestedSteps store;
    private final Path project;
    private final Path runDir;
    private final boolean verbose;
    private final PwRunState state;
    private final String key;
    private int ord;
    private int copied;
    private final Map<String, String> testRows = new HashMap<>();
    private final Map<String, String> attemptRows = new HashMap<>();
    private final Map<String, Integer> depth = new HashMap<>();
    private final Map<String, String> visible = new HashMap<>();
    private final Map<String, JsonNode> hidden = new HashMap<>();
    private final Set<String> retried = new LinkedHashSet<>();
    private final List<String> artifacts = new ArrayList<>();

    PwRecorder(StoreNestedSteps store, Path project, Path runDir, boolean verbose, PwRunState state, String key) {
        this.store = store;
        this.project = project;
        this.runDir = runDir;
        this.verbose = verbose;
        this.state = state;
        this.key = key;
    }

    List<String> artifacts() {
        return artifacts;
    }

    void accept(JsonNode event) {
        if (event == null) return;
        try {
            switch (event.path("e").asText("")) {
                case "begin" -> begin();
                case "testBegin" -> testBegin(event);
                case "stepBegin" -> stepBegin(event);
                case "stepEnd" -> stepEnd(event);
                case "testEnd" -> testEnd(event);
                case "stdout", "stderr" -> output(event);
                case "error" -> {
                    if (store != null) store.log(null, "playwright", "error: " + event.path("error").path("message").asText(""));
                }
                case "end" -> end();
                default -> {
                }
            }
        } catch (RuntimeException ignored) {
            // History only; the parent status comes from PwRunState.
        }
    }

    private void begin() {
        for (PwRunState.TestInfo test : state.tests().values()) {
            String id = key + "/t/" + test.id();
            testRows.put(test.id(), id);
            depth.put(id, 0);
            if (store != null) {
                store.upsert(new StoreNestedSteps.Row(id, null, ++ord, 0, "test", PwRunState.listTitle(test, project),
                        test.project(), PwRunState.relative(test.file(), project), test.line(), "QUEUED", "", "",
                        Instant.now().toString(), null));
            }
        }
    }

    private String attempt(String testId, int retry) {
        return attemptRows.get(testId + "#" + retry);
    }

    private void testBegin(JsonNode event) {
        String testId = event.path("test").asText("");
        int retry = event.path("retry").asInt(0);
        String testRow = testRows.get(testId);
        if (testRow == null) return;
        PwRunState.TestInfo info = state.tests().get(testId);
        boolean attempts = retry > 0 || (info != null && info.retries() > 0);
        String row = testRow;
        if (attempts) {
            row = testRow + "/a" + retry;
            depth.put(row, 1);
            if (store != null) {
                store.upsert(new StoreNestedSteps.Row(row, testRow, ++ord, 1, "attempt",
                        retry == 0 ? "attempt 1" : "retry #" + retry, info == null ? "" : info.project(), "", null,
                        "RUNNING", "", "", event.path("start").asText(null), null));
            }
        }
        if (retry > 0) retried.add(testId);
        attemptRows.put(testId + "#" + retry, row);
        if (store != null) store.finish(testRow, "RUNNING", "", "", null);
    }

    private boolean shows(String category) {
        return verbose || ALWAYS.contains(category);
    }

    private String parentRow(JsonNode event) {
        String testId = event.path("test").asText("");
        String parent = event.path("parent").asText("");
        if (!parent.isBlank()) {
            String mapped = visible.get(testId + "#" + parent);
            if (mapped != null) return mapped;
        }
        return attempt(testId, event.path("retry").asInt(0));
    }

    private void stepBegin(JsonNode event) {
        String testId = event.path("test").asText("");
        String step = testId + "#" + event.path("step").asText("");
        String parent = parentRow(event);
        if (parent == null) return;
        String category = event.path("category").asText("");
        if (!shows(category)) {
            visible.put(step, parent);
            hidden.put(step, event);
            return;
        }
        String row = key + "/s/" + event.path("retry").asInt(0) + "/" + step;
        int level = depth.getOrDefault(parent, 0) + 1;
        depth.put(row, level);
        visible.put(step, row);
        JsonNode location = event.path("location");
        if (store != null) {
            store.upsert(new StoreNestedSteps.Row(row, parent, ++ord, level, category, event.path("title").asText(""), "",
                    location.isMissingNode() || location.isNull() ? "" : PwRunState.relative(location.path("file").asText(""), project),
                    location.isMissingNode() || location.isNull() ? null : location.path("line").asInt(),
                    "RUNNING", "", "", event.path("start").asText(null), null));
        }
    }

    private void stepEnd(JsonNode event) {
        String testId = event.path("test").asText("");
        String step = testId + "#" + event.path("step").asText("");
        JsonNode error = event.path("error");
        boolean failed = !error.isMissingNode() && !error.isNull();
        String message = failed ? error.path("message").asText("") : "";
        JsonNode begin = hidden.remove(step);
        String row;
        if (begin != null) {
            if (!failed) return;
            String parent = visible.get(step);
            row = key + "/s/" + event.path("retry").asInt(0) + "/" + step;
            int level = depth.getOrDefault(parent, 0) + 1;
            JsonNode location = begin.path("location");
            if (store != null) {
                store.upsert(new StoreNestedSteps.Row(row, parent, ++ord, level, begin.path("category").asText(""),
                        begin.path("title").asText(""), "",
                        location.isMissingNode() || location.isNull() ? "" : PwRunState.relative(location.path("file").asText(""), project),
                        location.isMissingNode() || location.isNull() ? null : location.path("line").asInt(),
                        "FAILED", message, "", begin.path("start").asText(null), Instant.now().toString()));
            }
        } else {
            row = visible.get(step);
            if (row == null) return;
            if (store != null) store.finish(row, failed ? "FAILED" : "PASSED", message, "", null);
        }
        linkAttachments(row, event.path("attachments"));
    }

    private void testEnd(JsonNode event) {
        String testId = event.path("test").asText("");
        int retry = event.path("retry").asInt(0);
        String testRow = testRows.get(testId);
        if (testRow == null) return;
        String status = status(event.path("status").asText(""), event.path("outcome").asText(""));
        JsonNode first = event.path("errors").path(0);
        String error = first.isMissingNode() ? "" : first.path("message").asText("");
        String location = "";
        if (!first.isMissingNode() && first.path("location").isObject()) {
            JsonNode at = first.path("location");
            location = PwRunState.relative(at.path("file").asText(""), project) + ":" + at.path("line").asInt() + ":" + at.path("column").asInt();
        }
        String row = attempt(testId, retry);
        String raw = event.path("status").asText("");
        String detail = "status=" + raw + (location.isBlank() ? "" : " at=" + location)
                + ("timedOut".equals(raw) ? " timeout" : "") + ("interrupted".equals(raw) ? " interrupted" : "");
        if (row != null && !row.equals(testRow) && store != null) {
            store.finish(row, attemptStatus(raw), error, detail, null);
        }
        List<String> files = linkAttachments(testRow, event.path("attachments"));
        if (store != null) {
            store.finish(testRow, status, error, detail + (files.isEmpty() ? "" : " attachments=" + files.size()), null);
        }
    }

    private void end() {
        if (store == null) return;
        for (Map.Entry<String, String> test : testRows.entrySet()) {
            String outcome = state.outcomes.getOrDefault(test.getKey(), "skipped");
            String last = state.lastStatus.getOrDefault(test.getKey(), "");
            String status = last.isBlank() ? "SKIPPED" : status(last, outcome);
            String detail = "outcome=" + outcome + ("flaky".equals(outcome) ? " flaky" : "")
                    + (retried.contains(test.getKey()) ? " retried" : "");
            store.finish(test.getValue(), status, "", detail, null);
        }
    }

    private void output(JsonNode event) {
        if (store == null) return;
        String text = event.path("text").asText("").stripTrailing();
        if (text.isBlank()) return;
        String testId = event.path("test").isNull() ? "" : event.path("test").asText("");
        String row = testId.isBlank() ? null : attempt(testId, event.path("retry").asInt(0));
        if (row == null && !testId.isBlank()) row = testRows.get(testId);
        String entity = "playwright " + event.path("e").asText("");
        for (String line : text.split("\\r?\\n")) {
            if (!line.isBlank()) store.log(row, entity, line);
        }
    }

    private List<String> linkAttachments(String row, JsonNode list) {
        List<String> linked = new ArrayList<>();
        if (list == null || !list.isArray()) return linked;
        for (JsonNode attachment : list) {
            String path = attachment.path("path").asText("");
            if (path.isBlank()) continue;
            Path source = Path.of(path);
            if (!Files.isRegularFile(source)) continue;
            String name = attachment.path("name").asText("attachment");
            String contentType = attachment.path("contentType").asText("");
            String kind = kind(name, contentType, source);
            try {
                Path dir = runDir.resolve("attachments");
                Files.createDirectories(dir);
                String file = (++copied) + "-" + source.getFileName().toString().replaceAll("[^A-Za-z0-9._-]+", "_");
                Path target = dir.resolve(file);
                Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                String recorded = recorded(target);
                linked.add(recorded);
                artifacts.add(recorded);
                if (store != null) store.artifact(row, kind, recorded);
            } catch (IOException ignored) {
                // A missing attachment does not change the result.
            }
        }
        return linked;
    }

    String recorded(Path target) {
        Path absolute = target.toAbsolutePath().normalize();
        if (project != null && absolute.startsWith(project)) return project.relativize(absolute).toString().replace('\\', '/');
        return absolute.toString();
    }

    static String kind(String name, String contentType, Path source) {
        String file = source.getFileName().toString().toLowerCase(Locale.ROOT);
        if ("trace".equals(name) || file.endsWith(".zip") && file.contains("trace")) return "trace";
        if ("screenshot".equals(name) || contentType.startsWith("image/")) return "screenshot";
        if ("video".equals(name) || contentType.startsWith("video/")) return "video";
        return "attachment";
    }

    static String status(String raw, String outcome) {
        if ("skipped".equals(raw) || "skipped".equals(outcome)) return "SKIPPED";
        if ("unexpected".equals(outcome)) return "FAILED";
        if ("flaky".equals(outcome) || "expected".equals(outcome)) return "PASSED";
        return attemptStatus(raw);
    }

    static String attemptStatus(String raw) {
        return switch (raw) {
            case "passed" -> "PASSED";
            case "skipped" -> "SKIPPED";
            case "failed", "timedOut", "interrupted" -> "FAILED";
            default -> "RUNNING";
        };
    }
}
