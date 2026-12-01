package tools.dscode.store.dashboard;

import tools.dscode.store.sql.DashboardAccess;
import tools.dscode.store.StoreSecrets;
import tools.dscode.store.RunProvenance;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reads the embedded store files for one project. A later backend implements
 * {@link DashboardSource} the same way. This class does not open a socket.
 */
public final class SqliteDashboardSource implements DashboardSource {
    private static final int MAX_RUNS = 2000;
    static final Comparator<DashboardSnapshot.RunView> RUN_ORDER = Comparator
            .comparing(DashboardSnapshot.RunView::startedAt, DashboardQuery.TIME_ORDER)
            .thenComparing(DashboardSnapshot.RunView::id);

    private final Path project;

    public SqliteDashboardSource(Path project) {
        this.project = project;
    }

    @Override
    public DashboardSnapshot read(DashboardQuery query) throws SQLException {
        return read(query, true);
    }

    DashboardSnapshot readHistory() throws SQLException {
        return read(DashboardQuery.all(), false);
    }

    private DashboardSnapshot read(DashboardQuery query, boolean includeEvidence) throws SQLException {
        DashboardQuery filter = query == null ? DashboardQuery.all() : query;
        try (DashboardAccess.Open open = DashboardAccess.open(project)) {
            if (!hasRuns(open)) return empty();
            String repo = open.entities() ? githubRepo(open.connection()) : "";
            List<DashboardSnapshot.RunView> headers = headers(open, filter, repo);
            List<DashboardSnapshot.RunView> runs = new ArrayList<>();
            List<DashboardSnapshot.Marker> markers = new ArrayList<>();
            List<DashboardSnapshot.ExecutionView> executions = new ArrayList<>();
            Map<String, Integer> entities = new LinkedHashMap<>();
            Map<String, Integer> cases = new LinkedHashMap<>();
            Map<String, Integer> errors = new LinkedHashMap<>();
            Map<String, Integer> caseTypes = new LinkedHashMap<>();
            int first = includeEvidence ? Math.max(0, headers.size() - MAX_RUNS) : 0;
            Map<String, String> types = first < headers.size() ? caseTypes(open) : Map.of();
            for (int offset = first; offset < headers.size(); offset += MAX_RUNS) {
                List<DashboardSnapshot.RunView> batch = hydrate(open,
                        headers.subList(offset, Math.min(offset + MAX_RUNS, headers.size())));
                runs.addAll(batch);
                for (DashboardSnapshot.RunView run : batch) {
                    markers.add(new DashboardSnapshot.Marker(run.startedAt(), "run", run.id(), run.status(), run.id()));
                    for (String scenario : run.scenarios()) {
                        markers.add(new DashboardSnapshot.Marker(run.startedAt(), "scenario", scenario, scenario, run.id()));
                    }
                }
                List<String> ids = batch.stream().map(DashboardSnapshot.RunView::id).toList();
                if (includeEvidence) executions.addAll(executions(open, ids));
                usages(open, ids, markers, entities, cases, caseTypes, types);
                errors(open, ids, markers, errors);
            }
            return new DashboardSnapshot(
                    Instant.now().toString(),
                    runs,
                    markers,
                    counts(entities),
                    counts(cases),
                    counts(errors),
                    counts(caseTypes),
                    includeEvidence && !runs.isEmpty()
                            ? evidence(open, runs.stream().map(DashboardSnapshot.RunView::id).toList())
                            : Map.of(),
                    executions
            );
        }
    }

