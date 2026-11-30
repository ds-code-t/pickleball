package tools.dscode.launcher;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import dev.domengine.session.BrowserSession;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import tools.dscode.control.protocol.LiveHostFile;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * HCR-1129c slowdowns: a single-request {@code batch} crept from about 1 s to 3-5 s over a consumer session.
 * Every agent {@code act --kind=click} stores a {@code click} interaction row, and each later {@code overlay-poll}
 * or {@code ui-poll} acknowledged every stored click again with one read and one rewrite of the receipt file
 * per row. The poll now writes that file once. The live host records its own file writes, so the check counts
 * rewrites instead of timing them.
 */
class OverlayPollReceiptsLiveTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int CLICKS = 12;

    @TempDir
    Path project;

    @AfterEach
    void stop() throws Exception {
        cli(List.of("live-stop", "--all"), "", Map.of());
        ConsumerReadyCommands.stopQuiet(project);
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void overlayPollRewritesTheReceiptFileOnceHoweverManyClicksAreStored() throws Exception {
        assumeTrue(BrowserSession.findChrome() != null, "skipped: chrome is not on PATH");
        ByteArrayOutputStream sessionOut = new ByteArrayOutputStream();
        assertEquals(0, WorkbenchAgentCommands.run(new String[]{"spine", "session", "new", project.toString()},
                new PrintStream(sessionOut, true, StandardCharsets.UTF_8),
                new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8)), sessionOut.toString(StandardCharsets.UTF_8));
        Path page = project.resolve("clicks.html");
        Files.writeString(page, "<!doctype html><title>clicks</title><button id=go>Go</button>");
        Path recordings = Files.createDirectories(project.resolve("file-writes"));
        Path settings = recordings.resolve("file-write.jfc");
        Files.writeString(settings, """
                <?xml version="1.0" encoding="UTF-8"?>
                <configuration version="2.0">
                  <event name="jdk.FileWrite"><setting name="enabled">true</setting><setting name="threshold">0 ms</setting></event>
                </configuration>
                """);
        Map<String, String> record = Map.of("JAVA_TOOL_OPTIONS", "-XX:StartFlightRecording=settings=" + settings.toAbsolutePath()
                + ",filename=" + recordings.toAbsolutePath().resolve("jvm-%p.jfr") + ",dumponexit=true");
        assertEquals(0, cli(List.of("start", "--url=" + page.toUri(), "--browser=chrome-headless"), "", record).code());
        var host = LiveHostFile.read(project).orElseThrow();
        Run clicked = cli(List.of("act", "--kind=click", "--query=Go"), "", Map.of());
        assertEquals(0, clicked.code(), clicked.output());
        for (int index = 1; index < CLICKS; index++) {
            Run again = cli(List.of("act", "--kind=click", "--query=Go"), "", Map.of());
            assertEquals(0, again.code(), again.output());
        }
        Run polled = cli(List.of("overlay-poll"), "", Map.of());
        assertEquals(0, polled.code(), polled.output());
        JsonNode reply = lastJson(polled.output());
        JsonNode rows = reply.has("items") ? reply.path("items") : reply.path("events");
        List<JsonNode> goClicks = new ArrayList<>();
        rows.forEach(event -> {
            if ("click".equals(event.path("type").asText()) && "go".equals(event.path("id").asText())) goClicks.add(event);
        });
        assertTrue(goClicks.size() >= CLICKS - 1, "the poll returned the stored clicks: " + polled.output());
        // Without --session the poll acknowledges under the run id. The receipt row keeps the same id and a stamp.
        String runId = goClicks.get(0).path("run").asText();
        Path receiptFile = project.resolve(".pickleball").resolve("workbench-ui").resolve("overlay")
                .resolve(runId.replaceAll("[^A-Za-z0-9._-]", "_") + ".jsonl");
        List<JsonNode> receiptRows = new ArrayList<>();
        for (String line : Files.readAllLines(receiptFile, StandardCharsets.UTF_8)) {
            if (!line.isBlank()) receiptRows.add(JSON.readTree(line));
        }
        assertEquals(1, receiptRows.size(), "one receipt row per overlay id: " + receiptRows);
        assertEquals("go", receiptRows.get(0).path("id").asText());
        assertFalse(receiptRows.get(0).path("read_at").isNull() || receiptRows.get(0).path("read_at").asText().isBlank(),
                "the acknowledged click carries read_at: " + receiptRows);
        assertEquals(0, cli(List.of("live-stop"), "", Map.of()).code());
        assertTrue(ProcessHandle.of(host.pid()).map(handle -> handle.onExit().join()).isPresent()
                || ProcessHandle.of(host.pid()).isEmpty());
        Path hostRecording = recordings.resolve("jvm-" + host.pid() + ".jfr");
        String receipts = Path.of(".pickleball", "workbench-ui", "overlay").toString();
        long writes = RecordingFile.readAllEvents(hostRecording).stream()
                .map(event -> path(event))
                .filter(path -> path.contains(receipts) && path.endsWith(".jsonl"))
                .count();
        System.out.println("overlay-poll over " + CLICKS + " stored clicks: receipt file writes=" + writes);
        assertTrue(writes >= 1, "the poll stored its receipts");
        assertTrue(writes <= 2, "one poll rewrote the receipt file once per stored click: " + writes);
    }

    private static String path(RecordedEvent event) {
        String value = event.getString("path");
        return value == null ? "" : value;
    }

    private static JsonNode lastJson(String output) throws Exception {
        JsonNode last = null;
        for (String line : output.split("\\R")) {
            String trimmed = line.trim();
            if (trimmed.startsWith("{")) last = JSON.readTree(trimmed);
        }
        assertTrue(last != null, output);
        return last;
    }

    private record Run(int code, String output) {
    }

    private Run cli(List<String> argv, String stdin, Map<String, String> env) throws Exception {
        List<String> args = new ArrayList<>(List.of("-cp", System.getProperty("java.class.path"),
                PickleballWorkbenchLauncher.class.getName()));
        args.addAll(argv);
        args.add(project.toString());
        Path output = Files.createTempFile(project, "client-", ".log");
        ProcessBuilder builder = new ProcessBuilder(tools.dscode.store.StoreTestProcesses.java(args))
                .directory(project.toFile()).redirectErrorStream(true).redirectOutput(output.toFile());
        builder.environment().put("PKB_JOURNAL", "off");
        builder.environment().putAll(env);
        Process child = builder.start();
        try {
            child.getOutputStream().write(stdin.getBytes(StandardCharsets.UTF_8));
            child.getOutputStream().close();
            assertTrue(child.waitFor(60, TimeUnit.SECONDS), () -> String.join(" ", argv) + " timed out");
            return new Run(child.exitValue(), Files.readString(output, StandardCharsets.UTF_8));
        } finally {
            if (child.isAlive()) child.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
        }
    }
}
