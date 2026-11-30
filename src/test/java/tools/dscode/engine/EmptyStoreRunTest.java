package tools.dscode.engine;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.dscode.engine.model.RunResult;
import tools.dscode.engine.model.ScenarioResult;
import tools.dscode.store.StoreHydrator;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code engine run --store} is the path a consumer agent uses. An empty
 * selection is EMPTY and a non-zero exit, and a stored spec that was skipped
 * because it has {@code enabled=0} is named.
 */
class EmptyStoreRunTest {
    private static final String SPEC = """
            import { test, expect } from "@playwright/test";
            test("opens", async ({ page }) => {
              await page.goto("https://example.test/");
            });
            """;

    @TempDir
    Path project;

    private record Cli(int code, String out, String err) {
    }

    private Cli run(String... extra) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        String[] args = new String[3 + extra.length];
        args[0] = "engine";
        args[1] = "run";
        args[2] = "--project=" + project;
        System.arraycopy(extra, 0, args, 3, extra.length);
        int code = EngineCli.execute(args, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Cli(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    @Test
    void aStoreWithNoScenariosIsEmptyAndExitsNonZero() throws Exception {
        Files.createDirectories(project.resolve("src/test/resources/features"));
        Files.writeString(project.resolve("README.md"), "nothing to run\n", StandardCharsets.UTF_8);
        StoreHydrator.hydrate(project, StoreHydrator.Options.full());

        Cli cli = run("--store");
        assertNotEquals(0, cli.code(), cli.out() + cli.err());
        assertTrue(cli.out().contains("run EMPTY scenarios=0"), cli.out());
        assertFalse(cli.out().contains("PASSED"), cli.out());
        assertTrue(cli.err().contains("error: no executable scenarios"), cli.err());
        assertFalse(cli.out().contains("skipped specs"), cli.out());
    }

    @Test
    void onlyDisabledSpecsAreEmptyAndNamed() throws Exception {
        Path spec = project.resolve("playwright-other/checkout.spec.ts");
        Files.createDirectories(spec.getParent());
        Files.writeString(spec, SPEC, StandardCharsets.UTF_8);
        // Outside every feature and spec root, so hydrate stores it with enabled=0.
        StoreHydrator.hydrate(project, new StoreHydrator.Options(List.of("playwright-other/checkout.spec.ts"), false, false));

        Cli cli = run("--store");
        assertNotEquals(0, cli.code(), cli.out() + cli.err());
        assertTrue(cli.out().contains("run EMPTY scenarios=0"), cli.out());
        assertTrue(cli.out().contains("skipped specs enabled=0 count=1"), cli.out());
        assertTrue(cli.out().contains("skipped spec enabled=0 playwright-other/checkout.spec.ts"), cli.out());
        assertTrue(cli.err().contains("fix: store enable feature playwright-other/checkout.spec.ts --on"), cli.err());
    }

    @Test
    void aRunThatExecutedAndPassedStaysPassed() throws Exception {
        Path feature = project.resolve("src/test/resources/features/ok.feature");
        Files.createDirectories(feature.getParent());
        Files.writeString(feature, """
                Feature: ok
                  Scenario: passes
                    * ASSERT: "a" equals "a"
                """, StandardCharsets.UTF_8);
        StoreHydrator.hydrate(project, StoreHydrator.Options.full());

        Cli cli = run("--store");
        assertEquals(0, cli.code(), cli.out() + cli.err());
        assertTrue(cli.out().contains("scenario PASSED passes"), cli.out());
        assertFalse(cli.out().contains("EMPTY"), cli.out());
    }

    @Test
    void runResultOfNoScenariosIsEmptyAndNotOk() {
        RunResult empty = RunResult.of(List.<ScenarioResult>of());
        assertEquals("EMPTY", empty.status().name());
        assertFalse(empty.status().isOk());
    }
}
