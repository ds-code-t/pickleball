package tools.dscode.launcher;

import java.nio.file.AccessDeniedException;
import java.nio.file.FileSystemException;
import java.util.Locale;
import java.util.logging.Filter;
import java.util.logging.Logger;

/** SQLite scans for stale DLLs on startup. Windows can still have one open in another JVM. */
final class SqliteNativeCleanupLog {
    private static final String LOADER = "org.sqlite.SQLiteJDBCLoader";
    private static final boolean WINDOWS = System.getProperty("os.name", "").startsWith("Windows");
    private static final Logger JUL_LOADER = Logger.getLogger(LOADER);
    private static boolean installed;

    private SqliteNativeCleanupLog() {
    }

    static synchronized void install() {
        if (!WINDOWS || installed) return;
        installed = true;
        Filter previous = JUL_LOADER.getFilter();
        JUL_LOADER.setFilter(record -> !lockedDll(record.getMessage(), record.getThrown())
                && (previous == null || previous.isLoggable(record)));
        try {
            Logback.install();
        } catch (LinkageError unavailable) {
            // Logback is optional. Without SLF4J, the driver uses JUL.
        }
    }

    private static boolean lockedDll(String message, Throwable failure) {
        return "Failed to delete old native lib".equals(message)
                && failure instanceof FileSystemException denied
                && denied.getFile() != null
                && denied.getFile().toLowerCase(Locale.ROOT).endsWith("-sqlitejdbc.dll")
                && (denied instanceof AccessDeniedException
                    || "The process cannot access the file because it is being used by another process"
                            .equals(denied.getReason()));
    }

    private static final class Logback extends ch.qos.logback.classic.turbo.TurboFilter {
        static void install() {
            if (org.slf4j.LoggerFactory.getILoggerFactory() instanceof ch.qos.logback.classic.LoggerContext context) {
                Logback filter = new Logback();
                filter.start();
                context.addTurboFilter(filter);
            }
        }

        @Override
        public ch.qos.logback.core.spi.FilterReply decide(org.slf4j.Marker marker,
                ch.qos.logback.classic.Logger logger, ch.qos.logback.classic.Level level, String format,
                Object[] params, Throwable failure) {
            return LOADER.equals(logger.getName()) && lockedDll(format, failure)
                    ? ch.qos.logback.core.spi.FilterReply.DENY
                    : ch.qos.logback.core.spi.FilterReply.NEUTRAL;
        }
    }
}
