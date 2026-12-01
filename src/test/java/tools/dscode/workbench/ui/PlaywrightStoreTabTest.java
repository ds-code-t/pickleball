package tools.dscode.workbench.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import tools.dscode.workbench.store.StoreCliForwarder;

import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Container;
import java.io.File;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.jar.Attributes;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Store tab as it ships: every button goes through {@link StoreCliForwarder}, which starts a child
 * {@code java -cp} Store CLI, and that CLI runs the real Playwright Test {@code --list} and run.
 */
@Timeout(value = 300, unit = TimeUnit.SECONDS)
class PlaywrightStoreTabTest {
    static {
        System.setProperty("java.awt.headless", "true");
    }

    @TempDir
    Path project;

    @TempDir
    Path launch;

    @Test
    void theStoreTabListsFiltersEditsAndRunsCataloguedPlaywrightTests() throws Exception {
        write("playwright.config.ts", """
                import { defineConfig } from '@playwright/test';
                export default defineConfig({ testDir: './e2e', projects: [{ name: 'alpha' }, { name: 'beta' }] });
                """);
        // Non-ASCII text and CRLF must come back from the child process unchanged.
        String cart = "import { test } from '@playwright/test';\r\ntest('café total 名前', async () => {});\r\n";
        write("e2e/cart.spec.ts", cart);
        write("e2e/login.spec.ts", "import { test } from '@playwright/test';\ntest('login works', async () => {});\n");
        Path jar = pathingJar(launch.resolve("test-classpath.jar"));
        // The launched window creates the default spine session; the Store CLI requires one.
        tools.dscode.common.agentcontrol.SpineSession.ensure(project);

        List<StoreCliForwarder.Result> results = new ArrayList<>();
        StorePanel[] holder = new StorePanel[1];
        SwingUtilities.invokeAndWait(() -> holder[0] = new StorePanel(() -> project, (root, args) -> {
            StoreCliForwarder.Result result = StoreCliForwarder.run(root, args, jar);
            synchronized (results) {
                results.add(result);
            }
            return result;
        }));
        StorePanel panel = holder[0];
        JList<?> list = first(panel, JList.class);
        JComboBox<?> view = first(panel, JComboBox.class);
        JTextArea editor = walk(panel).stream().filter(c -> c instanceof JTextArea area && area.isEditable())
                .map(JTextArea.class::cast).findFirst().orElseThrow();
        JTextField file = fieldAfter(panel, "Feature");
        JTextField name = fieldAfter(panel, "Test name");
        JTextField projectName = fieldAfter(panel, "Test project");
        Supplier<String> rows = () -> {
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < list.getModel().getSize(); i++) text.append(list.getModel().getElementAt(i)).append('\n');
            return text.toString();
        };

        ui(() -> view.setSelectedItem("Playwright"));
        press(panel, "Refresh tests");
        await(rows, text -> count(text, "e2e/") == 4, results);

        ui(() -> name.setText("login"));
        press(panel, "Refresh");
        await(rows, text -> count(text, "e2e/") == 2 && !text.contains("cart"), results);
        ui(() -> {
            name.setText("");
            file.setText("e2e/cart.spec.ts");
            projectName.setText("beta");
        });
        press(panel, "Refresh");
        await(rows, text -> count(text, "e2e/") == 1 && text.contains("e2e/cart.spec.ts:2  [beta]")
                && text.contains("café total 名前"), results);

        ui(() -> list.setSelectedIndex(0));
        press(panel, "Load");
        await(editor::getText, cart::equals, results);

        String edited = cart + "test.only('discount', async () => {});\r\n";
        ui(() -> {
            projectName.setText("");
            editor.setText(edited);
        });
        press(panel, "Save spec");
        // The catalog refreshed after the save and lists the new test in each project beside the old one.
        await(rows, text -> count(text, "e2e/") == 4 && text.contains("e2e/cart.spec.ts:3  [beta]  discount"), results);
        assertArrayEquals(edited.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(project.resolve("e2e/cart.spec.ts")));

        ui(() -> list.setSelectedIndex(3));
        press(panel, "Run");
        await(rows, text -> text.contains("scenario PASSED"), results);
        assertTrue(rows.get().contains("in project beta"), rows.get());
        synchronized (results) {
            StoreCliForwarder.Result run = results.getLast();
            assertEquals(0, run.exit(), run.out() + run.err());
            assertTrue(run.command().contains("playwright") && run.command().contains("run"), run.command().toString());
        }
    }

    /** One jar whose manifest names this test JVM's classpath, so the child command stays short on Windows. */
    private static Path pathingJar(Path jar) throws Exception {
        StringBuilder classpath = new StringBuilder();
        for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
            Path path = Path.of(entry).toAbsolutePath();
            if (Files.exists(path)) classpath.append(path.toUri().toASCIIString()).append(' ');
        }
        Manifest manifest = new Manifest();
        manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().put(Attributes.Name.CLASS_PATH, classpath.toString().trim());
        try (OutputStream out = Files.newOutputStream(jar); JarOutputStream ignored = new JarOutputStream(out, manifest)) {
            // The manifest is the whole jar.
        }
        return jar;
    }

    private static void ui(Runnable action) throws Exception {
        SwingUtilities.invokeAndWait(action);
    }

    private static void press(Container panel, String title) throws Exception {
        JButton button = walk(panel).stream().filter(c -> c instanceof JButton b && title.equals(b.getText()))
                .map(JButton.class::cast).findFirst().orElseThrow(() -> new AssertionError("missing button " + title));
        ui(button::doClick);
    }

    private static void await(Supplier<String> read, Predicate<String> wanted, List<StoreCliForwarder.Result> results)
            throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
        String[] last = {""};
        while (System.nanoTime() < deadline) {
            ui(() -> last[0] = read.get());
            if (wanted.test(last[0])) return;
            Thread.sleep(100);
        }
        String forwarded;
        synchronized (results) {
            forwarded = results.isEmpty() ? "nothing forwarded" : results.getLast().out() + results.getLast().err();
        }
        throw new AssertionError("saw: " + last[0] + "\nlast CLI result: " + forwarded);
    }

    private static int count(String text, String needle) {
        return (text.length() - text.replace(needle, "").length()) / needle.length();
    }

    private static <T> T first(Container root, Class<T> type) {
        return walk(root).stream().filter(type::isInstance).map(type::cast).findFirst().orElseThrow();
    }

    private static JTextField fieldAfter(Container root, String title) {
        List<Component> components = walk(root);
        for (int i = 0; i < components.size() - 1; i++) {
            if (components.get(i) instanceof JLabel label && title.equals(label.getText())
                    && components.get(i + 1) instanceof JTextField field) {
                return field;
            }
        }
        throw new AssertionError("missing field after " + title);
    }

    private static List<Component> walk(Container root) {
        List<Component> found = new ArrayList<>();
        for (Component child : root.getComponents()) {
            found.add(child);
            if (child instanceof Container container) found.addAll(walk(container));
        }
        return found;
    }

    private void write(String relative, String text) throws Exception {
        Path target = project.resolve(relative);
        Files.createDirectories(target.getParent());
        Files.writeString(target, text, StandardCharsets.UTF_8);
    }
}
