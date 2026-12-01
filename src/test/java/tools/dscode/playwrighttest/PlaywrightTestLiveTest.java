package tools.dscode.playwrighttest;

import dev.domengine.session.BrowserSession;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import tools.dscode.engine.EngineCli;
import tools.dscode.engine.EngineOptions;
import tools.dscode.engine.PickleballEngine;
import tools.dscode.engine.model.RunResult;
import tools.dscode.engine.model.Status;
import tools.dscode.engine.model.StepResult;
import tools.dscode.playwrighttest.liveglue.PwLiveGlue;
import tools.dscode.store.StoreHydrator;
import tools.dscode.store.StoreNestedSteps;
import tools.dscode.store.StoreScope;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Windows and Chrome: a pickleball scenario with a live Chrome runs real Playwright Test against that same browser
 * over CDP, with Java steps before and after it.
 */
@Timeout(value = 300, unit = TimeUnit.SECONDS)
class PlaywrightTestLiveTest {
    private static final String PAGE = """
            <!DOCTYPE html><html><head><title>PwPage</title></head><body>
            <h1>Waiting</h1>
            <button onclick="document.querySelector('h1').textContent='Clicked'">Go</button>
            </body></html>
            """;

    @TempDir
    Path project;

    @BeforeEach
    void setUp() {
        System.setProperty("pkb_store_track", "true");
        System.setProperty("pkb_store_project", project.toString());
        System.setProperty(PwStep.PROJECT_PROPERTY, project.toString());
    }

    @AfterEach
    void tearDown() {
        for (String key : List.of("pkb_store_track", "pkb_store_project", PwStep.PROJECT_PROPERTY, "pkb_run_id")) {
            System.clearProperty(key);
        }
        StoreScope.clear();
        ChromeDriver driver = PwLiveGlue.driver;
        PwLiveGlue.driver = null;
        if (driver != null) {
            try {
                driver.quit();
            } catch (RuntimeException ignored) {
            }
        }
    }

    private String startChrome() throws Exception {
        assumeTrue(BrowserSession.findChrome() != null, "skipped: chrome is not installed");
        ChromeOptions options = new ChromeOptions();
        options.setBinary(BrowserSession.findChrome());
        options.addArguments("--headless=new", "--disable-gpu", "--no-sandbox", "--disable-dev-shm-usage");
        PwLiveGlue.driver = new ChromeDriver(options);
        Path page = project.resolve("page.html");
        Files.writeString(page, PAGE, StandardCharsets.UTF_8);
        return page.toUri().toString();
    }

