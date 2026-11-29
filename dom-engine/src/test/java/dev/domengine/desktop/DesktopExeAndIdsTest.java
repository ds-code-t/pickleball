package dev.domengine.desktop;

import com.fasterxml.jackson.databind.JsonNode;
import dev.domengine.cdp.CdpException;
import dev.domengine.cli.DomEngineMain;
import dev.domengine.json.Jsons;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** PKB-HCR 2026-11-28 item 17: {@code --exe} names are found on PATH, and launch ids work in the next CLI call. */
class DesktopExeAndIdsTest {
    @TempDir
    Path temp;

    @AfterEach
    void clear() {
        System.clearProperty("domengine.desktop.sessions");
    }

    @Test
    void aBareProgramNameIsFoundOnPathNotUnderTheProject() throws Exception {
        Path bin = Files.createDirectories(temp.resolve("bin"));
        Path project = Files.createDirectories(temp.resolve("project"));
        Path tool = Files.writeString(bin.resolve("tool.exe"), "");
        assertEquals(tool, DesktopLaunch.resolveExe("tool.exe", bin.toString(), null, project));
        assertEquals(tool, DesktopLaunch.resolveExe("tool", bin.toString(), ".EXE;.CMD", project), "PATHEXT is tried");
    }

    @Test
    void aProjectFileAndAPathWithADirectoryStayProjectRelative() throws Exception {
        Path bin = Files.createDirectories(temp.resolve("bin"));
        Path project = Files.createDirectories(temp.resolve("project"));
        Files.writeString(bin.resolve("tool.exe"), "");
        Path local = Files.writeString(project.resolve("tool.exe"), "");
        assertEquals(local, DesktopLaunch.resolveExe("tool.exe", bin.toString(), null, project));
        assertEquals(project.resolve("sub/tool.exe"), DesktopLaunch.resolveExe("sub/tool.exe", bin.toString(), null, project));
        assertEquals(project.resolve("missing.exe"), DesktopLaunch.resolveExe("missing.exe", bin.toString(), null, project),
                "no match keeps the project path so the error names it");
    }

