package tools.dscode.store;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.dscode.engine.EngineCli;
import tools.dscode.engine.model.EngineFeature;
import tools.dscode.engine.source.StoreScenarioSource;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Playwright trees under {@code e2e/} and {@code tests/} hydrate enabled, and
 * {@code store enable feature|folder} toggles a spec without a Gherkin rewrite.
 * Every step goes through the same {@code store} CLI a consumer agent uses.
 */
class StoreEnableSpecTest {
    private static final String SPEC = """
            import { test, expect } from "@playwright/test";
            test("%s", async ({ page }) => {
              await page.goto("https://example.test/");
            });
            """;

    @TempDir
    Path project;

    @Test
    void specsUnderE2eAndTestsHydrateEnabledAndAreSelected() throws Exception {
        write("e2e/login.spec.ts", "logs in");
        write("tests/nested/cart.spec.js", "adds to cart");
        write("tests/helpers.ts", "export const x = 1;\n", true);
        write("e2e/node_modules/pkg/lib.spec.ts", "vendored");
        assertEquals(0, store("hydrate").code());

        assertEquals(1, enabled("e2e/login.spec.ts"));
        assertEquals(1, enabled("tests/nested/cart.spec.js"));
        assertEquals(-1, enabled("tests/helpers.ts"), "a non-spec file in a spec root is not picked up");
        assertEquals(-1, enabled("e2e/node_modules/pkg/lib.spec.ts"), "node_modules is skipped");

        List<String> names = scenarioNames(null);
        assertTrue(names.contains("logs in"), names.toString());
        assertTrue(names.contains("adds to cart"), names.toString());

        Cli dry = engine();
        assertFalse(dry.out().contains("skipped spec"), dry.out());
        assertFalse(dry.out().contains("run EMPTY"), dry.out());
        assertTrue(dry.out().contains("scenario ") && dry.out().contains("logs in"), dry.out());
    }

    @Test
    void folderWithOnlySpecsTogglesOffAndOn() throws Exception {
        write("e2e/checkout/pay.spec.ts", "pays");
        write("e2e/checkout/refund.spec.ts", "refunds");
        assertEquals(0, store("hydrate").code());

        Cli off = store("enable", "folder", "e2e/checkout", "--off");
        assertEquals(0, off.code(), off.out() + off.err());
        assertEquals(0, enabled("e2e/checkout/pay.spec.ts"));
        assertEquals(0, enabled("e2e/checkout/refund.spec.ts"));
        assertTrue(scenarioNames(null).isEmpty());
        assertEquals("import { test, expect }", Files.readString(project.resolve("e2e/checkout/pay.spec.ts")).substring(0, 23),
                "the spec bytes are not rewritten");

        // A second hydrate keeps the toggle.
        assertEquals(0, store("hydrate").code());
        assertEquals(0, enabled("e2e/checkout/pay.spec.ts"));

        Cli on = store("enable", "folder", "e2e/checkout", "--on");
        assertEquals(0, on.code(), on.out() + on.err());
        assertEquals(1, enabled("e2e/checkout/pay.spec.ts"));
        assertEquals(1, enabled("e2e/checkout/refund.spec.ts"));
        List<String> names = scenarioNames("e2e/checkout");
        assertTrue(names.contains("pays") && names.contains("refunds"), names.toString());
    }

    @Test
    void oneSpecThatStartedDisabledCanBeEnabled() throws Exception {
        write("playwright/smoke.spec.ts", "smokes");
        assertEquals(0, store("hydrate", "--path=playwright/smoke.spec.ts").code());
        assertEquals(0, enabled("playwright/smoke.spec.ts"), "outside every root, so it starts disabled");
        assertTrue(engine().out().contains("skipped spec enabled=0 playwright/smoke.spec.ts"));

        Cli on = store("enable", "feature", "playwright/smoke.spec.ts", "--on");
        assertEquals(0, on.code(), on.out() + on.err());
        assertEquals(1, enabled("playwright/smoke.spec.ts"));
        assertTrue(scenarioNames(null).contains("smokes"));

        Cli off = store("enable", "feature", "playwright/smoke.spec.ts", "--off");
        assertEquals(0, off.code(), off.out() + off.err());
        assertEquals(0, enabled("playwright/smoke.spec.ts"));
    }

    @Test
    void gherkinFolderEnableStillRewritesTheFeature() throws Exception {
        Path feature = project.resolve("features/area/one.feature");
        Files.createDirectories(feature.getParent());
        Files.writeString(feature, "Feature: one\n  Scenario: a\n    * ASSERT: \"a\" equals \"a\"\n", StandardCharsets.UTF_8);
        assertEquals(0, store("hydrate").code());
        Cli off = store("enable", "folder", "features/area", "--off");
        assertEquals(0, off.code(), off.out() + off.err());
        assertTrue(StoreQuery.file(project, "features/area/one.feature").text().contains("@pkb-ignore"));
        Cli on = store("enable", "folder", "features/area", "--on");
        assertEquals(0, on.code(), on.out() + on.err());
        assertFalse(StoreQuery.file(project, "features/area/one.feature").text().contains("@pkb-ignore"));
    }

    @Test
    void anEmptyFolderStillFails() throws Exception {
        Files.createDirectories(project.resolve("e2e/empty"));
        write("features/x.feature", "x");
        assertEquals(0, store("hydrate").code());
        Cli off = store("enable", "folder", "e2e/empty", "--off");
        assertEquals(1, off.code());
        assertTrue(off.err().contains("folder has no features or stored specs"), off.err());
    }

    private List<String> scenarioNames(String feature) {
        List<String> names = new java.util.ArrayList<>();
        for (EngineFeature loaded : new StoreScenarioSource(project, feature).load()) {
            loaded.scenarios().forEach(scenario -> names.add(scenario.name()));
        }
        return names;
    }

    private int enabled(String path) throws Exception {
        try (StoreDatabase database = StoreDatabase.open(project);
             var statement = database.connection().prepareStatement("SELECT enabled FROM files WHERE path = ?")) {
            statement.setString(1, path);
            try (var rows = statement.executeQuery()) {
                return rows.next() ? rows.getInt(1) : -1;
            }
        }
    }

    private void write(String relative, String name) throws Exception {
        write(relative, relative.endsWith(".feature")
                ? "Feature: " + name + "\n  Scenario: " + name + "\n    * ASSERT: \"a\" equals \"a\"\n"
                : SPEC.formatted(name), true);
    }

    private void write(String relative, String text, boolean raw) throws Exception {
        Path file = project.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    private record Cli(int code, String out, String err) {
    }

    private Cli store(String... args) {
        String[] full = new String[args.length + 2];
        full[0] = "store";
        System.arraycopy(args, 0, full, 1, args.length);
        full[full.length - 1] = "--project=" + project;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = StoreCli.execute(full, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Cli(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }

    /** engine run --store, the consumer path. Playwright steps fail without a browser; only selection is checked. */
    private Cli engine() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = EngineCli.execute(new String[]{"engine", "run", "--store", "--project=" + project},
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        return new Cli(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
    }
}
