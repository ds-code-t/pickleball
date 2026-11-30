package tools.dscode.launcher;

import dev.domengine.cli.DomEngineMain;
import dev.domengine.desktop.DesktopLaunch;
import dev.domengine.desktop.DesktopTree;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HCR-72 r2: {@code snap --target=desktop:app=Notepad} on Windows 11 Notepad lists the
 * document control and the text that {@code desktop type} wrote. Notepad is single-instance,
 * so this class stays in {@code :testLive}.
 */
@EnabledOnOs(OS.WINDOWS)
class NotepadSnapLiveTest {
    @TempDir
    Path temp;

    @AfterEach
    void clear() {
        DesktopTree.resetForTests();
        System.clearProperty("domengine.desktop.sessions");
        System.clearProperty("pkb_journal");
        System.clearProperty("pkb_store");
    }

    @Test
    @Timeout(value = 180, unit = TimeUnit.SECONDS)
    void snapListsTheNotepadDocumentAndTypedText() throws Exception {
        List<Long> before = notepadProcesses();
        assertTrue(before.isEmpty(), "Close any existing Notepad instance before this live test: " + before);
        System.setProperty("domengine.desktop.sessions", temp.resolve("sessions.properties").toString());
        System.setProperty("pkb_journal", "off");
        System.setProperty("pkb_store", "false");
        Process launcher = DesktopLaunch.start(Path.of("notepad.exe"));
        List<Long> owned = List.of();
        try {
            DesktopTree.Session session = DesktopLaunch.attachWhenVisible("Notepad", Duration.ofSeconds(25), launcher);
            owned = notepadProcesses();
            assertEquals(1, owned.size(), "Expected one test-owned Notepad process: " + owned);
            var typed = DomEngineMain.run(new String[]{
                    "desktop", "type", "--id=" + session.id(),
                    "--role=document", "--name=Text editor", "--text=pkb-snap-marker"
            });
            assertEquals(0, typed.exit(), typed.stdout() + typed.stderr());
            Capture shot = snap();
            assertEquals(0, shot.code, shot.err + shot.out);
            assertTrue(shot.out.contains("document"), shot.out);
            assertTrue(shot.out.contains("Text editor"), shot.out);
            assertTrue(shot.out.contains("pkb-snap-marker"), shot.out);
            var closed = DomEngineMain.run(new String[]{"desktop", "close", "--id=" + session.id()});
            assertEquals(0, closed.exit(), closed.stdout() + closed.stderr());
        } finally {
            for (long pid : owned) DesktopLaunch.destroyPid(pid);
            DesktopLaunch.destroy(launcher);
            DesktopTree.resetForTests();
        }
    }

    private Capture snap() {
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        int code = WorkbenchAgentCommands.run(
                new String[]{"snap", temp.toString(), "--target=desktop:app=Notepad", "--run-id=snap-notepad"},
                new PrintStream(stdout, true, StandardCharsets.UTF_8),
                new PrintStream(stderr, true, StandardCharsets.UTF_8));
        return new Capture(code, stdout.toString(StandardCharsets.UTF_8), stderr.toString(StandardCharsets.UTF_8));
    }

    private static List<Long> notepadProcesses() throws Exception {
        Process process = new ProcessBuilder(
                "powershell.exe", "-NoProfile", "-Command",
                "Get-Process -Name Notepad -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Id; exit 0")
                .redirectErrorStream(true)
                .start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(process.waitFor(20, TimeUnit.SECONDS), output);
        assertEquals(0, process.exitValue(), output);
        List<Long> ids = new ArrayList<>();
        for (String line : output.split("\\R")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) ids.add(Long.parseLong(trimmed));
        }
        return ids;
    }

    private record Capture(int code, String out, String err) {
    }
}
