package tools.dscode.store.sql;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;

/** Opens one SQLite file. JDBC URLs stay in this package. The driver is runtime-only. */
public final class SqliteOpen {
    public static final String DRIVER = "org.sqlite.JDBC";
    public static final String MISSING_DRIVER =
            "Store is enabled but org.xerial:sqlite-jdbc is not on the classpath. "
                    + "Store is on by default; add org.xerial:sqlite-jdbc or set pkb_store=false to run file-only.";

    private SqliteOpen() {
    }

    /**
     * Opens {@code url} on the SQLite driver itself. {@link java.sql.DriverManager} is not asked, because its
     * first call loads and initializes every JDBC driver on the classpath (H2, PostgreSQL, SQL Server, Oracle)
     * before it picks SQLite. A short-lived CLI JVM paid that on every journaled verb.
     */
    public static Connection connect(String url, Properties properties) throws SQLException {
        Driver driver;
        try {
            driver = SqliteDriver.INSTANCE;
        } catch (NoClassDefFoundError | ExceptionInInitializerError missing) {
            throw new SQLException(MISSING_DRIVER, missing);
        }
        Connection connection = driver.connect(url, properties == null ? new Properties() : properties);
        if (connection == null) throw new SQLException("No suitable driver found for " + url, "08001");
        return connection;
    }

    /** Lazily created so a missing jar fails only when a connection is asked for. */
    private static final class SqliteDriver {
        static final Driver INSTANCE = create();

        private static Driver create() {
            try {
                return (Driver) Class.forName(DRIVER).getDeclaredConstructor().newInstance();
            } catch (ReflectiveOperationException failure) {
                throw new NoClassDefFoundError(DRIVER);
            }
        }
    }

    public static boolean driverPresent() {
        try {
            Class.forName(DRIVER);
            return true;
        } catch (ClassNotFoundException failure) {
            return false;
        }
    }

    public static Connection open(Path file) throws SQLException {
        if (!driverPresent()) throw new SQLException(MISSING_DRIVER);
        try {
            Files.createDirectories(file.getParent());
        } catch (java.io.IOException failure) {
            throw new SQLException(failure.getMessage() == null ? "could not create the store directory" : failure.getMessage(), failure);
        }
        Properties properties = new Properties();
        properties.setProperty("journal_mode", "WAL");
        properties.setProperty("busy_timeout", "5000");
        properties.setProperty("foreign_keys", "true");
        properties.setProperty("synchronous", "NORMAL");
        properties.setProperty("transaction_mode", "IMMEDIATE");
        return connect("jdbc:sqlite:" + file.toAbsolutePath(), properties);
    }

    /**
     * A connection that cannot write. The file must already exist.
     * {@code mode=ro} and {@code PRAGMA query_only} are both set.
     */
    public static Connection openReadOnly(Path file) throws SQLException {
        if (!driverPresent()) throw new SQLException(MISSING_DRIVER);
        if (file == null || !Files.isRegularFile(file)) {
            throw new SQLException("store database is missing");
        }
        String path = file.toAbsolutePath().normalize().toString().replace('\\', '/');
        Connection connection = connect("jdbc:sqlite:file:" + path + "?mode=ro", null);
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA query_only=ON");
            statement.execute("PRAGMA busy_timeout=5000");
        } catch (SQLException failure) {
            connection.close();
            throw failure;
        }
        return connection;
    }
}
