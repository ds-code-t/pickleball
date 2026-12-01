package tools.dscode.playwrighttest;

import io.cucumber.core.runner.StepData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import tools.dscode.engine.EngineOptions;
import tools.dscode.engine.PickleballEngine;
import tools.dscode.engine.model.RunResult;
import tools.dscode.engine.model.Status;
import tools.dscode.engine.model.StepResult;
import tools.dscode.launcher.WorkbenchUiPackager;
import tools.dscode.store.StoreNestedSteps;
import tools.dscode.store.StoreScope;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Consumer-shaped: a project folder with playwright.config.ts and spec files, run through the pickleball step
 * {@code When I run playwright tests ...} on the native engine. No browser is used here; the live class covers Chrome.
 */
@Timeout(value = 240, unit = TimeUnit.SECONDS)
class PlaywrightTestRunTest {
    @TempDir
    Path project;

    @BeforeEach
    void track() {
        System.setProperty("pkb_store_track", "true");
        System.setProperty("pkb_store_project", project.toString());
        System.setProperty(PwStep.PROJECT_PROPERTY, project.toString());
    }

    @AfterEach
    void clear() {
        for (String key : List.of("pkb_store_track", "pkb_store_project", PwStep.PROJECT_PROPERTY, PwPackages.HOME_PROPERTY,
                PwPackages.NODE_PROPERTY, PwRunner.TIMEOUT_PROPERTY, PwRunner.GRACE_PROPERTY, "pkb_run_id")) {
            System.clearProperty(key);
        }
        PwPackages.forget();
        StoreScope.clear();
    }

    @Test
    void shippedPackagesArePinnedAndHoldNoBrowser() throws Exception {
        PwPackages.Located located = PwPackages.locate();
        assertNull(WorkbenchUiPackager.checkPlaywrightPackages(located.modules()));
        for (String name : WorkbenchUiPackager.PLAYWRIGHT_PACKAGES) {
            String manifest = Files.readString(located.modules().resolve(name).resolve("package.json"), StandardCharsets.UTF_8);
            assertTrue(manifest.contains("\"version\": \"1.65.1\""), name + " " + manifest.substring(0, 200));
        }
        assertTrue(Files.isRegularFile(located.modules().resolve("playwright-core").resolve("ThirdPartyNotices.txt")));
        try (Stream<Path> walk = Files.walk(located.root())) {
            List<String> browsers = walk.map(path -> path.getFileName().toString())
                    .filter(name -> name.equals("ms-playwright") || name.equalsIgnoreCase("chrome.exe") || name.equalsIgnoreCase("node.exe"))
                    .toList();
            assertTrue(browsers.isEmpty(), browsers.toString());
        }
    }

    @Test
    void aPassingTestTsInTheConfigTestDirIsOneParentStepWithNestedHistory() throws Exception {
        config("checks");
        write("checks/math.test.ts", """
                import { test, expect } from '@playwright/test';
                test.describe('math', () => {
                  test.beforeEach(async () => {});
                  test('adds', async () => {
                    await test.step('outer', async () => {
                      await test.step('inner', async () => { expect(1 + 1).toBe(2); });
                    });
                    console.log('stdout from the test');
                  });
                });
                """);
        RunResult result = run("When I run playwright tests checks/math.test.ts");
        assertEquals(Status.PASSED, result.status(), result.toString());
        assertEquals(1, steps(result).size(), "the whole runner is one parent step");
        List<StoreNestedSteps.Row> rows = StoreNestedSteps.rows(project, null);
        String titles = rows.stream().map(row -> row.kind() + ":" + row.title() + ":" + row.status()).collect(Collectors.joining("\n"));
        assertTrue(titles.contains("test:checks/math.test.ts:4:3 › math › adds:PASSED"), titles);
        assertTrue(titles.contains("test.step:outer:PASSED"), titles);
        assertTrue(titles.contains("test.step:inner:PASSED"), titles);
        assertTrue(titles.contains("hook:beforeEach hook:PASSED"), titles);
        assertFalse(titles.contains("expect:"), "expect leaves are verbose-only\n" + titles);
        StoreNestedSteps.Row outer = rows.stream().filter(row -> row.title().equals("outer")).findFirst().orElseThrow();
        StoreNestedSteps.Row inner = rows.stream().filter(row -> row.title().equals("inner")).findFirst().orElseThrow();
        assertEquals(outer.nestedId(), inner.parentId(), "TestStep.parent nests inner under outer");
        assertTrue(inner.depth() > outer.depth());
    }

