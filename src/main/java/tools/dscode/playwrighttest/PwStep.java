package tools.dscode.playwrighttest;

import org.openqa.selenium.WebDriver;
import tools.dscode.browser.PlaywrightConnection;
import tools.dscode.store.StoreConfig;
import tools.dscode.store.StoreNestedSteps;

import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The pickleball step that runs Playwright Test: {@code When I run playwright tests <selection>}. The whole runner
 * invocation is this one parent step, whether it selects one test, one file, a folder, or the suite. Playwright's
 * tests and steps are recorded as nested run history under it. A failing run throws, so the scenario fails the
 * same way any failing step does; an all-skipped run reports the step as skipped.
 */
public final class PwStep {
    public static final String PROJECT_PROPERTY = "pkb_playwright_project";
    private static final Pattern PLACEHOLDER = Pattern.compile("<[A-Za-z_][\\w.\\-#:]*>");

    private PwStep() {
    }

    public static PwRunner.Result run(String arguments) {
        String text = resolve(arguments == null ? "" : arguments);
        PwOptions options = PwOptions.parse(text);
        Path project = project();
        String endpoint = PlaywrightConnection.configuredEndpoint(null);
        boolean owned = false;
        if (endpoint == null) {
            WebDriver driver = currentDriver();
            if (driver != null) {
                endpoint = PlaywrightConnection.endpointFor(driver);
                owned = endpoint != null;
            }
        }
        StoreNestedSteps store = StoreNestedSteps.forCurrentStep();
        PwRunner.Result result;
        try {
            result = PwRunner.run(options,
                    new PwRunner.Context(project, endpoint, owned, PwStep::executeStep, store, Map.of(), stepCap()));
        } finally {
            if (store != null) store.close();
        }
        log(result);
        switch (result.status()) {
            case "FAILED" -> throw new PlaywrightTestFailure(result.outcome().error()
                    + (result.outcome().fix().isBlank() ? "" : "\n" + result.outcome().fix()) + "\nlog: " + result.log());
            case "SKIPPED" -> skip("every selected playwright test was skipped (" + result.outcome().total() + ")");
            default -> {
            }
        }
        return result;
    }

    /** A failed Playwright Test run. */
    public static final class PlaywrightTestFailure extends RuntimeException {
        public PlaywrightTestFailure(String message) {
            super(message);
        }
    }

    /** {@code pkb_playwright_project}, else {@code pkb_store_project}, else the engine run's project, else the working directory. */
    static Path project() {
        String override = PwPackages.setting(PROJECT_PROPERTY);
        if (override != null) return Path.of(override).toAbsolutePath().normalize();
        String stored = System.getProperty("pkb_store_project");
        Path engine = stored == null || stored.isBlank() ? tools.dscode.engine.match.ForeignStepHosts.project() : null;
        return engine != null ? engine : StoreConfig.project();
    }

    static String resolve(String text) {
        if (!PLACEHOLDER.matcher(text).find()) return text;
        try {
            String resolved = tools.dscode.common.mappings.ParsingMap.resolveToStringWithRunningParsingMap(text);
            return resolved == null ? text : resolved;
        } catch (RuntimeException | LinkageError failure) {
            return text;
        }
    }

    /** The cap on the running step, counted from when that step started. */
    private static PwRunner.StepCap stepCap() {
        Instant started = Instant.now();
        Duration own = null;
        try {
            io.cucumber.core.runner.CurrentScenarioState state = io.cucumber.core.runner.GlobalState.getCurrentScenarioState();
            io.cucumber.core.runner.StepExtension step = state == null ? null : state.getCurrentStep();
            if (step != null) {
                own = step.stepTimeoutSeconds;
                if (step.startTime != null) started = step.startTime;
            }
        } catch (RuntimeException | LinkageError ignored) {
            // No running scenario: the run-wide cap still applies.
        }
        return PwRunner.StepCap.of(io.cucumber.core.runner.StepData.effectiveTimeout(), own, started);
    }

    private static WebDriver currentDriver() {
        try {
            return tools.dscode.coredefinitions.BrowserSteps.getCurrentDriverIfPresent();
        } catch (RuntimeException | LinkageError failure) {
            return null;
        }
    }

    private static void log(PwRunner.Result result) {
        String line = "playwright test " + result.status() + " tests=" + result.outcome().total() + " passed=" + result.outcome().passed()
                + " failed=" + result.outcome().failed() + " skipped=" + result.outcome().skipped() + " flaky=" + result.outcome().flaky()
                + " run=" + result.runDir();
        try {
            tools.dscode.common.reporting.logging.LogForwarder.logInfo(line);
            for (String note : result.notes()) tools.dscode.common.reporting.logging.LogForwarder.logInfo("playwright test " + note);
        } catch (RuntimeException | LinkageError failure) {
            System.out.println(line);
        }
    }

    /**
     * Marks the running pickleball step skipped. The native engine reports a frame marked skipped that finished
     * without an error as SKIPPED. On the Cucumber adapter the step stays PASSED with this log line.
     */
    private static void skip(String message) {
        try {
            io.cucumber.core.runner.CurrentScenarioState state = io.cucumber.core.runner.GlobalState.getCurrentScenarioState();
            io.cucumber.core.runner.StepExtension step = state == null ? null : state.getCurrentStep();
            if (step != null) step.skipped = true;
        } catch (RuntimeException | LinkageError ignored) {
            // Logged below either way.
        }
        try {
            tools.dscode.common.reporting.logging.LogForwarder.logInfo("playwright test SKIPPED: " + message);
        } catch (RuntimeException | LinkageError ignored) {
        }
    }

    /** {@code pkb.step}: runs one step in the current scenario through {@code DynamicControl.executeStep}. */
    static PwBridge.Result executeStep(String text, String argument) {
        try {
            Class<?> control = Class.forName("tools.dscode.control.api.DynamicControl");
            Method execute = control.getMethod("executeStep", String.class, String.class);
            Object result = execute.invoke(null, text, argument == null ? "" : argument);
            String status = String.valueOf(component(result, "status"));
            Object value = component(result, "value");
            Object error = component(result, "error");
            if ("SUCCESS".equals(status)) return new PwBridge.Result("PASSED", null, value);
            String message = error == null ? status : String.valueOf(firstNonNull(component(error, "message"), error));
            return new PwBridge.Result("FAILED", "error: pickleball step failed: " + text + ": " + message, null);
        } catch (ReflectiveOperationException | LinkageError failure) {
            return new PwBridge.Result("FAILED", "error: pkb.step is not available in this runtime: " + failure
                    + "\nfix: keep the pickleball control API on the classpath", null);
        }
    }

    private static Object firstNonNull(Object first, Object second) {
        return first != null ? first : second;
    }

    private static Object component(Object record, String name) throws ReflectiveOperationException {
        if (record == null) return null;
        if (record.getClass().isRecord()) {
            for (RecordComponent component : record.getClass().getRecordComponents()) {
                if (component.getName().equals(name)) return component.getAccessor().invoke(record);
            }
        }
        return null;
    }
}
