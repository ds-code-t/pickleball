package tools.dscode.playwrighttest;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the pickleball reporter said about one Playwright Test run, and the parent step status it maps to.
 *
 * <p>Status mapping (Playwright's own final status wins):</p>
 * <ul>
 *   <li>a test whose outcome is {@code unexpected} (failed, timed out, or interrupted) fails the parent</li>
 *   <li>{@code flaky} (failed, then passed on a retry) passes the parent, unless {@code --fail-on-flaky-tests}
 *       or config {@code failOnFlakyTests}</li>
 *   <li>a run whose end status is {@code failed}, {@code timedout} (globalTimeout), or {@code interrupted} fails the parent</li>
 *   <li>a reporter {@code onError} (config error, syntax error, worker crash) fails the parent</li>
 *   <li>no {@code begin} event, a non-zero exit with no failing test, or the parent timeout fails the parent with {@code error:} and {@code fix:}</li>
 *   <li>no test selected fails the parent unless {@code --pass-with-no-tests}</li>
 *   <li>every selected test skipped, none failed: the parent is {@code SKIPPED}</li>
 *   <li>otherwise {@code PASSED}; skipped children stay visible</li>
 * </ul>
 */
public final class PwRunState {
    private static final ObjectMapper JSON = new ObjectMapper();
    static final String NO_BROWSER_FIX = "fix: run these tests from a pickleball scenario with an open pickleball Chrome "
            + "(pkb_cdp_endpoint) and import test from @pickleball/playwright, or set use.channel to 'chrome' or 'msedge' "
            + "in playwright.config so Playwright uses an installed browser; pickleball does not download browsers";

    public record TestInfo(String id, String project, String file, int line, int column, List<String> titles, String title,
                           List<String> tags, String expectedStatus, int retries, long timeout) {
    }

    public record Outcome(String status, int total, int passed, int failed, int skipped, int flaky, int interrupted,
                          String error, String fix) {
        Outcome failedWith(String why, String what) {
            return new Outcome("FAILED", total, passed, failed, skipped, flaky, interrupted, why, what);
        }

        public boolean isFailed() {
            return "FAILED".equals(status);
        }
    }

    boolean begun;
    String version = "";
    String rootDir = "";
    String configFile = "";
    final List<String[]> reporters = new ArrayList<>();
    int workers;
    long globalTimeout;
    boolean configFailOnFlaky;
    long maxTestTimeout;
    int maxRetries;
    final Map<String, TestInfo> tests = new LinkedHashMap<>();
    final Map<String, String> lastStatus = new LinkedHashMap<>();
    final Map<String, String> outcomes = new LinkedHashMap<>();
    final Map<String, String> firstError = new LinkedHashMap<>();
    final List<String> errors = new ArrayList<>();
    String endStatus;
    boolean exited;
    final StringBuilder stderr = new StringBuilder();

    /** Parses one reporter line. Returns the parsed event, or null for a line that is not JSON. */
    public JsonNode accept(String line) {
        if (line == null || line.isBlank()) return null;
        JsonNode event;
        try {
            event = JSON.readTree(line);
        } catch (Exception failure) {
            return null;
        }
        switch (event.path("e").asText("")) {
            case "begin" -> {
                begun = true;
                version = event.path("version").asText("");
                rootDir = event.path("rootDir").asText("");
                configFile = event.path("configFile").asText("");
                for (JsonNode reporter : event.path("reporter")) {
                    reporters.add(new String[] {reporter.path("name").asText(""), reporter.path("outputFolder").asText("")});
                }
                workers = event.path("workers").asInt(0);
                globalTimeout = event.path("globalTimeout").asLong(0);
                configFailOnFlaky = event.path("failOnFlakyTests").asBoolean(false);
                for (JsonNode test : event.path("tests")) {
                    List<String> titles = new ArrayList<>();
                    for (JsonNode title : test.path("titles")) titles.add(title.asText(""));
                    List<String> tags = new ArrayList<>();
                    for (JsonNode tag : test.path("tags")) tags.add(tag.asText(""));
                    TestInfo info = new TestInfo(test.path("id").asText(""), test.path("project").asText(""),
                            test.path("file").asText(""), test.path("line").asInt(0), test.path("column").asInt(0), titles,
                            test.path("title").asText(""), tags, test.path("expectedStatus").asText("passed"),
                            test.path("retries").asInt(0), test.path("timeout").asLong(0));
                    tests.put(info.id(), info);
                    maxTestTimeout = Math.max(maxTestTimeout, info.timeout());
                    maxRetries = Math.max(maxRetries, info.retries());
                }
            }
            case "testEnd" -> {
                String id = event.path("test").asText("");
                lastStatus.put(id, event.path("status").asText(""));
                outcomes.put(id, event.path("outcome").asText(""));
                JsonNode first = event.path("errors").path(0);
                if (!first.isMissingNode() && !firstError.containsKey(id)) firstError.put(id, first.path("message").asText(""));
            }
            case "error" -> errors.add(event.path("error").path("message").asText("error"));
            case "stderr" -> {
                if (event.path("test").isNull() || event.path("test").isMissingNode()) appendStderr(event.path("text").asText(""));
            }
            case "end" -> {
                endStatus = event.path("status").asText("");
                for (JsonNode outcome : event.path("outcomes")) {
                    outcomes.put(outcome.path("test").asText(""), outcome.path("outcome").asText(""));
                }
            }
            case "exit" -> exited = true;
            default -> {
            }
        }
        return event;
    }

    void appendStderr(String text) {
        stderr.append(text);
        if (stderr.length() > 8000) stderr.delete(0, stderr.length() - 8000);
    }

    /** Longest a run is expected to take, used so the parent step timeout exceeds Playwright's own. */
    public long expectedBudgetMs() {
        if (globalTimeout > 0) return globalTimeout;
        long perTest = maxTestTimeout <= 0 ? 30_000 : maxTestTimeout;
        return perTest * (maxRetries + 1L);
    }

    public Outcome decide(int exitCode, boolean parentTimedOut, long parentTimeoutMs, boolean failOnFlaky, boolean passWithNoTests) {
        int passed = 0;
        int failed = 0;
        int skipped = 0;
        int flaky = 0;
        int interrupted = 0;
        for (TestInfo test : tests.values()) {
            String outcome = outcomes.getOrDefault(test.id(), "skipped");
            String status = lastStatus.getOrDefault(test.id(), "");
            if ("interrupted".equals(status)) interrupted++;
            switch (outcome) {
                case "unexpected" -> failed++;
                case "flaky" -> {
                    flaky++;
                    passed++;
                }
                case "skipped" -> skipped++;
                default -> passed++;
            }
        }
        int total = tests.size();
        if (parentTimedOut) {
            return new Outcome("FAILED", total, passed, failed, skipped, flaky, interrupted,
                    "error: the playwright test run passed the parent step timeout of " + parentTimeoutMs + " ms and was stopped",
                    "fix: raise pkb_playwright_timeout (ms), or lower the Playwright test or global timeout");
        }
        if (!begun) {
            String detail = firstLine(errors.isEmpty() ? stderr.toString() : errors.get(0));
            return new Outcome("FAILED", 0, 0, 0, 0, 0, 0,
                    "error: playwright test exited " + exitCode + " before it reported any test"
                            + (detail.isBlank() ? "" : ": " + detail),
                    "fix: check playwright.config and the spec files load (see the runner log), then run again");
        }
        String browser = browserMissing();
        if (browser != null) {
            return new Outcome("FAILED", total, passed, failed, skipped, flaky, interrupted,
                    "error: Playwright needs a browser that is not installed: " + browser, NO_BROWSER_FIX);
        }
        String[] refused = sharedBrowserRefusal();
        if (refused != null) {
            return new Outcome("FAILED", total, passed, failed, skipped, flaky, interrupted, refused[0], refused[1]);
        }
        if (failed > 0) {
            String test = firstFailing();
            return new Outcome("FAILED", total, passed, failed, skipped, flaky, interrupted,
                    "error: " + failed + " of " + total + " playwright tests failed" + (test.isBlank() ? "" : "; first: " + test),
                    "fix: open the nested steps, trace, or HTML report for the failing test");
        }
        if (!errors.isEmpty()) {
            return new Outcome("FAILED", total, passed, failed, skipped, flaky, interrupted,
                    "error: playwright test reported an error: " + firstLine(errors.get(0)),
                    "fix: fix the error in the runner log, then run again");
        }
        if (interrupted > 0 || "interrupted".equals(endStatus)) {
            return new Outcome("FAILED", total, passed, failed, skipped, flaky, interrupted,
                    "error: the playwright test run was interrupted", "fix: run again; check the runner log for the reason");
        }
        if ("timedout".equals(endStatus)) {
            return new Outcome("FAILED", total, passed, failed, skipped, flaky, interrupted,
                    "error: the playwright test run passed its global timeout", "fix: raise globalTimeout or select fewer tests");
        }
        if (flaky > 0 && (failOnFlaky || configFailOnFlaky)) {
            return new Outcome("FAILED", total, passed, failed, skipped, flaky, interrupted,
                    "error: " + flaky + " playwright tests were flaky and --fail-on-flaky-tests is set",
                    "fix: make the flaky tests pass on the first attempt");
        }
        if (total == 0) {
            if (passWithNoTests) return new Outcome("PASSED", 0, 0, 0, 0, 0, 0, "", "");
            return new Outcome("FAILED", 0, 0, 0, 0, 0, 0, "error: no playwright tests matched",
                    "fix: check the path, project, grep, or testMatch; or pass --pass-with-no-tests");
        }
        if ("failed".equals(endStatus) || exitCode != 0) {
            return new Outcome("FAILED", total, passed, failed, skipped, flaky, interrupted,
                    "error: playwright test exited " + exitCode + " with end status " + endStatus,
                    "fix: check the runner log");
        }
        if (skipped == total) return new Outcome("SKIPPED", total, passed, failed, skipped, flaky, interrupted, "", "");
        return new Outcome("PASSED", total, passed, failed, skipped, flaky, interrupted, "", "");
    }

    private String firstFailing() {
        for (TestInfo test : tests.values()) {
            if ("unexpected".equals(outcomes.get(test.id()))) {
                String error = firstLine(firstError.getOrDefault(test.id(), ""));
                return listTitle(test, null) + (error.isBlank() ? "" : " (" + error + ")");
            }
        }
        return "";
    }

    /** The error and fix lines when the pickleball fixtures refused a project on the shared Chrome. */
    private String[] sharedBrowserRefusal() {
        for (String message : firstError.values()) {
            int start = message.indexOf("error: playwright project '");
            if (start < 0 || !message.contains("shares the pickleball Chrome")) continue;
            String[] lines = message.substring(start).split("\\R");
            if (lines.length > 1 && lines[1].startsWith("fix:")) return new String[] {lines[0].strip(), lines[1].strip()};
        }
        return null;
    }

    private String browserMissing() {
        for (String message : firstError.values()) {
            if (message.contains("Executable doesn't exist") || message.contains("npx playwright install")) {
                return firstLine(message);
            }
        }
        for (String message : errors) {
            if (message.contains("Executable doesn't exist") || message.contains("npx playwright install")) return firstLine(message);
        }
        return null;
    }

    /** {@code [project] › file:line:column › describe › title}, as Playwright's list reporter prints it. */
    public static String listTitle(TestInfo test, Path project) {
        StringBuilder text = new StringBuilder();
        if (!test.project().isBlank()) text.append('[').append(test.project()).append("] › ");
        text.append(relative(test.file(), project)).append(':').append(test.line()).append(':').append(test.column());
        for (String title : test.titles()) text.append(" › ").append(title);
        return text.toString();
    }

    static String relative(String file, Path project) {
        if (file == null || file.isBlank()) return "";
        try {
            Path path = Path.of(file);
            if (project != null && path.isAbsolute() && path.startsWith(project)) {
                return project.relativize(path).toString().replace('\\', '/');
            }
            return path.toString().replace('\\', '/');
        } catch (RuntimeException failure) {
            return file;
        }
    }

    static String firstLine(String text) {
        if (text == null) return "";
        String trimmed = text.strip();
        if (trimmed.startsWith("Error: ")) trimmed = trimmed.substring(7);
        int newline = trimmed.indexOf('\n');
        return newline < 0 ? trimmed : trimmed.substring(0, newline).strip();
    }

    public Map<String, TestInfo> tests() {
        return tests;
    }

    public String version() {
        return version;
    }
}