    @Test
    void theRunnerUsesTheEngineRunsProjectWhenNoProjectPropertyIsSet() throws Exception {
        System.clearProperty("pkb_store_project");
        System.clearProperty(PwStep.PROJECT_PROPERTY);
        config("specs");
        write("specs/own.spec.ts", """
                import { test } from '@playwright/test';
                test('own project', async () => {});
                """);
        RunResult result = run("When I run playwright tests specs/own.spec.ts");
        assertEquals(Status.PASSED, result.status(), result.toString());
        assertTrue(Files.isDirectory(project.resolve(".pickleball/playwright-test")), "the run folder is in the engine project");
    }

    @Test
    void verboseRecordsExpectLeaves() throws Exception {
        config("specs");
        write("specs/v.spec.ts", """
                import { test, expect } from '@playwright/test';
                test('v', async () => { expect(2).toBe(2); });
                """);
        RunResult result = run("When I run playwright tests specs/v.spec.ts verbose");
        assertEquals(Status.PASSED, result.status(), result.toString());
        String titles = StoreNestedSteps.rows(project, null).stream().map(StoreNestedSteps.Row::kind).collect(Collectors.joining(","));
        assertTrue(titles.contains("expect"), titles);
    }

    @Test
    void aFailedExpectFailsTheParentAndRecordsTheError() throws Exception {
        config("specs");
        write("specs/fail.spec.ts", """
                import { test, expect } from '@playwright/test';
                test('passes', async () => {});
                test('fails', async () => { expect(1).toBe(2); });
                test('after', async () => {});
                """);
        RunResult result = run("When I run playwright tests specs/fail.spec.ts");
        assertEquals(Status.FAILED, result.status(), result.toString());
        StepResult step = steps(result).getFirst();
        assertTrue(step.message().contains("error: 1 of 3 playwright tests failed"), step.message());
        assertTrue(step.message().contains("fix:"), step.message());
        List<StoreNestedSteps.Row> rows = StoreNestedSteps.rows(project, null);
        StoreNestedSteps.Row failed = rows.stream().filter(row -> row.title().endsWith("› fails")).findFirst().orElseThrow();
        assertEquals("FAILED", failed.status());
        assertTrue(failed.error().contains("Expected: 2"), failed.error());
        assertTrue(rows.stream().anyMatch(row -> row.kind().equals("expect") && row.status().equals("FAILED")),
                "a failing expect is always shown as a leaf");
        assertTrue(rows.stream().anyMatch(row -> row.title().endsWith("› after") && row.status().equals("PASSED")),
                "later tests are still recorded");
    }

    @Test
    void skipOnlyIsSkippedAndPassedPlusSkippedIsPassed() throws Exception {
        config("specs");
        write("specs/skip.spec.ts", """
                import { test } from '@playwright/test';
                test.skip('skipped statically', async () => {});
                test.fixme('fixme', async () => {});
                test('skipped at runtime', async () => { test.skip(true, 'not today'); });
                """);
        write("specs/mixed.spec.ts", """
                import { test } from '@playwright/test';
                test('runs', async () => {});
                test.skip('skips', async () => {});
                """);
        RunResult skipped = run("When I run playwright tests specs/skip.spec.ts");
        assertEquals(Status.SKIPPED, steps(skipped).getFirst().status(), skipped.toString());
        RunResult mixed = run("When I run playwright tests specs/mixed.spec.ts");
        assertEquals(Status.PASSED, mixed.status(), mixed.toString());
        assertTrue(StoreNestedSteps.rows(project, null).stream()
                .anyMatch(row -> row.title().endsWith("› skips") && row.status().equals("SKIPPED")));
    }

