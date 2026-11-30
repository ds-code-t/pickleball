package tools.dscode.launcher;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HCR-1129c slowdowns: a CLI call that made an HTTP request (cdp, pw, aria-snap, popup, start) left the client's
 * selector thread in native code, and JVM exit waited about 0.5 s for it on Windows. The launcher shuts the tracked
 * clients down when {@code main} returns, so no selector thread is left.
 */
class LauncherExitHttpTest {
    @TempDir
    Path project;

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void returningFromMainLeavesNoHttpSelectorThread() throws Exception {
        List<String> args = new ArrayList<>(List.of("-cp", System.getProperty("java.class.path"),
                LauncherExitHttpProbe.class.getName(), "help"));
        Path output = project.resolve("probe.log");
        ProcessBuilder builder = new ProcessBuilder(tools.dscode.store.StoreTestProcesses.java(args))
                .directory(project.toFile()).redirectErrorStream(true).redirectOutput(output.toFile());
        builder.environment().put("PKB_JOURNAL", "off");
        Process child = builder.start();
        assertTrue(child.waitFor(45, TimeUnit.SECONDS), "probe timed out");
        String log = Files.readString(output);
        assertEquals(0, child.exitValue(), log);
        assertTrue(log.contains("probe healthy=true"), log);
        assertTrue(log.contains("selectors=0"), "an HTTP selector thread survived main: " + log);
    }
}
