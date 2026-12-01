package tools.dscode.playwrighttest;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Pins the parent-status table against reporter events in the 1.65.1 shape. */
class PwRunStateTest {
    private static PwRunState state(int tests, String... lines) {
        PwRunState state = new PwRunState();
        StringBuilder list = new StringBuilder();
        for (int i = 1; i <= tests; i++) {
            if (i > 1) list.append(',');
            list.append("{\"id\":\"t").append(i).append("\",\"project\":\"chromium\",\"file\":\"C:/p/e2e/a.spec.ts\",\"line\":")
                    .append(i).append(",\"column\":1,\"titles\":[\"t").append(i).append("\"],\"title\":\"t").append(i)
                    .append("\",\"tags\":[],\"expectedStatus\":\"passed\",\"retries\":0,\"timeout\":30000}");
        }
        state.accept("{\"e\":\"begin\",\"version\":\"1.65.1\",\"workers\":1,\"globalTimeout\":0,\"failOnFlakyTests\":false,\"tests\":[" + list + "]}");
        for (String line : lines) state.accept(line);
        return state;
    }

    private static String end(String id, String status, String outcome) {
        return "{\"e\":\"testEnd\",\"test\":\"" + id + "\",\"retry\":0,\"status\":\"" + status + "\",\"outcome\":\"" + outcome + "\",\"errors\":[]}";
    }

    private static String finish(String status) {
        return "{\"e\":\"end\",\"status\":\"" + status + "\"}";
    }

    @Test
    void failedTimedOutAndInterruptedTestsFailTheParent() {
        assertEquals("FAILED", state(2, end("t1", "passed", "expected"), end("t2", "failed", "unexpected"), finish("failed"))
                .decide(1, false, 1000, false, false).status());
        assertEquals("FAILED", state(1, end("t1", "timedOut", "unexpected"), finish("failed")).decide(1, false, 1000, false, false).status());
        PwRunState.Outcome interrupted = state(1, end("t1", "interrupted", "skipped"), finish("interrupted")).decide(130, false, 1000, false, false);
        assertEquals("FAILED", interrupted.status());
        assertTrue(interrupted.error().contains("interrupted"), interrupted.error());
        assertEquals("FAILED", state(1, end("t1", "passed", "expected"), finish("timedout")).decide(1, false, 1000, false, false).status());
    }

    @Test
    void flakyPassesUnlessFailOnFlakyAndAnExpectedFailurePasses() {
        assertEquals("PASSED", state(1, end("t1", "passed", "flaky"), finish("passed")).decide(0, false, 1000, false, false).status());
        assertEquals("FAILED", state(1, end("t1", "passed", "flaky"), finish("passed")).decide(0, false, 1000, true, false).status());
        PwRunState configured = new PwRunState();
        configured.accept("{\"e\":\"begin\",\"failOnFlakyTests\":true,\"tests\":[{\"id\":\"t1\",\"titles\":[\"x\"]}]}");
        configured.accept(end("t1", "passed", "flaky"));
        assertEquals("FAILED", configured.decide(0, false, 1000, false, false).status());
        assertEquals("PASSED", state(1, end("t1", "failed", "expected"), finish("passed")).decide(0, false, 1000, false, false).status(),
                "test.fail() that fails is expected");
    }

    @Test
    void skippedOnlyIsSkippedAndAPassBesideASkipPasses() {
        PwRunState.Outcome skipped = state(2, end("t1", "skipped", "skipped"), end("t2", "skipped", "skipped"), finish("passed"))
                .decide(0, false, 1000, false, false);
        assertEquals("SKIPPED", skipped.status());
        assertEquals(2, skipped.skipped());
        assertEquals("PASSED", state(2, end("t1", "passed", "expected"), end("t2", "skipped", "skipped"), finish("passed"))
                .decide(0, false, 1000, false, false).status());
        assertEquals("FAILED", state(2, end("t1", "failed", "unexpected"), end("t2", "skipped", "skipped"), finish("failed"))
                .decide(1, false, 1000, false, false).status(), "serial: first fails, later skipped");
    }

    @Test
    void crashesMissingEventsErrorsAndEmptyRunsFailWithErrorAndFix() {
        PwRunState none = new PwRunState();
        PwRunState.Outcome crashed = none.decide(1, false, 1000, false, false);
        assertEquals("FAILED", crashed.status());
        assertTrue(crashed.error().startsWith("error: playwright test exited 1 before it reported any test"), crashed.error());
        assertTrue(crashed.fix().startsWith("fix:"), crashed.fix());

        PwRunState errored = state(1, end("t1", "passed", "expected"), "{\"e\":\"error\",\"error\":{\"message\":\"Error: worker crashed\"}}", finish("failed"));
        PwRunState.Outcome error = errored.decide(1, false, 1000, false, false);
        assertEquals("FAILED", error.status());
        assertTrue(error.error().contains("worker crashed"), error.error());

        assertEquals("FAILED", state(0, finish("failed")).decide(1, false, 1000, false, false).status());
        assertEquals("PASSED", state(0, finish("passed")).decide(0, false, 1000, false, true).status());
        assertEquals("FAILED", state(1, end("t1", "passed", "expected"), finish("passed")).decide(2, false, 1000, false, false).status(),
                "a non-zero exit with no failing test still fails");
        PwRunState.Outcome timedOut = state(1).decide(-1, true, 5000, false, false);
        assertEquals("FAILED", timedOut.status());
        assertTrue(timedOut.error().contains("parent step timeout of 5000 ms"), timedOut.error());
    }

    @Test
    void aMissingBrowserNamesTheFixAndPickleballNeverDownloads() {
        PwRunState state = state(1, "{\"e\":\"testEnd\",\"test\":\"t1\",\"retry\":0,\"status\":\"failed\",\"outcome\":\"unexpected\","
                + "\"errors\":[{\"message\":\"Error: browserType.launch: Executable doesn't exist at C:/x/chrome.exe\\n Looks like Playwright was just installed... npx playwright install\"}]}",
                finish("failed"));
        PwRunState.Outcome outcome = state.decide(1, false, 1000, false, false);
        assertEquals("FAILED", outcome.status());
        assertTrue(outcome.error().startsWith("error: Playwright needs a browser that is not installed"), outcome.error());
        assertTrue(outcome.fix().contains("does not download browsers"), outcome.fix());
    }

    @Test
    void listTitleMatchesTheListReporter() {
        PwRunState.TestInfo info = new PwRunState.TestInfo("id", "chromium", "C:\\p\\e2e\\a.spec.ts", 4, 3,
                java.util.List.of("group", "adds"), "adds", java.util.List.of(), "passed", 0, 30000);
        assertEquals("[chromium] › e2e/a.spec.ts:4:3 › group › adds", PwRunState.listTitle(info, java.nio.file.Path.of("C:\\p")));
    }
}
