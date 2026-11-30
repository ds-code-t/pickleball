package tools.dscode.launcher;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.dscode.common.agentcontrol.AgentControl;
import tools.dscode.common.agentcontrol.AskCards;
import tools.dscode.common.agentcontrol.ChatChannel;
import tools.dscode.common.agentcontrol.OverlayReceipts;
import tools.dscode.common.agentcontrol.SpineSession;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HCR r2 bug 14: {@code gc-runs --recordings --events} lists and removes the
 * card store, overlay answers, and chat logs a later session was still reading.
 */
class SessionHistoryGcTest {
    @TempDir
    Path temp;

    @Test
    void dryRunListsSessionHistoryAndCleanupRemovesIt() throws Exception {
        String spine = SpineSession.create(temp, "agent-1");
        AskCards.open(temp, spine, "q-old", "choice", "old-card-day", List.of("Keep"));
        OverlayReceipts.record(temp, spine, "old-overlay");
        ChatChannel.send(temp, "session-a", null, "old-spine-message", "", "", "agent-1");
        Path answers = temp.resolve(".pickleball").resolve("runs").resolve("session-a").resolve("agent").resolve("overlay-events.jsonl");
        Files.createDirectories(answers.getParent());
        Files.writeString(answers, "{\"type\":\"answer\",\"text\":\"old-answer-day\"}\n");

        Capture dry = run("gc-runs", "--recordings", "--events", "--dry-run");
        assertEquals(0, dry.code, dry.out + dry.err);
        assertTrue(dry.out.contains("deleted=false"), dry.out);
        assertTrue(dry.out.contains("would-remove="), dry.out);
        assertTrue(dry.out.contains("old-card") || dry.out.contains("cards"), dry.out);
        assertTrue(dry.out.contains(answers.toString()), dry.out);
        assertTrue(dry.out.contains("overlay"), dry.out);
        assertTrue(dry.out.contains(".jsonl"), dry.out);
        assertTrue(Files.isRegularFile(answers), "dry-run deleted " + answers);
        assertFalse(AgentControl.recentCards(temp, "session-a", spine).isEmpty());

        Capture cleanup = run("gc-runs", "--recordings", "--events");
        assertEquals(0, cleanup.code, cleanup.out + cleanup.err);
        assertFalse(Files.exists(answers), cleanup.out);
        assertTrue(AgentControl.recentCards(temp, "session-a", spine).isEmpty(), String.valueOf(AgentControl.recentCards(temp, "session-a", spine)));
        AgentControl.Result poll = AgentControl.execute(temp, "session-a", "overlay-poll", java.util.Map.of(), List.of(), "agent-1");
        assertFalse(String.valueOf(poll.body()).contains("old-answer-day"), String.valueOf(poll.body()));
        assertTrue(ChatChannel.list(temp, "session-a", null).isEmpty(), String.valueOf(ChatChannel.list(temp, "session-a", null)));
    }

    private Capture run(String... args) {
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        String[] command = new String[args.length + 1];
        command[0] = args[0];
        command[1] = temp.toString();
        System.arraycopy(args, 1, command, 2, args.length - 1);
        int code = WorkbenchAgentCommands.run(
                command,
                new PrintStream(stdout, true, StandardCharsets.UTF_8),
                new PrintStream(stderr, true, StandardCharsets.UTF_8)
        );
        return new Capture(code, stdout.toString(StandardCharsets.UTF_8), stderr.toString(StandardCharsets.UTF_8));
    }

    private record Capture(int code, String out, String err) {
    }
}
