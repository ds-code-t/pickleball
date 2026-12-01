package tools.dscode.store;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The Playwright Test catalog in the source database: one row per test that {@code playwright test --list} reports,
 * with file path, title path, project, line, column, tags, and an enabled flag. A refresh replaces the rows and
 * keeps the enabled flag of a test whose key is unchanged. The key is the SHA-256 of project, file, and title path,
 * so moving a test to another line keeps its flag.
 */
public final class StorePlaywrightCatalog {
    static final String DDL = """
            CREATE TABLE IF NOT EXISTS playwright_tests (
                test_key TEXT NOT NULL,
                file_path TEXT NOT NULL,
                title_path TEXT NOT NULL,
                title TEXT NOT NULL,
                project TEXT NOT NULL DEFAULT '',
                line INTEGER NOT NULL,
                col INTEGER NOT NULL DEFAULT 0,
                tags TEXT NOT NULL DEFAULT '',
                config_path TEXT NOT NULL DEFAULT '',
                config_dir TEXT NOT NULL DEFAULT '',
                enabled INTEGER NOT NULL DEFAULT 1,
                listed_at TEXT NOT NULL,
                PRIMARY KEY (test_key)
            )
            """;

    private StorePlaywrightCatalog() {
    }

    public record Entry(String filePath, String titlePath, String title, String project, int line, int column, String tags,
                        String configPath, String configDir, boolean enabled) {
        public String key() {
            return StoreHashes.sha256((project + "\n" + filePath + "\n" + titlePath).getBytes(StandardCharsets.UTF_8));
        }

        /** {@code [project] › file:line:column › title path}, as {@code --list} prints it. */
        public String listTitle() {
            return (project.isBlank() ? "" : "[" + project + "] › ") + filePath + ":" + line + ":" + column + " › " + titlePath;
        }
    }

    public static void replace(Path project, List<Entry> entries) throws SQLException {
        try (StoreDatabase database = StoreDatabase.open(project)) {
            Connection connection = database.connection();
            ensure(connection);
            Map<String, Boolean> flags = new HashMap<>();
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery("SELECT test_key, enabled FROM playwright_tests")) {
                while (rows.next()) flags.put(rows.getString(1), rows.getInt(2) != 0);
            }
            connection.setAutoCommit(false);
            try {
                try (Statement statement = connection.createStatement()) {
                    statement.executeUpdate("DELETE FROM playwright_tests");
                }
                String now = Instant.now().toString();
                try (PreparedStatement insert = connection.prepareStatement("""
                        INSERT OR REPLACE INTO playwright_tests(test_key, file_path, title_path, title, project, line, col, tags,
                            config_path, config_dir, enabled, listed_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """)) {
                    for (Entry entry : entries) {
                        String key = entry.key();
                        insert.setString(1, key);
                        insert.setString(2, entry.filePath());
                        insert.setString(3, entry.titlePath());
                        insert.setString(4, entry.title());
                        insert.setString(5, entry.project());
                        insert.setInt(6, entry.line());
                        insert.setInt(7, entry.column());
                        insert.setString(8, entry.tags());
                        insert.setString(9, entry.configPath());
                        insert.setString(10, entry.configDir());
                        insert.setInt(11, flags.getOrDefault(key, entry.enabled()) ? 1 : 0);
                        insert.setString(12, now);
                        insert.executeUpdate();
                    }
                }
                connection.commit();
            } catch (SQLException | RuntimeException failure) {
                connection.rollback();
                throw failure;
            } finally {
                connection.setAutoCommit(true);
            }
        }
    }

    /** Catalogued tests, optionally for one file (project-relative), ordered by file, project, and line. */
    public static List<Entry> entries(Path project, String file) throws SQLException {
        if (!StorePaths.ready(project)) return List.of();
        try (StoreDatabase database = StoreDatabase.open(project)) {
            Connection connection = database.connection();
            if (!present(connection)) return List.of();
            String filter = file == null || file.isBlank() ? null : file.replace('\\', '/');
            try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT file_path, title_path, title, project, line, col, tags, config_path, config_dir, enabled
                    FROM playwright_tests WHERE (? IS NULL OR file_path = ?)
                    ORDER BY file_path, line, col, project
                    """)) {
                statement.setString(1, filter);
                statement.setString(2, filter);
                try (ResultSet rows = statement.executeQuery()) {
                    List<Entry> found = new ArrayList<>();
                    while (rows.next()) {
                        found.add(new Entry(rows.getString(1), rows.getString(2), rows.getString(3), rows.getString(4),
                                rows.getInt(5), rows.getInt(6), rows.getString(7), rows.getString(8), rows.getString(9),
                                rows.getInt(10) != 0));
                    }
                    return found;
                }
            }
        }
    }

    /**
     * Turns tests on or off by key, by file, or by folder prefix. Returns the number of rows changed.
     * The spec file is not rewritten.
     */
    public static int setEnabled(Path project, String keyOrPath, boolean enabled) throws SQLException {
        try (StoreDatabase database = StoreDatabase.open(project)) {
            Connection connection = database.connection();
            ensure(connection);
            String path = keyOrPath.replace('\\', '/');
            String prefix = path.endsWith("/") ? path : path + "/";
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE playwright_tests SET enabled = ? WHERE test_key = ? OR file_path = ? OR substr(file_path, 1, ?) = ?")) {
                statement.setInt(1, enabled ? 1 : 0);
                statement.setString(2, keyOrPath);
                statement.setString(3, path);
                statement.setInt(4, prefix.length());
                statement.setString(5, prefix);
                return statement.executeUpdate();
            }
        }
    }

    static void ensure(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(DDL);
        }
    }

    static boolean present(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT name FROM sqlite_master WHERE type = 'table' AND name = 'playwright_tests'");
             ResultSet rows = statement.executeQuery()) {
            return rows.next();
        }
    }
}