    @Test
    void timeoutsFailTheParent() throws Exception {
        config("specs");
        write("specs/slow.spec.ts", """
                import { test } from '@playwright/test';
                test('test timeout', async () => { test.setTimeout(500); await new Promise((r) => setTimeout(r, 5000)); });
                test('step timeout', async () => {
                  await test.step('slow step', async () => { await new Promise((r) => setTimeout(r, 5000)); }, { timeout: 300 });
                });
                """);
        RunResult result = run("When I run playwright tests specs/slow.spec.ts");
        assertEquals(Status.FAILED, result.status(), result.toString());
        List<StoreNestedSteps.Row> rows = StoreNestedSteps.rows(project, null);
        StoreNestedSteps.Row timed = rows.stream().filter(row -> row.title().endsWith("› test timeout")).findFirst().orElseThrow();
        assertEquals("FAILED", timed.status());
        assertTrue(timed.detail().contains("timeout") || timed.error().toLowerCase().contains("timeout"), timed.toString());
        assertTrue(rows.stream().anyMatch(row -> row.title().equals("slow step") && row.status().equals("FAILED")), rows.toString());

        RunResult global = run("When I run playwright tests specs/slow.spec.ts with global timeout 800");
        assertEquals(Status.FAILED, global.status(), global.toString());
    }

