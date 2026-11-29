package tools.dscode.launcher;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import tools.dscode.common.agentfast.AgentEnvelope;
import tools.dscode.control.protocol.SecretRedactor;
import tools.dscode.control.protocol.VerbArgs;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** Frames existing controller calls as one UTF-8 envelope per input row. */
final class BatchClient {
    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final String FILE_OPTION = "--file=";

    private BatchClient() {
    }

    static int run(String[] args, InputStream stdin, PrintStream out, PrintStream err) {
        if (args.length > 2 || (args.length == 2 && (!args[1].startsWith(FILE_OPTION)
                || args[1].length() == FILE_OPTION.length()))) {
            err.println("error: usage: batch [--file=<path>]");
            return 2;
        }
        try {
            if (args.length == 1) {
                return read(new BufferedReader(new InputStreamReader(stdin, StandardCharsets.UTF_8)), out, err);
            }
            try (BufferedReader reader = Files.newBufferedReader(Path.of(args[1].substring(FILE_OPTION.length())))) {
                return read(reader, out, err);
            }
        } catch (IOException | InvalidPathException failure) {
            err.println("error: could not read batch input: " + failure.getMessage());
            return 2;
        }
    }

    private static int read(BufferedReader reader, PrintStream out, PrintStream err) throws IOException {
        int status = 0;
        int lineNumber = 0;
        String line;
        while ((line = reader.readLine()) != null) {
            if (++lineNumber == 1 && line.startsWith("\uFEFF")) line = line.substring(1);
            if (line.isBlank()) continue;
            String[] args = arguments(line);
            int exit;
            if (args == null) {
                emit(out, AgentEnvelope.apply(Map.of(
                        "error", "batch line " + lineNumber + " must be a nonempty JSON array of strings",
                        "fix", "pass one verb and its arguments per line"), 2, "batch", null, null));
                exit = 2;
            } else {
                exit = execute(args, out, err);
            }
            if (status == 0) status = exit;
        }
        return status;
    }

    private static String[] arguments(String line) {
        JsonNode row = parse(line);
        if (row == null || !row.isArray() || row.isEmpty()) return null;
        String[] args = new String[row.size()];
        for (int index = 0; index < args.length; index++) {
            if (!row.get(index).isTextual()) return null;
            args[index] = row.get(index).textValue();
        }
        return args[0].isBlank() ? null : args;
    }

    private static int execute(String[] args, PrintStream out, PrintStream err) throws IOException {
        String verb = args[0];
        boolean help = WorkbenchCliHelp.isHelpToken(verb);
        boolean local = BatchVerbs.local(verb);
        ArgsFiles.Expansion expansion;
        try {
            // Controller rows keep their original argv contract. Local dispatch accepts args files.
            expansion = local && !help ? ArgsFiles.expand(args) : new ArgsFiles.Expansion(args, false);
        } catch (IllegalArgumentException failure) {
            return invalidArguments(out, verb, failure);
        }
        args = expansion.argv();
        String refusal = BatchVerbs.refusal(args);
        if (refusal != null) {
            emit(out, AgentEnvelope.apply(Map.of("error", "verb is unavailable in batch",
                    "fix", "use a standalone invocation", "reason", refusal), 2, verb, null, null));
            return 2;
        }
        Path project;
        try {
            project = help ? null : local ? VerbDispatch.resolveProject(Map.of(), args) : PkbMain.projectOf(args);
        } catch (InvalidPathException failure) {
            emit(out, AgentEnvelope.apply(Map.of("error", "invalid path argument",
                    "fix", "check the project directory argument"), 2, verb, null, null));
            return 2;
        }
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        PrintStream replyOut = new PrintStream(stdout, true, StandardCharsets.UTF_8);
        PrintStream replyErr = new PrintStream(stderr, true, StandardCharsets.UTF_8);
        int exit;
        if (help) {
            exit = WorkbenchCliHelp.answer(args, replyOut, replyErr);
            CrossStore.journal(args, exit, replyErr);
        } else if (local) {
            Map<String, String> flags = new LinkedHashMap<>(VerbArgs.capture(args));
            if (expansion.fromFile()) flags.put("file", "yes");
            try {
                exit = VerbDispatch.run(verb, flags, replyOut, replyErr);
            } catch (RuntimeException failure) {
                replyErr.println("error: " + SecretRedactor.scrub(failure.getMessage() == null
                        ? failure.getClass().getSimpleName() : failure.getMessage()));
                exit = 1;
            }
        } else {
            exit = PkbMain.runClient(project, args, replyOut, replyErr);
        }
        String body = stdout.toString(StandardCharsets.UTF_8).strip();
        String diagnostics = stderr.toString(StandardCharsets.UTF_8);
        PkbMain.writeUtf8(err, diagnostics);
        JsonNode reply = parse(body);
        if (reply != null && reply.isObject() && reply.path("v").asInt() == AgentEnvelope.VERSION
                && reply.has("op") && reply.has("items") && reply.has("ok") && reply.has("trunc")) {
            emit(out, reply);
            return exit;
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        if (local && !help && reply != null && reply.isObject()) {
            reply.fields().forEachRemaining(field -> fields.put(field.getKey(), JSON.convertValue(field.getValue(), Object.class)));
        } else if (!body.isEmpty()) {
            fields.put("lines", body.lines().toList());
        }
        if (exit == PkbMain.HOP_MISS) {
            fields.put("error", "controller is not running or unreachable");
            fields.put("fix", "check controller-status and start the controller when needed");
        } else if (exit != 0) {
            fields.put("error", diagnostics.lines().filter(line -> line.startsWith("error: "))
                    .map(line -> line.substring("error: ".length())).findFirst().orElse("command failed"));
            diagnostics.lines().filter(line -> line.startsWith("fix: "))
                    .map(line -> line.substring("fix: ".length())).findFirst()
                    .ifPresent(fix -> fields.put("fix", fix));
        }
        emit(out, AgentEnvelope.apply(fields, exit, verb, project, null));
        return exit;
    }

    private static int invalidArguments(PrintStream out, String verb, IllegalArgumentException failure) throws IOException {
        String message = failure.getMessage();
        String error = message.lines().findFirst().orElse("invalid arguments").replaceFirst("^error: ", "");
        String fix = message.lines().filter(line -> line.startsWith("fix: ")).findFirst()
                .map(line -> line.substring("fix: ".length())).orElse("check the row arguments");
        emit(out, AgentEnvelope.apply(Map.of("error", error, "fix", fix), 2, verb, null, null));
        return 2;
    }

    private static JsonNode parse(String text) {
        try {
            return JSON.readTree(text);
        } catch (JsonProcessingException invalid) {
            return null;
        }
    }

    private static void emit(PrintStream out, Object envelope) throws IOException {
        PkbMain.writeUtf8(out, JSON.writeValueAsString(envelope) + "\n");
    }
}
