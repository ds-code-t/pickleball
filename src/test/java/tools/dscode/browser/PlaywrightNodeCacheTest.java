package tools.dscode.browser;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HCR-1129c slowdowns: every JVM that created Playwright (the start host, the protocol host for the first aria-snap)
 * copied the 100 MB driver-bundle Node into a new temp directory. The copy is kept once and passed as
 * PLAYWRIGHT_NODEJS_PATH.
 */
class PlaywrightNodeCacheTest {
    @TempDir
    Path home;

    @Test
    void installsOnceAndReusesTheCopy() throws Exception {
        Path root = home.resolve("cache");
        Path first = PlaywrightNodeCache.install(root);
        assertNotNull(first, "driver-bundle is on the test classpath");
        assertTrue(Files.size(first) > 1_000_000, first.toString());
        Files.setLastModifiedTime(first, FileTime.fromMillis(1_000_000L));
        Path second = PlaywrightNodeCache.install(root);
        assertEquals(first, second);
        assertEquals(1_000_000L, Files.getLastModifiedTime(second).toMillis(), "the second call did not copy again");
        try (var files = Files.list(first.getParent())) {
            assertEquals(List.of(first.getFileName().toString()), files.map(path -> path.getFileName().toString()).toList(),
                    "no partial file is left behind");
        }
    }

    @Test
    void anExistingNodeSettingWins() {
        Map<String, String> env = PlaywrightNodeCache.withNode(Map.of("PLAYWRIGHT_NODEJS_PATH", "C:/own/node.exe", "A", "1"));
        assertEquals("C:/own/node.exe", env.get("PLAYWRIGHT_NODEJS_PATH"));
        assertEquals("1", env.get("A"));
    }

    @Test
    @Timeout(value = 120, unit = TimeUnit.SECONDS)
    void connectCreatesPlaywrightOnTheCachedNode() throws Exception {
        int closed;
        try (ServerSocket socket = new ServerSocket(0)) {
            closed = socket.getLocalPort();
        }
        Path work = Files.createDirectories(home.resolve("work"));
        Path output = home.resolve("probe.log");
        List<String> args = List.of("-Duser.home=" + home.toAbsolutePath(), "-cp", System.getProperty("java.class.path"),
                PlaywrightNodeCacheProbe.class.getName(), Integer.toString(closed));
        ProcessBuilder builder = new ProcessBuilder(tools.dscode.store.StoreTestProcesses.java(args))
                .directory(work.toFile()).redirectErrorStream(true).redirectOutput(output.toFile());
        builder.environment().remove("PLAYWRIGHT_NODEJS_PATH");
        builder.environment().put("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1");
        Process child = builder.start();
        assertTrue(child.waitFor(90, TimeUnit.SECONDS), "probe timed out");
        String log = Files.readString(output);
        assertTrue(log.contains("probe connect failed as expected"), log);
        Path cacheRoot = home.resolve(".pickleball").resolve("cache").resolve("playwright-node");
        assertTrue(log.contains("probe node=" + cacheRoot), "Playwright runs the cached Node: " + log);
        assertTrue(log.contains("probe extractedNode=false"), "Node was not copied into the temp driver: " + log);
        assertFalse(log.contains("probe connected unexpectedly"), log);
    }
}
