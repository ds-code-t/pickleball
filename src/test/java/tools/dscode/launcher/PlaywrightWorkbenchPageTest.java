package tools.dscode.launcher;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import tools.dscode.playwrighttest.PwCatalog;
import tools.dscode.store.StoreHydrator;
import tools.dscode.store.StoreScope;
import tools.dscode.store.sql.SqlConnections;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The launched Workbench window: the served page in a real Chrome, its real bridge, the real store CLI, and the
 * real Playwright Test {@code --list} and run. The page lists and filters catalogued tests, saves spec bytes,
 * refreshes the catalog, and runs a test.
 */
@Timeout(value = 300, unit = TimeUnit.SECONDS)
class PlaywrightWorkbenchPageTest {
    private static final String ROWS = "Array.from(document.querySelectorAll('#scenario-list button:not(.pw-run)'))"
            + ".map(function(b){return b.textContent;}).join('|')";
    private static final String OUTPUT = "document.getElementById('pw-output').textContent";

    @TempDir
    Path project;

    @AfterEach
    void release() {
        StoreScope.clear();
        System.clearProperty("pkb_journal");
        SqlConnections.closeProject(project);
    }

    @Test
    void thePageListsFiltersEditsAndRunsCataloguedPlaywrightTests() throws Exception {
        System.setProperty("pkb_journal", "off");
        write("playwright.config.ts", """
                import { defineConfig } from '@playwright/test';
                export default defineConfig({ testDir: './e2e', projects: [{ name: 'alpha' }, { name: 'beta' }] });
                """);
        write("e2e/cart.spec.ts", "import { test } from '@playwright/test';\ntest('cart total', async () => {});\n");
        // A byte order mark and mixed line endings must survive an unedited save.
        String mixed = "﻿import { test } from '@playwright/test';\r\ntest('login works', async () => {});\n";
        write("e2e/login.spec.ts", mixed);
        StoreHydrator.hydrate(project, StoreHydrator.Options.full());
        PwCatalog.refresh(project, List.of());

        try (SpineR6PageLive page = SpineR6PageLive.open(project)) {
            page.awaitContains(ROWS, "cart total");
            page.awaitContains(ROWS, "login works");

            page.setValue("filter-name", "cart");
            await(page, ROWS, rows -> rows.contains("[alpha] e2e/cart.spec.ts:2") && rows.contains("[beta] e2e/cart.spec.ts:2")
                    && !rows.contains("login works"));
            page.setValue("filter-project", "beta");
            await(page, ROWS, rows -> rows.contains("[beta]") && !rows.contains("[alpha]"));
            page.setValue("filter-name", "");
            page.setValue("filter-file", "login");
            await(page, ROWS, rows -> rows.contains("login works") && !rows.contains("cart total"));
            page.setValue("filter-file", "");
            page.setValue("filter-project", "");

            page.setValue("spec-path", "e2e/login.spec.ts");
            page.click("open-spec");
            page.awaitContains(OUTPUT, "opened e2e/login.spec.ts");
            page.click("save-spec");
            await(page, OUTPUT, text -> text.contains("playwright catalog refreshed tests=4"));
            assertArrayEquals(mixed.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(project.resolve("e2e/login.spec.ts")),
                    "an unedited save writes the same bytes");

            // Clicking a catalog row opens that spec's bytes in the editor.
            page.setValue("filter-name", "cart total");
            page.setValue("filter-project", "alpha");
            tag(page, "#scenario-list button:not(.pw-run)", "first-row");
            page.click("first-row");
            page.awaitContains(OUTPUT, "opened e2e/cart.spec.ts");
            assertEquals("e2e/cart.spec.ts", page.eval("document.getElementById('spec-path').value"));
            page.setValue("filter-name", "");
            page.setValue("filter-project", "");

            String edited = "import { test, expect } from '@playwright/test';\n"
                    + "test('cart total', async () => {});\n"
                    + "test.only('cart discount', async () => { expect(2).toBe(2); });\n";
            page.eval("definitionEditor.setValue(" + js(edited) + ")");
            String shown = page.eval("definitionEditor.getValue()");
            page.click("save-spec");
            await(page, ROWS, rows -> rows.contains("cart discount"));
            assertEquals(shown, Files.readString(project.resolve("e2e/cart.spec.ts"), StandardCharsets.UTF_8),
                    "the editor text is the file, test.only included");
            assertEquals(edited, shown.replace("\r\n", "\n"));

            page.setValue("filter-name", "cart discount");
            page.setValue("filter-project", "beta");
            await(page, ROWS, rows -> rows.contains("cart discount") && !rows.contains("[alpha]"));
            tag(page, "#scenario-list button.pw-run", "first-run");
            page.click("first-run");
            await(page, OUTPUT, text -> text.contains("scenario "));
            String output = page.eval(OUTPUT);
            assertEquals(true, output.contains("scenario PASSED") && output.contains("in project beta"), output);

            // While another holder has the ui lease, the window may still read but not run or save.
            SpineR6PageLive.Capture taken = SpineR6PageLive.verb(project, page.session, "lease", "take", "--target=ui",
                    "--agent=agent-2");
            assertEquals(0, taken.code(), taken.out() + taken.err());
            page.click("first-run");
            await(page, OUTPUT, text -> text.contains("error:") && text.contains("lease"));
            page.click("pw-refresh");
            await(page, OUTPUT, text -> text.contains("error:") && text.contains("lease"));
            page.setValue("filter-name", "");
            page.setValue("filter-project", "");
            page.setValue("spec-path", "e2e/login.spec.ts");
            page.click("open-spec");
            page.awaitContains(OUTPUT, "opened e2e/login.spec.ts");
            page.eval("definitionEditor.setValue('// replaced')");
            page.click("save-spec");
            await(page, OUTPUT, text -> text.contains("error:") && text.contains("lease"));
            assertArrayEquals(mixed.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(project.resolve("e2e/login.spec.ts")),
                    "a refused save writes nothing");
        }
    }

    private static void tag(SpineR6PageLive page, String selector, String id) throws Exception {
        page.eval("document.querySelector(" + js(selector) + ").id=" + js(id));
    }

    private static String js(String text) throws Exception {
        return new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(text);
    }

    private static void await(SpineR6PageLive page, String expression, java.util.function.Predicate<String> wanted)
            throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        String last = "";
        while (System.nanoTime() < deadline) {
            last = page.eval(expression);
            if (wanted.test(last)) return;
            Thread.sleep(200);
        }
        throw new AssertionError(expression + " stayed " + last);
    }

    private void write(String relative, String text) throws Exception {
        Path file = project.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }
}
