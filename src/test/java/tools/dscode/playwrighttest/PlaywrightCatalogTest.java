package tools.dscode.playwrighttest;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import tools.dscode.store.StoreCli;
import tools.dscode.store.StoreHydrator;
import tools.dscode.store.StoreNestedSteps;
import tools.dscode.store.StorePlaywrightCatalog;
import tools.dscode.store.StoreQuery;
import tools.dscode.store.StoreScope;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Consumer-shaped: the catalog is what {@code playwright test --list} reports for the project's config. */
@Timeout(value = 240, unit = TimeUnit.SECONDS)
class PlaywrightCatalogTest {
    @TempDir
    Path project;

    @AfterEach
    void clear() {
        System.clearProperty("pkb_store_project");
        System.clearProperty(PwStep.PROJECT_PROPERTY);
        StoreScope.clear();
    }

    @Test
    void theConfigTestDirTestMatchProjectsAndGrepDecideTheCatalog() throws Exception {
        write("playwright.config.ts", """
                import { defineConfig } from '@playwright/test';
                export default defineConfig({
                  testDir: './checks',
                  testMatch: ['**/*.test.ts', '**/*.spec.mts', '**/*.spec.tsx'],
                  grep: /@keep|plain/,
                  projects: [{ name: 'alpha' }, { name: 'beta' }],
                });
                """);
        write("checks/math.test.ts", """
                import { test } from '@playwright/test';
                test.describe('math', () => {
                  test('adds @keep', async () => {});
                  test('dropped by config grep', async () => {});
                });
                """);
        write("checks/esm.spec.mts", "import { test } from '@playwright/test';\ntest('plain esm', async () => {});\n");
        write("checks/view.spec.tsx", "import { test } from '@playwright/test';\ntest('plain tsx', async () => {});\n");
        write("e2e/outside.spec.ts", "import { test } from '@playwright/test';\ntest('plain outside testDir', async () => {});\n");
        StoreHydrator.hydrate(project, StoreHydrator.Options.full());

        List<StoreQuery.ScenarioRow> before = StoreQuery.scenarios(project, null);
        assertFalse(before.stream().anyMatch(row -> row.path().startsWith("checks/")),
                "hydrate alone (the old spec ingest) does not find .test.ts in the config testDir: " + before);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = StoreCli.execute(new String[] {"store", "playwright", "list", "--refresh", "--project=" + project},
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        assertEquals(0, code, err.toString(StandardCharsets.UTF_8));
        String listed = out.toString(StandardCharsets.UTF_8);
        assertTrue(listed.contains("playwright tests 6"), listed);
        assertTrue(listed.contains("[alpha] › checks/math.test.ts:3:3 › math › adds @keep"), listed);
        assertTrue(listed.contains("[beta] › checks/math.test.ts:3:3 › math › adds @keep"), listed);
        assertTrue(listed.contains("checks/esm.spec.mts:2:1 › plain esm"), listed);
        assertTrue(listed.contains("checks/view.spec.tsx:2:1 › plain tsx"), listed);
        assertFalse(listed.contains("dropped by config grep"), listed);
        assertFalse(listed.contains("outside testDir"), listed);

        List<StoreQuery.ScenarioRow> after = StoreQuery.scenarios(project, "checks/math.test.ts");
        assertEquals(2, after.size(), after.toString());
        StoreQuery.ScenarioRow row = after.getFirst();
        assertEquals(StoreQuery.PLAYWRIGHT_TEST_KEYWORD, row.keyword());
        assertEquals("math › adds @keep", row.name());
        assertEquals(3, row.line());
        assertEquals("alpha", row.project());
        assertTrue(row.tags().contains("@keep"), row.tags());
        assertTrue(row.enabled());

        ByteArrayOutputStream json = new ByteArrayOutputStream();
        assertEquals(0, StoreCli.execute(new String[] {"store", "scenarios", "list", "--feature=checks/math.test.ts", "--json",
                "--project=" + project}, new PrintStream(json, true, StandardCharsets.UTF_8), System.err));
        String body = json.toString(StandardCharsets.UTF_8);
        assertTrue(body.contains("\"kind\":\"playwright-test\"") && body.contains("\"project\":\"alpha\""), body);

        assertEquals(0, StoreCli.execute(new String[] {"store", "playwright", "enable", row.testKey(), "--off", "--project=" + project},
                System.out, System.err));
        PwCatalog.refresh(project, List.of());
        List<StorePlaywrightCatalog.Entry> refreshed = StorePlaywrightCatalog.entries(project, "checks/math.test.ts");
        assertEquals(2, refreshed.size());
        assertFalse(refreshed.stream().filter(entry -> entry.project().equals("alpha")).findFirst().orElseThrow().enabled(),
                "the enabled flag survives a refresh");
        assertTrue(refreshed.stream().filter(entry -> entry.project().equals("beta")).findFirst().orElseThrow().enabled());
    }

    @Test
    void putSavesSpecBytesAsTheyAreAndRefreshesTheCatalogAndRunUsesIt() throws Exception {
        write("playwright.config.ts", "import { defineConfig } from '@playwright/test';\nexport default defineConfig({ testDir: './e2e' });\n");
        write("e2e/cart.spec.ts", "import { test } from '@playwright/test';\ntest('one', async () => {});\n");
        StoreHydrator.hydrate(project, StoreHydrator.Options.full());
        PwCatalog.refresh(project, List.of());
        assertEquals(1, StorePlaywrightCatalog.entries(project, null).size());

        String edited = "import { test, expect } from '@playwright/test';\r\n"
                + "test('one', async () => {});\r\n"
                + "test.only('two', async () => { expect(2).toBe(2); });\r\n";
        Path local = project.resolve("edited.txt");
        Files.writeString(local, edited, StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int code = StoreCli.execute(new String[] {"store", "playwright", "put", "e2e/cart.spec.ts", "--file=" + local, "--project=" + project},
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8));
        assertEquals(0, code, err.toString(StandardCharsets.UTF_8));
        assertArrayEquals(edited.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(project.resolve("e2e/cart.spec.ts")),
                "test.only and CRLF are saved byte for byte");
        assertTrue(out.toString(StandardCharsets.UTF_8).contains("playwright catalog refreshed tests="), out.toString(StandardCharsets.UTF_8));
        List<StorePlaywrightCatalog.Entry> entries = StorePlaywrightCatalog.entries(project, null);
        assertTrue(entries.stream().anyMatch(entry -> entry.title().equals("two")), entries.toString());

        ByteArrayOutputStream shown = new ByteArrayOutputStream();
        assertEquals(0, StoreCli.execute(new String[] {"store", "playwright", "show", "e2e/cart.spec.ts", "--project=" + project},
                new PrintStream(shown, true, StandardCharsets.UTF_8), System.err));
        assertEquals(edited, shown.toString(StandardCharsets.UTF_8));

        ByteArrayOutputStream refused = new ByteArrayOutputStream();
        assertEquals(1, StoreCli.execute(new String[] {"store", "playwright", "put", "features/a.feature", "--text=x", "--project=" + project},
                System.out, new PrintStream(refused, true, StandardCharsets.UTF_8)));
        assertTrue(refused.toString(StandardCharsets.UTF_8).contains("fix: use store feature put"), refused.toString(StandardCharsets.UTF_8));

        System.setProperty("pkb_store_project", project.toString());
        System.setProperty(PwStep.PROJECT_PROPERTY, project.toString());
        String key = entries.stream().filter(entry -> entry.title().equals("two")).findFirst().orElseThrow().key();
        ByteArrayOutputStream ran = new ByteArrayOutputStream();
        ByteArrayOutputStream ranErr = new ByteArrayOutputStream();
        int runCode = StoreCli.execute(new String[] {"store", "playwright", "run", "--key=" + key, "--project=" + project},
                new PrintStream(ran, true, StandardCharsets.UTF_8), new PrintStream(ranErr, true, StandardCharsets.UTF_8));
        String text = ran.toString(StandardCharsets.UTF_8);
        assertEquals(0, runCode, text + ranErr.toString(StandardCharsets.UTF_8));
        assertTrue(text.contains("step PASSED I run playwright tests e2e/cart.spec.ts at line 3"), text);
        String rows = StoreNestedSteps.rows(project, null).stream().map(StoreNestedSteps.Row::title).collect(Collectors.joining("\n"));
        assertTrue(rows.contains("e2e/cart.spec.ts:3:6 › two"), rows);
    }

    @Test
    void showWritesTheSpecBytesWhateverTheOutputCharsetIs() throws Exception {
        String source = "// caf\u00e9 \u540d\u524d\n";
        write("e2e/words.spec.ts", source);
        ByteArrayOutputStream shown = new ByteArrayOutputStream();
        assertEquals(0, StoreCli.execute(new String[] {"store", "playwright", "show", "e2e/words.spec.ts", "--project=" + project},
                new PrintStream(shown, true, java.nio.charset.Charset.forName("windows-1252")), System.err));
        assertArrayEquals(source.getBytes(StandardCharsets.UTF_8), shown.toByteArray());
    }

    @Test
    void putRefusesEveryPathThatIsNotASpecFileAndWritesNothing() throws Exception {
        write("src/main/java/App.java", "class App {}\n");
        write("playwright.config.ts", "export default {};\n");
        for (String path : List.of("src/main/java/App.java", "README.md", "package.json", "playwright.config.ts",
                "e2e/helper.ts", "e2e/cart.spec.ts.bak", "e2e/cart.spec.java", "notes.spec.md", ".env",
                "node_modules/pkg/inside.spec.js", "e2e/../src/main/java/App.java", "../outside.spec.ts")) {
            Path target = project.resolve(path).normalize();
            byte[] before = Files.isRegularFile(target) ? Files.readAllBytes(target) : null;
            ByteArrayOutputStream err = new ByteArrayOutputStream();
            int code = StoreCli.execute(new String[] {"store", "playwright", "put", path, "--text=overwritten", "--project=" + project},
                    System.out, new PrintStream(err, true, StandardCharsets.UTF_8));
            String message = err.toString(StandardCharsets.UTF_8);
            assertEquals(1, code, path + " " + message);
            assertTrue(message.contains("error:") && message.contains("fix:"), path + " " + message);
            if (before == null) assertFalse(Files.exists(target), path + " was written");
            else assertArrayEquals(before, Files.readAllBytes(target), path + " was changed");
        }
        // Without a config, put does not refresh the catalog, so this half checks only which names are accepted.
        Files.delete(project.resolve("playwright.config.ts"));
        for (String path : List.of("e2e/a.spec.ts", "e2e/b.test.js", "e2e/c.spec.mts", "e2e/d.test.cjs", "e2e/e.spec.tsx",
                "e2e/f.test.jsx", "e2e/g.spec.cts", "e2e/h.spec.mjs")) {
            assertEquals(0, StoreCli.execute(new String[] {"store", "playwright", "put", path, "--text=// spec", "--project=" + project},
                    System.out, System.err), path);
            assertEquals("// spec", Files.readString(project.resolve(path), StandardCharsets.UTF_8), path);
        }
    }

    @Test
    void putAcceptsACataloguedFileOfACustomTestMatch() throws Exception {
        write("playwright.config.ts", "import { defineConfig } from '@playwright/test';\n"
                + "export default defineConfig({ testDir: './e2e', testMatch: '**/*.e2e.ts' });\n");
        write("e2e/cart.e2e.ts", "import { test } from '@playwright/test';\ntest('one', async () => {});\n");
        write("e2e/helper.ts", "export const value = 1;\n");
        PwCatalog.refresh(project, List.of());
        String edited = "import { test } from '@playwright/test';\ntest('renamed', async () => {});\n";
        assertEquals(0, StoreCli.execute(new String[] {"store", "playwright", "put", "e2e/cart.e2e.ts", "--text=" + edited,
                "--project=" + project}, System.out, System.err));
        assertEquals(edited, Files.readString(project.resolve("e2e/cart.e2e.ts"), StandardCharsets.UTF_8));
        assertEquals(1, StoreCli.execute(new String[] {"store", "playwright", "put", "e2e/helper.ts", "--text=x",
                "--project=" + project}, System.out, System.err));
        assertEquals("export const value = 1;\n", Files.readString(project.resolve("e2e/helper.ts"), StandardCharsets.UTF_8));
    }

    private void write(String relative, String text) throws Exception {
        Path file = project.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }
}
