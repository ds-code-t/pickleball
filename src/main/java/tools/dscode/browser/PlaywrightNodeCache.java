package tools.dscode.browser;

import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.jar.JarEntry;

/**
 * One copy of the Node binary from Playwright's driver-bundle, kept under {@code ~/.pickleball/cache/playwright-node}.
 *
 * <p>Without it, every JVM that creates Playwright copies the 100 MB {@code node.exe} from the jar into a fresh temp
 * directory (about 0.45 s here, and a new executable for antivirus to scan each time). Passing the cached path as
 * {@code PLAYWRIGHT_NODEJS_PATH} makes Playwright's own {@code DriverJar} skip that copy. The JavaScript package is
 * still extracted and browser installation follows the same environment as before. The cache directory is keyed by
 * the platform and the jar entry's size and CRC, so a new driver-bundle gets a new copy. Any failure returns empty
 * and Playwright extracts Node as before. A {@code PLAYWRIGHT_NODEJS_PATH} environment variable or
 * {@code playwright.nodejs.path} property the user set wins. {@code pkb_playwright_node_cache=off} disables it.</p>
 */
public final class PlaywrightNodeCache {
    public static final String NODE_ENV = "PLAYWRIGHT_NODEJS_PATH";
    private static volatile Path cached;

    private PlaywrightNodeCache() {
    }

    /** {@code base} plus the cached Node path, unless the user configured Node or the cache is unavailable. */
    public static Map<String, String> withNode(Map<String, String> base) {
        Map<String, String> env = new LinkedHashMap<>(base);
        if (env.containsKey(NODE_ENV) || userConfigured()) return Map.copyOf(env);
        node().ifPresent(path -> env.put(NODE_ENV, path.toString()));
        return Map.copyOf(env);
    }

    static boolean userConfigured() {
        String env = System.getenv(NODE_ENV);
        String property = System.getProperty("playwright.nodejs.path");
        return (env != null && !env.isBlank()) || (property != null && !property.isBlank());
    }

    /** The cached Node binary, installed on first use. */
    public static Optional<Path> node() {
        Path known = cached;
        if (known != null && Files.isRegularFile(known)) return Optional.of(known);
        String setting = BrowserProtocols.setting("pkb_playwright_node_cache");
        if (setting != null && ("off".equalsIgnoreCase(setting.trim()) || "false".equalsIgnoreCase(setting.trim()))) {
            return Optional.empty();
        }
        try {
            Path installed = install(root());
            cached = installed;
            return Optional.ofNullable(installed);
        } catch (IOException | RuntimeException failure) {
            return Optional.empty();
        }
    }

    static Path root() {
        return Path.of(System.getProperty("user.home"), ".pickleball", "cache", "playwright-node");
    }

    /** Copies the driver-bundle Node into {@code root} once and returns it; null when the bundle is not on the classpath. */
    static Path install(Path root) throws IOException {
        String platform = platformDir();
        if (platform == null) return null;
        String name = platform.startsWith("win32") ? "node.exe" : "node";
        String resource = "driver/" + platform + "/" + name;
        URL url = PlaywrightNodeCache.class.getClassLoader().getResource(resource);
        if (url == null) return null;
        URLConnection connection = url.openConnection();
        connection.setUseCaches(false);
        long size;
        String crc;
        if (connection instanceof JarURLConnection jar) {
            JarEntry entry = jar.getJarEntry();
            size = jar.getContentLengthLong(); // the entry's uncompressed size
            crc = Long.toHexString(entry.getCrc());
            if (size <= 0 || entry.getCrc() < 0) return null;
        } else {
            Path file = Path.of(java.net.URI.create(url.toString()));
            size = Files.size(file);
            crc = Long.toHexString(Files.getLastModifiedTime(file).toMillis());
        }
        Path target = root.resolve(platform + "-" + size + "-" + crc).resolve(name);
        if (Files.isRegularFile(target) && Files.size(target) == size) return target;
        Files.createDirectories(target.getParent());
        Path partial = Files.createTempFile(target.getParent(), name, ".part");
        try {
            try (InputStream input = connection.getInputStream()) {
                Files.copy(input, partial, StandardCopyOption.REPLACE_EXISTING);
            }
            if (Files.size(partial) != size) throw new IOException("short copy of " + resource);
            if (!platform.startsWith("win32")) partial.toFile().setExecutable(true, false);
            try {
                Files.move(partial, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(partial, target);
            } catch (FileAlreadyExistsException | java.nio.file.AccessDeniedException raced) {
                // Another JVM installed it first (Windows refuses to replace a running node.exe).
            }
        } finally {
            Files.deleteIfExists(partial);
        }
        return Files.isRegularFile(target) && Files.size(target) == size ? target : null;
    }

    /** The driver-bundle folder for this OS and architecture, as Playwright's {@code DriverJar} names it. */
    static String platformDir() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        boolean arm = arch.equals("aarch64") || arch.equals("arm64");
        if (os.contains("windows")) return arm ? null : "win32_x64";
        if (os.contains("mac")) return arm ? "mac-arm64" : "mac";
        if (os.contains("linux")) return arm ? "linux-arm64" : "linux";
        return null;
    }
}
