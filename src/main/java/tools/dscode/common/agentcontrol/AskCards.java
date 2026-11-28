package tools.dscode.common.agentcontrol;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Typed ask cards. Answers that are not in the listed options are rejected. */
public final class AskCards {
    private AskCards() {
    }

    public static Map<String, Object> open(Path project, String session, String id, String type, String prompt, List<String> options) throws IOException {
        Card card = open(project, session, id, type, prompt, options, "", false);
        return toMap(card.data(), card.session());
    }

    record Card(String session, ObjectNode data) {
        String id() { return data.path("id").asText(); }
        String run() { return data.path("run").asText(); }
        String token() { return data.path("token").asText(); }
        boolean shown() { return data.path("shown").asBoolean(); }
        boolean answered() { return "answered".equals(data.path("state").asText()); }
        boolean open() { return "open".equals(data.path("state").asText()); }
        boolean sensitive() { return data.path("sensitive").asBoolean(); }
        String type() { return data.path("type").asText(); }
        String value() { return data.path("value").asText(""); }
        Map<String, Object> reply() { return toMap(data, session); }
    }

    static Card open(Path project, String session, String id, String type, String prompt, List<String> options,
                     String run, boolean sensitive) throws IOException {
        String scope = sessionOf(project, session);
        return update(project, scope, cards -> {
            int next = cards.size() + 1;
            while (find(cards, "q" + next) != null) next++;
            String useId = id == null || id.isBlank() ? "q" + next : id.trim();
            long now = System.currentTimeMillis();
            ObjectNode card = AgentStore.JSON.createObjectNode();
            card.put("id", useId);
            card.put("type", type);
            card.put("prompt", prompt == null ? "" : prompt);
            ArrayNode listed = card.putArray("options");
            if (options != null) options.forEach(listed::add);
            card.putNull("value");
            card.put("run", run);
            card.put("sensitive", sensitive);
            card.put("token", UUID.randomUUID().toString());
            card.put("state", "open");
            card.put("at", now);
            card.put("changed", now);
            cards.removeIf(previous -> useId.equals(previous.path("id").asText()));
            cards.add(card);
            return new Card(scope, card);
        });
    }

    /** Stores a listed choice. An unknown choice throws {@code error:} / {@code fix:}. */
    public static void answer(Path project, String session, String id, String value) throws IOException {
        answer(project, session, id, null, value, false);
    }

    static Card answer(Path project, String session, String id, String token, String value, boolean filled)
            throws IOException {
        String scope = sessionOf(project, session);
        return update(project, scope, cards -> {
            ObjectNode card = find(cards, id);
            if (card == null) {
                throw new IllegalArgumentException("error: no ask card " + id + "\nfix: ask --type=choice --id=" + id);
            }
            if (token != null && !token.equals(card.path("token").asText())) return null;
            String useValue = value == null ? "" : value.trim();
            boolean sensitive = card.path("sensitive").asBoolean();
            if (!(filled && sensitive)) validate(card, useValue);
            if (!sensitive) card.put("value", useValue);
            card.put("state", "answered");
            card.put("changed", System.currentTimeMillis());
            return new Card(scope, card);
        });
    }

    private static void validate(ObjectNode card, String value) {
        if (value.isBlank()) {
            throw new IllegalArgumentException("error: missing answer\nfix: pass a value from --options");
        }
        String type = card.path("type").asText("");
        if (!"choice".equals(type) && !"confirm".equals(type)) return;
        List<String> options = new ArrayList<>();
        for (JsonNode option : card.path("options")) options.add(option.asText());
        if (!options.contains(value)) {
            String fix = card.path("shown").asBoolean() ? "use one of " + String.join(", ", options) : "use a value from --options";
            throw new IllegalArgumentException("error: option is not listed\nfix: " + fix);
        }
    }

    static Card get(Path project, String session, String id) throws IOException {
        String scope = sessionOf(project, session);
        ObjectNode card = find(read(project, scope), id);
        return card == null ? null : new Card(scope, card);
    }

    static Card resolve(Path project, String session, String id) throws IOException {
        Card local = get(project, session, id);
        if (local != null || id == null || id.isBlank() || (session != null && !session.isBlank())) return local;
        // A helper using the default scope may answer a shown card opened in another run.
        Path dir = file(project, sessionOf(project, session)).getParent();
        if (!Files.isDirectory(dir)) return null;
        Card match = null;
        try (var files = Files.newDirectoryStream(dir, "*.json")) {
            for (Path path : files) {
                String name = path.getFileName().toString();
                Card candidate = get(project, name.substring(0, name.length() - 5), id);
                if (candidate == null || !candidate.shown()) continue;
                if (match != null) throw new IllegalArgumentException("error: ambiguous ask card " + id + "\nfix: pass --session");
                match = candidate;
            }
        }
        return match;
    }

