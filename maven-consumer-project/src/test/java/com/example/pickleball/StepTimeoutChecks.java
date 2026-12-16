package com.example.pickleball;

import io.cucumber.core.runner.CurrentScenarioState;
import io.cucumber.core.runner.StepExtension;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.remote.RemoteWebDriver;
import tools.dscode.control.api.ControlCallResult;
import tools.dscode.control.api.DynamicControl;
import tools.dscode.coredefinitions.BrowserSteps;

import java.time.Duration;

import static io.cucumber.core.runner.GlobalState.getCurrentScenarioState;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static tools.dscode.common.util.Reflect.setProperty;

public class StepTimeoutChecks {

    @Test
    void stepTimeoutFailsAWaitSkipsTheNextStepAndRunsAlwaysRun() {
        navigateHome();
        CurrentScenarioState state = requireScenario();
        StepExtension previousStep = state.getCurrentStep();
        RemoteWebDriver driver = BrowserSteps.getCurrentDriver();
        Duration previousImplicit = driver.manage().timeouts().getImplicitWaitTimeout();
        save("untouched", "stepTimeoutPlain");
        save("untouched", "stepTimeoutAlways");
        Duration previousTimeout = CurrentScenarioState.overrideStepTimeout(Duration.ofSeconds(2));
        try {
            driver.manage().timeouts().implicitlyWait(Duration.ofMillis(200));
            StepExtension wait = observedStep(", wait the \"No Such Area B\" Button");
            StepExtension plain = observedStep(", save \"ran\" as \"stepTimeoutPlain\"");
            StepExtension always = observedStep(
                    "ALWAYS RUN: , save \"ran\" as \"stepTimeoutAlways\""
            );
            chain(state, wait, plain, always);
            state.runStep(wait);
            String detail = detail(wait, state);
            assertTrue(detail.contains("Step exceeded pkb_stepTimeout (2s)"), detail);
            assertTrue(state.isScenarioFailed(), detail);
            assertTrue(plain.skipped, detail);
            assertFalse(always.skipped, detail);
            assertSaved("stepTimeoutPlain", "untouched");
            assertSaved("stepTimeoutAlways", "ran");
        } finally {
            CurrentScenarioState.restoreStepTimeout(previousTimeout);
            driver.manage().timeouts().implicitlyWait(previousImplicit);
            restoreScenario(state, previousStep);
        }
    }

    private static void navigateHome() {
        ControlCallResult<Object> result = DynamicControl.executeStep("navigate to: URL.home");
        assertTrue(result.successful(), () -> String.valueOf(result.error()));
    }

    private static void save(String value, String key) {
        ControlCallResult<Object> result = DynamicControl.executeStep(
                ", save \"" + value + "\" as \"" + key + "\""
        );
        assertTrue(result.successful(), () -> String.valueOf(result.error()));
    }

    private static void assertSaved(String key, String expected) {
        ControlCallResult<Object> result = DynamicControl.executeStep(
                ", ensure \"<" + key + ">\" equals \"" + expected + "\""
        );
        assertTrue(result.successful(), () -> key + " expected " + expected + " but " + result.error());
    }

    private static StepExtension observedStep(String stepText) {
        ControlCallResult<StepExtension> created = DynamicControl.createStep(stepText);
        assertTrue(created.successful(), () -> stepText + " " + created.error());
        return created.value();
    }

    private static void chain(CurrentScenarioState state, StepExtension... steps) {
        StepExtension parent = state.getCurrentStep();
        assertNotNull(parent);
        StepExtension previous = null;
        for (StepExtension step : steps) {
            step.parentStep = parent;
            if (previous != null) {
                previous.nextSibling = step;
                step.previousSibling = previous;
            }
            previous = step;
        }
    }

    private static void restoreScenario(CurrentScenarioState state, StepExtension previousStep) {
        state.stepFailures.clear();
        state.endCurrentScenario = false;
        setProperty(state, "currentStep", previousStep);
        setProperty(state, "isScenarioHardFail", false);
        setProperty(state, "isScenarioSoftFail", false);
        setProperty(state, "isScenarioComplete", false);
    }

    private static String detail(StepExtension wait, CurrentScenarioState state) {
        StringBuilder text = new StringBuilder();
        if (wait.result != null && wait.result.getError() != null) {
            text.append(wait.result.getError().getMessage());
        }
        for (Throwable failure : state.stepFailures) {
            if (failure != null && failure.getMessage() != null) {
                text.append('\n').append(failure.getMessage());
            }
        }
        return text.toString();
    }

    private static CurrentScenarioState requireScenario() {
        CurrentScenarioState state = getCurrentScenarioState();
        assertNotNull(state);
        assertFalse(state.isScenarioFailed());
        return state;
    }
}
