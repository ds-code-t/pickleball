package tools.dscode.control.protocol;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Bounded agent events the next ui-poll or chat-poll can read. No tokens. */
public final class AgentEvents {
    public static final String RELATIVE = ".pickleball/agent-events.jsonl";

    private static final long MAX_SEGMENT_BYTES = 16 * 1024 * 1024;
    private static final String OFFSET = "{\"event\":\"journal_offset\",\"offset\":\"";

    private AgentEvents() {
    }

    public static Path file(Path project) {
        Path root = project == null ? Path.of("") : project;
        return root.resolve(RELATIVE);
    }

    public static void append(Path project, String event, String sessionId) {
        String name = event == null || event.isBlank() ? "event" : event;
        String session = sessionId == null ? "" : sessionId;
        String line = "{\"event\":\"" + escape(name) + "\",\"sessionId\":\"" + escape(session)
                + "\",\"at\":\"" + Instant.now() + "\"}\n";
        appendLine(project, line);
    }

    public record Slice(List<Map<String, String>> events, int next) {
    }

    /** One journal row with its stable, one-based cursor. */
    public record Row(int cursor, Map<String, String> fields) {
    }

    public record Journal(List<Row> rows, int next) {
    }

    /** Paths removed by explicit event cleanup. The lock file remains available to writers. */
    public static List<Path> segments(Path project) {
        Path active = file(project);
        return List.of(active, active.resolveSibling(active.getFileName() + ".1"));
    }

    public static synchronized void clear(Path project) throws IOException {
        List<Path> files = segments(project);
        if (files.stream().noneMatch(Files::exists)) return;
        try (FileChannel channel = lockChannel(files.getFirst()); var lock = channel.lock()) {
            int cursor = Math.max(readSegment(files.getFirst(), 0, null), readSegment(files.getLast(), 0, null));
            ByteBuffer bytes = ByteBuffer.allocate(Integer.BYTES).putInt(Math.max(cursor, cursorFloor(channel)));
            bytes.flip();
            channel.position(0);
            while (bytes.hasRemaining()) channel.write(bytes);
            for (Path path : files.reversed()) Files.deleteIfExists(path);
        }
    }

    private static Path lockFile(Path target) {
        return target.resolveSibling("agent-events.lock");
    }

    private static FileChannel lockChannel(Path target) throws IOException {
        return FileChannel.open(lockFile(target),
                StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE);
    }

    /** Last cursor discarded by explicit cleanup. Kept separately from the event payloads. */
    private static int cursorFloor(FileChannel channel) throws IOException {
        ByteBuffer bytes = ByteBuffer.allocate(Integer.BYTES);
        channel.position(0);
        while (bytes.hasRemaining()) {
            if (channel.read(bytes) < 0) return 0;
        }
        return bytes.getInt(0);
    }

