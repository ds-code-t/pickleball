package tools.dscode.coredefinitions;

import io.cucumber.java.en.When;
import tools.dscode.playwrighttest.PwStep;

/**
 * Runs real Playwright Test ({@code @playwright/test} 1.65.1, shipped inside pickleball) as one parent step.
 * Examples: {@code When I run playwright tests e2e/checkout.spec.ts},
 * {@code When I run playwright test e2e/checkout.spec.ts at line 42},
 * {@code When I run playwright tests tagged @smoke in project chromium}.
 * See docs/playwright.md for every phrase word.
 */
public class PlaywrightTestSteps {

    @When("^I run playwright tests?(?: (.*))?$")
    public static void runPlaywrightTests(String selection) {
        PwStep.run(selection);
    }
}