    @Test
    void aLaunchIdIsKeptForTheNextProcessAndCloseDropsIt() {
        System.setProperty("domengine.desktop.sessions", temp.resolve("sessions.properties").toString());
        DesktopSessionStore.remember("launch-123", "Notepad");
        assertEquals("Notepad", DesktopSessionStore.windowOf("launch-123"));
        assertTrue(DesktopTree.close("launch-123").path("closed").asBoolean(), "close of a kept id from another process");
        assertNull(DesktopSessionStore.windowOf("launch-123"));
        assertThrows(CdpException.class, () -> DesktopTree.close("launch-123"));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void notepadResolvesOnTheWindowsPath() {
        Path found = DesktopLaunch.resolveExe("notepad.exe", System.getenv("PATH"), System.getenv("PATHEXT"), temp);
        assertTrue(Files.isRegularFile(found), "notepad.exe should be on PATH: " + found);
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void typeTargetsTheListedNotepadDocument() throws Exception {
        withNotepad(id -> {
            JsonNode found = desktop("query", "--id=" + id, "--role=document", "--name=Text editor");
            assertEquals("Text editor", found.path("composite").path(0).path("name").asText(), found.toString());
            assertTrue(desktop("type", "--id=" + id, "--role=document", "--name=Text editor",
                    "--text=HCR-72 named").path("ok").asBoolean());
            assertEquals("HCR-72 named", readNotepad());
            assertTrue(desktop("type", "--id=" + id, "--role=document",
                    "--text=HCR-72 role only").path("ok").asBoolean());
            assertEquals("HCR-72 role only", readNotepad());
            desktop("type", "--id=" + id, "--role=document", "--text=");
            JsonNode closed = desktop("close", "--id=" + id);
            assertEquals(notepadProcesses().isEmpty(), closed.path("closed").asBoolean(), closed.toString());
        });
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void closeChecksWhetherNotepadExitedAcrossInvocations() throws Exception {
        withNotepad(id -> {
            DesktopTree.resetForTests();
            assertTrue(DesktopSessionStore.notepadOf(id).matches("[0-9]+:[0-9]+"),
                    "Notepad identity was not kept with the session");
            DesktopSessionStore.remember("legacy-notepad", "Notepad");
            assertFalse(desktop("close", "--id=legacy-notepad").path("closed").asBoolean(),
                    "A legacy record must not report success while Notepad is running");
            assertEquals("Notepad", DesktopSessionStore.windowOf("legacy-notepad"));
            JsonNode closed = desktop("close", "--id=" + id);
            assertTrue(closed.path("closed").asBoolean(), closed.toString());
            assertTrue(notepadProcesses().isEmpty(), "Notepad was still running after close reported success");
        });
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void attachByNameDoesNotRequireFixtureOrLiveFlag() throws Exception {
        withNotepad(id -> {
            JsonNode attached = desktop("attach", "--name=Notepad");
            assertTrue(attached.path("live").asBoolean(), attached.toString());
            assertTrue(attached.path("platform").asText().startsWith("windows-"), attached.toString());
        });
    }

    private void withNotepad(NotepadCheck check) throws Exception {
        assertTrue(notepadProcesses().isEmpty(), "Close any existing Notepad instance before this live test");
        System.setProperty("domengine.desktop.sessions", temp.resolve("sessions.properties").toString());
        Process launcher = DesktopLaunch.start(Path.of("notepad.exe"));
        List<Long> owned = List.of();
        try {
            String id = DesktopLaunch.attachWhenVisible("Notepad", Duration.ofSeconds(20), launcher).id();
            owned = notepadProcesses();
            assertEquals(1, owned.size(), "Expected one test-owned Notepad process");
            check.run(id);
        } finally {
            for (long pid : owned) DesktopLaunch.destroyPid(pid);
            DesktopLaunch.destroy(launcher);
            DesktopTree.resetForTests();
        }
    }

    private static List<Long> notepadProcesses() {
        var result = NativeDesktop.run(List.of("powershell.exe", "-NoProfile", "-Command",
                "Get-Process -Name Notepad -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Id; exit 0"));
        assertEquals(0, result.exit(), result.output());
        return result.output().lines().filter(line -> !line.isBlank()).map(String::trim).map(Long::parseLong).toList();
    }

    private static String readNotepad() {
        String script = """
                $ErrorActionPreference = 'Stop'
                $ProgressPreference = 'SilentlyContinue'
                Add-Type -AssemblyName UIAutomationClient
                $app = Get-Process -Name Notepad
                $window = [System.Windows.Automation.AutomationElement]::FromHandle($app.MainWindowHandle)
                $name = New-Object System.Windows.Automation.PropertyCondition(
                  [System.Windows.Automation.AutomationElement]::NameProperty, 'Text editor')
                $editor = $window.FindFirst([System.Windows.Automation.TreeScope]::Descendants, $name)
                $pattern = $editor.GetCurrentPattern([System.Windows.Automation.TextPattern]::Pattern)
                $pattern.DocumentRange.GetText(-1)
                """;
        String encoded = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
        var result = NativeDesktop.run(List.of("powershell.exe", "-NoProfile", "-EncodedCommand", encoded));
        assertEquals(0, result.exit(), result.output());
        return result.output().strip();
    }

    private static JsonNode desktop(String... args) throws Exception {
        String[] command = new String[args.length + 1];
        command[0] = "desktop";
        System.arraycopy(args, 0, command, 1, args.length);
        var result = DomEngineMain.run(command);
        assertEquals(0, result.exit(), result.stdout() + result.stderr());
        return Jsons.MAPPER.readTree(result.stdout());
    }

    @FunctionalInterface
    private interface NotepadCheck {
        void run(String id) throws Exception;
    }
}