    private static synchronized void appendLine(Path project, String line) {
        List<Path> files = segments(project);
        Path target = files.getFirst();
        Path previous = files.getLast();
        try {
            Files.createDirectories(target.getParent());
            try (FileChannel channel = lockChannel(target); var lock = channel.lock()) {
                if (Files.isRegularFile(target) && Files.size(target) >= MAX_SEGMENT_BYTES) {
                    Files.move(target, previous, StandardCopyOption.REPLACE_EXISTING);
                }
                if (!Files.exists(target)) {
                    int next = Math.max(cursorFloor(channel), readSegment(previous, 0, null));
                    if (next > 0) line = OFFSET + next + "\"}\n" + line;
                }
                Files.writeString(target, line, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
        } catch (IOException ignored) {
            // A later poll reports the missing event without throwing on the browser thread.
        }
    }

    private static int readSegment(Path path, int after, List<Row> rows) throws IOException {
        if (!Files.isRegularFile(path)) return 0;
        try (var reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String line = reader.readLine();
            int cursor = 0;
            if (line != null && line.startsWith(OFFSET)) {
                cursor = Integer.parseInt(jsonField(line, "offset"));
                line = reader.readLine();
            }
            for (; line != null; line = reader.readLine()) {
                cursor++;
                if (rows == null || cursor <= after) continue;
                Map<String, String> fields = parseObject(line);
                if (!fields.isEmpty()) rows.add(new Row(cursor, fields));
            }
            return cursor;
        }
    }

    /** The retained rows after a cursor, plus the latest cursor even when no rows matched. */
    public static synchronized Journal journal(Path project, int after) {
        List<Path> files = segments(project);
        Path active = files.getFirst();
        if (!Files.exists(lockFile(active)) && files.stream().noneMatch(Files::isRegularFile)) {
            return new Journal(List.of(), 0);
        }
        List<Row> rows = new ArrayList<>();
        try (FileChannel channel = lockChannel(active); var lock = channel.lock()) {
            int previous = readSegment(files.getLast(), after, rows);
            int next = readSegment(active, after, rows);
            return new Journal(rows, Math.max(Math.max(previous, next), cursorFloor(channel)));
        } catch (IOException ignored) {
            return new Journal(List.of(), 0);
        }
    }

    /** The latest event cursor, including the checkpoint left by cleanup. */
    public static int lineCount(Path project) {
        return journal(project, Integer.MAX_VALUE).next();
    }

    public static Slice after(Path project, String sessionId, int afterLine) {
        Journal journal = journal(project, afterLine);
        List<Map<String, String>> rows = new ArrayList<>();
        for (Row row : journal.rows()) {
            Map<String, String> fields = row.fields();
            String event = fields.getOrDefault("event", "");
            String session = fields.getOrDefault("sessionId", "");
            if ("browser_lost".equals(event)
                    || ("session_ended".equals(event) && (session.isBlank() || session.equals(sessionId)))) {
                rows.add(lifecycle(fields));
            }
        }
        return new Slice(rows, Math.max(afterLine, journal.next()));
    }

    private static Map<String, String> lifecycle(Map<String, String> fields) {
        return Map.of("event", fields.getOrDefault("event", ""),
                "sessionId", fields.getOrDefault("sessionId", ""), "at", fields.getOrDefault("at", ""));
    }

    /** Last lifecycle events, oldest first. */
    public static List<Map<String, String>> tail(Path project, int limit) {
        List<Map<String, String>> rows = lines(project).stream()
                .filter(row -> "browser_lost".equals(row.get("event")) || "session_ended".equals(row.get("event")))
                .map(AgentEvents::lifecycle).toList();
        return limit <= 0 ? rows : rows.subList(Math.max(0, rows.size() - limit), rows.size());
    }

    private static String jsonField(String line, String name) {
        String key = "\"" + name + "\":\"";
        int start = line.indexOf(key);
        if (start < 0) return "";
        start += key.length();
        int end = line.indexOf('"', start);
        if (end < 0) return "";
        return line.substring(start, end);
    }

    /** One JSON object of string fields, appended to the same session stream. */
    public static void appendObject(Path project, Map<String, String> fields) {
        if (fields == null || fields.isEmpty()) return;
        StringBuilder line = new StringBuilder("{");
        boolean any = false;
        for (Map.Entry<String, String> entry : fields.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) continue;
            if (any) line.append(',');
            any = true;
            line.append('"').append(escape(entry.getKey())).append("\":\"");
            line.append(escape(entry.getValue())).append('"');
        }
        if (!any) return;
        line.append("}\n");
        appendLine(project, line.toString());
    }

    /** Retained rows in file order. */
    public static List<Map<String, String>> lines(Path project) {
        return journal(project, 0).rows().stream().map(Row::fields).toList();
    }

    public static Map<String, String> parseObject(String line) {
        Map<String, String> row = new LinkedHashMap<>();
        if (line == null) return row;
        int index = line.indexOf('{');
        if (index < 0) return row;
        index++;
        while (index < line.length()) {
            char ch = line.charAt(index);
            if (ch == '}' || ch == '\n' || ch == '\r') break;
            if (ch == ' ' || ch == ',' || ch == '\t') {
                index++;
                continue;
            }
            if (ch != '"') break;
            int[] end = new int[1];
            String key = readString(line, index, end);
            if (key == null) break;
            index = end[0];
            while (index < line.length() && (line.charAt(index) == ' ' || line.charAt(index) == ':')) index++;
            if (index >= line.length() || line.charAt(index) != '"') break;
            String value = readString(line, index, end);
            if (value == null) break;
            index = end[0];
            row.put(key, value);
        }
        return row;
    }

    private static String readString(String line, int quote, int[] end) {
        if (quote >= line.length() || line.charAt(quote) != '"') return null;
        StringBuilder value = new StringBuilder();
        for (int index = quote + 1; index < line.length(); index++) {
            char ch = line.charAt(index);
            if (ch == '"') {
                end[0] = index + 1;
                return value.toString();
            }
            if (ch != '\\' || index + 1 >= line.length()) {
                value.append(ch);
                continue;
            }
            char next = line.charAt(++index);
            switch (next) {
                case 'n' -> value.append('\n');
                case 'r' -> value.append('\r');
                case 't' -> value.append('\t');
                case 'u' -> {
                    if (index + 4 >= line.length()) return null;
                    value.append((char) Integer.parseInt(line.substring(index + 1, index + 5), 16));
                    index += 4;
                }
                default -> value.append(next);
            }
        }
        return null;
    }

    private static String escape(String value) {
        String raw = value == null ? "" : value;
        StringBuilder json = new StringBuilder();
        for (int index = 0; index < raw.length(); index++) {
            char ch = raw.charAt(index);
            switch (ch) {
                case '"' -> json.append("\\\"");
                case '\\' -> json.append("\\\\");
                case '\n' -> json.append("\\n");
                case '\r' -> json.append("\\r");
                case '\t' -> json.append("\\t");
                default -> {
                    if (ch < 0x20) json.append(String.format("\\u%04x", (int) ch));
                    else json.append(ch);
                }
            }
        }
        return json.toString();
    }
}