    @Test
    void theParentTimeoutStopsTheRunnerAndFailsTheParent() throws Exception {
        write("playwright.config.ts", """
                import { defineConfig } from '@playwright/test';
                export default defineConfig({ testDir: './specs', timeout: 1000 });
                """);
        write("specs/hang.spec.ts", """
                import { test } from '@playwright/test';
                test('hangs', async () => { test.setTimeout(0); await new Promise(() => {}); });
                """);
        System.setProperty(PwRunner.TIMEOUT_PROPERTY, "4000");
        System.setProperty(PwRunner.GRACE_PROPERTY, "500");
        long started = System.nanoTime();
        RunResult result = run("When I run playwright tests specs/hang.spec.ts");
        long seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started);
        assertEquals(Status.FAILED, result.status(), result.toString());
        String message = steps(result).getFirst().message();
        assertTrue(message.contains("error: the playwright test run passed the parent step timeout of 4000 ms"), message);
        assertTrue(message.contains("fix: raise pkb_playwright_timeout"), message);
        assertTrue(seconds < 60, "the runner was stopped, took " + seconds + " s");
    }

    @Test
    void theParentTimeoutIsRaisedAboveThePlaywrightTimeouts() throws Exception {
        config("specs");
        write("specs/quick.spec.ts", "import { test } from '@playwright/test';\ntest('q', async () => {});\n");
        System.setProperty(PwRunner.TIMEOUT_PROPERTY, "10");
        System.setProperty(PwRunner.GRACE_PROPERTY, "500");
        PwRunner.Result result = PwRunner.run(PwOptions.parse("specs/quick.spec.ts with global timeout 20000"),
                new PwRunner.Context(project, null, false, null, null, Map.of()));
        assertEquals("PASSED", result.status(), result.outcome().toString());
        assertTrue(result.notes().stream().anyMatch(note -> note.contains("parent timeout raised to 20500 ms")), result.notes().toString());
    }

    @Test
    void aSleepingTestIsStoppedAtThePickleballStepCap() throws Exception {
        write("playwright.config.ts", """
                import { defineConfig } from '@playwright/test';
                export default defineConfig({ testDir: './specs', timeout: 5000 });
                """);
        // The test lifts its own timeout at run time, so only the step cap can stop it.
        write("specs/sleep.spec.ts", """
                import { test } from '@playwright/test';
                import fs from 'node:fs';
                test('sleeps past the step cap', async () => {
                  test.setTimeout(0);
                  for (let i = 0; i < 180; i++) {
                    fs.appendFileSync('heartbeat.txt', 'x');
                    await new Promise((r) => setTimeout(r, 250));
                  }
                });
                """);
        long started = System.nanoTime();
        RunResult result = runCapped(Duration.ofSeconds(15), "When I run playwright tests specs/sleep.spec.ts");
        long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        assertEquals(Status.FAILED, result.status(), result.toString());
        String message = steps(result).getFirst().message();
        assertTrue(message.contains("error:") && message.contains("pkb_stepMaxTime (15s)"), message);
        assertTrue(message.contains("fix: raise pkb_stepMaxTime"), message);
        assertTrue(millis < 30_000, "stopped at the 15 s cap, took " + millis + " ms");
        long beats = Files.size(project.resolve("heartbeat.txt"));
        assertTrue(beats > 0, "the test really ran");
        Thread.sleep(1500);
        assertEquals(beats, Files.size(project.resolve("heartbeat.txt")), "the runner and its worker were stopped");
    }

    @Test
    void aPlaywrightBudgetOverTheStepCapFailsAtOnceAndNamesBothTimeouts() throws Exception {
        write("playwright.config.ts", """
                import { defineConfig } from '@playwright/test';
                export default defineConfig({ testDir: './specs', timeout: 120000 });
                """);
        write("specs/long.spec.ts", """
                import { test } from '@playwright/test';
                import fs from 'node:fs';
                test('long budget', async () => {
                  await new Promise((r) => setTimeout(r, 45000));
                  fs.writeFileSync('finished.txt', 'x');
                });
                """);
        long started = System.nanoTime();
        RunResult result = runCapped(Duration.ofSeconds(30), "When I run playwright tests specs/long.spec.ts");
        long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
        assertEquals(Status.FAILED, result.status(), result.toString());
        String message = steps(result).getFirst().message();
        assertTrue(message.contains("error: playwright test needs up to 120000 ms"), message);
        assertTrue(message.contains("pkb_stepMaxTime (30s)"), message);
        assertTrue(message.contains("fix: raise pkb_stepMaxTime") && message.contains("Playwright timeout"), message);
        assertTrue(millis < 25_000, "failed once the budget was known, took " + millis + " ms");
        assertFalse(Files.exists(project.resolve("finished.txt")));
    }

    @Test
    void aTimeoutInTheStepTextOverTheCapFailsBeforeTheRunnerStarts() throws Exception {
        config("specs");
        write("specs/never.spec.ts", """
                import { test } from '@playwright/test';
                import fs from 'node:fs';
                fs.writeFileSync('loaded.txt', 'x');
                test('never', async () => {});
                """);
        RunResult result = runCapped(Duration.ofSeconds(60), "When I run playwright tests specs/never.spec.ts with global timeout 90000");
        assertEquals(Status.FAILED, result.status(), result.toString());
        String message = steps(result).getFirst().message();
        assertTrue(message.contains("error: playwright test needs up to 90000 ms"), message);
        assertTrue(message.contains("pkb_stepMaxTime (1m)"), message);
        assertTrue(message.contains("before the runner started"), message);
        assertFalse(Files.exists(project.resolve("loaded.txt")), "no spec file was loaded");

        RunResult retried = runCapped(Duration.ofSeconds(60),
                "When I run playwright tests specs/never.spec.ts with timeout 40000 with 1 retries");
        assertEquals(Status.FAILED, retried.status(), retried.toString());
        assertTrue(steps(retried).getFirst().message().contains("error: playwright test needs up to 80000 ms"),
                steps(retried).getFirst().message());
    }

    @Test
    void timeoutsInsideTheStepCapLetPlaywrightFinishAndReport() throws Exception {
        write("playwright.config.ts", """
                import { defineConfig } from '@playwright/test';
                export default defineConfig({ testDir: './specs', timeout: 6000 });
                """);
        write("specs/inside.spec.ts", """
                import { test } from '@playwright/test';
                test('sleeps inside its timeout', async () => { await new Promise((r) => setTimeout(r, 2000)); });
                """);
        write("specs/own.spec.ts", """
                import { test } from '@playwright/test';
                test('passes its own timeout', async () => { await new Promise((r) => setTimeout(r, 30000)); });
                """);
        RunResult passed = runCapped(Duration.ofSeconds(30), "When I run playwright tests specs/inside.spec.ts");
        assertEquals(Status.PASSED, passed.status(), passed.toString());
        // The budget fits the cap even though budget plus the default 60 s grace does not.
        RunResult own = runCapped(Duration.ofSeconds(30), "When I run playwright tests specs/own.spec.ts");
        assertEquals(Status.FAILED, own.status(), own.toString());
        String message = steps(own).getFirst().message();
        assertTrue(message.contains("error: 1 of 1 playwright tests failed"), message);
        assertFalse(message.contains("pkb_stepMaxTime"), message);
    }

    @Test
    void theRunnerGetsItsOwnNodeOptionsAndTheUsersAreNeverPassedOnOrChanged() throws Exception {
        PwPackages.Located packages = PwPackages.locate();
        String parentBefore = System.getenv("NODE_OPTIONS");
        String user = "--max-old-space-size=123 --require=C:/does-not-exist/user-hook.js";
        Map<String, String> env = new java.util.HashMap<>(Map.of("NODE_OPTIONS", user));
        PwRunner.environment(env, packages, packages.cli(), project.resolve("events.jsonl"), project, new PwOptions(), null,
                new PwRunner.Context(project, null, false, null, null, Map.of()), null);
        String hookOnly = "--import=" + packages.hook().toUri();
        assertEquals(hookOnly, env.get("NODE_OPTIONS"));
        assertEquals(parentBefore, System.getenv("NODE_OPTIONS"), "the Java process environment is not changed");

        config("specs");
        write("specs/options.spec.ts", """
                import { test, expect, pkb } from '@pickleball/playwright';
                test('runner node options', async ({ pkbVars }) => {
                  expect(pkbVars.who).toBe('dan');
                  expect(process.env.NODE_OPTIONS).toBe(pkbVars.expected);
                });
                """);
        Map<String, String> supplied = Map.of("NODE_OPTIONS", user);
        PwOptions options = PwOptions.parse("specs/options.spec.ts with var who=dan");
        options.vars.put("expected", hookOnly);
        PwRunner.Result result = PwRunner.run(options, new PwRunner.Context(project, null, false, null, null, supplied));
        assertEquals("PASSED", result.status(), result.outcome() + "\n" + Files.readString(result.log()));
        assertEquals(user, supplied.get("NODE_OPTIONS"));
    }

    private RunResult runCapped(Duration cap, String step) {
        Duration previous = StepData.overrideTimeout(cap);
        try {
            return run(step);
        } finally {
            StepData.restoreTimeout(previous);
        }
    }

    @Test
    void retriesNestAttemptsAndAFlakyPassPassesUnlessFailOnFlaky() throws Exception {
        config("specs");
        write("specs/flaky.spec.ts", """
                import { test, expect } from '@playwright/test';
                test('flaky', async ({}, info) => { expect(info.retry).toBe(1); });
                """);
        RunResult result = run("When I run playwright tests specs/flaky.spec.ts with 1 retries");
        assertEquals(Status.PASSED, result.status(), result.toString());
        List<StoreNestedSteps.Row> rows = StoreNestedSteps.rows(project, null);
        StoreNestedSteps.Row test = rows.stream().filter(row -> row.kind().equals("test")).findFirst().orElseThrow();
        assertEquals("PASSED", test.status());
        assertTrue(test.detail().contains("flaky"), test.toString());
        List<StoreNestedSteps.Row> attempts = rows.stream().filter(row -> row.kind().equals("attempt")).toList();
        assertEquals(2, attempts.size(), rows.toString());
        assertEquals("FAILED", attempts.get(0).status());
        assertEquals("PASSED", attempts.get(1).status());
        assertTrue(attempts.stream().allMatch(row -> test.nestedId().equals(row.parentId())));

        RunResult strict = run("When I run playwright tests specs/flaky.spec.ts with 1 retries --fail-on-flaky-tests");
        assertEquals(Status.FAILED, strict.status(), strict.toString());
        assertTrue(steps(strict).getFirst().message().contains("flaky"), steps(strict).getFirst().message());
    }

    @Test
    void serialModeFirstFailsLaterSkippedFailsTheParent() throws Exception {
        config("specs");
        write("specs/serial.spec.ts", """
                import { test, expect } from '@playwright/test';
                test.describe.configure({ mode: 'serial' });
                test('first', async () => { expect(true).toBe(false); });
                test('second', async () => {});
                """);
        RunResult result = run("When I run playwright tests specs/serial.spec.ts");
        assertEquals(Status.FAILED, result.status(), result.toString());
        assertTrue(StoreNestedSteps.rows(project, null).stream()
                .anyMatch(row -> row.title().endsWith("› second") && row.status().equals("SKIPPED")));
    }

    @Test
    void aCrashOrABrokenConfigFailsWithErrorAndFix() throws Exception {
        write("playwright.config.ts", "export default { testDir: './specs' ;\n");
        write("specs/a.spec.ts", "import { test } from '@playwright/test';\ntest('a', async () => {});\n");
        RunResult broken = run("When I run playwright tests");
        assertEquals(Status.FAILED, broken.status(), broken.toString());
        String message = steps(broken).getFirst().message();
        assertTrue(message.contains("error:") && message.contains("fix:"), message);

        config("specs");
        write("specs/crash.spec.ts", """
                import { test } from '@playwright/test';
                test('crash', async () => { process.exit(3); });
                """);
        RunResult crash = run("When I run playwright tests specs/crash.spec.ts");
        assertEquals(Status.FAILED, crash.status(), crash.toString());
        String crashed = steps(crash).getFirst().message();
        assertTrue(crashed.contains("error:") && crashed.contains("fix:"), crashed);
    }

    @Test
    void missingPackagesOrNodeFailWithErrorAndFix() throws Exception {
        config("specs");
        write("specs/a.spec.ts", "import { test } from '@playwright/test';\ntest('a', async () => {});\n");
        Path empty = Files.createDirectories(project.resolve("no-packages"));
        System.setProperty(PwPackages.HOME_PROPERTY, empty.toString());
        RunResult missing = run("When I run playwright tests");
        assertEquals(Status.FAILED, missing.status(), missing.toString());
        String message = steps(missing).getFirst().message();
        assertTrue(message.contains("error: @playwright/test 1.65.1 is not packaged"), message);
        assertTrue(message.contains("fix:"), message);
        System.clearProperty(PwPackages.HOME_PROPERTY);

        System.setProperty(PwPackages.NODE_PROPERTY, project.resolve("no-node.exe").toString());
        RunResult noNode = run("When I run playwright tests");
        assertEquals(Status.FAILED, noNode.status(), noNode.toString());
        String nodeMessage = steps(noNode).getFirst().message();
        assertTrue(nodeMessage.contains("error: the Node inside the Playwright driver-bundle was not found"), nodeMessage);
        assertTrue(nodeMessage.contains("fix:"), nodeMessage);
    }

    @Test
    void aMissingBrowserFailsWithErrorAndFixAndDownloadsNothing() throws Exception {
        config("specs");
        write("specs/page.spec.ts", """
                import { test } from '@playwright/test';
                test('needs a browser', async ({ page }) => { await page.goto('about:blank'); });
                """);
        Path browsers = Files.createDirectories(project.resolve("empty-browsers"));
        PwOptions options = PwOptions.parse("specs/page.spec.ts");
        PwRunner.Result result = PwRunner.run(options, new PwRunner.Context(project, null, false, null, null,
                Map.of("PLAYWRIGHT_BROWSERS_PATH", browsers.toString())));
        assertEquals("FAILED", result.status());
        assertTrue(result.outcome().error().startsWith("error: Playwright needs a browser that is not installed"), result.outcome().toString());
        assertTrue(result.outcome().fix().contains("does not download browsers"), result.outcome().fix());
        try (Stream<Path> left = Files.list(browsers)) {
            assertEquals(0, left.count(), "nothing was downloaded");
        }
        assertTrue(result.command().stream().noneMatch(arg -> arg.contains("install")), result.command().toString());
    }

    @Test
    void outlineVariablesAndPhraseOptionsAreForwarded() throws Exception {
        config("specs");
        write("specs/vars.spec.ts", """
                import { test, expect } from '@pickleball/playwright';
                test('reads vars @smoke', async ({ pkbVars }) => {
                  expect(pkbVars.who).toBe('dan');
                  expect(pkbVars.count).toBe('2');
                });
                test('not tagged', async () => { throw new Error('grep should not select me'); });
                """);
        RunResult result = PickleballEngine.run("""
                Feature: vars
                  Scenario Outline: forwarded
                    When I run playwright tests specs/vars.spec.ts tagged @smoke with var who=<who> with var count=2
                    Examples:
                      | who |
                      | dan |
                """, EngineOptions.of().project(project));
        assertEquals(Status.PASSED, result.status(), result.toString());
    }

    @Test
    void aProjectWithTypeModuleResolvesTheShippedPackages() throws Exception {
        write("package.json", "{\"type\":\"module\"}\n");
        config("specs");
        write("specs/esm.spec.ts", """
                import { test, expect } from '@playwright/test';
                test('esm', async () => { expect(1).toBe(1); });
                """);
        RunResult result = run("When I run playwright tests");
        assertEquals(Status.PASSED, result.status(), result.toString());
    }

    @Test
    void standaloneWorkersComeFromPkbParallelAndAShardIsForwarded() throws Exception {
        config("specs");
        write("specs/w.spec.ts", "import { test } from '@playwright/test';\ntest('a', async () => {});\ntest('b', async () => {});\n");
        System.setProperty("pkb_parallel", "3");
        try {
            PwRunner.Result result = PwRunner.run(PwOptions.parse("specs/w.spec.ts shard 1/2 last failed"),
                    new PwRunner.Context(project, null, false, null, null, Map.of()));
            assertTrue(result.command().contains("--workers=3"), result.command().toString());
            assertTrue(result.command().contains("--shard=1/2"), result.command().toString());
            assertTrue(result.command().contains("--last-failed"), result.command().toString());
            assertTrue(result.notes().stream().anyMatch(note -> note.contains("pkb_parallel")), result.notes().toString());
            PwRunner.Result shared = PwRunner.run(PwOptions.parse("specs/w.spec.ts with 4 workers shard 1/2"),
                    new PwRunner.Context(project, "http://127.0.0.1:1", false, null, null, Map.of()));
            assertTrue(shared.command().contains("--workers=1"), shared.command().toString());
            assertTrue(shared.command().stream().noneMatch(arg -> arg.startsWith("--shard")), shared.command().toString());
        } finally {
            System.clearProperty("pkb_parallel");
        }
    }

    @Test
    void theProjectsOwnReportersStay() throws Exception {
        write("playwright.config.ts", """
                import { defineConfig } from '@playwright/test';
                export default defineConfig({ testDir: './specs', reporter: [['json', { outputFile: 'own-report.json' }]] });
                """);
        write("specs/r.spec.ts", "import { test } from '@playwright/test';\ntest('r', async () => {});\n");
        RunResult result = run("When I run playwright tests");
        assertEquals(Status.PASSED, result.status(), result.toString());
        assertTrue(Files.isRegularFile(project.resolve("own-report.json")), "the configured json reporter still ran");
    }

    private void config(String testDir) throws Exception {
        write("playwright.config.ts", """
                import { defineConfig } from '@playwright/test';
                export default defineConfig({ testDir: './%s', reporter: 'list', use: { trace: 'off' } });
                """.formatted(testDir));
    }

    private void write(String relative, String text) throws Exception {
        Path file = project.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    private RunResult run(String step) {
        return PickleballEngine.run("Feature: pw\n  Scenario: run\n    " + step + "\n", EngineOptions.of().project(project));
    }

    private static List<StepResult> steps(RunResult result) {
        assertFalse(result.scenarios().isEmpty(), result.toString());
        return result.scenarios().getFirst().steps();
    }
}
