package tools.dscode.launcher;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverPropertyInfo;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * HCR-1129c slowdowns: each standalone CLI verb writes one cross-store journal row. That open went through
 * {@code DriverManager}, whose first call loads and initializes every JDBC driver on the consumer classpath
 * (H2, PostgreSQL, SQL Server, Oracle) before it picks SQLite. A canary driver registered the same way stands
 * in for those drivers: a journaled standalone verb must write its row without initializing it.
 */
class JournalDriverLoadTest {
    static final String MARKER = "pkb.test.driverCanary";

    @TempDir
    Path temp;

    @Test
    void standaloneVerbJournalsWithoutInitializingOtherJdbcDrivers() throws Exception {
        Path services = temp.resolve("canary").resolve("META-INF").resolve("services");
        Files.createDirectories(services);
        Files.writeString(services.resolve("java.sql.Driver"), CanaryDriver.class.getName() + "\n");
        Path marker = temp.resolve("canary-initialized");
        Path db = temp.resolve("cross.db");
        Path output = temp.resolve("client.log");
        List<String> args = new ArrayList<>();
        args.add("-D" + MARKER + "=" + marker.toAbsolutePath());
        args.add("-Dpkb_cross_store=" + db.toAbsolutePath());
        args.add("-Dpkb_journal=on");
        args.add("-cp");
        args.add(temp.resolve("canary").toAbsolutePath() + File.pathSeparator + System.getProperty("java.class.path"));
        args.add(PickleballWorkbenchLauncher.class.getName());
        args.add("help");
        args.add("batch");
        Process client = new ProcessBuilder(tools.dscode.store.StoreTestProcesses.java(args))
                .directory(temp.toFile()).redirectErrorStream(true).redirectOutput(output.toFile()).start();
        try {
            assertTrue(client.waitFor(60, TimeUnit.SECONDS), "help batch timed out");
            String log = Files.readString(output, StandardCharsets.UTF_8);
            assertEquals(0, client.exitValue(), log);
            assertTrue(log.contains("batch"), log);
        } finally {
            if (client.isAlive()) client.destroyForcibly().waitFor(5, TimeUnit.SECONDS);
        }
        assertEquals(1, journalRows(db), "the verb still writes its journal row");
        assertFalse(Files.exists(marker), "the journal open initialized every JDBC driver on the classpath");
    }

    private static long journalRows(Path db) throws Exception {
        try (Connection connection = tools.dscode.store.sql.SqliteOpen.connect("jdbc:sqlite:" + db.toAbsolutePath(), null);
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM journal WHERE verb = 'help'")) {
            rows.next();
            return rows.getLong(1);
        }
    }

    /** Registered only through the child's services file. Initializing it leaves a marker. */
    public static final class CanaryDriver implements Driver {
        static {
            String marker = System.getProperty(MARKER, "");
            if (!marker.isBlank()) {
                try {
                    Files.writeString(Path.of(marker), "initialized");
                } catch (Exception ignored) {
                    // The assertion reports the missing marker.
                }
            }
        }

        @Override
        public Connection connect(String url, Properties info) {
            return null;
        }

        @Override
        public boolean acceptsURL(String url) {
            return false;
        }

        @Override
        public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) {
            return new DriverPropertyInfo[0];
        }

        @Override
        public int getMajorVersion() {
            return 1;
        }

        @Override
        public int getMinorVersion() {
            return 0;
        }

        @Override
        public boolean jdbcCompliant() {
            return false;
        }

        @Override
        public Logger getParentLogger() {
            return Logger.getGlobal();
        }
    }
}
