package tools.dscode.common.agentcontrol;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HCR-13 r2: after pop-out and pop-in the pane is this session's newest messages.
 * Older {@code run} rows and an earlier spine-channel row stay out.
 */
class ChatPaneHistoryTest {
    @TempDir
    Path temp;

    @Test
    void sessionSliceSkipsOlderDaysAndKeepsTheCurrentChannel() throws Exception {
        for (int i = 1; i <= 12; i++) {
            ChatLog.send(temp, "session-a", "run", "agent", "ada", "old-day-" + i);
        }
        String spine = SpineSession.create(temp, "agent-1");
        ChatLog.send(temp, "session-a", spine, "agent", "ada", "old-spine-day");
        AgentControl.armChatCursor(temp, "session-a");
        ChatLog.send(temp, "session-a", "run", "human", "", "current-human");
        ChatLog.send(temp, "session-a", spine, "agent", "ada", "current-session-line");
        Files.createDirectories(temp.resolve(".pickleball"));
        Files.writeString(temp.resolve(".pickleball").resolve("consumer-session.json"),
                "{\"id\":\"session-a\",\"live\":true}\n");

        List<Map<String, Object>> rows = AgentControl.sessionChatRows(temp, "helper");
        String text = String.valueOf(rows);
        assertFalse(text.contains("old-day-1"), text);
        assertFalse(text.contains("old-day-12"), text);
        assertFalse(text.contains("old-spine-day"), text);
        assertTrue(text.contains("current-human"), text);
        assertTrue(text.contains("current-session-line"), text);
        assertTrue(text.indexOf("current-human") < text.indexOf("current-session-line"), text);
    }

    @Test
    void popInShowsTheCardBeforeItReplaysAndReplacesTheSessionRows() throws Exception {
        String js = Files.readString(Path.of("src/main/resources/tools/dscode/browser/surface/pkb-runtime.js"));
        int pop = js.indexOf("function popIn");
        String body = js.substring(pop, Math.min(js.length(), pop + 700));
        int place = body.indexOf("panelPlace()");
        int replay = body.indexOf("reapplyChat()");
        assertTrue(place >= 0 && replay > place, body);
        assertTrue(js.contains("function applySessionChat"));
        assertTrue(js.contains("Array.isArray(spec.chatHistory)"));
    }
}
