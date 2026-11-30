package tools.dscode.common.recording;

import tools.dscode.common.agentcontrol.AgentControl;
import tools.dscode.common.agentfast.PushChannel;
import tools.dscode.control.protocol.AgentEvents;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** CLI and MCP entry for collaborative recording. */
public final class RecordControl {
    private static final ThreadLocal<Boolean> REPLAYING = new ThreadLocal<>();

    private RecordControl() {
    }

    public record Outcome(int exit, Map<String, Object> body) {
    }

    public static Outcome handle(Path project, String runId, Map<String, String> args) {
        Map<String, String> flags = args == null ? Map.of() : args;
        try {
            absorb(project);
            if (truth(flags, "start")) return start(project, flags, runId);
            if (truth(flags, "stop")) return stop(project);
            if (truth(flags, "pause")) return pause(project);
            if (truth(flags, "resume")) return resume(project);
            if (truth(flags, "inject")) return inject(project, flags);
            if (truth(flags, "rename")) return rename(project, flags);
            if (present(flags.get("literal"))) return literal(project, flags.get("literal"));
            if (truth(flags, "reject")) return reject(project, flags, true);
            if (truth(flags, "accept")) return reject(project, flags, false);
            if (truth(flags, "context")) return context(project, flags);
            if (truth(flags, "editor")) return editor(project);
            if (truth(flags, "edit")) return mutate(project, "edit", flags);
            if (truth(flags, "move")) return mutate(project, "move", flags);
            if (truth(flags, "nest")) return mutate(project, "nest", flags);
            if (truth(flags, "outdent")) return mutate(project, "outdent", flags);
            if (truth(flags, "add")) return mutate(project, "add", flags);
            if (truth(flags, "delete")) return mutate(project, "delete", flags);
            if (truth(flags, "popout")) return pop(project, flags, runId, "window");
            if (truth(flags, "popin")) return pop(project, flags, runId, "page");
            if (truth(flags, "save")) return save(project, flags);
            if (truth(flags, "load")) return load(project, flags);
            if (truth(flags, "list")) return list(project);
            if (truth(flags, "export")) return export(project, flags);
            if (truth(flags, "run")) return run(project, flags);
            if (truth(flags, "script")) return script(project, true);
            return status(project);
        } catch (IOException failure) {
            return fail(1, failure.getMessage() == null ? "record failed" : failure.getMessage());
        }
    }

    /** Records one agent act or form-fill when record mode is on. A replay does not record itself. */
    public static void noteAgent(Path project, String runId, String op, Map<String, String> args, Map<String, Object> body) {
        if (Boolean.TRUE.equals(REPLAYING.get())) return;
        if (project == null || !RecordingSession.recording(project)) return;
        Map<String, String> flags = args == null ? Map.of() : args;
        if (ownAct(flags, body)) return;
        if ("form-fill".equals(op)) {
            String encoded = formFields(flags, body);
            if (encoded.isBlank()) return;
            Map<String, String> row = baseAgent(RecordingSession.sessionId(project), "form");
            row.put("name", "form");
            row.put("text", "form");
            row.put("target", "form");
            row.put("fields", encoded);
            InteractionLog.accept(project, row);
            return;
        }
        if (!"act".equals(op)) return;
        String kind = InteractionLog.first(flags.get("kind"), "click");
        String mapped = switch (kind.toLowerCase(Locale.ROOT)) {
            case "type" -> "input";
            case "press" -> "key";
            case "select" -> "select";
            case "hover" -> "hover";
            case "drag" -> "drag";
            default -> "click";
        };
        Map<String, String> row = baseAgent(RecordingSession.sessionId(project), mapped);
        String name = StepGenerator.stepLabel(flags.get("query"), flags.get("name"), elementField(body, "name"));
        row.put("name", name);
        row.put("text", name);
        row.put("target", name);
        if (flags.get("value") != null) row.put("value", flags.get("value"));
        String role = StepGenerator.stepLabel(flags.get("role"), elementField(body, "role"));
        if (!role.isBlank()) row.put("role", role);
        if (flags.get("ref") != null) row.put("ref", flags.get("ref"));
        if (flags.get("id") != null) row.put("id", flags.get("id"));
        String surface = body != null && "desktop".equals(String.valueOf(body.get("kind"))) ? "desktop" : "browser";
        row.put("surface", surface);
        if ("desktop".equals(surface)) row.put("window", InteractionLog.first(flags.get("target"), "desktop"));
        Object frame = body == null ? null : body.get("frame");
        boolean top = body != null && Boolean.TRUE.equals(body.get("frameTop"));
        if (top || "live".equals(String.valueOf(frame))) row.put("frame", "top");
        else if (frame != null) row.put("frame", String.valueOf(frame));
        InteractionLog.accept(project, row);
    }

