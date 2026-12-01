package tools.dscode.store;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Run history rows nested under one pickleball step, such as the tests and steps of a Playwright Test run.
 * They live in {@code nested_steps} in {@code runstate.db}. They are history, not editable Gherkin.
 * Logs go to {@code run_logs} with {@code step_exec_id} and {@code nested_id}; files go to {@code artifacts}
 * with {@code nested_id}. A write failure never changes the step result.
 */
public final class StoreNestedSteps implements AutoCloseable {
    private final Path project;
    private final String runId;
    private final String stepExecId;
    private final StoreDatabase database;

    private StoreNestedSteps(Path project, String runId, String stepExecId, StoreDatabase database) {
        this.project = project;
        this.runId = runId;
        this.stepExecId = stepExecId;
        this.database = database;
    }

    public record Row(String nestedId, String parentId, int ord, int depth, String kind, String title, String project,
                      String filePath, Integer line, String status, String error, String detail,
                      String startedAt, String finishedAt) {
    }

    /** Opens a writer for the tracked step running on this thread, or null when tracking is not recording one. */
    public static StoreNestedSteps forCurrentStep() {
        StoreRunContext.Frame frame = StoreRunContext.current();
        if (frame == null || frame.stepExecId() == null || frame.stepExecId().isBlank()) return null;
        try {
            String runId = StoreExecution.runOfStep(frame.project(), frame.stepExecId());
            if (runId == null) return null;
            return new StoreNestedSteps(frame.project(), runId, frame.stepExecId(), StoreDatabase.open(frame.project()));
        } catch (SQLException | RuntimeException failure) {
            return null;
        }
    }

    public String runId() {
        return runId;
    }

    public String stepExecId() {
        return stepExecId;
    }

    public Path project() {
        return project;
    }

    public void upsert(Row row) {
        try {
            Connection connection = database.connection();
            try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO nested_steps(nested_id, run_id, step_exec_id, parent_id, ord, depth, kind, title, project,
                        file_path, line, status, error, detail, started_at, finished_at, sandbox)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT(nested_id) DO UPDATE SET
                        status = excluded.status,
                        error = CASE WHEN excluded.error = '' THEN nested_steps.error ELSE excluded.error END,
                        detail = CASE WHEN excluded.detail = '' THEN nested_steps.detail ELSE excluded.detail END,
                        finished_at = COALESCE(excluded.finished_at, nested_steps.finished_at)
                    """)) {
                statement.setString(1, row.nestedId());
                statement.setString(2, runId);
                statement.setString(3, stepExecId);
                statement.setString(4, row.parentId());
                statement.setInt(5, row.ord());
                statement.setInt(6, row.depth());
                statement.setString(7, text(row.kind()));
                statement.setString(8, text(row.title()));
                statement.setString(9, text(row.project()));
                statement.setString(10, text(row.filePath()));
                if (row.line() == null) statement.setNull(11, java.sql.Types.INTEGER);
                else statement.setInt(11, row.line());
                statement.setString(12, text(row.status()));
                statement.setString(13, text(row.error()));
                statement.setString(14, text(row.detail()));
                statement.setString(15, row.startedAt() == null ? Instant.now().toString() : row.startedAt());
                statement.setString(16, row.finishedAt());
                statement.setString(17, StoreScope.current().sandboxColumn());
                statement.executeUpdate();
            }
        } catch (SQLException | RuntimeException ignored) {
            // History only.
        }
    }

    public void finish(String nestedId, String status, String error, String detail, String finishedAt) {
        try (PreparedStatement statement = database.connection().prepareStatement("""
                UPDATE nested_steps SET status = ?,
                    error = CASE WHEN ? = '' THEN error ELSE ? END,
                    detail = CASE WHEN ? = '' THEN detail ELSE ? END,
                    finished_at = ?
                WHERE nested_id = ?
                """)) {
            statement.setString(1, text(status));
            statement.setString(2, text(error));
            statement.setString(3, text(error));
            statement.setString(4, text(detail));
            statement.setString(5, text(detail));
            statement.setString(6, finishedAt == null ? Instant.now().toString() : finishedAt);
            statement.setString(7, nestedId);
            statement.executeUpdate();
        } catch (SQLException | RuntimeException ignored) {
            // History only.
        }
    }

    /** One log line under the parent step and, when known, the nested row. */
    public void log(String nestedId, String entity, String message) {
        try (PreparedStatement statement = database.connection().prepareStatement(
                "INSERT INTO run_logs(run_id, logged_at, entity, message, sandbox, status, step_exec_id, nested_id) "
                        + "VALUES (?, ?, ?, ?, ?, '', ?, ?)")) {
            statement.setString(1, runId);
            statement.setString(2, Instant.now().toString());
            statement.setString(3, text(entity));
            statement.setString(4, tools.dscode.internal.ValuesSupport.maskLog(text(message)));
            statement.setString(5, StoreScope.current().sandboxColumn());
            statement.setString(6, stepExecId);
            statement.setString(7, nestedId);
            statement.executeUpdate();
        } catch (SQLException | RuntimeException ignored) {
            // History only.
        }
    }

    /** Links one file (project-relative or absolute path) to the parent step and the nested row. */
    public void artifact(String nestedId, String kind, String path) {
        String id = StoreHashes.sha256((runId + "|" + stepExecId + "|" + text(nestedId) + "|" + path).getBytes(StandardCharsets.UTF_8));
        try (PreparedStatement statement = database.connection().prepareStatement("""
                INSERT INTO artifacts(artifact_id, run_id, step_exec_id, kind, path, retained_at, sandbox, nested_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(artifact_id) DO NOTHING
                """)) {
            statement.setString(1, id);
            statement.setString(2, runId);
            statement.setString(3, stepExecId);
            statement.setString(4, text(kind));
            statement.setString(5, path);
            statement.setString(6, Instant.now().toString());
            statement.setString(7, StoreScope.current().sandboxColumn());
            statement.setString(8, nestedId);
            statement.executeUpdate();
        } catch (SQLException | RuntimeException ignored) {
            // History only.
        }
    }

    /** Nested rows of a run (every run when {@code runId} is null), in insertion order (ord). */
    public static List<Row> rows(Path project, String runId) throws SQLException {
        if (!StorePaths.ready(project)) return List.of();
        try (StoreDatabase database = StoreDatabase.open(project);
             PreparedStatement statement = database.connection().prepareStatement("""
                     SELECT nested_id, parent_id, ord, depth, kind, title, project, file_path, line, status, error, detail,
                            started_at, finished_at
                     FROM nested_steps WHERE (? IS NULL OR run_id = ?) ORDER BY run_id, step_exec_id, ord
                     """)) {
            statement.setString(1, runId);
            statement.setString(2, runId);
            try (ResultSet rows = statement.executeQuery()) {
                List<Row> found = new ArrayList<>();
                while (rows.next()) {
                    int line = rows.getInt(9);
                    Integer boxed = rows.wasNull() ? null : line;
                    found.add(new Row(rows.getString(1), rows.getString(2), rows.getInt(3), rows.getInt(4), rows.getString(5),
                            rows.getString(6), rows.getString(7), rows.getString(8), boxed, rows.getString(10),
                            rows.getString(11), rows.getString(12), rows.getString(13), rows.getString(14)));
                }
                return found;
            }
        }
    }

    @Override
    public void close() {
        try {
            database.close();
        } catch (SQLException | RuntimeException ignored) {
        }
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }
}
