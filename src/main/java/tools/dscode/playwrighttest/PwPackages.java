package tools.dscode.playwrighttest;

import tools.dscode.browser.PlaywrightNodeCache;
import tools.dscode.launcher.PlaywrightNode;
import tools.dscode.launcher.WorkbenchUiPackager;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

/**
 * The Playwright Test packages pickleball ships: {@code @playwright/test}, {@code playwright}, and
 * {@code playwright-core} at {@value WorkbenchUiPackager#PLAYWRIGHT_VERSION}, plus {@code @pickleball/playwright}
 * (fixtures, reporter, and the resolve hook). They are inside the pickleball jar under
 * {@code META-INF/pickleball/playwright-test/}. A jar copy is unpacked once into
 * {@code ~/.pickleball/cache/playwright-test/<tree sha256>/} and reused while that hash matches.
 * Nothing is downloaded and npm never runs here. {@code pkb_playwright_test_home} names another tree
 * (a folder that holds {@code node_modules}).
 */
public final class PwPackages {
    public static final String PREFIX = "META-INF/pickleball/playwright-test/";
    public static final String HOME_PROPERTY = "pkb_playwright_test_home";
    public static final String NODE_PROPERTY = "pkb_playwright_test_node";
    static final String MISSING = "error: @playwright/test " + WorkbenchUiPackager.PLAYWRIGHT_VERSION
            + " is not packaged in this pickleball build";
    static final String MISSING_FIX = "fix: use a pickleball jar built with the playwrightTestPackages task; "
            + "pickleball does not run npm and does not use a project node_modules for the runner";
    private static final Object EXPLODE = new Object();
    private static volatile Located cached;

    private PwPackages() {
    }

    /** The located tree. {@code root} holds {@code node_modules}. */
    public record Located(Path root, Path modules, Path cli, Path reporter, Path hook) {
    }

    /** The shipped tree, unpacked when needed. Throws with {@code error:} and {@code fix:} when it is missing or not pinned. */
    public static Located locate() {
        String override = setting(HOME_PROPERTY);
        if (override != null) return check(Path.of(override).toAbsolutePath().normalize());
        Located known = cached;
        if (known != null && Files.isRegularFile(known.cli())) return known;
        URL resource = PwPackages.class.getClassLoader().getResource(PREFIX + WorkbenchUiPackager.TREE_HASH);
        if (resource == null) throw new IllegalStateException(MISSING + "\n" + MISSING_FIX);
        Path root;
        try {
            if ("file".equals(resource.getProtocol())) {
                root = Path.of(resource.toURI()).getParent();
            } else if ("jar".equals(resource.getProtocol())) {
                root = explode(resource);
            } else {
                throw new IllegalStateException(MISSING + " (resource " + resource.getProtocol() + ")\n" + MISSING_FIX);
            }
        } catch (IOException | URISyntaxException failure) {
            throw new IllegalStateException("error: the Playwright Test packages could not be unpacked: " + failure.getMessage()
                    + "\nfix: check that ~/.pickleball/cache/playwright-test is writable", failure);
        }
        Located located = check(root);
        cached = located;
        return located;
    }

    static Located check(Path root) {
        Path modules = root.resolve("node_modules");
        Path cli = modules.resolve("@playwright").resolve("test").resolve("cli.js");
        Path pkb = modules.resolve("@pickleball").resolve("playwright");
        if (!Files.isRegularFile(cli)) {
            throw new IllegalStateException(MISSING + ": " + cli + " is missing\n" + MISSING_FIX);
        }
        if (!Files.isRegularFile(pkb.resolve("reporter.js")) || !Files.isRegularFile(pkb.resolve("resolve-hook.mjs"))) {
            throw new IllegalStateException("error: @pickleball/playwright is missing from " + modules + "\n" + MISSING_FIX);
        }
        try {
            String problem = WorkbenchUiPackager.checkPlaywrightPackages(modules);
            if (problem != null) throw new IllegalStateException("error: " + problem + "\n" + MISSING_FIX);
        } catch (IOException failure) {
            throw new IllegalStateException("error: " + failure.getMessage() + "\n" + MISSING_FIX, failure);
        }
        return new Located(root, modules, cli, pkb.resolve("reporter.js"), pkb.resolve("resolve-hook.mjs"));
    }

