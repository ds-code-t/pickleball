package tools.dscode.store;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;

import tools.dscode.control.protocol.SecretRedactor;

/** Invocation metadata shared by the suite's worker threads and nested engine calls. */
public record StoreLaunch(String id, String name) {
    private static final ThreadLocal<StoreLaunch> LOCAL = new ThreadLocal<>();
    private static final ReentrantLock SUITE_LOCK = new ReentrantLock();
    private static volatile StoreLaunch suiteLaunch;
    private static final Scope INHERITED = () -> {};

    public interface Scope extends AutoCloseable {
        @Override void close();
    }

    public static Scope engine(String selection) {
        if (LOCAL.get() != null || suiteLaunch != null) return INHERITED;
        LOCAL.set(create(false, selection));
        return LOCAL::remove;
    }

    public static Scope suite(String... selections) {
        if (LOCAL.get() != null) return INHERITED;
        SUITE_LOCK.lock();
        StoreLaunch previous = suiteLaunch;
        try {
            if (previous == null) suiteLaunch = create(true, selections);
        } catch (RuntimeException | Error failure) {
            SUITE_LOCK.unlock();
            throw failure;
        }
        return () -> {
            suiteLaunch = previous;
            SUITE_LOCK.unlock();
        };
    }

    static StoreLaunch current() {
        StoreLaunch launch = scoped();
        if (launch != null) return launch;
        return setting("pkb_launch_id", "PKB_LAUNCH_ID") == null ? null : create(false);
    }

    private static StoreLaunch scoped() {
        StoreLaunch local = LOCAL.get();
        return local == null ? suiteLaunch : local;
    }

    public static void forward(ProcessBuilder child) {
        StoreLaunch launch = scoped();
        if (launch != null) export(child, launch);
        else {
            String id = setting("pkb_launch_id", "PKB_LAUNCH_ID");
            String name = setting("pkb_launch_name", "PKB_LAUNCH_NAME");
            if (id != null) child.environment().put("PKB_LAUNCH_ID", safeId(id));
            if (name != null) child.environment().put("PKB_LAUNCH_NAME", safeName(name));
        }
    }

    public static void propagate(ProcessBuilder child, List<String> arguments) {
        StoreLaunch launch = resolveArguments(arguments);
        export(child, launch);
    }

    private static void export(ProcessBuilder child, StoreLaunch launch) {
        child.environment().put("PKB_LAUNCH_ID", launch.id());
        child.environment().put("PKB_LAUNCH_NAME", launch.name());
    }

    public static List<String> runProperties(List<String> properties) {
        StoreLaunch launch = resolveArguments(properties);
        List<String> result = new ArrayList<>(properties);
        result.removeIf(arg -> arg.startsWith("-Dpkb_launch_id=") || arg.startsWith("-Dpkb_launch_name="));
        result.add("-Dpkb_launch_id=" + launch.id());
        result.add("-Dpkb_launch_name=" + launch.name());
        return result;
    }

    private static StoreLaunch resolveArguments(List<String> properties) {
        StoreLaunch launch = scoped();
        if (launch != null) return launch;
        return create(option(properties, "pkb_launch_id"), option(properties, "pkb_launch_name"),
                option(properties, "pkb_tags"), option(properties, "pkb_name"));
    }

    private static String option(List<String> properties, String key) {
        String prefix = "-D" + key + "=";
        String last = null;
        for (String arg : properties) {
            if (arg.startsWith(prefix)) last = arg.substring(prefix.length());
        }
        return last == null || last.isBlank() ? null : last.strip();
    }

    private static StoreLaunch create(boolean build, String... selections) {
        String id = setting("pkb_launch_id", "PKB_LAUNCH_ID");
        if (id == null && build) id = setting("pkb_build_launch_id", "PKB_BUILD_LAUNCH_ID");
        return create(id, null, selections);
    }

    private static StoreLaunch create(String id, String name, String... selections) {
        if (id == null) id = setting("pkb_launch_id", "PKB_LAUNCH_ID");
        if (id == null) id = UUID.randomUUID().toString();
        if (name == null) name = setting("pkb_launch_name", "PKB_LAUNCH_NAME");
        if (name == null) {
            for (String selection : selections) {
                if (selection != null && !selection.isBlank()) {
                    name = selection;
                    break;
                }
            }
        }
        if (name == null) name = "All scenarios";
        return new StoreLaunch(safeId(id), safeName(name));
    }

    public static String safeId(String id) {
        if (id.equals(SecretRedactor.scrub(id))
                && id.matches("[A-Za-z0-9_.-]{1,128}") && !id.equals("ungrouped")) return id;
        return "launch-" + StoreHashes.sha256(id.getBytes(StandardCharsets.UTF_8));
    }

    public static String safeName(String name) {
        if (name == null || name.isBlank()) return "";
        try {
            StoreSecrets.rejectAssignment(Path.of(""), name);
        } catch (IllegalArgumentException rejected) {
            return "~MASK;";
        }
        if (!name.equals(SecretRedactor.scrub(name))) return "~MASK;";
        if (name.equals("~MASK;")) return name;
        if (!name.matches("[\\p{L}\\p{N} @_.()&|!+*?^-]{1,160}")
                || name.matches("(?i).*(password|passwd|secret|token|credential|api[-_ ]?key|private[-_ ]?key).*")) {
            return "~MASK;";
        }
        return name.strip();
    }

    private static String setting(String property, String env) {
        String value = System.getProperty(property);
        if (value == null || value.isBlank()) value = System.getenv(env);
        return value == null || value.isBlank() ? null : value.strip();
    }
}
