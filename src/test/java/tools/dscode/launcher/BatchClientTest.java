package tools.dscode.launcher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import tools.dscode.store.StoreTestProcesses;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BatchClientTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CLIENT = "tools.dscode.launcher.PkbMain";
    private static final String LAUNCHER = "tools.dscode.launcher.PickleballWorkbenchLauncher";

    @TempDir
    Path project;

    @Test
    @Timeout(45)
    void helpListsBatchCoverageAndAnUnavailableRowDoesNotStopTheBatch() throws Exception {
        Process help = launch(LAUNCHER, "help", "batch");
        String usage = new String(help.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, help.waitFor());
        String[] sections = usage.split("Unavailable in batch:\n", 2);
        assertEquals(2, sections.length, usage);
        assertTrue(sections[0].contains("Available in batch"), usage);
        for (String verb : List.of("help", "controller-ping", "aria-snap", "page-history", "emulate", "drop")) {
            assertTrue(sections[0].contains("\n  " + verb + "\n"), usage);
        }
        assertTrue(sections[1].contains("controller-stop - unavailable (controller lifecycle"), usage);

        Path file = project.resolve("coverage.ndjson");
        Files.writeString(file, """
                ["controller-stop"]
                ["browser-events","--args-json={\\"follow\\":true}"]
                ["aria-snap"]
                ["help","drop"]
                """);
        Process batch = launch(CLIENT, "batch", "--file=" + file);
        try (var replies = batch.inputReader(StandardCharsets.UTF_8)) {
            JsonNode unavailable = JSON.readTree(replies.readLine());
            assertEquals("controller-stop", unavailable.path("op").asText());
            assertEquals("verb is unavailable in batch", unavailable.path("err").path("msg").asText());
            JsonNode streaming = JSON.readTree(replies.readLine());
            assertEquals("browser-events", streaming.path("op").asText());
            assertEquals("verb is unavailable in batch", streaming.path("err").path("msg").asText());
            assertTrue(streaming.path("reason").asText().contains("streaming output"));
            JsonNode gated = JSON.readTree(replies.readLine());
            assertEquals("aria-snap", gated.path("op").asText());
            assertEquals("missing session", gated.path("err").path("msg").asText());
            JsonNode localHelp = JSON.readTree(replies.readLine());
            assertEquals("help", localHelp.path("op").asText());
            assertTrue(localHelp.path("ok").asBoolean(), localHelp.toString());
            assertTrue(localHelp.toString().contains("Usage: drop"), localHelp.toString());
            assertNull(replies.readLine());
            assertEquals(2, batch.waitFor());
        } finally {
            batch.destroyForcibly();
        }
    }

    @Test
    @Timeout(90)
    void covers_command_batch() throws Exception {
        withController(() -> {
            List<List<String>> commands = List.of(List.of("controller-ping"),
                    List.of("ref", "--id=s9.h99"), List.of("controller-ping"));
            List<JsonNode> expected = new ArrayList<>();
            for (List<String> command : commands) {
                Process single = launch(CLIENT, command.toArray(String[]::new));
                try (var replies = single.inputReader(StandardCharsets.UTF_8)) {
                    expected.add(withoutTiming(replies.readLine()));
                    assertNull(replies.readLine());
                    assertEquals("ref".equals(command.getFirst()) ? 1 : 0, single.waitFor());
                } finally {
                    single.destroyForcibly();
                }
            }

            Process batch = launch(CLIENT, "batch");
            long clientPid = batch.pid();
            try (var input = batch.outputWriter(StandardCharsets.UTF_8);
                 var replies = batch.inputReader(StandardCharsets.UTF_8)) {
                for (int index = 0; index < 30; index++) {
                    int command = index % commands.size();
                    input.write(JSON.writeValueAsString(commands.get(command)));
                    input.newLine();
                    input.flush();
                    assertEquals(expected.get(command), withoutTiming(replies.readLine()));
                    assertTrue(batch.isAlive(), "client exited before stdin closed");
                    assertEquals(clientPid, batch.pid());
                    List<ProcessHandle> childJvms = batch.descendants()
                            .filter(child -> child.info().command().orElse("").matches("(?i).*[/\\\\]java(?:\\.exe)?"))
                            .toList();
                    assertTrue(childJvms.isEmpty(), () -> "batch spawned JVMs: "
                            + childJvms.stream().map(ProcessHandle::info).toList());
                }
                batch.getOutputStream().close();
                assertNull(replies.readLine());
                assertEquals(1, batch.waitFor());
            } finally {
                batch.destroyForcibly();
            }
        });
    }

    @Test
    @Timeout(45)
    void launcherReadsFileAndContinuesAfterMalformedRow() throws Exception {
        withController(() -> {
            Path file = project.resolve("batch with spaces.ndjson");
            Files.writeString(file, "\n{}\n[\"ref\",\"--id=s9.h99\",\"--compact\"]\n[\"controller-ping\"]\n");
            Process batch = launch(LAUNCHER, "batch", "--file=" + file);
            try (var replies = batch.inputReader(StandardCharsets.UTF_8)) {
                JsonNode error = JSON.readTree(replies.readLine());
                assertEquals("batch", error.path("op").asText());
                assertFalse(error.path("ok").asBoolean());
                JsonNode compact = JSON.readTree(replies.readLine());
                assertEquals("ref", compact.path("op").asText());
                assertEquals("unknown ref", compact.path("err").path("msg").asText());
                assertFalse(compact.has("state"));
                assertTrue(JSON.readTree(replies.readLine()).path("ok").asBoolean());
                assertNull(replies.readLine());
                assertEquals(2, batch.waitFor());
            } finally {
                batch.destroyForcibly();
            }
        });
    }

    @Test
    @Timeout(45)
    void reportsControllerStagesForFirstRequestAfterIdle() throws Exception {
        withController(() -> {
            ProcessBuilder builder = new ProcessBuilder(StoreTestProcesses.java(List.of(
                    "-cp", System.getProperty("java.class.path"), CLIENT, "batch")))
                    .directory(project.toFile());
            builder.environment().put("PKB_CLIENT_TIMING", "1");
            Process batch = builder.start();
            try (var input = batch.outputWriter(StandardCharsets.UTF_8);
                 var replies = batch.inputReader(StandardCharsets.UTF_8)) {
                input.write("[\"controller-ping\"]\n");
                input.flush();
                assertTrue(JSON.readTree(replies.readLine()).has("ms"));
                Thread.sleep(200);
                input.write("[\"ref\",\"--id=s9.h99\"]\n");
                input.flush();
                assertEquals("ref", JSON.readTree(replies.readLine()).path("op").asText());
                batch.getOutputStream().close();
                assertEquals(1, batch.waitFor());
                String diagnostics = new String(batch.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
                var timing = java.util.regex.Pattern.compile(
                        "client-timing .*controllerIdleMs=(\\d+) .*controllerDispatchMs=\\d+ controllerVerbMs=\\d+")
                        .matcher(diagnostics.lines().reduce((first, last) -> last).orElse(""));
                assertTrue(timing.find(), diagnostics);
                assertTrue(Long.parseLong(timing.group(1)) >= 150, diagnostics);
            } finally {
                batch.destroyForcibly();
            }
        });
    }

    private void withController(CheckedAction test) throws Exception {
        Process server = launch(CLIENT, "controller-serve", project.toString());
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (!PkbMain.controllerUp(project)) {
                assertTrue(server.isAlive() && System.nanoTime() < deadline, "controller did not start");
                Thread.sleep(50);
            }
            test.run();
        } finally {
            server.destroyForcibly();
            server.waitFor(5, TimeUnit.SECONDS);
        }
    }

    private Process launch(String main, String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("-cp", System.getProperty("java.class.path"), main));
        command.addAll(List.of(args));
        return new ProcessBuilder(StoreTestProcesses.java(command))
                .directory(project.toFile())
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start();
    }

    private static JsonNode withoutTiming(String line) throws Exception {
        assertNotNull(line, "missing reply envelope");
        ObjectNode reply = (ObjectNode) JSON.readTree(line);
        assertEquals(1, reply.path("v").asInt());
        reply.remove("ms");
        reply.remove("elapsedMs");
        reply.remove("timing");
        return reply;
    }

    private interface CheckedAction {
        void run() throws Exception;
    }
}