    static void mark(Path project, Card card, String state, boolean shown) throws IOException {
        update(project, card.session(), cards -> {
            ObjectNode stored = find(cards, card.id());
            if (stored != null && card.token().equals(stored.path("token").asText())
                    && "open".equals(stored.path("state").asText())) {
                stored.put("shown", shown);
                stored.put("state", state);
                stored.put("changed", System.currentTimeMillis());
            }
            return null;
        });
    }

    /** The existing recent-card reply shape, backed by the same records as ask and answer. */
    public static List<Object> recent(Path project, String session) {
        try {
            List<ObjectNode> cards = read(project, sessionOf(project, session));
            List<Object> rows = new ArrayList<>();
            for (ObjectNode card : cards.subList(Math.max(0, cards.size() - 8), cards.size())) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("id", "ask-" + card.path("id").asText());
                row.put("title", shortText(card.path("prompt").asText()));
                String value = card.path("value").asText("");
                row.put("state", card.path("state").asText(value.isBlank() ? "open" : "answered"));
                row.put("at", card.path("at").asLong());
                row.put("changed", card.path("changed").asLong());
                if (!value.isBlank()) row.put("choice", shortText(value));
                rows.add(row);
            }
            return rows;
        } catch (IOException failure) {
            return List.of();
        }
    }

    private static String shortText(String value) {
        return value.substring(0, Math.min(80, value.length()));
    }

    private static synchronized <T> T update(Path project, String session,
                                             java.util.function.Function<List<ObjectNode>, T> change) throws IOException {
        Path file = file(project, session);
        Files.createDirectories(file.getParent());
        Path lock = file.resolveSibling(file.getFileName() + ".lock");
        try (var channel = FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var ignored = channel.lock()) {
            List<ObjectNode> cards = read(project, session);
            T result = change.apply(cards);
            write(file, cards);
            return result;
        }
    }

    /** The newest answered card, or null when none has a value yet. */
    public static Map<String, Object> answered(Path project, String session) {
        String useSession = sessionOf(project, session);
        List<ObjectNode> cards;
        try {
            cards = read(project, useSession);
        } catch (IOException failure) {
            return null;
        }
        ObjectNode latest = null;
        for (ObjectNode card : cards) {
            if (!card.path("value").isNull() && !card.path("value").asText("").isBlank()) latest = card;
        }
        return latest == null ? null : toMap(latest, useSession);
    }

    static String sessionOf(Path project, String session) {
        if (session != null && !session.isBlank()) return session.trim();
        String current = SpineSession.current(project);
        return current == null || current.isBlank() ? "session" : current;
    }

    private static ObjectNode find(List<ObjectNode> cards, String id) {
        if (id == null || id.isBlank()) return cards.isEmpty() ? null : cards.get(cards.size() - 1);
        for (int i = cards.size() - 1; i >= 0; i--) {
            ObjectNode card = cards.get(i);
            if (id.equals(card.path("id").asText())) return card;
        }
        return null;
    }

    private static Map<String, Object> toMap(ObjectNode card, String session) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", card.path("id").asText(""));
        map.put("type", card.path("type").asText(""));
        map.put("prompt", card.path("prompt").asText(""));
        map.put("session", session);
        List<String> options = new ArrayList<>();
        for (JsonNode option : card.path("options")) options.add(option.asText());
        map.put("options", options);
        if (card.path("value").isNull() || card.path("value").asText("").isBlank()) map.put("value", null);
        else map.put("value", card.path("value").asText(""));
        return map;
    }

    private static List<ObjectNode> read(Path project, String session) throws IOException {
        Path file = file(project, session);
        List<ObjectNode> cards = new ArrayList<>();
        if (!Files.isRegularFile(file)) return cards;
        JsonNode node = AgentStore.JSON.readTree(Files.readString(file, StandardCharsets.UTF_8));
        if (node != null && node.isArray()) {
            for (JsonNode item : node) if (item.isObject()) cards.add((ObjectNode) item);
        }
        return cards;
    }

    private static void write(Path file, List<ObjectNode> cards) throws IOException {
        ArrayNode array = AgentStore.JSON.createArrayNode();
        cards.forEach(array::add);
        Path temporary = Files.createTempFile(file.getParent(), "cards-", ".tmp");
        try {
            Files.writeString(temporary, AgentStore.JSON.writeValueAsString(array), StandardCharsets.UTF_8);
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static Path file(Path project, String session) {
        Path root = project == null ? Path.of("") : project;
        String safe = session.replaceAll("[^A-Za-z0-9._-]", "_");
        return root.resolve(".pickleball").resolve("workbench-ui").resolve("cards").resolve(safe + ".json");
    }
}
