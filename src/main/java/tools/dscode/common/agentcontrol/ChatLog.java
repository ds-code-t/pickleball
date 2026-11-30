package tools.dscode.common.agentcontrol;

import com.fasterxml.jackson.databind.JsonNode;
import tools.dscode.common.composite.CompositeLog;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Per-run chat channels. One JSON line per message. Ids continue from the stored log. */
final class ChatLog {
    private ChatLog() {
    }

    record Message(String id, String at, String source, String agent, String channel, String text, String pageId, String ref, String action) {
    }

    static Message send(Path project, String runId, String channel, String source, String agent, String text) throws IOException {
        return send(project, runId, channel, source, agent, text, "");
    }

    static Message send(Path project, String runId, String channel, String source, String agent, String text, String pageId) throws IOException {
        return send(project, runId, channel, source, agent, text, pageId, "", "");
    }

    static Message send(Path project, String runId, String channel, String source, String agent, String text, String pageId, String ref, String action) throws IOException {
        String useChannel = channel == null || channel.isBlank() ? "run" : channel;
        String useSource = normalizeSource(source);
        if (text == null || text.isBlank()) throw new IllegalArgumentException("missing text");
        synchronized (ChatLog.class) {
            Path chat = file(project, runId, useChannel);
            Path lockFile = chat.resolveSibling(chat.getFileName() + ".lock");
            AgentStore.ensure(lockFile.getParent());
            try (FileChannel locked = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 FileLock ignored = locked.lock()) {
                long next = maxId(project, runId, useChannel) + 1;
                Message message = new Message(
                        Long.toString(next),
                        AgentStore.now(),
                        useSource,
                        agent == null ? "" : agent,
                        useChannel,
                        text,
                        pageId == null ? "" : pageId.trim(),
                        ref == null ? "" : ref.trim(),
                        action == null ? "" : action.trim()
                );
                java.util.Map<String, Object> stored = new LinkedHashMap<>();
                stored.put("id", message.id());
                stored.put("at", message.at());
                stored.put("source", message.source());
                stored.put("agent", message.agent());
                stored.put("channel", message.channel());
                stored.put("text", message.text());
                stored.put("ref", message.ref());
                stored.put("action", message.action());
                if (!message.pageId().isBlank()) stored.put("pageId", message.pageId());
                AgentStore.appendCapped(chat, AgentStore.JSON.writeValueAsString(stored));
                CompositeLog.info("chat", "send source=" + useSource + " channel=" + useChannel + " agent=" + message.agent() + " id=" + message.id());
                tools.dscode.common.agentfast.PushWake.signal();
                return message;
            }
        }
    }

    /**
     * Stores a person's panel line once (HCR-12). The page pushes it through the binding as it is sent and the
     * panel queue drains it again later; the page id is the key, so the second copy is dropped. Returns null when
     * the line was already stored.
     */
    static Message sendHumanOnce(Path project, String runId, String text, String pageId) throws IOException {
        String page = pageId == null ? "" : pageId.trim();
        synchronized (ChatLog.class) {
            if (!page.isBlank()) {
                for (Message message : read(project, runId, "run")) {
                    if (page.equals(message.pageId())) return null;
                }
            }
            return send(project, runId, null, "human", "", text, page);
        }
    }

    /** The live {@code start} session id that keys chat, or blank when there is no live session. */
    static String liveScope(Path project) {
        String scoped = scope(project, "");
        return scoped == null ? "" : scoped;
    }

    static List<Message> history(Path project, String runId, String channel, int limit) throws IOException {
        String useChannel = channel == null || channel.isBlank() ? "run" : channel;
        List<Message> all = read(project, runId, useChannel);
        CompositeLog.info("chat", "receive channel=" + useChannel + " count=" + all.size());
        if (limit > 0 && all.size() > limit) return List.copyOf(all.subList(all.size() - limit, all.size()));
        return all;
    }

    static List<Message> poll(Path project, String runId, String channel, String after) throws IOException {
        List<Message> all = history(project, runId, channel, 0);
        if (after == null || after.isBlank()) return all;
        List<Message> newer = new ArrayList<>();
        boolean seen = false;
        for (Message message : all) {
            if (seen) newer.add(message);
            else if (message.id().equals(after)) seen = true;
        }
        return seen ? newer : all;
    }

    static List<Message> pollSince(Path project, String runId, String channel, long cursor) throws IOException {
        return history(project, runId, channel, 0).stream()
                .filter(message -> longOrZero(message.id()) > cursor)
                .toList();
    }

    private static List<Message> read(Path project, String runId, String channel) throws IOException {
        List<Message> messages = new ArrayList<>();
        for (String line : AgentStore.readGroup(file(project, runId, channel))) {
            JsonNode node = AgentStore.JSON.readTree(line);
            messages.add(new Message(
                    node.path("id").asText(""),
                    node.path("at").asText(""),
                    node.path("source").asText("agent"),
                    node.path("agent").asText(""),
                    node.path("channel").asText(channel),
                    node.path("text").asText(""),
                    node.path("pageId").asText(""),
                    node.path("ref").asText(""),
                    node.path("action").asText("")
            ));
        }
        return messages;
    }

    static String latestId(Path project, String runId, String channel) throws IOException {
        String useChannel = channel == null || channel.isBlank() ? "run" : channel;
        return Long.toString(maxId(project, runId, useChannel));
    }

    private static long maxId(Path project, String runId, String channel) throws IOException {
        long max = 0L;
        for (String line : AgentStore.readGroup(file(project, runId, channel))) {
            JsonNode node = AgentStore.JSON.readTree(line);
            max = Math.max(max, longOrZero(node.path("id").asText("")));
        }
        return max;
    }

    private static long longOrZero(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException failure) {
            return 0L;
        }
    }

    private static String normalizeSource(String source) {
        if (source == null || source.isBlank()) return "agent";
        String token = source.trim().toLowerCase(Locale.ROOT);
        if (!token.equals("agent") && !token.equals("human") && !token.equals("system")) {
            throw new IllegalArgumentException("source is agent, human, or system");
        }
        return token;
    }

    private static Path file(Path project, String runId, String channel) {
        String safe = channel.replaceAll("[^A-Za-z0-9._-]", "_");
        return AgentStore.root(project, scope(project, runId)).resolve("chat").resolve(safe + ".jsonl");
    }

    /**
     * The run whose chat log a caller reads and writes. On a live {@code start} session the panel is one
     * conversation shared by every run id on it (the agent and a human-locked helper each have their own run id),
     * so chat is kept under the session id. Without a live session chat stays per run.
     */
    static String scope(Path project, String runId) {
        Path root = project == null ? Path.of("").toAbsolutePath() : project.toAbsolutePath().normalize();
        Path file = root.resolve(".pickleball").resolve("consumer-session.json");
        if (!java.nio.file.Files.isRegularFile(file)) return runId;
        try {
            JsonNode session = AgentStore.JSON.readTree(java.nio.file.Files.readString(file));
            String id = session.path("id").asText("");
            return session.path("live").asBoolean(false) && !id.isBlank() ? id : runId;
        } catch (IOException | RuntimeException unreadable) {
            return runId;
        }
    }

    static Map<String, Object> toMap(Message message) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", message.id());
        map.put("at", message.at());
        map.put("source", message.source());
        map.put("agent", message.agent());
        map.put("channel", message.channel());
        map.put("text", message.text());
        map.put("ref", message.ref() == null ? "" : message.ref());
        map.put("action", message.action() == null ? "" : message.action());
        if (message.pageId() != null && !message.pageId().isBlank()) map.put("pageId", message.pageId());
        return map;
    }
}