    private static String formFields(Map<String, String> flags, Map<String, Object> body) {
        Object raw = body == null ? null : body.get("fields");
        if (raw instanceof List<?> list && !list.isEmpty()) {
            StringBuilder text = new StringBuilder();
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> map)) continue;
                Object field = map.get("field");
                Object named = field != null ? field : map.get("name");
                String key = named == null ? "" : String.valueOf(named);
                if (key.isBlank() || "null".equals(key)) continue;
                Object kindValue = map.get("kind");
                String kind = kindValue == null ? "text" : String.valueOf(kindValue);
                if (kind.isBlank() || "null".equals(kind)) kind = "text";
                Object rawValue = map.get("value");
                String value = rawValue == null ? "" : String.valueOf(rawValue);
                if ("null".equals(value)) value = "";
                if (!text.isEmpty()) text.append('|');
                text.append(kind).append(':').append(key).append('=').append(value);
            }
            if (!text.isEmpty()) return text.toString();
        }
        return flags == null || flags.get("fields") == null ? "" : flags.get("fields");
    }

    /** Recording bar, panel, dock, editor, and any other control that carries a purpose token. */
    private static boolean ownAct(Map<String, String> flags, Map<String, Object> body) {
        if (flags != null) {
            String purpose = flags.get("purpose");
            if (purpose != null && !purpose.isBlank()) return true;
        }
        if (body == null) return false;
        if (truth(body.get("own"))) return true;
        Object element = body.get("element");
        if (element instanceof Map<?, ?> map) {
            if (truth(map.get("own"))) return true;
            Object purpose = map.get("purpose");
            if (purpose != null && !String.valueOf(purpose).isBlank() && !"null".equals(String.valueOf(purpose))) return true;
        }
        return false;
    }

    private static boolean truth(Object value) {
        return Boolean.TRUE.equals(value) || "true".equalsIgnoreCase(String.valueOf(value));
    }

    private static String elementField(Map<String, Object> body, String key) {
        if (body == null) return "";
        Object element = body.get("element");
        if (!(element instanceof Map<?, ?> map)) return "";
        Object value = map.get(key);
        return value == null ? "" : String.valueOf(value);
    }

    private static Map<String, String> baseAgent(String runId, String kind) {
        Map<String, String> row = new LinkedHashMap<>();
        row.put("type", kind);
        row.put("kind", kind);
        row.put("source", "agent");
        if (runId != null && !runId.isBlank()) row.put("sessionId", runId);
        return row;
    }

    private static Outcome start(Path project, Map<String, String> flags, String runId) {
        String session = InteractionLog.first(flags.get("session"), runId, "");
        Map<String, Object> state = RecordingSession.start(project, session);
        arm(project);
        Map<String, Object> body = ok("recording");
        body.put("op", "record");
        body.put("status", state.get("status"));
        body.put("sessionId", state.get("sessionId"));
        body.put("cursor", state.get("cursor"));
        body.put("sentence", "recording");
        return new Outcome(0, body);
    }

    private static Outcome stop(Path project) {
        Map<String, Object> state = RecordingSession.stop(project);
        arm(project);
        StepGenerator.Script script = current(project);
        Map<String, Object> body = ok("recording stopped");
        body.put("op", "record");
        body.put("status", state.get("status"));
        body.put("count", script.steps().size());
        body.put("script", script.gherkin());
        body.put("editor", "closed");
        body.put("sentence", "recording stopped");
        return new Outcome(0, body);
    }

    private static Outcome pause(Path project) {
        marker(project, "pause", null);
        Map<String, Object> state = RecordingSession.pause(project);
        arm(project);
        return stateBody(state, String.valueOf(state.get("status")));
    }

    private static Outcome resume(Path project) {
        marker(project, "resume", null);
        Map<String, Object> state = RecordingSession.resume(project);
        arm(project);
        return stateBody(state, "recording");
    }

    private static void marker(Path project, String action, String index) {
        Map<String, String> row = new LinkedHashMap<>();
        row.put("event", "record");
        row.put("type", "record");
        row.put("action", action);
        row.put("source", "human");
        if (index != null) row.put("index", index);
        String session = RecordingSession.sessionId(project);
        if (!session.isBlank()) row.put("sessionId", session);
        PushChannel.accept(project, row);
    }

    private static Outcome status(Path project) {
        Map<String, Object> state = RecordingSession.read(project);
        StepGenerator.Script script = current(project);
        Map<String, Object> body = ok(String.valueOf(state.get("status")));
        body.put("op", "record");
        body.put("status", state.get("status"));
        body.put("sessionId", state.getOrDefault("sessionId", ""));
        body.put("cursor", state.getOrDefault("cursor", 0));
        body.put("count", script.steps().size());
        body.put("sentence", String.valueOf(state.get("status")));
        return new Outcome(0, body);
    }

    private static Outcome script(Path project, boolean push) {
        Presented presented = presented(project);
        if (push) arm(project);
        StepGenerator.Script script = presented.script();
        Map<String, Object> body = ok(script.steps().isEmpty() ? "no steps recorded" : "script ready");
        body.put("op", "record");
        body.put("status", presented.state().get("status"));
        body.put("count", script.steps().size());
        body.put("steps", script.steps());
        body.put("editor", EditorDraft.maps(presented.rows()));
        body.put("panels", EditorDraft.panels(presented.state()));
        body.put("script", script.gherkin());
        body.put("phrase", script.phrase());
        body.put("parameters", script.parameters());
        body.put("sentence", script.steps().isEmpty() ? "no steps recorded" : "script ready");
        return new Outcome(0, body);
    }

    private static Outcome editor(Path project) {
        Outcome outcome = script(project, true);
        int count = outcome.body().get("count") instanceof Number number ? number.intValue() : 0;
        outcome.body().put("sentence", count == 0 ? "no steps recorded" : "editor ready");
        return outcome;
    }

    private static Outcome mutate(Path project, String action, Map<String, String> flags) {
        Map<String, Object> state = RecordingSession.read(project);
        try {
            EditorDraft.apply(state, generated(project, state), action, flags);
        } catch (IllegalArgumentException failure) {
            return fail(2, failure.getMessage() == null ? "editor update failed" : failure.getMessage());
        }
        RecordingSession.update(project, state);
        Outcome outcome = script(project, true);
        outcome.body().put("sentence", "editor updated");
        return outcome;
    }

    private static Outcome pop(Path project, Map<String, String> flags, String runId, String where) {
        String panel = flags.get("panel") == null ? "" : flags.get("panel").trim();
        if ("editor".equalsIgnoreCase(panel) && !editorLive(project)) {
            Map<String, Object> body = ok("no active recording");
            body.put("op", "record");
            body.put("panel", "editor");
            body.put("sentence", "no active recording");
            return new Outcome(0, body);
        }
        Map<String, Object> state = RecordingSession.read(project);
        try {
            EditorDraft.place(state, flags.get("panel"), where);
        } catch (IllegalArgumentException failure) {
            return fail(2, failure.getMessage() == null ? "pop failed" : failure.getMessage());
        }
        RecordingSession.update(project, state);
        List<Map<String, Object>> chatHistory = null;
        String panel = flags.get("panel");
        if (panel != null && "chat".equalsIgnoreCase(panel.trim())) {
            try {
                chatHistory = AgentControl.sessionChatRows(project, runId);
            } catch (IOException ignored) {
                chatHistory = null;
            }
        }
        arm(project, chatHistory);
        String sentence = "window".equals(where) ? "popped out" : "popped in";
        Map<String, Object> body = ok(sentence);
        body.put("op", "record");
        body.put("panel", flags.get("panel"));
        body.put("where", "window".equals(where) ? "window" : "page");
        body.put("panels", EditorDraft.panels(state));
        body.put("sentence", sentence);
        return new Outcome(0, body);
    }

    private static Outcome inject(Path project, Map<String, String> flags) {
        if (!RecordingSession.recording(project)) return fail(1, "record --start first");
        Map<String, String> row = new LinkedHashMap<>();
        String kind = InteractionLog.first(flags.get("kind"), "click");
        row.put("type", kind);
        row.put("kind", kind);
        row.put("source", "agent");
        row.put("name", InteractionLog.first(flags.get("query"), flags.get("name"), flags.get("text"), ""));
        row.put("text", row.get("name"));
        row.put("target", row.get("name"));
        if (flags.get("value") != null) row.put("value", flags.get("value"));
        if (flags.get("role") != null) row.put("role", flags.get("role"));
        if (flags.get("id") != null) row.put("id", flags.get("id"));
        if (flags.get("ref") != null) row.put("ref", flags.get("ref"));
        if (flags.get("frame") != null) row.put("frame", flags.get("frame"));
        if (flags.get("window") != null) row.put("window", flags.get("window"));
        row.put("sessionId", RecordingSession.sessionId(project));
        Map<String, String> stored = InteractionLog.accept(project, row);
        Map<String, Object> body = ok("action recorded");
        body.put("op", "record");
        body.put("event", stored);
        body.put("sentence", "action recorded");
        return new Outcome(0, body);
    }

    private static Outcome rename(Path project, Map<String, String> flags) {
        String from = flags.get("from");
        String to = flags.get("to");
        if (!present(from) || !present(to)) return fail(2, "record --rename needs --from and --to");
        Map<String, Object> state = RecordingSession.read(project);
        Map<String, String> names = RecordingSession.renames(state);
        names.put(from, to);
        state.put("renames", names);
        RecordingSession.update(project, state);
        return script(project, false);
    }

    private static Outcome literal(Path project, String name) {
        if (!present(name)) return fail(2, "record --literal needs a parameter name");
        StepGenerator.Script script = current(project);
        boolean known = false;
        if (script.parameters() != null) {
            for (Map<String, Object> parameter : script.parameters()) {
                if (name.equals(String.valueOf(parameter.get("name")))) known = true;
            }
        }
        if (!known) return fail(2, "unknown parameter " + name);
        Map<String, Object> state = RecordingSession.read(project);
        List<String> literals = RecordingSession.literals(state);
        if (!literals.contains(name)) literals.add(name);
        state.put("literals", literals);
        RecordingSession.update(project, state);
        return script(project, false);
    }

    private static Outcome reject(Path project, Map<String, String> flags, boolean drop) {
        if (!present(flags.get("index"))) return fail(2, "record --reject needs --index");
        int index = RecordingSession.number(flags.get("index"));
        Map<String, Object> state = RecordingSession.read(project);
        List<Integer> dropped = RecordingSession.dropped(state);
        if (drop) {
            if (!dropped.contains(index)) dropped.add(index);
        } else {
            dropped.removeIf(item -> item == index);
        }
        state.put("dropped", dropped);
        RecordingSession.update(project, state);
        return script(project, false);
    }

    private static Outcome context(Path project, Map<String, String> flags) {
        String text = flags.get("text");
        if (!present(text)) return fail(2, "record --context needs --text");
        Map<String, Object> state = RecordingSession.read(project);
        state.put("context", text.trim());
        RecordingSession.update(project, state);
        return script(project, false);
    }

    private static Outcome save(Path project, Map<String, String> flags) throws IOException {
        String name = InteractionLog.first(flags.get("name"), "recorded");
        Presented presented = presented(project);
        Map<String, Object> saved = RoutineStore.save(
                project, name, presented.script(), EditorDraft.depths(presented.rows()));
        Map<String, Object> body = ok("routine saved");
        body.put("op", "record");
        body.put("name", saved.get("name"));
        body.put("path", saved.get("path"));
        body.put("count", presented.script().steps().size());
        body.put("parameters", presented.script().parameters());
        body.put("sentence", "routine saved");
        return new Outcome(0, body);
    }

    private static Outcome load(Path project, Map<String, String> flags) throws IOException {
        if (!present(flags.get("name"))) return fail(2, "record --load needs --name");
        Map<String, Object> routine = RoutineStore.load(project, flags.get("name"));
        List<String> loadedSteps = stringList(routine.get("steps"));
        List<Integer> loadedDepths = RoutineStore.depthList(routine);
        Map<String, Object> state = RecordingSession.read(project);
        List<String> hidden = new ArrayList<>();
        for (EditorDraft.Row row : EditorDraft.rows(generated(project, state), Map.of())) {
            if (row.key() != null) hidden.add(row.key());
        }
        EditorDraft.install(state, loadedSteps, loadedDepths);
        state.put("removed", hidden);
        RecordingSession.update(project, state);
        Presented presented = presented(project);
        arm(project);
        Map<String, Object> body = ok("routine loaded");
        body.put("op", "record");
        body.put("name", routine.get("name"));
        body.put("path", routine.get("path"));
        body.put("script", presented.script().gherkin());
        body.put("steps", loadedSteps);
        body.put("depths", loadedDepths);
        body.put("editor", EditorDraft.maps(presented.rows()));
        body.put("parameters", routine.get("parameters"));
        body.put("sentence", "routine loaded");
        return new Outcome(0, body);
    }

    private static Outcome list(Path project) throws IOException {
        List<String> names = RoutineStore.list(project);
        Map<String, Object> body = ok(names.isEmpty() ? "no routines" : "routines");
        body.put("op", "record");
        body.put("count", names.size());
        body.put("names", names);
        body.put("sentence", names.isEmpty() ? "no routines" : "routines");
        return new Outcome(0, body);
    }

    private static Outcome export(Path project, Map<String, String> flags) throws IOException {
        String name = flags.get("name");
        Map<String, Object> routine = present(name) ? RoutineStore.load(project, name) : liveRoutine(project, "recorded");
        String format = InteractionLog.first(flags.get("format"), "feature");
        if (!"feature".equalsIgnoreCase(format)) return fail(2, "record --export format is feature");
        String feature = RoutineStore.feature(routine);
        Path out = outPath(project, flags.get("out"), String.valueOf(routine.get("name")) + ".feature");
        if (out.getParent() != null) Files.createDirectories(out.getParent());
        Files.writeString(out, feature, StandardCharsets.UTF_8);
        Map<String, Object> body = ok("feature exported");
        body.put("op", "record");
        body.put("format", "feature");
        body.put("path", out.toAbsolutePath().normalize().toString());
        body.put("feature", feature);
        body.put("sentence", "feature exported");
        return new Outcome(0, body);
    }

    private static Outcome run(Path project, Map<String, String> flags) throws IOException {
        String name = flags.get("name");
        Map<String, Object> routine = present(name) ? RoutineStore.load(project, name) : liveRoutine(project, "recorded");
        @SuppressWarnings("unchecked")
        List<String> steps = routine.get("steps") instanceof List<?> list
                ? list.stream().map(String::valueOf).toList()
                : List.of();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> parameters = new ArrayList<>();
        if (routine.get("parameters") instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> map) {
                    Map<String, Object> parameter = new LinkedHashMap<>();
                    map.forEach((key, value) -> {
                        if (key != null && value != null) parameter.put(String.valueOf(key), value);
                    });
                    parameters.add(parameter);
                }
            }
        }
        Map<String, String> values = params(flags.get("param"));
        List<Integer> depths = RoutineStore.depthList(routine);
        List<String> concrete = StepGenerator.apply(steps, parameters, values);
        List<String> lines = new ArrayList<>();
        for (int index = 0; index < concrete.size(); index++) {
            lines.add(EditorDraft.featureLine(concrete, depths, index).strip());
        }
        Path dir = project.resolve(".pickleball/recordings/replay");
        Files.createDirectories(dir);
        String safe = RoutineStore.safe(String.valueOf(routine.getOrDefault("name", "recorded")));
        Path feature = dir.resolve(safe + ".feature");
        Path stepsFile = dir.resolve(safe + ".steps.json");
        Files.writeString(feature, RoutineStore.feature(withExamples(routine, values)), StandardCharsets.UTF_8);
        String json = new com.fasterxml.jackson.databind.ObjectMapper()
                .writeValueAsString(RoutineStore.replaySteps(lines));
        Files.writeString(stepsFile, json, StandardCharsets.UTF_8);
        int ran = 0;
        String failure = "";
        boolean live = AgentControl.livePage();
        if (live) {
            REPLAYING.set(true);
            try {
                for (String line : lines) {
                    Map<String, String> act = actOf(line);
                    if (act == null) {
                        failure = "could not replay: " + line;
                        break;
                    }
                    tools.dscode.common.agentfast.TargetVerb.Outcome outcome =
                            tools.dscode.common.agentfast.TargetVerb.run(project, RecordingSession.sessionId(project), "act", act);
                    if (outcome.exit() != 0) {
                        Object error = outcome.body() == null ? null : outcome.body().get("error");
                        failure = error == null ? "replay failed" : String.valueOf(error);
                        break;
                    }
                    ran++;
                }
            } finally {
                REPLAYING.remove();
            }
        }
        boolean applied = live && failure.isBlank() && ran == lines.size() && !lines.isEmpty();
        if (!failure.isBlank()) {
            Map<String, Object> body = fail(1, failure).body();
            body.put("op", "record");
            body.put("name", routine.get("name"));
            body.put("steps", lines);
            body.put("count", lines.size());
            body.put("ran", ran);
            body.put("feature", feature.toAbsolutePath().normalize().toString());
            body.put("file", stepsFile.toAbsolutePath().normalize().toString());
            body.put("applied", false);
            body.put("fix", "execute-steps --file=" + stepsFile.toAbsolutePath().normalize());
            return new Outcome(1, body);
        }
        Map<String, Object> body = ok(applied ? "script ran" : "parameters applied");
        body.put("op", "record");
        body.put("name", routine.get("name"));
        body.put("steps", lines);
        body.put("count", lines.size());
        body.put("ran", ran);
        body.put("feature", feature.toAbsolutePath().normalize().toString());
        body.put("file", stepsFile.toAbsolutePath().normalize().toString());
        body.put("applied", applied);
        if (!live) body.put("fix", "execute-steps --file=" + stepsFile.toAbsolutePath().normalize());
        body.put("sentence", applied ? "script ran" : "parameters applied");
        return new Outcome(0, body);
    }

    /** One concrete dynamic step as an {@code act}, or null when the line is not a click, type, select, or key. */
    static Map<String, String> actOf(String line) {
        if (line == null) return null;
        String text = line.trim();
        if (text.startsWith("Then ") || text.startsWith("And ")) text = text.substring(5).trim();
        if (text.startsWith(",")) text = text.substring(1).trim();
        Map<String, String> args = new LinkedHashMap<>();
        args.put("target", "browser:auto");
        java.util.regex.Matcher frame = java.util.regex.Pattern
                .compile("in the \"([^\"]+)\" IFrame,\\s*")
                .matcher(text);
        if (frame.lookingAt()) {
            args.put("frame", frame.group(1));
            text = text.substring(frame.end()).trim();
        }
        java.util.List<String> quotes = new java.util.ArrayList<>();
        java.util.regex.Matcher quoted = java.util.regex.Pattern.compile("\"([^\"]*)\"").matcher(text);
        while (quoted.find()) quotes.add(quoted.group(1));
        if (text.startsWith("click ")) {
            if (quotes.isEmpty()) return null;
            args.put("kind", "click");
            args.put("query", quotes.get(0));
            return args;
        }
        if (text.startsWith("enter ")) {
            if (quotes.size() < 2) return null;
            args.put("kind", "type");
            args.put("value", quotes.get(0));
            args.put("query", quotes.get(1));
            return args;
        }
        if (text.startsWith("select ")) {
            if (quotes.size() < 2) return null;
            args.put("kind", "select");
            args.put("value", quotes.get(0));
            args.put("query", quotes.get(1));
            return args;
        }
        if (text.startsWith("press ")) {
            if (quotes.isEmpty()) return null;
            args.put("kind", "press");
            args.put("value", quotes.get(0));
            return args;
        }
        return null;
    }

    static StepGenerator.Script current(Path project) {
        return presented(project).script();
    }

    private record Presented(StepGenerator.Script script, List<EditorDraft.Row> rows, Map<String, Object> state) {
    }

    private static Presented presented(Path project) {
        Map<String, Object> state = RecordingSession.read(project);
        StepGenerator.Script generated = generated(project, state);
        List<EditorDraft.Row> rows = EditorDraft.rows(generated, state);
        String edited = EditorDraft.gherkin(rows);
        String comment = contextComment(state);
        if (!comment.isBlank() && (edited == null || !edited.startsWith("# "))) edited = comment + (edited == null ? "" : edited);
        StepGenerator.Script script = EditorDraft.edited(state)
                ? StepGenerator.presented(generated, EditorDraft.phrases(rows), edited)
                : generated;
        return new Presented(script, rows, state);
    }

    private static String contextComment(Map<String, Object> state) {
        String context = state == null ? "" : String.valueOf(state.getOrDefault("context", ""));
        if (context.isBlank() || "null".equals(context)) return "";
        return "# " + context.trim() + "\n";
    }

    private static StepGenerator.Script generated(Path project, Map<String, Object> state) {
        return StepGenerator.generate(RecordingSession.events(project, state), state);
    }

    private static Map<String, Object> liveRoutine(Path project, String name) {
        Presented presented = presented(project);
        Map<String, Object> routine = routineFrom(presented.script(), name);
        routine.put("depths", EditorDraft.depths(presented.rows()));
        return routine;
    }

    /** Applies page control rows (pause, resume, accept, reject) onto the session. */
    static void absorb(Path project) {
        Map<String, Object> state = RecordingSession.read(project);
        if (!RecordingSession.started(state)) return;
        int absorbed = Math.max(RecordingSession.number(state.get("cursor")),
                RecordingSession.number(state.get("absorbed")));
        AgentEvents.Journal journal = AgentEvents.journal(project, absorbed);
        boolean changed = false;
        for (AgentEvents.Row entry : journal.rows()) {
            Map<String, String> row = entry.fields();
            if (!RecordingSession.matches(state, row)) continue;
            String type = InteractionLog.first(row.get("type"), row.get("event"));
            if (!"record".equalsIgnoreCase(type)) continue;
            String action = InteractionLog.first(row.get("action"), "");
            boolean stopped = "stopped".equals(state.get("status"));
            if (!stopped && "pause".equalsIgnoreCase(action)) {
                state.put("status", "paused");
                changed = true;
            } else if (!stopped && "resume".equalsIgnoreCase(action)) {
                state.put("status", "recording");
                changed = true;
            } else if ("reject".equalsIgnoreCase(action) && row.get("index") != null) {
                List<Integer> dropped = RecordingSession.dropped(state);
                int step = RecordingSession.number(row.get("index"));
                if (!dropped.contains(step)) {
                    dropped.add(step);
                    state.put("dropped", dropped);
                    changed = true;
                }
            } else if ("accept".equalsIgnoreCase(action) && row.get("index") != null) {
                List<Integer> dropped = RecordingSession.dropped(state);
                int step = RecordingSession.number(row.get("index"));
                if (dropped.removeIf(item -> item == step)) {
                    state.put("dropped", dropped);
                    changed = true;
                }
            } else if (editorAction(action)) {
                try {
                    EditorDraft.apply(state, generated(project, state), action, row);
                    changed = true;
                } catch (IllegalArgumentException ignored) {
                    // A stray page index does not stop the rest of the stream.
                }
            } else if ("popout".equalsIgnoreCase(action) || "popin".equalsIgnoreCase(action)) {
                try {
                    EditorDraft.place(state, row.get("panel"), "popout".equalsIgnoreCase(action) ? "window" : "page");
                    changed = true;
                } catch (IllegalArgumentException ignored) {
                    // The page asked for a panel this session does not pop.
                }
            }
        }
        if (absorbed < journal.next()) {
            state.put("absorbed", journal.next());
            changed = true;
        }
        if (changed) RecordingSession.update(project, state);
    }

    private static Outcome stateBody(Map<String, Object> state, String sentence) {
        Map<String, Object> body = ok(sentence);
        body.put("op", "record");
        body.put("status", state.get("status"));
        body.put("sessionId", state.getOrDefault("sessionId", ""));
        body.put("sentence", sentence);
        return new Outcome(0, body);
    }

    private static Map<String, Object> routineFrom(StepGenerator.Script script, String name) {
        Map<String, Object> routine = new LinkedHashMap<>();
        routine.put("name", name);
        routine.put("steps", script.steps());
        routine.put("parameters", script.parameters());
        routine.put("script", script.gherkin());
        return routine;
    }

    private static Map<String, Object> withExamples(Map<String, Object> routine, Map<String, String> values) {
        if (values == null || values.isEmpty() || !(routine.get("parameters") instanceof List<?> list)) return routine;
        List<Map<String, Object>> parameters = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof Map<?, ?> map)) continue;
            Map<String, Object> parameter = new LinkedHashMap<>();
            map.forEach((key, value) -> {
                if (key != null) parameter.put(String.valueOf(key), value);
            });
            String name = String.valueOf(parameter.getOrDefault("name", ""));
            if (values.containsKey(name)) parameter.put("example", values.get(name));
            parameters.add(parameter);
        }
        Map<String, Object> copy = new LinkedHashMap<>(routine);
        copy.put("parameters", parameters);
        return copy;
    }

    private static Map<String, String> params(String raw) {
        Map<String, String> values = new LinkedHashMap<>();
        if (raw == null || raw.isBlank()) return values;
        for (String part : raw.split("\\|")) {
            int eq = part.indexOf('=');
            if (eq <= 0) continue;
            values.put(part.substring(0, eq).trim(), part.substring(eq + 1));
        }
        return values;
    }

    private static Path outPath(Path project, String out, String fallback) {
        if (out == null || out.isBlank()) return project.resolve(".pickleball/recordings").resolve(fallback);
        Path path = Path.of(out);
        if (!path.isAbsolute()) path = project.resolve(out);
        return path;
    }

    private static boolean editorAction(String action) {
        return "edit".equalsIgnoreCase(action) || "move".equalsIgnoreCase(action)
                || "nest".equalsIgnoreCase(action) || "outdent".equalsIgnoreCase(action)
                || "add".equalsIgnoreCase(action) || "delete".equalsIgnoreCase(action);
    }

    private static List<String> stringList(Object value) {
        List<String> steps = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) if (item != null) steps.add(String.valueOf(item));
        }
        return steps;
    }

    private static void arm(Path project) {
        arm(project, null);
    }

    private static void arm(Path project, List<Map<String, Object>> chatHistory) {
        try {
            Presented presented = presented(project);
            String status = String.valueOf(presented.state().getOrDefault("status", "stopped"));
            Map<String, Object> spec = new LinkedHashMap<>();
            spec.put("on", "recording".equals(status));
            spec.put("status", status);
            spec.put("script", presented.script().gherkin() == null ? "" : presented.script().gherkin());
            spec.put("steps", EditorDraft.maps(presented.rows()));
            spec.put("panels", EditorDraft.panels(presented.state()));
            if (chatHistory != null) spec.put("chatHistory", chatHistory);
            AgentControl.armRecording(spec);
        } catch (RuntimeException ignored) {
            // No live page. The state file is still the record mode.
        }
    }

    /** A paused recording still shows the step editor. Stopped does not. */
    private static boolean editorLive(Path project) {
        Object status = RecordingSession.read(project).get("status");
        return "recording".equals(status) || "paused".equals(status);
    }

    private static boolean truth(Map<String, String> flags, String name) {
        String value = flags.get(name);
        return "true".equalsIgnoreCase(value) || "1".equals(value) || "yes".equalsIgnoreCase(value);
    }

    private static boolean present(String value) {
        return value != null && !value.isBlank();
    }

    private static Map<String, Object> ok(String sentence) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("sentence", sentence);
        return body;
    }

    private static Outcome fail(int exit, String error) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", false);
        body.put("op", "record");
        body.put("error", error);
        body.put("sentence", error);
        return new Outcome(exit, body);
    }
}
