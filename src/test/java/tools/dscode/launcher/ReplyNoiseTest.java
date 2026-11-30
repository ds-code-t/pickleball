package tools.dscode.launcher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.dscode.common.agentfast.AgentEnvelope;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReplyNoiseTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path project;

    @Test
    void defaultFailurePointsToHelpInOneLine() {
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        int exit = WorkbenchAgentCommands.run(new String[]{"start", project.toString()},
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        String error = err.toString(StandardCharsets.UTF_8);
        assertEquals(2, exit, error);
        assertEquals(List.of("error: start requires --url and --browser", "fix: help start"),
                error.lines().toList());
        assertTrue(WorkbenchCliHelp.forTopic("start").contains("Opens the browser"));
    }

    @Test
    void findFieldsProjectWithoutChangingJsonFormat() throws Exception {
        Reply normal = find("Save");
        Reply projected = find("Save", "--fields=handle,name");
        assertEquals(0, projected.exit(), projected.error());
        JsonNode original = normal.body().path("items").get(0);
        var expected = JSON.createObjectNode();
        expected.set("handle", original.path("handle"));
        expected.set("name", original.path("name"));
        assertEquals(expected, projected.body().path("items").get(0));
    }

    @Test
    void compactFindKeepsItsHitsAndContinuationWithoutReplyMetadata() throws Exception {
        Reply normal = find("Save");
        Reply compact = find("Save", "--compact");
        assertEquals(0, normal.exit());
        assertEquals(0, compact.exit());
        assertTrue(normal.body().has("state"));
        assertTrue(normal.body().has("timing"));
        assertEquals(normal.body().path("items"), compact.body().path("items"));
        assertFalse(compact.body().path("next").asText().isBlank());
        for (String key : new String[]{"recent", "cursors", "state", "timing", "elapsedMs", "doc_version"}) {
            assertFalse(compact.body().has(key), compact.body().toString());
        }
    }

    @Test
    void compactFailurePrintsOneErrorAndNoUsageEcho() throws Exception {
        Reply compact = find("Save", "--compact", "--fields=zzz");
        assertNotEquals(0, compact.exit());
        assertEquals("", compact.error());
        assertTrue(compact.body().path("err").path("msg").asText().contains("unknown field"));
        assertFalse(compact.body().path("err").path("fix").asText().isBlank());
        assertFalse(compact.body().has("error"));
        assertFalse(compact.body().has("sum"));
    }

    @Test
    void compactDropsOnlyAnEqualDocumentVersionAlias() throws Exception {
        String original = """
                {"docVersion":"new","doc_version":"new","recent":[{"id":"ask-1"}],"cursors":{"chat":"1"},"next":"c.1"}
                """;
        JsonNode compact = JSON.readTree(AgentEnvelope.compact(original));
        assertEquals("new", compact.path("docVersion").asText());
        assertEquals("c.1", compact.path("next").asText());
        for (String key : List.of("doc_version", "recent", "cursors")) assertFalse(compact.has(key));
        JsonNode distinct = JSON.readTree(AgentEnvelope.compact("""
                {"docVersion":"new","doc_version":"old"}
                """));
        assertEquals("old", distinct.path("doc_version").asText());
    }

    private Reply find(String query, String... flags) throws Exception {
        Path fixture = project.resolve("notes.json");
        Files.writeString(fixture, """
                {"role":"window","name":"Notes","x":0,"y":0,"width":200,"height":100,"children":[
                  {"role":"button","name":"Save","x":10,"y":10,"width":40,"height":20}
                ]}
                """);
        var args = new ArrayList<>(List.of("find", project.toString(),
                "--target=desktop:app~Notes", "--fixture=" + fixture, "--query=" + query));
        args.addAll(List.of(flags));
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        int exit = WorkbenchAgentCommands.run(args.toArray(String[]::new),
                new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Reply(exit, JSON.readTree(out.toString(StandardCharsets.UTF_8)), err.toString(StandardCharsets.UTF_8));
    }

    private record Reply(int exit, JsonNode body, String error) {}
}
