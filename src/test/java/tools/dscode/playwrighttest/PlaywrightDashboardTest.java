package tools.dscode.playwrighttest;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import tools.dscode.engine.EngineOptions;
import tools.dscode.engine.PickleballEngine;
import tools.dscode.engine.model.RunResult;
import tools.dscode.engine.model.Status;
import tools.dscode.store.StoreScope;
import tools.dscode.store.dashboard.DashboardCli;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Consumer-shaped: the dashboard shows a Playwright Test run, its nested history, and its report and trace links. */
@Timeout(value = 240, unit = TimeUnit.SECONDS)
class PlaywrightDashboardTest {
    @TempDir
    Path project;

    @AfterEach
    void clear() {
        for (String key : List.of("pkb_store_track", "pkb_store_project", PwStep.PROJECT_PROPERTY, "pkb_run_id")) {
            System.clearProperty(key);
        }
        StoreScope.clear();
    }

    @Test
    void theDashboardShowsNestedHistoryAndLinksTheTraceAndTheHtmlReport() throws Exception {
        System.setProperty("pkb_store_track", "true");
        System.setProperty("pkb_store_project", project.toString());
        System.setProperty(PwStep.PROJECT_PROPERTY, project.toString());
        // A package.json at the root and the config in a subfolder: Playwright writes playwright-report at the root.
        write("package.json", "{ \"private\": true }\n");
        write("e2e/playwright.config.ts", """
                import { defineConfig } from '@playwright/test';
                export default defineConfig({ testDir: './specs', reporter: [['html', { open: 'never' }]] });
                """);
        write("e2e/specs/dash.spec.ts", """
                import { test, expect } from '@playwright/test';
                test('dashboard row', async () => {
                  await test.step('outer dashboard step', async () => {
                    await test.step('inner dashboard step', async () => {});
                  });
                  expect(1, 'dashboard expect message').toBe(2);
                });
                """);
        RunResult result = PickleballEngine.run(
                "Feature: dash\n  Scenario: run\n    When I run playwright tests dash.spec.ts with config e2e/playwright.config.ts with trace on\n",
                EngineOptions.of().project(project));
        assertEquals(Status.FAILED, result.status(), result.toString());

        Path page = project.resolve("dashboard.html");
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        assertEquals(0, DashboardCli.execute(new String[] {"dashboard", "--project=" + project, "--out=" + page},
                new PrintStream(new ByteArrayOutputStream()), new PrintStream(err, true, StandardCharsets.UTF_8)),
                err.toString(StandardCharsets.UTF_8));
        String html = Files.readString(page, StandardCharsets.UTF_8);
        assertTrue(html.contains("\"nested\":[{"), "the parent step carries its nested rows");
        assertTrue(html.contains("outer dashboard step") && html.contains("inner dashboard step"), "nested test.step titles");
        assertTrue(html.contains("\"kind\":\"test.step\""), "nested kinds");
        assertTrue(html.contains("dashboard expect message"), "the failing nested error");
        assertLinked(html, "playwright-report/index.html");
        assertLinked(html, "trace.zip");
        // The linked report is the run's own copy, so a later run cannot replace it.
        Matcher kept = Pattern.compile("\\.pickleball/playwright-test/[^\"]+/playwright-report/index\\.html").matcher(html);
        assertTrue(kept.find(), "the report is copied under the run folder");
        assertTrue(Files.isRegularFile(project.resolve(kept.group())), kept.group());
    }

    /** The page's local link table has an entry whose path ends with the suffix. */
    private static void assertLinked(String html, String suffix) {
        int start = html.indexOf("\"localLinks\":{");
        assertTrue(start >= 0, "localLinks");
        String links = html.substring(start, html.indexOf('}', start));
        Matcher match = Pattern.compile("\"([^\"]*" + Pattern.quote(suffix) + ")\":\"([^\"]+)\"").matcher(links);
        assertTrue(match.find(), suffix + " is not linked: " + links);
    }

    private void write(String relative, String text) throws Exception {
        Path file = project.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }
}