    private List<DashboardSnapshot.ExecutionView> executions(DashboardAccess.Open open, List<String> ids)
            throws SQLException {
        String r = open.runs();
        if (ids.isEmpty() || !table(open.connection(), r, "scenario_executions")) return List.of();
        String key = column(open.connection(), r, "scenario_executions", "launch_id");
        String name = column(open.connection(), r, "scenario_executions", "launch_name");
        List<DashboardSnapshot.ExecutionView> executions = new ArrayList<>();
        String status = column(open.connection(), r, "scenario_executions", "status");
        String finish = column(open.connection(), r, "scenario_executions", "finished_at");
        String sql = "SELECT exec_id, run_id, " + key + ", " + name + ", " + status + ", started_at, " + finish + " FROM "
                + r + "scenario_executions WHERE run_id IN (" + marks(ids.size()) + ") ORDER BY started_at, exec_id";
        try (PreparedStatement statement = open.connection().prepareStatement(sql)) {
            for (int i = 0; i < ids.size(); i++) statement.setString(i + 1, ids.get(i));
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    String launch = text(rows.getString(3));
                    boolean ungrouped = launch.isBlank() || launch.equals("ungrouped");
                    executions.add(new DashboardSnapshot.ExecutionView(text(rows.getString(1)), text(rows.getString(2)),
                            ungrouped ? "ungrouped" : tools.dscode.store.StoreLaunch.safeId(launch),
                            ungrouped ? "Ungrouped" : tools.dscode.store.StoreLaunch.safeName(rows.getString(4)),
                            text(rows.getString(5)), text(rows.getString(6)), text(rows.getString(7))));
                }
            }
        }
        return executions;
    }

    public boolean hasRun(String id) throws SQLException {
        try (DashboardAccess.Open open = DashboardAccess.open(project)) {
            if (!hasRuns(open)) return false;
            try (PreparedStatement statement = open.connection().prepareStatement(
                    "SELECT 1 FROM " + open.runs() + "runs WHERE run_id = ?")) {
                statement.setString(1, id);
                try (ResultSet row = statement.executeQuery()) {
                    return row.next();
                }
            }
        }
    }

    private Map<String, DashboardSnapshot.RunEvidence> evidence(DashboardAccess.Open open, List<String> ids)
            throws SQLException {
        String r = open.runs();
        String stepJoin = r + "step_executions st JOIN " + r + "scenario_executions se "
                + "ON se.exec_id = st.scenario_exec_id ";
        String selected = "se.run_id IN (" + marks(ids.size()) + ")";
        Map<String, List<String>> stepEntities = columnLists(open,
                "SELECT DISTINCT st.step_exec_id, u.entity_type || '#' || u.entity_id FROM " + stepJoin
                        + "JOIN " + r + "entity_usages u ON u.step_exec_id = st.step_exec_id WHERE "
                        + selected + " ORDER BY 2", ids);
        Map<String, List<String>> stepArtifacts = tableHas(open.connection(), r, "artifacts", "step_exec_id")
                ? columnLists(open, "SELECT DISTINCT st.step_exec_id, a.path FROM " + stepJoin
                        + "JOIN " + r + "artifacts a ON a.step_exec_id = st.step_exec_id "
                        + "AND a.run_id = se.run_id WHERE " + selected + " ORDER BY a.path", ids)
                : Map.of();
        Map<String, List<DashboardSnapshot.NestedView>> nested = nestedEvidence(open, ids);
        Map<String, List<DashboardSnapshot.StepView>> steps = new LinkedHashMap<>();
        String finished = tableHas(open.connection(), r, "step_executions", "finished_at") ? "st.finished_at" : "''";
        String order = tableHas(open.connection(), r, "step_executions", "step_ord") ? "st.step_ord" : "st.started_at";
        try (PreparedStatement query = open.connection().prepareStatement(
                "SELECT se.run_id, se.scenario_key, st.step_exec_id, st.step_text, st.status, st.started_at, "
                        + finished + ", se.exec_id FROM " + stepJoin + "WHERE " + selected
                        + " ORDER BY se.started_at, se.exec_id, " + order + ", st.step_exec_id")) {
            bind(query, ids);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    String step = rows.getString(3);
                    steps.computeIfAbsent(rows.getString(1), ignored -> new ArrayList<>()).add(
                            new DashboardSnapshot.StepView(step, text(rows.getString(8)),
                                    text(rows.getString(2)), masked(rows.getString(4)),
                                    text(rows.getString(5)), text(rows.getString(6)), text(rows.getString(7)),
                                    stepEntities.getOrDefault(step, List.of()), stepArtifacts.getOrDefault(step, List.of()),
                                    nested.getOrDefault(step, List.of())));
                }
            }
        }
        Map<String, List<DashboardSnapshot.LogView>> logs = logEvidence(open, ids);
        Map<String, Map<String, String>> exceptions = exceptionEvidence(open, ids);
        Map<String, List<DashboardSnapshot.ArtifactView>> artifacts = artifactEvidence(open, ids);
        Map<String, DashboardSnapshot.RunEvidence> found = new LinkedHashMap<>();
        for (String id : ids) {
            found.put(id, new DashboardSnapshot.RunEvidence(steps.getOrDefault(id, List.of()),
                    logs.getOrDefault(id, List.of()), exceptions.getOrDefault(id, Map.of()),
                    artifacts.getOrDefault(id, List.of())));
        }
        return found;
    }

    private static final int MAX_NESTED_PER_STEP = 1000;

    /** Nested rows by parent step, in the order they were recorded. A store without the table has none. */
    private Map<String, List<DashboardSnapshot.NestedView>> nestedEvidence(DashboardAccess.Open open, List<String> ids)
            throws SQLException {
        String r = open.runs();
        if (!tableHas(open.connection(), r, "nested_steps", "nested_id")) return Map.of();
        Map<String, List<String>> files = tableHas(open.connection(), r, "artifacts", "nested_id")
                ? columnLists(open, "SELECT nested_id, path FROM " + r + "artifacts WHERE nested_id IS NOT NULL AND run_id IN ("
                        + marks(ids.size()) + ") ORDER BY path", ids)
                : Map.of();
        Map<String, List<DashboardSnapshot.NestedView>> nested = new LinkedHashMap<>();
        try (PreparedStatement query = open.connection().prepareStatement(
                "SELECT step_exec_id, nested_id, depth, kind, title, status, error FROM " + r + "nested_steps WHERE run_id IN ("
                        + marks(ids.size()) + ") ORDER BY step_exec_id, ord")) {
            bind(query, ids);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    List<DashboardSnapshot.NestedView> list = nested.computeIfAbsent(rows.getString(1), ignored -> new ArrayList<>());
                    if (list.size() >= MAX_NESTED_PER_STEP) continue;
                    String error = masked(rows.getString(7));
                    if (error.length() > 500) error = error.substring(0, 500) + "…";
                    list.add(new DashboardSnapshot.NestedView(rows.getInt(3), text(rows.getString(4)),
                            masked(rows.getString(5)), text(rows.getString(6)), error,
                            files.getOrDefault(rows.getString(2), List.of())));
                }
            }
        }
        return nested;
    }

    private Map<String, List<DashboardSnapshot.ArtifactView>> artifactEvidence(DashboardAccess.Open open,
            List<String> ids) throws SQLException {
        String r = open.runs();
        if (!tableHas(open.connection(), r, "artifacts", "retained_at")) return Map.of();
        String step = tableHas(open.connection(), r, "artifacts", "step_exec_id")
                ? "se.run_id, a.step_exec_id FROM " + r + "artifacts a "
                        + "LEFT JOIN " + r + "step_executions st ON st.step_exec_id = a.step_exec_id "
                        + "LEFT JOIN " + r + "scenario_executions se ON se.exec_id = st.scenario_exec_id"
                : "NULL, NULL FROM " + r + "artifacts a";
        Map<String, List<DashboardSnapshot.ArtifactView>> artifacts = new LinkedHashMap<>();
        try (PreparedStatement query = open.connection().prepareStatement(
                "SELECT a.run_id, a.path, a.retained_at, " + step + " WHERE a.run_id IN (" + marks(ids.size())
                        + ") ORDER BY a.retained_at, a.path")) {
            bind(query, ids);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    String runId = rows.getString(1);
                    String stepId = runId.equals(rows.getString(4)) ? text(rows.getString(5)) : "";
                    artifacts.computeIfAbsent(runId, ignored -> new ArrayList<>()).add(
                            new DashboardSnapshot.ArtifactView(masked(rows.getString(2)), text(rows.getString(3)), stepId));
                }
            }
        }
        return artifacts;
    }

    private Map<String, List<DashboardSnapshot.LogView>> logEvidence(DashboardAccess.Open open, List<String> ids)
            throws SQLException {
        String r = open.runs();
        if (!tableHas(open.connection(), r, "run_logs", "message")) return Map.of();
        String status = tableHas(open.connection(), r, "run_logs", "status") ? "status" : "'' AS status";
        String newest = "WITH recent AS (SELECT id, run_id, logged_at, message, " + status + ", "
                + "row_number() OVER (PARTITION BY run_id ORDER BY logged_at DESC, id DESC) AS position FROM "
                + r + "run_logs WHERE run_id IN (" + marks(ids.size()) + ")), "
                + "selected AS (SELECT * FROM recent WHERE position <= 50) ";
        Map<String, List<String>> entities = columnLists(open, newest
                + "SELECT s.id, link.entity_type || '#' || link.entity_id FROM selected s JOIN " + r
                + "log_entity_links link ON link.log_id = s.id ORDER BY 2", ids);
        Map<String, List<DashboardSnapshot.LogView>> logs = new LinkedHashMap<>();
        try (PreparedStatement query = open.connection().prepareStatement(
                newest + "SELECT run_id, logged_at, message, id, status FROM selected ORDER BY run_id, position")) {
            bind(query, ids);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    String message = masked(rows.getString(3));
                    if (message.length() > 500) message = message.substring(0, 500) + "…";
                    logs.computeIfAbsent(rows.getString(1), ignored -> new ArrayList<>()).add(
                            new DashboardSnapshot.LogView(message, text(rows.getString(2)),
                                    entities.getOrDefault(rows.getString(4), List.of()), text(rows.getString(5))));
                }
            }
        }
        return logs;
    }

    private Map<String, Map<String, String>> exceptionEvidence(DashboardAccess.Open open, List<String> ids)
            throws SQLException {
        String r = open.runs();
        if (!table(open.connection(), r, "run_attributes")) return Map.of();
        Map<String, Map<String, String>> exceptions = new LinkedHashMap<>();
        try (PreparedStatement query = open.connection().prepareStatement(
                "SELECT run_id, substr(name, 11), value FROM " + r + "run_attributes WHERE run_id IN ("
                        + marks(ids.size()) + ") AND name IN ('exception.signature', 'exception.scope', 'exception.severity')"
                        + " ORDER BY name")) {
            bind(query, ids);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    exceptions.computeIfAbsent(rows.getString(1), ignored -> new LinkedHashMap<>())
                            .put(rows.getString(2), masked(rows.getString(3)));
                }
            }
        }
        return exceptions;
    }

    private String masked(String value) {
        try {
            StoreSecrets.rejectAssignment(project, value);
            return text(value);
        } catch (IllegalArgumentException rejected) {
            return "~MASK;";
        }
    }

    record Page(int total, List<DashboardSnapshot.RunView> runs) {}

    Page query(DashboardQuery filter, String element, int limit) throws SQLException {
        try (DashboardAccess.Open open = DashboardAccess.open(project)) {
            if (!hasRuns(open)) return new Page(0, List.of());
            List<DashboardSnapshot.RunView> headers = headers(open, filter, "");
            if (!element.isEmpty()) removeWithoutElement(open, headers, element);
            return new Page(headers.size(), hydrate(open, headers.reversed().subList(0, Math.min(limit, headers.size()))));
        }
    }

    List<DashboardSnapshot.RunView> headers() throws SQLException {
        try (DashboardAccess.Open open = DashboardAccess.open(project)) {
            return hasRuns(open) ? headers(open, DashboardQuery.all(), "") : List.of();
        }
    }

    private static boolean hasRuns(DashboardAccess.Open open) throws SQLException {
        return open != null && table(open.connection(), open.runs(), "runs");
    }

    private static DashboardSnapshot empty() {
        return new DashboardSnapshot(Instant.now().toString(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    }

    private static List<DashboardSnapshot.RunView> headers(DashboardAccess.Open open, DashboardQuery filter, String repo) throws SQLException {
        String r = open.runs();
        StringBuilder sql = new StringBuilder();
        List<String> args = new ArrayList<>();
        sql.append("SELECT run_id, started_at, finished_at, status, scenario, passed, failed, note, ");
        sql.append(column(open.connection(), r, "runs", "git_commit")).append(", ");
        sql.append(column(open.connection(), r, "runs", "feature_path"));
        sql.append(" FROM ").append(r).append("runs WHERE 1 = 1");
        if (!filter.status().isEmpty()) {
            sql.append(" AND lower(status) = lower(?)");
            args.add(filter.status());
        }
        if (!filter.runId().isEmpty()) {
            sql.append(" AND run_id = ?");
            args.add(filter.runId());
        }
        boolean featureColumn = tableHas(open.connection(), r, "runs", "feature_path");
        if (!filter.feature().isEmpty()) {
            sql.append(" AND (");
            if (featureColumn) {
                sql.append("instr(lower(feature_path), lower(?)) > 0 OR ");
                args.add(filter.feature());
            }
            sql.append("run_id IN (SELECT se.run_id FROM ")
                    .append(r).append("scenario_executions se WHERE instr(lower(se.scenario_key), lower(?)) > 0))");
            args.add(filter.feature());
        }
        if (!filter.text().isEmpty()) {
            sql.append(" AND (instr(lower(note), lower(?)) > 0 OR instr(lower(scenario), lower(?)) > 0 OR ");
            args.add(filter.text());
            args.add(filter.text());
            if (featureColumn) {
                sql.append("instr(lower(feature_path), lower(?)) > 0 OR ");
                args.add(filter.text());
            }
            sql.append("run_id IN (SELECT se.run_id FROM ").append(r)
                    .append("scenario_executions se WHERE instr(lower(se.scenario_key), lower(?)) > 0 UNION ALL ")
                    .append("SELECT se.run_id FROM ").append(r).append("scenario_executions se JOIN ")
                    .append(r).append("step_executions st ON st.scenario_exec_id = se.exec_id ")
                    .append("WHERE instr(lower(st.step_text), lower(?)) > 0))");
            args.add(filter.text());
            args.add(filter.text());
        }
        if (!filter.entity().isEmpty()) {
            sql.append(" AND run_id IN (SELECT se.run_id FROM ").append(r).append("scenario_executions se JOIN ")
                    .append(r).append("step_executions st ON st.scenario_exec_id = se.exec_id JOIN ")
                    .append(r).append("entity_usages u ON u.step_exec_id = st.step_exec_id WHERE ");
            entityMatch(sql, args, filter.entity(), "u");
            sql.append(" UNION SELECT rl.run_id FROM ").append(r).append("run_logs rl JOIN ")
                    .append(r).append("log_entity_links lk ON lk.log_id = rl.id WHERE ");
            entityMatch(sql, args, filter.entity(), "lk");
            sql.append(")");
        }
        List<DashboardSnapshot.RunView> runs = new ArrayList<>();
        try (PreparedStatement statement = open.connection().prepareStatement(sql.toString())) {
            bind(statement, args);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    String id = rows.getString(1);
                    String feature = rows.getString(10) == null ? "" : rows.getString(10);
                    String start = text(rows.getString(2));
                    if (!filter.from().isEmpty() && DashboardQuery.TIME_ORDER.compare(start, filter.from()) < 0) continue;
                    if (!filter.to().isEmpty() && DashboardQuery.TIME_ORDER.compare(start, filter.to()) > 0) continue;
                    String commit = rows.getString(9) == null ? "" : rows.getString(9);
                    runs.add(new DashboardSnapshot.RunView(
                            id,
                            start,
                            text(rows.getString(3)),
                            text(rows.getString(4)),
                            text(rows.getString(5)),
                            rows.getInt(6),
                            rows.getInt(7),
                            text(rows.getString(8)),
                            commit,
                            feature,
                            commitUrl(repo, commit),
                            List.of(), List.of(), List.of(), List.of()
                    ));
                }
            }
        }
        runs.sort(RUN_ORDER);
        return runs;
    }

    private static List<DashboardSnapshot.RunView> hydrate(DashboardAccess.Open open,
            List<DashboardSnapshot.RunView> headers) throws SQLException {
        if (headers.isEmpty()) return List.of();
        String r = open.runs();
        List<String> ids = headers.stream().map(DashboardSnapshot.RunView::id).toList();
        Map<String, List<String>> scenarios = columnLists(open, "SELECT run_id, scenario_key FROM " + r
                + "scenario_executions WHERE run_id IN (" + marks(ids.size()) + ") ORDER BY started_at, exec_id", ids);
        Map<String, List<String>> artifacts = columnLists(open, "SELECT run_id, path FROM " + r
                + "artifacts WHERE run_id IN (" + marks(ids.size()) + ") ORDER BY path", ids);
        Map<String, List<String>> files = dataFiles(open, ids);
        return headers.stream().map(run -> {
            String id = run.id();
            List<String> keys = scenarios.getOrDefault(id, List.of());
            return new DashboardSnapshot.RunView(id, run.startedAt(), run.finishedAt(), run.status(), run.scenario(),
                    run.passed(), run.failed(), run.note(), run.gitCommit(), run.featurePath(), run.commitUrl(),
                    features(run.featurePath(), keys), files.getOrDefault(id, List.of()),
                    artifacts.getOrDefault(id, List.of()), keys);
        }).toList();
    }

    private static void removeWithoutElement(DashboardAccess.Open open,
            List<DashboardSnapshot.RunView> headers, String element) throws SQLException {
        if (headers.isEmpty()) return;
        String r = open.runs();
        StringBuilder sql = new StringBuilder("SELECT run_id, scenario_key AS hint FROM " + r + "scenario_executions"
                + " UNION ALL SELECT se.run_id, st.step_text FROM " + r + "step_executions st JOIN "
                + r + "scenario_executions se ON se.exec_id = st.scenario_exec_id"
                + " UNION ALL SELECT run_id, path FROM " + r + "artifacts"
                + " UNION ALL SELECT run_id, entity_type || '#' || entity_id FROM (" + entityRows(r) + ")");
        if (tableHas(open.connection(), r, "run_logs", "message")) {
            sql.append(" UNION ALL SELECT run_id, message FROM ").append(r).append("run_logs");
        }
        if (open.entities() && table(open.connection(), "", "entities")) {
            sql.append(" UNION ALL ").append(dataFileRows(r));
        }
        String needle = element.toLowerCase(Locale.ROOT);
        Set<String> hits = new HashSet<>();
        try (PreparedStatement statement = open.connection().prepareStatement(
                "SELECT run_id, hint FROM (" + sql + ") WHERE instr(lower(hint), lower(?)) > 0"
                        + " OR length(CAST(hint AS BLOB)) > length(hint)")) {
            statement.setString(1, element);
            try (ResultSet rows = statement.executeQuery()) {
                // SQLite lower() only folds ASCII. Check Unicode evidence with the same rule as run headers.
                while (rows.next()) {
                    if (rows.getString(2).toLowerCase(Locale.ROOT).contains(needle)) hits.add(rows.getString(1));
                }
            }
        }
        addCaseTypeMatches(open, hits, needle);
        headers.removeIf(run -> !hits.contains(run.id()) && !List.of(run.id(), run.scenario(), run.note(), run.featurePath())
                .stream().anyMatch(value -> value.toLowerCase(Locale.ROOT).contains(needle)));
    }

    private static void addCaseTypeMatches(DashboardAccess.Open open, Set<String> hits, String needle) throws SQLException {
        Map<String, String> types = caseTypes(open);
        if (!"unspecified".contains(needle)
                && types.values().stream().noneMatch(type -> type.toLowerCase(Locale.ROOT).contains(needle))) return;
        try (PreparedStatement query = open.connection().prepareStatement(
                "SELECT DISTINCT run_id, entity_type, entity_id FROM (" + entityRows(open.runs())
                        + ") WHERE lower(trim(entity_type)) = 'case'");
             ResultSet rows = query.executeQuery()) {
            while (rows.next()) {
                String key = (rows.getString(2) + "#" + rows.getString(3)).toLowerCase(Locale.ROOT);
                String type = types.getOrDefault(key, "unspecified");
                if (type.toLowerCase(Locale.ROOT).contains(needle)) hits.add(rows.getString(1));
            }
        }
    }

    private static String entityRows(String r) {
        return "SELECT u.logged_at, u.entity_type, u.entity_id, se.run_id FROM " + r
                + "entity_usages u JOIN " + r + "step_executions st ON st.step_exec_id = u.step_exec_id JOIN "
                + r + "scenario_executions se ON se.exec_id = st.scenario_exec_id"
                + " UNION ALL SELECT rl.logged_at, lk.entity_type, lk.entity_id, rl.run_id FROM " + r
                + "log_entity_links lk JOIN " + r + "run_logs rl ON rl.id = lk.log_id";
    }

    private static void usages(
            DashboardAccess.Open open,
            List<String> runIds,
            List<DashboardSnapshot.Marker> markers,
            Map<String, Integer> entities,
            Map<String, Integer> cases,
            Map<String, Integer> caseTypes,
            Map<String, String> types
    ) throws SQLException {
        String sql = "SELECT logged_at, entity_type, entity_id, run_id FROM (" + entityRows(open.runs())
                + ") WHERE run_id IN (" + marks(runIds.size()) + ")";
        try (PreparedStatement statement = open.connection().prepareStatement(sql)) {
            bind(statement, runIds);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    String type = text(rows.getString(2));
                    String id = text(rows.getString(3));
                    String key = type + "#" + id;
                    String at = text(rows.getString(1));
                    String runId = text(rows.getString(4));
                    if (isCase(type)) {
                        bump(cases, key);
                        String kind = types.getOrDefault(key.toLowerCase(Locale.ROOT), "unspecified");
                        bump(caseTypes, kind);
                        markers.add(new DashboardSnapshot.Marker(at, "case", key, kind, runId));
                    } else {
                        bump(entities, key);
                        markers.add(new DashboardSnapshot.Marker(at, "entity", key, type, runId));
                    }
                }
            }
        }
    }

    private void errors(
            DashboardAccess.Open open,
            List<String> runIds,
            List<DashboardSnapshot.Marker> markers,
            Map<String, Integer> errors
    ) throws SQLException {
        String r = open.runs();
        String sql = "SELECT st.started_at, st.step_text, se.run_id, st.step_exec_id FROM " + r
                + "step_executions st JOIN " + r + "scenario_executions se ON se.exec_id = st.scenario_exec_id "
                + "WHERE lower(st.status) IN ('failed', 'failure') AND se.run_id IN (" + marks(runIds.size()) + ")";
        try (PreparedStatement statement = open.connection().prepareStatement(sql)) {
            bind(statement, runIds);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    String step = masked(rows.getString(2));
                    if (step.isEmpty()) continue;
                    bump(errors, step);
                    markers.add(new DashboardSnapshot.Marker(text(rows.getString(1)), "error", step, step,
                            text(rows.getString(3)), text(rows.getString(4))));
                }
            }
        }
    }

    private static String marks(int count) {
        return String.join(",", java.util.Collections.nCopies(count, "?"));
    }

    private static Map<String, String> caseTypes(DashboardAccess.Open open) throws SQLException {
        Map<String, String> types = new LinkedHashMap<>();
        if (!open.entities() || !table(open.connection(), "", "entities")) return types;
        try (PreparedStatement statement = open.connection().prepareStatement(
                "SELECT entity_type, entity_id, payload_json FROM entities WHERE lower(trim(entity_type)) = 'case'");
             ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                String key = (text(rows.getString(1)) + "#" + text(rows.getString(2))).toLowerCase(Locale.ROOT);
                types.put(key, caseType(rows.getString(3)));
            }
        }
        return types;
    }

    static String caseType(String payload) {
        if (payload == null) return "unspecified";
        for (String field : List.of("\"caseType\"", "\"type\"")) {
            int at = payload.indexOf(field);
            if (at < 0) continue;
            int colon = payload.indexOf(':', at + field.length());
            if (colon < 0) continue;
            int quote = payload.indexOf('"', colon + 1);
            if (quote < 0) continue;
            int end = payload.indexOf('"', quote + 1);
            if (end > quote + 1) return payload.substring(quote + 1, end);
        }
        return "unspecified";
    }

    private static Map<String, List<String>> dataFiles(DashboardAccess.Open open, List<String> ids) throws SQLException {
        if (!open.entities() || !table(open.connection(), "", "entities")) return Map.of();
        String r = open.runs();
        return columnLists(open, "SELECT DISTINCT run_id, source_file FROM (" + dataFileRows(r) + ")"
                + " WHERE run_id IN (" + marks(ids.size()) + ") ORDER BY source_file", ids);
    }

    private static String dataFileRows(String r) {
        return "SELECT se.run_id, e.source_file FROM entities e JOIN "
                + r + "entity_usages u ON lower(u.entity_type) = lower(e.entity_type) AND u.entity_id = e.entity_id JOIN "
                + r + "step_executions st ON st.step_exec_id = u.step_exec_id JOIN "
                + r + "scenario_executions se ON se.exec_id = st.scenario_exec_id"
                + " UNION ALL SELECT rl.run_id, e.source_file FROM entities e JOIN " + r
                + "log_entity_links lk ON lower(lk.entity_type) = lower(e.entity_type) AND lk.entity_id = e.entity_id JOIN "
                + r + "run_logs rl ON rl.id = lk.log_id";
    }

    private static List<String> features(String stored, List<String> scenarios) {
        List<String> found = new ArrayList<>();
        for (String line : stored.split("\n")) addFeature(found, line);
        for (String scenario : scenarios) addFeature(found, scenario);
        return List.copyOf(found);
    }

    private static void addFeature(List<String> found, String raw) {
        String path = RunProvenance.featureOf(raw);
        if (!path.isEmpty() && !found.contains(path)) found.add(path);
    }

    private static String commitUrl(String repo, String commit) {
        if (repo == null || commit == null || repo.isBlank() || commit.isBlank()) return "";
        if (!repo.matches("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")) return "";
        if (!commit.matches("[0-9a-fA-F]{7,64}")) return "";
        return "https://github.com/" + repo + "/commit/" + commit;
    }

    private static String githubRepo(Connection connection) throws SQLException {
        if (!table(connection, "", "provenance")) return "";
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT github_repo FROM provenance WHERE id = 1");
             ResultSet rows = statement.executeQuery()) {
            return rows.next() && rows.getString(1) != null ? rows.getString(1) : "";
        }
    }

    private static String column(Connection connection, String qualifier, String table, String name) throws SQLException {
        return tableHas(connection, qualifier, table, name) ? name : "''";
    }

    private static boolean tableHas(Connection connection, String qualifier, String table, String column) throws SQLException {
        String pragma = "PRAGMA " + qualifier + "table_info(" + table + ")";
        try (PreparedStatement statement = connection.prepareStatement(pragma);
             ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                if (column.equalsIgnoreCase(rows.getString("name"))) return true;
            }
        }
        return false;
    }

    private static boolean table(Connection connection, String qualifier, String name) throws SQLException {
        String sql = "SELECT 1 FROM " + qualifier + "sqlite_master WHERE type = 'table' AND name = ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, name);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next();
            }
        }
    }

    private static Map<String, List<String>> columnLists(DashboardAccess.Open open, String sql, List<String> ids) throws SQLException {
        Map<String, List<String>> values = new LinkedHashMap<>();
        try (PreparedStatement statement = open.connection().prepareStatement(sql)) {
            bind(statement, ids);
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    String value = rows.getString(2);
                    if (value != null && !value.isBlank()) {
                        values.computeIfAbsent(rows.getString(1), key -> new ArrayList<>()).add(value);
                    }
                }
            }
        }
        return values;
    }

    private static void entityMatch(StringBuilder sql, List<String> args, String entity, String alias) {
        int hash = entity.indexOf('#');
        if (hash > 0) {
            sql.append("lower(").append(alias).append(".entity_type) = lower(?) AND ")
                    .append(alias).append(".entity_id = ?");
            args.add(entity.substring(0, hash));
            args.add(entity.substring(hash + 1));
        } else {
            sql.append("(lower(").append(alias).append(".entity_type) = lower(?) OR ")
                    .append(alias).append(".entity_id = ?)");
            args.add(entity);
            args.add(entity);
        }
    }

    private static void bind(PreparedStatement statement, List<String> args) throws SQLException {
        for (int index = 0; index < args.size(); index++) statement.setString(index + 1, args.get(index));
    }

    private static boolean isCase(String type) {
        return type != null && "case".equals(type.trim().toLowerCase(Locale.ROOT));
    }

    private static void bump(Map<String, Integer> counts, String key) {
        counts.merge(key, 1, Integer::sum);
    }

    private static List<DashboardSnapshot.Count> counts(Map<String, Integer> counts) {
        return counts.entrySet().stream()
                .sorted((left, right) -> {
                    int byCount = Integer.compare(right.getValue(), left.getValue());
                    return byCount != 0 ? byCount : left.getKey().compareTo(right.getKey());
                })
                .map(entry -> new DashboardSnapshot.Count(entry.getKey(), entry.getValue()))
                .toList();
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }
}