    /** The driver-bundle Node. Never a user or PATH Node. Throws with {@code error:} and {@code fix:} when it is missing. */
    public static Path node() {
        String override = setting(NODE_PROPERTY);
        if (override != null) {
            Path node = Path.of(override);
            if (Files.isRegularFile(node)) return node;
            throw new IllegalStateException(noNode(node.toString()));
        }
        Path node = PlaywrightNodeCache.node().orElse(null);
        if (node == null || !Files.isRegularFile(node)) node = PlaywrightNode.nodeBinary();
        if (node == null || !Files.isRegularFile(node)) throw new IllegalStateException(noNode("driver-bundle"));
        return node;
    }

    private static String noNode(String where) {
        return "error: the Node inside the Playwright driver-bundle was not found (" + where + ")\n"
                + "fix: keep com.microsoft.playwright:driver-bundle on the test classpath; pickleball does not use a PATH Node";
    }

    private static Path explode(URL resource) throws IOException {
        String hash;
        try (InputStream in = resource.openStream()) {
            hash = new String(in.readAllBytes(), StandardCharsets.UTF_8).trim();
        }
        if (!hash.matches("[0-9a-f]{64}")) throw new IOException("bad " + WorkbenchUiPackager.TREE_HASH + " in the jar");
        Path jarPath = jarFile(resource);
        if (jarPath == null || !Files.isRegularFile(jarPath)) throw new IOException("the jar holding " + PREFIX + " was not found");
        Path base = cacheRoot();
        Files.createDirectories(base);
        Path dest = base.resolve(hash);
        Path marker = dest.resolve(".pkb-unpacked");
        synchronized (EXPLODE) {
            try (FileChannel channel = FileChannel.open(base.resolve(hash + ".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
                 FileLock ignored = channel.lock()) {
                if (Files.isRegularFile(marker) && hash.equals(Files.readString(marker, StandardCharsets.UTF_8).trim())) return dest;
                deleteTree(dest);
                Files.createDirectories(dest);
                try (JarFile jar = new JarFile(jarPath.toFile())) {
                    Enumeration<JarEntry> entries = jar.entries();
                    while (entries.hasMoreElements()) {
                        JarEntry entry = entries.nextElement();
                        String name = entry.getName().replace('\\', '/');
                        if (!name.startsWith(PREFIX)) continue;
                        String relative = name.substring(PREFIX.length());
                        if (relative.isEmpty()) continue;
                        Path out = dest.resolve(relative).normalize();
                        if (!out.startsWith(dest)) throw new IOException("entry outside the tree: " + name);
                        if (entry.isDirectory()) {
                            Files.createDirectories(out);
                            continue;
                        }
                        Files.createDirectories(out.getParent());
                        try (InputStream in = jar.getInputStream(entry)) {
                            Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
                        }
                    }
                }
                Files.writeString(marker, hash + "\n", StandardCharsets.UTF_8);
                return dest;
            }
        }
    }

    static Path cacheRoot() {
        return Path.of(System.getProperty("user.home"), ".pickleball", "cache", "playwright-test");
    }

    private static Path jarFile(URL resource) {
        String external = resource.toExternalForm();
        int bang = external.indexOf("!/");
        if (!external.startsWith("jar:") || bang < 0) return null;
        try {
            return Path.of(URI.create(external.substring("jar:".length(), bang)));
        } catch (IllegalArgumentException failure) {
            return null;
        }
    }

    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) return;
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }

    static String setting(String key) {
        String value = System.getProperty(key);
        if (value == null || value.isBlank()) {
            String env = System.getenv(key.toUpperCase(java.util.Locale.ROOT));
            value = env;
        }
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** Test seam. */
    static void forget() {
        cached = null;
    }
}