    private void write(String relative, String text) throws Exception {
        Path file = project.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    private static final String CLICK_SPEC = """
            import { test, expect, pkb } from '@pickleball/playwright';
            test.describe('checkout', () => {
              test.beforeEach(async ({ pkbPage }) => { await expect(pkbPage).toHaveTitle('PwPage'); });
              test('clicks the real button', async ({ pkbPage, pkbVars }) => {
                await test.step('read the url var', async () => { expect(pkbVars.page).toContain('page.html'); });
                await pkbPage.getByRole('button', { name: 'Go' }).click();
                await expect(pkbPage.locator('h1')).toHaveText('Clicked');
                await pkb.step('the java heading is "Clicked"');
                await test.info().attach('note', { body: 'from the spec', contentType: 'text/plain' });
                await test.info().attach('screenshot', { body: await pkbPage.screenshot(), contentType: 'image/png' });
              });
              test.skip('not yet', async () => {});
              test('closing the shared browser is refused', async ({ browser }) => { await browser.close(); });
            });
            """;

    @Test
    void aRealClickAndExpectRunAsPlaywrightTestOnThePickleballChromeBetweenJavaSteps() throws Exception {
        String url = startChrome();
        write("playwright.config.ts", "import { defineConfig } from '@playwright/test';\nexport default defineConfig({ testDir: './e2e' });\n");
        write("e2e/checkout.spec.ts", CLICK_SPEC);

        // Before: the spec-ingest path replays only goto/textContent/toHaveTitle lines, so the click does not run.
        StoreHydrator.hydrate(project, StoreHydrator.Options.full());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        System.setProperty("pkb_cdp_endpoint", tools.dscode.browser.PlaywrightConnection.endpointFor(PwLiveGlue.driver));
        try {
            EngineCli.execute(new String[] {"engine", "run", "--store", "--project=" + project, "--name=clicks the real button"},
                    new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        } finally {
            System.clearProperty("pkb_cdp_endpoint");
            tools.dscode.browser.PlaywrightConnection.closeAll();
        }
        String old = out.toString(StandardCharsets.UTF_8) + err.toString(StandardCharsets.UTF_8);
        assertFalse(old.contains("scenario PASSED clicks the real button"), "the old spec-ingest path does not run Playwright Test:\n" + old);
        assertTrue(old.contains("scenario FAILED clicks the real button"), old);
        assertFalse(old.contains("step PASSED await pkbPage.getByRole('button', { name: 'Go' }).click();"), old);

        // After: the pickleball step runs the real runner on the same Chrome between Java steps.
        RunResult result = PickleballEngine.run("""
                Feature: checkout
                  Scenario: playwright between java steps
                    Given the playwright chrome is ready
                    When java opens %s
                    Then the java heading is "Waiting"
                    When I run playwright tests e2e/checkout.spec.ts with var page=%s
                    Then the java heading is "Clicked"
                    And the pickleball chrome is still open
                """.formatted(url, url), EngineOptions.of(PwLiveGlue.class).project(project));
        assertEquals(Status.PASSED, result.status(), result.toString());
        List<StepResult> steps = result.scenarios().getFirst().steps();
        assertTrue(steps.stream().anyMatch(step -> step.text().startsWith("I run playwright tests") && step.status() == Status.PASSED), steps.toString());

        List<StoreNestedSteps.Row> rows = StoreNestedSteps.rows(project, null);
        String titles = rows.stream().map(row -> row.kind() + ":" + row.title() + ":" + row.status()).collect(Collectors.joining("\n"));
        assertTrue(titles.contains("test:e2e/checkout.spec.ts:4:3 › checkout › clicks the real button:PASSED"), titles);
        assertTrue(titles.contains("test.step:read the url var:PASSED"), titles);
        assertTrue(titles.contains("test.step:pkb.step the java heading is \"Clicked\":PASSED"), titles);
        assertTrue(titles.contains("hook:beforeEach hook:PASSED"), titles);
        assertTrue(titles.contains("checkout › not yet:SKIPPED"), titles);
        assertTrue(titles.contains("closing the shared browser is refused:PASSED"), titles);

        List<String> kinds = artifacts();
        assertTrue(kinds.stream().anyMatch(kind -> kind.startsWith("screenshot|")), kinds.toString());
        assertTrue(kinds.stream().anyMatch(kind -> kind.startsWith("attachment|")), kinds.toString());
        for (String kind : kinds) {
            String path = kind.substring(kind.indexOf('|') + 1);
            if (kind.startsWith("screenshot|")) assertTrue(Files.isRegularFile(project.resolve(path)), path);
        }
        String summary = summary();
        assertTrue(summary.contains("--workers=1"), "a shared browser forces one worker\n" + summary);
    }

    @Test
    void aFailedExpectOnTheSharedBrowserFailsTheParentWithATrace() throws Exception {
        String url = startChrome();
        write("playwright.config.ts", "import { defineConfig } from '@playwright/test';\nexport default defineConfig({ testDir: './e2e' });\n");
        write("e2e/fails.spec.ts", """
                import { test, expect } from '@pickleball/playwright';
                test('heading is wrong', async ({ page, pkbVars }) => {
                  await page.goto(pkbVars.page);
                  await expect(page.locator('h1')).toHaveText('Never', { timeout: 500 });
                });
                """);
        RunResult result = PickleballEngine.run("""
                Feature: failing
                  Scenario: failed expect
                    Given the playwright chrome is ready
                    When java opens %s
                    When I run playwright tests e2e/fails.spec.ts with var page=%s with trace on
                """.formatted(url, url), EngineOptions.of(PwLiveGlue.class).project(project));
        assertEquals(Status.FAILED, result.status(), result.toString());
        StepResult step = result.scenarios().getFirst().steps().stream()
                .filter(row -> row.text().startsWith("I run playwright tests")).findFirst().orElseThrow();
        assertTrue(step.message().contains("error: 1 of 1 playwright tests failed"), step.message());
        List<String> kinds = artifacts();
        assertTrue(kinds.stream().anyMatch(kind -> kind.startsWith("trace|") && kind.endsWith(".zip")), kinds.toString());
        PwLiveGlue.driver.getTitle();
    }

    private List<String> artifacts() throws Exception {
        List<String> found = new ArrayList<>();
        try (tools.dscode.store.StoreDatabase database = tools.dscode.store.StoreDatabase.open(project)) {
            Connection connection = database.connection();
            try (Statement statement = connection.createStatement();
                 ResultSet rows = statement.executeQuery("SELECT kind, path FROM artifacts WHERE nested_id IS NOT NULL OR kind IN ('log', 'playwright-html')")) {
                while (rows.next()) found.add(rows.getString(1) + "|" + rows.getString(2));
            }
        }
        return found;
    }

    private String summary() throws Exception {
        try (Stream<Path> walk = Files.walk(project.resolve(".pickleball").resolve("playwright-test"))) {
            Path file = walk.filter(path -> path.getFileName().toString().equals("summary.json")).findFirst().orElseThrow();
            return Files.readString(file, StandardCharsets.UTF_8);
        }
    }
}
