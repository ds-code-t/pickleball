package tools.dscode.release;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.jar.JarFile;
import java.util.jar.Manifest;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The packaged consumer jar (the shadow JAR :test already builds) records this
 * checkout's commit in its manifest and provenance file, and export-guidance
 * loaded only from that jar prints it. Two 3.0.0 jars from different commits
 * are therefore distinguishable.
 */
class PackagedJarBuildIdTest {
    private static final String SHA = "[0-9a-f]{40}";

    @Test
    void packagedJarRecordsTheCheckoutCommitAndExportGuidancePrintsIt(@TempDir Path dir) throws Exception {
        Path jar = packagedJar();
        String head = gitHead();
        assertTrue(head.matches(SHA), "git rev-parse HEAD: " + head);

        String manifestCommit;
        String buildTime;
        String version;
        String propertiesCommit;
        try (JarFile file = new JarFile(jar.toFile())) {
            Manifest manifest = file.getManifest();
            assertNotNull(manifest, "jar manifest");
            manifestCommit = manifest.getMainAttributes().getValue("Pickleball-Build-Commit");
            buildTime = manifest.getMainAttributes().getValue("Pickleball-Build-Time");
            version = manifest.getMainAttributes().getValue("Implementation-Version");
            var entry = file.getJarEntry("META-INF/pickleball-build.properties");
            assertNotNull(entry, "META-INF/pickleball-build.properties in the jar");
            Properties properties = new Properties();
            try (InputStream in = file.getInputStream(entry)) {
                properties.load(in);
            }
            propertiesCommit = properties.getProperty("commit", "");
        }
        assertEquals(head, manifestCommit, "manifest Pickleball-Build-Commit");
        assertEquals(head, propertiesCommit, "pickleball-build.properties commit");
        assertTrue(buildTime != null && !buildTime.isBlank(), "manifest Pickleball-Build-Time");

        // Only the packaged jar is on this loader, as for a consumer that runs it.
        try (URLClassLoader loader = new URLClassLoader(new URL[]{jar.toUri().toURL()}, ClassLoader.getPlatformClassLoader())) {
            Class<?> store = Class.forName("tools.dscode.control.protocol.PickleballLocalStore", true, loader);
            Method export = store.getMethod("exportGuidance", Path.class, PrintStream.class, PrintStream.class);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            export.invoke(null, dir.resolve("guidance"),
                    new PrintStream(out, true, StandardCharsets.UTF_8),
                    new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8));
            String first = out.toString(StandardCharsets.UTF_8).lines().findFirst().orElse("");
            assertEquals("Pickleball " + version + " built from commit " + head, first);
            assertTrue(!first.endsWith("unknown"), first);
        }
    }

    private static Path packagedJar() throws Exception {
        Path libs = Path.of("build", "libs");
        try (Stream<Path> files = Files.list(libs)) {
            List<Path> jars = files
                    .filter(path -> path.getFileName().toString().matches("pickleball-[^-]+(-[A-Za-z0-9.]+)?\\.jar"))
                    .filter(path -> !path.getFileName().toString().endsWith("-sources.jar"))
                    .filter(path -> !path.getFileName().toString().endsWith("-javadoc.jar"))
                    .toList();
            assertEquals(1, jars.size(), "one packaged jar in build/libs: " + jars);
            return jars.getFirst().toAbsolutePath();
        }
    }

    private static String gitHead() throws Exception {
        Process process = new ProcessBuilder("git", "rev-parse", "HEAD")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        String out = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        assertEquals(0, process.waitFor(), "git rev-parse HEAD");
        return out;
    }
}
