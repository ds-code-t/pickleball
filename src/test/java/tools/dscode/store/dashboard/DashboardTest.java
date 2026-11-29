package tools.dscode.store.dashboard;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.dscode.store.RunProvenance;
import tools.dscode.store.StoreHistory;
import tools.dscode.store.StorePaths;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DashboardTest {
    @TempDir
    Path project;

    @Test
    void exportsLaunchMetadataAndGroupsLegacyExecutionsWithoutWritingHistory() throws Exception {
        seed();
        try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + StorePaths.runState(project));
             var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE scenario_executions ADD COLUMN launch_id TEXT");
            statement.execute("ALTER TABLE scenario_executions ADD COLUMN launch_name TEXT");
            statement.execute("UPDATE scenario_executions SET launch_id = 'batch', launch_name = 'token=hiddenvalue'");
            statement.execute("""
                    INSERT INTO scenario_executions (exec_id, run_id, scenario_key, started_at)
                    VALUES ('legacy', 'other-run', 'old.feature|3', '2020-01-01T00:00:00Z')
                    """);
        }
        byte[] before = Files.readAllBytes(StorePaths.runState(project));
        DashboardSnapshot snapshot = new SqliteDashboardSource(project).read(DashboardQuery.all());
        assertEquals(List.of("ungrouped", "batch"),
                snapshot.executions().stream().map(DashboardSnapshot.ExecutionView::launchId).toList());
        String page = DashboardHtml.render(snapshot);
        assertTrue(page.contains("id=\"launch\""));
        assertTrue(page.contains("id=\"launch-lanes\""));
        assertTrue(page.contains("groupedRows"));
        assertTrue(page.contains("~MASK;"));
        assertFalse(page.contains("hiddenvalue"));
        assertArrayEquals(before, Files.readAllBytes(StorePaths.runState(project)));
    }

    @Test
    void historyRecordsKnownLogStatusAndExportsIt() throws Exception {
        for (String status : List.of("FAILED", "RUNNING", "SKIPPED", "PASSED", "recorded")) {
            StoreHistory.record(project, new StoreHistory.Draft(status, "", status, "", 0, 0,
                    "", "run", "message-" + status));
        }
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + StorePaths.runState(project));
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT run_id, status FROM run_logs ORDER BY id")) {
            while (rows.next()) {
                String id = rows.getString(1);
                assertEquals(id.equals("recorded") ? "" : id, rows.getString(2));
            }
        }
        String html = DashboardHtml.render(new SqliteDashboardSource(project).read(DashboardQuery.all()));
        for (String status : List.of("FAILED", "RUNNING", "SKIPPED", "PASSED")) {
            assertTrue(html.contains("\"status\":\"" + status + "\",\"message\":\"message-" + status + "\""));
        }
    }

    @Test
    void featurePathComesFromTheScenarioKeyAndAStoredCommitStays() throws Exception {
        assertEquals("features/pay.feature", RunProvenance.featureOf("features/pay.feature|12"));
        assertEquals("", RunProvenance.featureOf("memory"));
        Path file = StorePaths.runState(project);
        Files.createDirectories(file.getParent());
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE runs (
                      run_id TEXT PRIMARY KEY,
                      git_commit TEXT NOT NULL DEFAULT '',
                      feature_path TEXT NOT NULL DEFAULT ''
                    )
                    """);
            statement.execute("INSERT INTO runs(run_id, git_commit) VALUES ('r1', 'abc1234')");
            RunProvenance.fill(connection, project, "r1", "features/pay.feature|2");
            RunProvenance.fill(connection, project, "r1", "features/other.feature|4");
            try (var rows = statement.executeQuery("SELECT git_commit, feature_path FROM runs WHERE run_id = 'r1'")) {
                assertTrue(rows.next());
                assertEquals("abc1234", rows.getString(1));
                assertEquals("features/pay.feature\nfeatures/other.feature", rows.getString(2));
            }
        }
    }

    @Test
    void missingStoreStaysMissing() throws Exception {
        DashboardSnapshot snapshot = new SqliteDashboardSource(project).read(DashboardQuery.all());
        assertTrue(snapshot.runs().isEmpty());
        assertFalse(Files.exists(StorePaths.mainDatabase(project)));
        assertFalse(Files.exists(StorePaths.runState(project)));
    }

    @Test
    void readsRunsEntitiesCasesErrorsAndLinks() throws Exception {
        seed();
        DashboardSnapshot all = new SqliteDashboardSource(project).read(DashboardQuery.all());
        assertEquals(2, all.runs().size());
        DashboardSnapshot failed = new SqliteDashboardSource(project).read(
                new DashboardQuery("", "", "FAILED", "", "", "", ""));
        assertEquals(1, failed.runs().size());
        DashboardSnapshot.RunView run = failed.runs().get(0);
        assertEquals("pay-run", run.id());
        assertEquals("abcdef1", run.gitCommit());
        assertEquals("https://github.com/ds-code-t/pickleball/commit/abcdef1", run.commitUrl());
        assertTrue(run.features().contains("features/pay.feature"));
        assertTrue(run.dataFiles().contains("data/accounts/ada.yaml"));
        assertTrue(run.artifacts().contains("reports/pay/shot.png"));
        assertEquals("Account#ada", failed.entities().get(0).key());
        assertEquals("Case#12", failed.cases().get(0).key());
        assertEquals("billing", failed.caseTypes().get(0).key());
        assertEquals("the card was declined", failed.errors().get(0).key());
        assertTrue(failed.markers().stream().anyMatch(marker -> "case".equals(marker.kind()) && "Case#12".equals(marker.id())));
        assertTrue(failed.markers().stream().anyMatch(marker -> "scenario".equals(marker.kind())));
    }

    @Test
    void dashboardExportsSharedTimeControlsAndGraphicalTimeline() throws Exception {
        seed();
        String html = DashboardHtml.render(new SqliteDashboardSource(project).read(DashboardQuery.all()));
        assertTrue(html.contains("<canvas id=\"time-axis\""));
        assertTrue(html.contains("id=\"list-view\""));
        assertTrue(html.contains("id=\"timeline-view\""));
        assertTrue(html.contains("id=\"live\""));
        assertTrue(html.contains("id=\"range-from\" type=\"datetime-local\""));
        assertTrue(html.contains("id=\"range-to\" type=\"datetime-local\""));
        assertTrue(html.contains("id=\"time-scale\""));
        assertTrue(html.contains("id=\"recent-runs\""));
        assertTrue(html.contains("id=\"event-types\""));
    }

    @Test
    void pageIsSelfContainedAndVirtualized() throws Exception {
        seed();
        String html = DashboardHtml.render(new SqliteDashboardSource(project).read(DashboardQuery.all()));
        assertTrue(html.contains("function virtualize"));
        assertTrue(html.contains("id=\"rewind\""));
        assertTrue(html.contains("pay-run"));
        assertTrue(html.contains("features/pay.feature"));
        assertTrue(html.contains("Business entities"));
        assertTrue(html.contains("id=\"legend\""));
        assertTrue(html.contains("id=\"clear\""));
        assertTrue(html.contains("Showing "));
        assertTrue(html.contains("function pick"));
        assertTrue(html.contains("section(\"Features\")"));
        assertTrue(html.contains("section(\"Data\")"));
        assertTrue(html.contains("section(\"Artifacts\")"));
        assertTrue(html.contains("section(\"Commit\")"));
        assertTrue(html.contains("overflow: auto"));
        assertTrue(html.contains("max-width: 1180px"));
        assertFalse(html.contains("<script src="));
        assertFalse(html.toLowerCase().contains("cdn"));
        assertFalse(html.contains("localhost"));
        assertFalse(html.contains("127.0.0.1"));
        Path root = Path.of("src/main/java/tools/dscode/store/dashboard");
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                String text = Files.readString(file);
                assertFalse(text.contains("localhost"), file.toString());
                assertFalse(text.contains("127.0.0.1"), file.toString());
                assertFalse(text.contains("DriverManager"), file.toString());
            }
        }
    }

    @Test
    void writesThePageAndPrintsThePath() throws Exception {
        seed();
        var out = new java.io.ByteArrayOutputStream();
        var err = new java.io.ByteArrayOutputStream();
        int code = DashboardCli.execute(
                new String[]{"dashboard", "--project=" + project, "--status=FAILED"},
                new java.io.PrintStream(out),
                new java.io.PrintStream(err)
        );
        assertEquals(0, code, err.toString(StandardCharsets.UTF_8));
        String text = out.toString(StandardCharsets.UTF_8);
        assertTrue(text.contains("dashboard=.pickleball/dashboard/index.html"), text);
        assertTrue(text.contains("runs=1"), text);
        String html = Files.readString(project.resolve(".pickleball/dashboard/index.html"));
        assertTrue(html.contains("pay-run"));
        assertFalse(html.contains("other-run"));
    }

    @Test
    void writtenPageLinksFromItsOwnFolderAndItsDataIsValidJson() throws Exception {
        seed();
        try (Connection connection = DriverManager.getConnection(
                "jdbc:sqlite:" + StorePaths.runState(project).toAbsolutePath());
             Statement statement = connection.createStatement()) {
            statement.execute("UPDATE runs SET note = 'tab\there' || char(1) || char(8232) WHERE run_id = 'pay-run'");
        }
        var out = new java.io.ByteArrayOutputStream();
        var err = new java.io.ByteArrayOutputStream();
        int code = DashboardCli.execute(
                new String[]{"dashboard", "--project=" + project},
                new java.io.PrintStream(out),
                new java.io.PrintStream(err)
        );
        assertEquals(0, code, err.toString(StandardCharsets.UTF_8));
        String html = Files.readString(project.resolve(".pickleball/dashboard/index.html"));
        String open = "<script id=\"data\" type=\"application/json\">";
        int start = html.indexOf(open);
        assertTrue(start >= 0, "data block");
        String json = html.substring(start + open.length(), html.indexOf("</script>", start)).trim();
        var tree = new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);
        assertEquals("../../", tree.get("linkBase").asText());
        var notes = new java.util.ArrayList<String>();
        tree.get("runs").forEach(run -> notes.add(run.get("note").asText()));
        assertTrue(notes.contains("tab\there\u0001\u2028"), notes.toString());
        assertTrue(html.contains("add(local(path), path)"), "project paths are prefixed with linkBase");
        Path page = project.resolve(".pickleball/dashboard/index.html");
        assertEquals(project.resolve("features/pay.feature").normalize(),
                page.getParent().resolve(tree.get("linkBase").asText() + "features/pay.feature").normalize());
        assertEquals("", DashboardCli.linkBase(project, project.resolve("index.html")));
    }

    @Test
    void nestedExportsPreserveLocalFilenamesAndShowRunTiming() throws Exception {
        seed();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + StorePaths.runState(project));
             Statement statement = connection.createStatement()) {
            statement.execute("UPDATE artifacts SET path = 'reports/pay/shot #1%.png'");
            statement.execute("UPDATE runs SET started_at = '2026-01-01T10:00:00Z', "
                    + "finished_at = '2026-01-01T10:00:01.250Z' WHERE run_id = 'pay-run'");
        }
        Path page = project.resolve("reports/archive/index.html");
        assertEquals(0, DashboardCli.execute(new String[]{"dashboard", "--project=" + project,
                "--run=pay-run", "--out=" + page}, System.out, System.err));
        String html = Files.readString(page);
        String open = "<script id=\"data\" type=\"application/json\">";
        int start = html.indexOf(open) + open.length();
        var data = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(html.substring(start, html.indexOf("</script>", start)));
        assertEquals("../../", data.path("linkBase").asText());
        var run = data.path("runs").get(0);
        assertEquals("pay-run", run.path("id").asText());
        assertEquals(1250, run.path("durationMs").asLong(-1));
        String href = data.path("localLinks").path("reports/pay/shot #1%.png").asText();
        assertEquals(project.resolve("reports/pay/shot #1%.png"),
                Path.of(page.toUri().resolve(href)).normalize());
    }

    @Test
    void pageKeepsStepArtifactsRunLogsAndExceptionMetadataWithTheirOwners() throws Exception {
        seed();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + StorePaths.runState(project));
             Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE artifacts ADD COLUMN step_exec_id TEXT");
            statement.execute("UPDATE artifacts SET step_exec_id = 'st1'");
            statement.execute("INSERT INTO artifacts VALUES ('reports/pay/run-only.png', 'pay-run', NULL)");
            statement.execute("INSERT INTO artifacts VALUES ('reports/wrong-run.png', 'other-run', 'st1')");
            statement.execute("ALTER TABLE artifacts ADD COLUMN retained_at TEXT");
            statement.execute("UPDATE artifacts SET retained_at = '2020-02-01T00:00:04Z'");
            statement.execute("ALTER TABLE step_executions ADD COLUMN finished_at TEXT");
            statement.execute("UPDATE step_executions SET finished_at = '2020-02-01T00:00:02.125Z'");
            statement.execute("ALTER TABLE run_logs ADD COLUMN message TEXT");
            statement.execute("INSERT INTO run_logs VALUES (1, 'pay-run', '2020-02-01T00:00:03Z', 'password=private-fixture')");
            statement.execute("INSERT INTO log_entity_links VALUES (1, 'Case', '12')");
            statement.execute("CREATE TABLE run_attributes (run_id TEXT, name TEXT, value TEXT)");
            statement.execute("INSERT INTO run_attributes VALUES ('pay-run', 'exception.signature', 'sig-pay')");
        }
        Path page = project.resolve("index.html");
        assertEquals(0, DashboardCli.execute(new String[]{"dashboard", "--project=" + project,
                "--run=pay-run", "--out=" + page}, System.out, System.err));
        String html = Files.readString(page);
        String open = "<script id=\"data\" type=\"application/json\">";
        int start = html.indexOf(open) + open.length();
        var data = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(html.substring(start, html.indexOf("</script>", start)));
        var run = data.path("runs").get(0);
        var step = run.path("steps").get(0);
        assertEquals("st1", step.path("id").asText());
        assertEquals("features/pay.feature|12", step.path("scenario").asText());
        assertEquals(125, step.path("durationMs").asLong(-1));
        assertEquals(List.of("reports/pay/shot.png"), new com.fasterxml.jackson.databind.ObjectMapper()
                .convertValue(step.path("artifacts"), new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {}));
        assertTrue(step.path("entities").toString().contains("Account#ada"));
        assertTrue(run.path("artifacts").toString().contains("run-only.png"));
        assertEquals("2020-02-01T00:00:02Z", step.path("at").asText());
        assertEquals("2020-02-01T00:00:04Z", run.path("artifactEvents").get(0).path("at").asText());
        assertEquals("", run.path("artifactEvents").get(0).path("stepId").asText());
        assertEquals("st1", run.path("artifactEvents").get(1).path("stepId").asText());
        assertEquals("~MASK;", run.path("logs").get(0).path("message").asText());
        assertEquals("Case#12", run.path("logs").get(0).path("entities").get(0).asText());
        assertEquals("sig-pay", run.path("exception").path("signature").asText());
        assertFalse(html.contains("private-fixture"));
        assertFalse(html.contains("wrong-run.png"));
    }

    @Test
    void queryCountsAllMatchesAndReturnsNewestWithinTheReplyLimit() throws Exception {
        seed();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + StorePaths.runState(project));
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    WITH RECURSIVE sample(n) AS (
                        SELECT 1 UNION ALL SELECT n + 1 FROM sample WHERE n < 2001
                    )
                    INSERT INTO runs(run_id, started_at, status, scenario, note)
                    SELECT printf('batch-%04d', n), '2021-01-01T00:00:00Z', 'PASSED', 'Batch', '' FROM sample
                    """);
            statement.execute("INSERT INTO scenario_executions VALUES "
                    + "('batch-exec','batch-2001','features/latest.feature|27','2021-01-01T00:00:00.001Z')");
        }
        var page = history("query", "--text=Batch");
        assertEquals(20, page.path("count").asInt());
        assertEquals(2001, page.path("total").asInt());
        assertEquals("batch-2001", page.path("runs").get(0).path("ref").asText());
        assertEquals(100, history("query", "--limit=101").path("count").asInt());
        var countOnly = history("query", "--text=Batch", "--limit=0");
        assertEquals(0, countOnly.path("count").asInt());
        assertEquals(2001, countOnly.path("total").asInt());
        assertEquals("batch-2001", history("query", "--text=latest.feature|27", "--element=latest.feature")
                .path("runs").get(0).path("ref").asText());
        assertFalse(Files.exists(project.resolve(".pickleball/dashboard/index.html")));
    }

    @Test
    void xrefSearchesBeyondTheHtmlCapAndPreservesScreenshotPaths() throws Exception {
        seed();
        String screenshot = "reports/space  here/" + "x".repeat(150) + ".png";
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + StorePaths.runState(project));
             Statement statement = connection.createStatement()) {
            statement.execute("UPDATE step_executions SET step_text = 'click #historic'");
            statement.execute("UPDATE artifacts SET path = '" + screenshot + "'");
            statement.execute("""
                    WITH RECURSIVE sample(n) AS (
                        SELECT 1 UNION ALL SELECT n + 1 FROM sample WHERE n < 2001
                    )
                    INSERT INTO runs(run_id, started_at, status, scenario, note)
                    SELECT printf('batch-%04d', n), '2021-01-01T00:00:00Z', 'PASSED', 'Batch', '' FROM sample
                    """);
        }
        var xref = history("xref", "--id=#historic", "--window");
        assertEquals(1, xref.path("total").asInt());
        assertEquals("pay-run", xref.path("runs").get(0).path("ref").asText());
        assertEquals(screenshot, xref.path("screenshots").get(0).asText());
        String window = Files.readString(project.resolve(xref.path("window").asText()));
        assertTrue(window.contains("href=\"../../reports/space%20%20here/" + "x".repeat(150) + ".png\""));
    }

    @Test
    void reportExportReadsLegacyStoreAndLinksRootLevelTestScripts() throws Exception {
        seed();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + StorePaths.runState(project));
             Statement statement = connection.createStatement()) {
            statement.execute("UPDATE scenario_executions SET scenario_key = 'checkout.spec.ts|12'");
        }
        byte[] runs = Files.readAllBytes(StorePaths.runState(project));
        byte[] main = Files.readAllBytes(StorePaths.mainDatabase(project));
        var err = new ByteArrayOutputStream();
        assertEquals(0, tools.dscode.store.ReportScript.export(project,
                List.of("--run=pay-run", "--html=reports/archive/index.html"), System.out, new PrintStream(err)),
                err.toString(StandardCharsets.UTF_8));
        String html = Files.readString(project.resolve("reports/archive/index.html"));
        assertTrue(html.contains("\"checkout.spec.ts\":\"../../checkout.spec.ts\""));
        assertArrayEquals(runs, Files.readAllBytes(StorePaths.runState(project)));
        assertArrayEquals(main, Files.readAllBytes(StorePaths.mainDatabase(project)));
    }

    @Test
    void elementHintsKeepUnicodeAndCaseTypeMatches() throws Exception {
        seed();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + StorePaths.runState(project));
             Statement statement = connection.createStatement()) {
            statement.execute("UPDATE step_executions SET step_text = 'Choisir RÉGLAGE'");
        }
        assertEquals(1, history("query", "--element=réglage").path("count").asInt());
        assertEquals(1, history("query", "--element=billing").path("count").asInt());
    }

    @Test
    void logOnlyEntityLinksSelectTheirRunAndDataFile() throws Exception {
        seed();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + StorePaths.runState(project));
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO run_logs VALUES (1, 'other-run', '2020-01-01T00:00:01Z')");
            statement.execute("INSERT INTO log_entity_links VALUES (1, 'account', 'ada')");
        }
        var runs = history("query", "--run=other-run", "--entity=Account#ada").path("runs");
        assertEquals(1, runs.size());
        assertEquals("data/accounts/ada.yaml", runs.get(0).path("data").path(0).asText());
        assertEquals(1, history("query", "--run=other-run", "--element=accounts/ada.yaml").path("count").asInt());
    }

    @Test
    void overlapDoesNotTreatDistinctFailuresWithTheSameExcerptAsShared() throws Exception {
        seed();
        String prefix = "a".repeat(170);
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + StorePaths.runState(project));
             Statement statement = connection.createStatement()) {
            statement.execute("UPDATE runs SET started_at = '2020-02-01T00:00:00Z', status = 'FAILED'");
            statement.execute("ALTER TABLE run_logs ADD COLUMN message TEXT");
            statement.execute("INSERT INTO run_logs VALUES (1, 'pay-run', '2020-02-01T00:00:01Z', '" + prefix + " x')");
            statement.execute("INSERT INTO run_logs VALUES (2, 'other-run', '2020-02-01T00:00:01Z', '" + prefix + " y')");
        }
        var group = history("overlap").path("groups").get(0);
        assertEquals(2, group.path("runs").size());
        assertTrue(group.path("shared").isEmpty(), group.toString());
    }

    @Test
    void htmlTimelineOrdersByInstantAndSharesRewindPositionsForEqualTimestamps() throws Exception {
        var markers = List.of(
                new DashboardSnapshot.Marker("2020-02-01T00:00:00.500000001Z", "error", "after", "", "run"),
                new DashboardSnapshot.Marker("2020-02-01T01:00:00.5+01:00", "scenario", "offset", "", "run"),
                new DashboardSnapshot.Marker("2020-02-01T00:00:00.500Z", "run", "same", "", "run"));
        String html = DashboardHtml.render(new DashboardSnapshot("", List.of(), markers,
                List.of(), List.of(), List.of(), List.of()));
        String open = "<script id=\"data\" type=\"application/json\">";
        int start = html.indexOf(open) + open.length();
        var data = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(html.substring(start, html.indexOf("</script>", start)));
        assertEquals("after", data.path("markers").get(2).path("id").asText());
        assertEquals(2, data.path("times").size());
        assertEquals(0, data.path("timeIndex").path(markers.get(1).at()).asInt(-1));
        assertEquals(0, data.path("timeIndex").path(markers.get(2).at()).asInt(-1));
        assertEquals(1, data.path("timeIndex").path(markers.get(0).at()).asInt(-1));
    }

    @Test
    void overlapComparesInstantsAtInclusiveBoundaries() throws Exception {
        seed();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + StorePaths.runState(project));
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    UPDATE runs SET started_at = '2020-02-01T00:00:00Z', finished_at = '2020-02-01T00:00:00.500Z'
                    WHERE run_id = 'pay-run'
                    """);
            statement.execute("""
                    UPDATE runs SET started_at = '2020-02-01T01:00:00.5+01:00' WHERE run_id = 'other-run'
                    """);
            statement.execute("""
                    INSERT INTO runs VALUES
                    ('equal-point','2020-02-01T00:00:00.500000000Z',NULL,'PASSED','Point',1,0,'','',''),
                    ('after-point','2020-02-01T00:00:00.500000001Z',NULL,'PASSED','After',1,0,'','','')
                    """);
        }
        var groups = history("overlap", "--from=2020-02-01T00:00:00.5Z", "--to=2020-02-01T00:00:00.5Z")
                .path("groups");
        assertEquals(1, groups.size());
        String members = groups.get(0).path("runs").toString();
        assertTrue(members.contains("pay-run") && members.contains("other-run") && members.contains("equal-point"), members);
        assertFalse(members.contains("after-point"), members);
    }

    private com.fasterxml.jackson.databind.JsonNode history(String... args) throws Exception {
        List<String> command = new ArrayList<>(List.of("dashboard", "--project=" + project));
        command.addAll(List.of(args));
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        assertEquals(0, DashboardCli.execute(command.toArray(String[]::new), new PrintStream(out), new PrintStream(err)),
                err.toString(StandardCharsets.UTF_8));
        return new com.fasterxml.jackson.databind.ObjectMapper().readTree(out.toString(StandardCharsets.UTF_8));
    }

    @Test
    void queryReturnsLeanRowsAndDoesNotChangeTheStore() throws Exception {
        seed();
        try (Connection connection = DriverManager.getConnection(
                "jdbc:sqlite:" + StorePaths.runState(project).toAbsolutePath());
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    INSERT INTO scenario_executions VALUES
                    ('ex2','other-run','features/other.feature|1','2020-01-01T00:00:01Z')
                    """);
            statement.execute("""
                    INSERT INTO step_executions VALUES
                    ('st2','ex2','click the #save button','2020-01-01T00:00:02Z','PASSED')
                    """);
        }
        byte[] runs = Files.readAllBytes(StorePaths.runState(project));
        byte[] main = Files.readAllBytes(StorePaths.mainDatabase(project));
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        int code = DashboardCli.execute(new String[]{
                "dashboard", "query", "--project=" + project, "--status=FAILED", "--json"
        }, new PrintStream(out), new PrintStream(err));
        assertEquals(0, code, err.toString(StandardCharsets.UTF_8));
        var tree = new com.fasterxml.jackson.databind.ObjectMapper().readTree(out.toString(StandardCharsets.UTF_8));
        assertEquals("query", tree.get("op").asText());
        assertEquals(1, tree.get("count").asInt());
        assertEquals("pay-run", tree.get("runs").get(0).get("ref").asText());
        assertEquals("Pay", tree.get("runs").get(0).get("name").asText());
        assertEquals("FAILED", tree.get("runs").get(0).get("status").asText());
        assertEquals("features/pay.feature", tree.get("runs").get(0).get("feature").asText());
        assertEquals("features/pay.feature|12", tree.get("runs").get(0).get("scenarios").get(0).asText());
        assertEquals("reports/pay/shot.png", tree.get("runs").get(0).get("artifacts").get(0).asText());
        assertEquals("data/accounts/ada.yaml", tree.get("runs").get(0).get("data").get(0).asText());
        assertTrue(tree.get("runs").get(0).get("summary").asText().contains("FAILED"));
        assertFalse(tree.get("runs").get(0).has("note"));
        assertArrayEquals(runs, Files.readAllBytes(StorePaths.runState(project)));
        assertArrayEquals(main, Files.readAllBytes(StorePaths.mainDatabase(project)));

        out.reset();
        code = DashboardCli.execute(new String[]{
                "dashboard", "query", "--project=" + project, "--element=#save"
        }, new PrintStream(out), new PrintStream(err));
        assertEquals(0, code, err.toString(StandardCharsets.UTF_8));
        tree = new com.fasterxml.jackson.databind.ObjectMapper().readTree(out.toString(StandardCharsets.UTF_8));
        assertEquals(1, tree.get("count").asInt());
        assertEquals("other-run", tree.get("runs").get(0).get("ref").asText());

        out.reset();
        code = DashboardCli.execute(new String[]{
                "dashboard", "query", "--project=" + project, "--from=2020-02-01", "--to=2020-02-02",
                "--feature=pay.feature", "--entity=Account#ada", "--text=declined", "--limit=1"
        }, new PrintStream(out), new PrintStream(err));
        assertEquals(0, code, err.toString(StandardCharsets.UTF_8));
        tree = new com.fasterxml.jackson.databind.ObjectMapper().readTree(out.toString(StandardCharsets.UTF_8));
        assertEquals("pay-run", tree.get("runs").get(0).get("ref").asText());

        out.reset();
        code = DashboardCli.execute(new String[]{
                "dashboard", "query", "--project=" + project, "--element=missing-widget"
        }, new PrintStream(out), new PrintStream(err));
        assertEquals(0, code, err.toString(StandardCharsets.UTF_8));
        tree = new com.fasterxml.jackson.databind.ObjectMapper().readTree(out.toString(StandardCharsets.UTF_8));
        assertEquals(0, tree.get("count").asInt());
        assertEquals(0, tree.get("total").asInt());

        code = DashboardCli.execute(new String[]{
                "dashboard", "query", "--project=" + project, "--limit=no"
        }, new PrintStream(new ByteArrayOutputStream()), new PrintStream(err));
        assertEquals(2, code);
        assertTrue(err.toString(StandardCharsets.UTF_8).contains("error: --limit must be a whole number"));
        String help = new String(helpText(), StandardCharsets.UTF_8);
        assertTrue(help.contains("dashboard query"));
        assertTrue(help.contains("--element=<hint>"));
        assertArrayEquals(runs, Files.readAllBytes(StorePaths.runState(project)));
    }

    private byte[] helpText() {
        var out = new ByteArrayOutputStream();
        int code = DashboardCli.execute(
                new String[]{"dashboard", "help"},
                new PrintStream(out),
                new PrintStream(new ByteArrayOutputStream())
        );
        assertEquals(0, code);
        return out.toByteArray();
    }

    @Test
    void xrefReturnsHistoryForAFixtureElementAndDoesNotChangeTheStore() throws Exception {
        var emptyOut = new ByteArrayOutputStream();
        var emptyErr = new ByteArrayOutputStream();
        int empty = DashboardCli.execute(new String[]{
                "dashboard", "xref", "--project=" + project, "--id=#save"
        }, new PrintStream(emptyOut), new PrintStream(emptyErr));
        assertEquals(0, empty, emptyErr.toString(StandardCharsets.UTF_8));
        var emptyTree = new com.fasterxml.jackson.databind.ObjectMapper().readTree(emptyOut.toString(StandardCharsets.UTF_8));
        assertEquals("xref", emptyTree.get("op").asText());
        assertEquals(0, emptyTree.get("count").asInt());
        assertTrue(emptyTree.get("overlay").asText().contains("no related runs"));
        assertFalse(Files.exists(StorePaths.runState(project)));
        assertFalse(Files.exists(StorePaths.mainDatabase(project)));

        seed();
        try (Connection connection = DriverManager.getConnection(
                "jdbc:sqlite:" + StorePaths.runState(project).toAbsolutePath());
             Statement statement = connection.createStatement()) {
            statement.execute("UPDATE runs SET finished_at = '2020-02-01T01:00:00Z' WHERE run_id = 'pay-run'");
            statement.execute("""
                    INSERT INTO runs VALUES
                    ('side-run','2020-02-01T00:30:00Z','2020-02-01T00:40:00Z','PASSED','Side',1,0,'','','features/side.feature'),
                    ('spot-run','2020-02-01T00:00:00Z',NULL,'PASSED','Spot',1,0,'','','features/spot.feature'),
                    ('later-run','2020-03-01T00:00:00Z','2020-03-01T00:10:00Z','PASSED','Later',1,0,'','','features/later.feature')
                    """);
            statement.execute("""
                    INSERT INTO step_executions VALUES
                    ('st-save','ex1','click the #save button','2020-02-01T00:00:04Z','PASSED')
                    """);
            statement.execute("ALTER TABLE run_logs ADD COLUMN message TEXT");
            statement.execute("""
                    INSERT INTO run_logs (run_id, logged_at, message) VALUES
                    ('pay-run','2020-02-01T00:00:05Z','save clicked in the pay form')
                    """);
            statement.execute("ALTER TABLE artifacts ADD COLUMN kind TEXT");
            statement.execute("INSERT INTO artifacts (path, run_id, kind) VALUES ('reports/pay/frame.bin','pay-run','screenshot')");
            statement.execute("INSERT INTO artifacts (path, run_id, kind) VALUES ('data/accounts/ada.yaml','pay-run','')");
        }
        byte[] runs = Files.readAllBytes(StorePaths.runState(project));
        byte[] main = Files.readAllBytes(StorePaths.mainDatabase(project));
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        int code = DashboardCli.execute(new String[]{
                "dashboard", "xref", "--project=" + project, "--id=#save"
        }, new PrintStream(out), new PrintStream(err));
        assertEquals(0, code, err.toString(StandardCharsets.UTF_8));
        var tree = new com.fasterxml.jackson.databind.ObjectMapper().readTree(out.toString(StandardCharsets.UTF_8));
        assertEquals(1, tree.get("count").asInt());
        assertEquals("pay-run", tree.get("runs").get(0).get("ref").asText());
        assertEquals("features/pay.feature|12", tree.get("scenarios").get(0).asText());
        assertTrue(tree.get("logs").toString().contains("the card was declined"), tree.get("logs").toString());
        assertTrue(tree.get("logs").toString().contains("save clicked in the pay form"), tree.get("logs").toString());
        assertTrue(tree.get("screenshots").toString().contains("reports/pay/shot.png"), tree.get("screenshots").toString());
        assertTrue(tree.get("screenshots").toString().contains("reports/pay/frame.bin"), tree.get("screenshots").toString());
        assertFalse(tree.get("screenshots").toString().contains("ada.yaml"), tree.get("screenshots").toString());
        assertEquals(2, tree.get("concurrent").size());
        assertEquals("spot-run", tree.get("concurrent").get(0).get("ref").asText());
        assertEquals("side-run", tree.get("concurrent").get(1).get("ref").asText());
        assertEquals("1 run mentions #save: Pay FAILED. 2 other runs overlap that time.", tree.get("summary").asText());
        assertTrue(tree.get("overlay").asText().contains("(pay-run) FAILED"));
        assertTrue(tree.get("overlay").asText().contains("reports/pay/frame.bin"));
        assertTrue(tree.get("chat").asText().contains("pay-run FAILED"));
        assertTrue(tree.get("chat").asText().contains("features/pay.feature|12"));
        assertFalse(tree.has("window"));
        assertFalse(tree.get("runs").get(0).has("note"));
        assertArrayEquals(runs, Files.readAllBytes(StorePaths.runState(project)));
        assertArrayEquals(main, Files.readAllBytes(StorePaths.mainDatabase(project)));

        out.reset();
        code = DashboardCli.execute(new String[]{
                "dashboard", "xref", "--project=" + project, "--role=button", "--name=Save"
        }, new PrintStream(out), new PrintStream(err));
        assertEquals(0, code, err.toString(StandardCharsets.UTF_8));
        tree = new com.fasterxml.jackson.databind.ObjectMapper().readTree(out.toString(StandardCharsets.UTF_8));
        assertEquals("pay-run", tree.get("runs").get(0).get("ref").asText());

        out.reset();
        code = DashboardCli.execute(new String[]{
                "dashboard", "xref", "--project=" + project, "--id=#save", "--name=Cancel"
        }, new PrintStream(out), new PrintStream(err));
        assertEquals(0, code, err.toString(StandardCharsets.UTF_8));
        tree = new com.fasterxml.jackson.databind.ObjectMapper().readTree(out.toString(StandardCharsets.UTF_8));
        assertEquals(0, tree.get("count").asInt());
        assertEquals(0, tree.get("concurrent").size());

        code = DashboardCli.execute(new String[]{
                "dashboard", "xref", "--project=" + project
        }, new PrintStream(new ByteArrayOutputStream()), new PrintStream(err));
        assertEquals(2, code);
        assertTrue(err.toString(StandardCharsets.UTF_8).contains(
                "error: dashboard xref needs --id, --selector, or --role and --name"));

        out.reset();
        code = DashboardCli.execute(new String[]{
                "dashboard", "xref", "--project=" + project, "--selector=#save", "--window"
        }, new PrintStream(out), new PrintStream(err));
        assertEquals(0, code, err.toString(StandardCharsets.UTF_8));
        tree = new com.fasterxml.jackson.databind.ObjectMapper().readTree(out.toString(StandardCharsets.UTF_8));
        assertEquals(".pickleball/dashboard/xref.html", tree.get("window").asText());
        String html = Files.readString(project.resolve(".pickleball/dashboard/xref.html"));
        assertTrue(html.contains("pay-run"));
        assertTrue(html.contains("features/pay.feature|12"));
        assertTrue(html.contains("reports/pay/shot.png"));
        assertTrue(html.contains("side-run"));
        assertFalse(html.contains("<script"));
        assertFalse(html.toLowerCase().contains("cdn"));
        assertFalse(html.contains("localhost"));
        assertArrayEquals(runs, Files.readAllBytes(StorePaths.runState(project)));
        String help = new String(helpText(), StandardCharsets.UTF_8);
        assertTrue(help.contains("dashboard xref"));
        assertTrue(help.contains("--window"));
    }

    @Test
    void overlapGroupsSharedFailuresAndDoesNotChangeTheStore() throws Exception {
        var emptyOut = new ByteArrayOutputStream();
        var emptyErr = new ByteArrayOutputStream();
        int empty = DashboardCli.execute(new String[]{
                "dashboard", "overlap", "--project=" + project
        }, new PrintStream(emptyOut), new PrintStream(emptyErr));
        assertEquals(0, empty, emptyErr.toString(StandardCharsets.UTF_8));
        var emptyTree = new com.fasterxml.jackson.databind.ObjectMapper().readTree(emptyOut.toString(StandardCharsets.UTF_8));
        assertEquals("overlap", emptyTree.get("op").asText());
        assertEquals(0, emptyTree.get("count").asInt());
        assertFalse(Files.exists(StorePaths.runState(project)));

        seed();
        try (Connection connection = DriverManager.getConnection(
                "jdbc:sqlite:" + StorePaths.runState(project).toAbsolutePath());
             Statement statement = connection.createStatement()) {
            statement.execute("UPDATE runs SET finished_at = '2020-02-01T01:00:00Z' WHERE run_id = 'pay-run'");
            statement.execute("""
                    INSERT INTO runs VALUES
                    ('side-run','2020-02-01T00:30:00Z','2020-02-01T00:40:00Z','FAILED','Side',0,1,'','','features/side.feature'),
                    ('spot-run','2020-02-01T00:00:00Z',NULL,'PASSED','Spot',1,0,'','','features/spot.feature'),
                    ('later-run','2020-03-01T00:00:00Z','2020-03-01T00:10:00Z','FAILED','Later',0,1,'','','features/later.feature'),
                    ('twin-a','2020-04-01T00:00:00Z',NULL,'FAILED','Twin A',0,1,'','','features/twin.feature'),
                    ('twin-b','2020-04-01T00:00:00Z',NULL,'FAILED','Twin B',0,1,'','','features/twin.feature'),
                    ('lone-run','2020-05-01T00:00:00Z',NULL,'FAILED','Lone',0,1,'','','features/lone.feature')
                    """);
            statement.execute("""
                    INSERT INTO scenario_executions VALUES
                    ('ex-side','side-run','features/side.feature|1','2020-02-01T00:30:01Z'),
                    ('ex-later','later-run','features/later.feature|1','2020-03-01T00:00:01Z'),
                    ('ex-a','twin-a','features/twin.feature|1','2020-04-01T00:00:01Z'),
                    ('ex-b','twin-b','features/twin.feature|2','2020-04-01T00:00:01Z'),
                    ('ex-lone','lone-run','features/lone.feature|1','2020-05-01T00:00:01Z')
                    """);
            statement.execute("""
                    INSERT INTO step_executions VALUES
                    ('st-side','ex-side','the card was declined','2020-02-01T00:30:02Z','FAILED'),
                    ('st-later','ex-later','the card was declined','2020-03-01T00:00:02Z','FAILED'),
                    ('st-a','ex-a','timeout talking to the bank','2020-04-01T00:00:02Z','FAILED'),
                    ('st-b','ex-b','timeout talking to the bank','2020-04-01T00:00:02Z','FAILED'),
                    ('st-lone','ex-lone','only me','2020-05-01T00:00:02Z','FAILED')
                    """);
            statement.execute("ALTER TABLE run_logs ADD COLUMN message TEXT");
            statement.execute("""
                    INSERT INTO run_logs (run_id, logged_at, message) VALUES
                    ('pay-run','2020-02-01T00:00:06Z','bank timeout'),
                    ('side-run','2020-02-01T00:30:06Z','bank timeout')
                    """);
        }
        byte[] runs = Files.readAllBytes(StorePaths.runState(project));
        byte[] main = Files.readAllBytes(StorePaths.mainDatabase(project));
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        int code = DashboardCli.execute(new String[]{
                "dashboard", "overlap", "--project=" + project
        }, new PrintStream(out), new PrintStream(err));
        assertEquals(0, code, err.toString(StandardCharsets.UTF_8));
        var tree = new com.fasterxml.jackson.databind.ObjectMapper().readTree(out.toString(StandardCharsets.UTF_8));
        assertEquals(2, tree.get("count").asInt());
        assertEquals(2, tree.get("total").asInt());
        var first = tree.get("groups").get(0);
        assertEquals("pay-run", first.get("runs").get(0).get("ref").asText());
        assertEquals("spot-run", first.get("runs").get(1).get("ref").asText());
        assertEquals("side-run", first.get("runs").get(2).get("ref").asText());
        assertEquals("bank timeout", first.get("shared").get(0).asText());
        assertEquals("the card was declined", first.get("shared").get(1).asText());
        var second = tree.get("groups").get(1);
        assertEquals("twin-a", second.get("runs").get(0).get("ref").asText());
        assertEquals("twin-b", second.get("runs").get(1).get("ref").asText());
        assertEquals("timeout talking to the bank", second.get("shared").get(0).asText());
        String refs = tree.get("groups").toString();
        assertFalse(refs.contains("later-run"), refs);
        assertFalse(refs.contains("lone-run"), refs);
        assertArrayEquals(runs, Files.readAllBytes(StorePaths.runState(project)));
        assertArrayEquals(main, Files.readAllBytes(StorePaths.mainDatabase(project)));

        out.reset();
        code = DashboardCli.execute(new String[]{
                "dashboard", "overlap", "--project=" + project,
                "--from=2020-04-01T00:00:00Z", "--to=2020-04-01T00:00:00Z", "--limit=1"
        }, new PrintStream(out), new PrintStream(err));
        assertEquals(0, code, err.toString(StandardCharsets.UTF_8));
        tree = new com.fasterxml.jackson.databind.ObjectMapper().readTree(out.toString(StandardCharsets.UTF_8));
        assertEquals(1, tree.get("count").asInt());
        assertEquals(1, tree.get("total").asInt());
        assertEquals("twin-a", tree.get("groups").get(0).get("runs").get(0).get("ref").asText());

        code = DashboardCli.execute(new String[]{
                "dashboard", "overlap", "--project=" + project, "--limit=no"
        }, new PrintStream(new ByteArrayOutputStream()), new PrintStream(err));
        assertEquals(2, code);
        assertTrue(err.toString(StandardCharsets.UTF_8).contains("error: --limit must be a whole number"));
        String help = new String(helpText(), StandardCharsets.UTF_8);
        assertTrue(help.contains("dashboard overlap"));
        assertArrayEquals(runs, Files.readAllBytes(StorePaths.runState(project)));
    }

    @Test
    void oldBlankRunStaysBlankAfterDashboard() throws Exception {
        Path file = runsFile(true);
        byte[] before = Files.readAllBytes(file);
        var err = new ByteArrayOutputStream();
        int code = DashboardCli.execute(
                new String[]{"dashboard", "--project=" + project, "--out=" + project.resolve("page.html")},
                new PrintStream(new ByteArrayOutputStream()),
                new PrintStream(err)
        );
        assertEquals(0, code, err.toString(StandardCharsets.UTF_8));
        assertArrayEquals(before, Files.readAllBytes(file));
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT git_commit FROM runs WHERE run_id = 'old'")) {
            assertTrue(rows.next());
            assertEquals("", rows.getString(1));
        }
    }

    @Test
    void dashboardLeavesAStoreWithoutProvenanceColumnsByteIdentical() throws Exception {
        Path file = runsFile(false);
        byte[] before = Files.readAllBytes(file);
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        int code = DashboardCli.execute(
                new String[]{"dashboard", "--project=" + project, "--out=" + project.resolve("page.html")},
                new PrintStream(out),
                new PrintStream(err)
        );
        assertEquals(0, code, err.toString(StandardCharsets.UTF_8));
        assertArrayEquals(before, Files.readAllBytes(file));
        assertTrue(Files.readString(project.resolve("page.html")).contains("features/old.feature"));
        assertFalse(columns(file).contains("git_commit"));
        assertFalse(columns(file).contains("feature_path"));
    }

    @Test
    void fillBlanksDoesNotStampTheCurrentCommit() throws Exception {
        git("init");
        git("config", "user.email", "provenance@example.com");
        git("config", "user.name", "Provenance");
        Files.writeString(project.resolve("note.txt"), "one\n");
        git("add", "note.txt");
        git("commit", "-m", "one");
        Path file = runsFile(true);
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath())) {
            RunProvenance.fillBlanks(connection, project);
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery("SELECT git_commit FROM runs WHERE run_id = 'old'")) {
                assertTrue(rows.next());
                assertEquals("", rows.getString(1));
            }
        }
    }

    @Test
    void commitIsResolvedOnEachRunWrite() throws Exception {
        git("init");
        git("config", "user.email", "provenance@example.com");
        git("config", "user.name", "Provenance");
        Files.writeString(project.resolve("note.txt"), "one\n");
        git("add", "note.txt");
        git("commit", "-m", "one");
        String first = git("rev-parse", "HEAD").trim();
        Path file = runsFile(true);
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
             Statement statement = connection.createStatement()) {
            RunProvenance.fill(connection, project, "old", "features/old.feature|1");
            assertEquals(first, commitOf(statement, "old"));
            Files.writeString(project.resolve("note.txt"), "two\n");
            git("add", "note.txt");
            git("commit", "-m", "two");
            String second = git("rev-parse", "HEAD").trim();
            assertFalse(second.equals(first));
            statement.execute("""
                    INSERT INTO runs(run_id, started_at, status, scenario, passed, failed, note)
                    VALUES ('next','2020-03-01T00:00:00Z','PASSED','Next',1,0,'')
                    """);
            RunProvenance.fill(connection, project, "next", "features/next.feature|2");
            assertEquals(first, commitOf(statement, "old"));
            assertEquals(second, commitOf(statement, "next"));
        }
    }

    private Path runsFile(boolean provenanceColumns) throws Exception {
        Path file = StorePaths.runState(project);
        Files.createDirectories(file.getParent());
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
             Statement statement = connection.createStatement()) {
            if (provenanceColumns) {
                statement.execute("""
                        CREATE TABLE runs (
                          run_id TEXT PRIMARY KEY, started_at TEXT, finished_at TEXT, status TEXT,
                          scenario TEXT, passed INTEGER, failed INTEGER, note TEXT,
                          git_commit TEXT NOT NULL DEFAULT '', feature_path TEXT NOT NULL DEFAULT '')
                        """);
            } else {
                statement.execute("""
                        CREATE TABLE runs (
                          run_id TEXT PRIMARY KEY, started_at TEXT, finished_at TEXT, status TEXT,
                          scenario TEXT, passed INTEGER, failed INTEGER, note TEXT)
                        """);
            }
            statement.execute("""
                    CREATE TABLE scenario_executions (
                      exec_id TEXT PRIMARY KEY, run_id TEXT, scenario_key TEXT, started_at TEXT)
                    """);
            statement.execute("""
                    CREATE TABLE step_executions (
                      step_exec_id TEXT PRIMARY KEY, scenario_exec_id TEXT, step_text TEXT,
                      started_at TEXT, status TEXT)
                    """);
            statement.execute("CREATE TABLE entity_usages (step_exec_id TEXT, entity_type TEXT, entity_id TEXT, logged_at TEXT)");
            statement.execute("CREATE TABLE artifacts (path TEXT, run_id TEXT)");
            statement.execute("CREATE TABLE run_logs (id INTEGER PRIMARY KEY, run_id TEXT, logged_at TEXT)");
            statement.execute("CREATE TABLE log_entity_links (log_id INTEGER, entity_type TEXT, entity_id TEXT)");
            statement.execute("""
                    INSERT INTO runs(run_id, started_at, status, scenario, passed, failed, note)
                    VALUES ('old','2020-01-01T00:00:00Z','PASSED','Old',1,0,'')
                    """);
            statement.execute("""
                    INSERT INTO scenario_executions VALUES
                    ('ex-old','old','features/old.feature|1','2020-01-01T00:00:01Z')
                    """);
        }
        return file;
    }

    private static String commitOf(Statement statement, String runId) throws Exception {
        try (ResultSet rows = statement.executeQuery("SELECT git_commit FROM runs WHERE run_id = '" + runId + "'")) {
            assertTrue(rows.next());
            return rows.getString(1);
        }
    }

    private static Set<String> columns(Path file) throws Exception {
        Set<String> names = new HashSet<>();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("PRAGMA table_info(runs)")) {
            while (rows.next()) names.add(rows.getString("name"));
        }
        return names;
    }

    private String git(String... args) throws Exception {
        List<String> command = new ArrayList<>();
        command.add("git");
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command)
                .directory(project.toFile())
                .redirectErrorStream(true)
                .start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals(0, process.waitFor(), output);
        return output;
    }

    private void seed() throws Exception {
        Path runs = StorePaths.runState(project);
        Path main = StorePaths.mainDatabase(project);
        Files.createDirectories(runs.getParent());
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + runs.toAbsolutePath());
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE runs (
                      run_id TEXT PRIMARY KEY, started_at TEXT, finished_at TEXT, status TEXT,
                      scenario TEXT, passed INTEGER, failed INTEGER, note TEXT,
                      git_commit TEXT NOT NULL DEFAULT '', feature_path TEXT NOT NULL DEFAULT '')
                    """);
            statement.execute("""
                    CREATE TABLE scenario_executions (
                      exec_id TEXT PRIMARY KEY, run_id TEXT, scenario_key TEXT, started_at TEXT)
                    """);
            statement.execute("""
                    CREATE TABLE step_executions (
                      step_exec_id TEXT PRIMARY KEY, scenario_exec_id TEXT, step_text TEXT,
                      started_at TEXT, status TEXT)
                    """);
            statement.execute("""
                    CREATE TABLE entity_usages (
                      step_exec_id TEXT, entity_type TEXT, entity_id TEXT, logged_at TEXT)
                    """);
            statement.execute("CREATE TABLE artifacts (path TEXT, run_id TEXT)");
            statement.execute("CREATE TABLE run_logs (id INTEGER PRIMARY KEY, run_id TEXT, logged_at TEXT)");
            statement.execute("""
                    CREATE TABLE log_entity_links (
                      log_id INTEGER, entity_type TEXT, entity_id TEXT)
                    """);
            statement.execute("""
                    INSERT INTO runs VALUES
                    ('other-run','2020-01-01T00:00:00Z',NULL,'PASSED','Other',1,0,'','', 'features/other.feature'),
                    ('pay-run','2020-02-01T00:00:00Z',NULL,'FAILED','Pay',0,1,'card','abcdef1','features/pay.feature')
                    """);
            statement.execute("""
                    INSERT INTO scenario_executions VALUES
                    ('ex1','pay-run','features/pay.feature|12','2020-02-01T00:00:01Z')
                    """);
            statement.execute("""
                    INSERT INTO step_executions VALUES
                    ('st1','ex1','the card was declined','2020-02-01T00:00:02Z','FAILED')
                    """);
            statement.execute("""
                    INSERT INTO entity_usages VALUES
                    ('st1','Account','ada','2020-02-01T00:00:02Z'),
                    ('st1','Case','12','2020-02-01T00:00:03Z')
                    """);
            statement.execute("INSERT INTO artifacts VALUES ('reports/pay/shot.png','pay-run')");
        }
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + main.toAbsolutePath());
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE entities (
                      entity_type TEXT, entity_id TEXT, payload_json TEXT, source_file TEXT)
                    """);
            statement.execute("""
                    INSERT INTO entities VALUES
                    ('Account','ada','{}','data/accounts/ada.yaml'),
                    ('Case','12','{"type":"billing"}','data/cases/12.yaml')
                    """);
            statement.execute("CREATE TABLE provenance (id INTEGER PRIMARY KEY, github_repo TEXT)");
            statement.execute("INSERT INTO provenance VALUES (1, 'ds-code-t/pickleball')");
        }
    }
}
