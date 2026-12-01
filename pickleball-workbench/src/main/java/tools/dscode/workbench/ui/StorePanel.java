package tools.dscode.workbench.ui;

import tools.dscode.workbench.store.StoreBrowser;
import tools.dscode.workbench.store.StoreCliForwarder;

import javax.swing.DefaultListModel;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.SwingWorker;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Supplier;

/**
 * Store browse and edit tab. Every button shells out through {@link StoreCliForwarder}.
 */
final class StorePanel extends JPanel {
    @FunctionalInterface
    interface Forwarder {
        StoreCliForwarder.Result run(Path root, List<String> args);
    }

    private final Supplier<Path> project;
    private final Forwarder forwarder;
    private final JComboBox<String> view = new JComboBox<>(new String[] {
            "Files", "Features", "Scenarios", "Steps", "Entities", "History", "Playwright"
    });
    private final JTextField testName = new JTextField(10);
    private final JTextField testProject = new JTextField(8);
    private final JButton saveSpec = WorkbenchTheme.flatButton("Save spec",
            "store playwright put of the editor text, then the catalog refreshes");
    private final JButton refreshTests = WorkbenchTheme.flatButton("Refresh tests", "store playwright refresh");
    private List<StoreBrowser.PlaywrightRow> tests = List.of();
    private String openedSpec = "";
    private final JComboBox<String> sandbox = new JComboBox<>(new String[] {"main"});
    private final JTextField sandboxName = new JTextField(12);
    private final JTextField featurePath = new JTextField(28);
    private final JTextField scenario = new JTextField(12);
    private final JTextField entityType = new JTextField(10);
    private final JTextField entityId = new JTextField(10);
    private final JTextField entityVersion = new JTextField(4);
    private final DefaultListModel<String> rows = new DefaultListModel<>();
    private final JList<String> list = new JList<>(rows);
    private final JTextArea editor = new JTextArea();
    private final JTextArea conflicts = new JTextArea(4, 20);
    private final JLabel status = new JLabel("Store");
    private final JButton refresh = WorkbenchTheme.flatButton("Refresh", "Read this view from the Store CLI");
    private final JButton sandboxes = WorkbenchTheme.flatButton("Sandboxes", "store sandbox list");
    private final JButton createSandbox = WorkbenchTheme.flatButton("Create sandbox", "store sandbox create");
    private final JButton dropSandbox = WorkbenchTheme.flatButton("Drop sandbox", "store sandbox drop");
    private final JButton mergeSandbox = WorkbenchTheme.flatButton("Merge sandbox", "store sandbox merge");
    private final JButton changes = WorkbenchTheme.flatButton("Changes", "store changes");
    private final JButton load = WorkbenchTheme.flatButton("Load", "Show the feature text or entity");
    private final JButton saveFeature = WorkbenchTheme.accentButton("Save feature", "store feature put of the editor text");
    private final JButton saveEntity = WorkbenchTheme.flatButton("Save entity", "store entity put of the editor text");

    StorePanel(Supplier<Path> project) {
        this(project, StoreCliForwarder::run);
    }

    StorePanel(Supplier<Path> project, Forwarder forwarder) {
        super(new BorderLayout(8, 8));
        this.project = project;
        this.forwarder = forwarder;
        editor.setLineWrap(false);
        conflicts.setEditable(false);
        JPanel north = new JPanel(new FlowLayout(FlowLayout.LEFT));
        north.add(button("Status", "store status", () -> run(StoreBrowser.status(), false)));
        north.add(button("Hydrate", "store hydrate", () -> run(StoreBrowser.hydrate(false), false)));
        north.add(button("Extract", "store extract", () -> run(StoreBrowser.extract(false), false)));
        north.add(button("Conflicts", "store conflicts", () -> run(StoreBrowser.conflicts(), true)));
        north.add(button("Run", "store run; in the Playwright view, store playwright run", this::runSelection));
        north.add(view);
        north.add(new JLabel("Sandbox"));
        north.add(sandbox);
        north.add(new JLabel("Name"));
        north.add(sandboxName);
        north.add(sandboxes);
        north.add(createSandbox);
        north.add(dropSandbox);
        north.add(mergeSandbox);
        north.add(changes);
        sandboxes.addActionListener(event -> run(StoreBrowser.sandboxList(), false));
        createSandbox.addActionListener(event -> {
            String name = sandboxName.getText().trim();
            if (name.isEmpty()) {
                status.setText("Sandbox name is required");
                return;
            }
            run(StoreBrowser.sandboxCreate(name), false);
        });
        dropSandbox.addActionListener(event -> {
            String name = sandboxName.getText().trim();
            if (name.isEmpty() || "main".equals(name)) {
                status.setText("Name a sandbox to drop");
                return;
            }
            run(StoreBrowser.sandboxDrop(name), false);
        });
        mergeSandbox.addActionListener(event -> {
            String name = sandboxName.getText().trim();
            if (name.isEmpty() || "main".equals(name)) {
                Object selected = sandbox.getSelectedItem();
                name = selected == null ? "" : String.valueOf(selected).trim();
            }
            if (name.isEmpty() || "main".equals(name)) {
                status.setText("Name a sandbox to merge");
                return;
            }
            run(StoreBrowser.sandboxMerge(name), false);
        });
        changes.addActionListener(event -> run(StoreBrowser.changes(), false));
        north.add(new JLabel("Feature"));
        north.add(featurePath);
        north.add(new JLabel("Scenario"));
        north.add(scenario);
        north.add(refresh);
        refresh.addActionListener(event -> refreshView());
        north.add(new JLabel("Test name"));
        north.add(testName);
        north.add(new JLabel("Test project"));
        north.add(testProject);
        north.add(refreshTests);
        refreshTests.addActionListener(event -> run(StoreBrowser.playwrightRefresh(), false, result -> {
            if (result.exit() == 0) listTests();
        }));
        JPanel editorBar = new JPanel(new FlowLayout(FlowLayout.LEFT));
        editorBar.add(new JLabel("Entity"));
        editorBar.add(entityType);
        editorBar.add(entityId);
        editorBar.add(new JLabel("version"));
        editorBar.add(entityVersion);
        editorBar.add(load);
        editorBar.add(saveFeature);
        editorBar.add(saveEntity);
        editorBar.add(saveSpec);
        saveSpec.addActionListener(event -> saveSpec());
        load.addActionListener(event -> loadEditor());
        saveFeature.addActionListener(event -> saveFeature());
        saveEntity.addActionListener(event -> saveEntity());
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, new JScrollPane(list), new JScrollPane(editor));
        split.setResizeWeight(0.45);
        add(north, BorderLayout.NORTH);
        add(split, BorderLayout.CENTER);
        JPanel south = new JPanel(new BorderLayout());
        south.add(editorBar, BorderLayout.NORTH);
        south.add(new JScrollPane(conflicts), BorderLayout.CENTER);
        south.add(status, BorderLayout.SOUTH);
        add(south, BorderLayout.SOUTH);
    }

    private boolean playwrightView() {
        return "Playwright".equals(view.getSelectedItem());
    }

    private void listTests() {
        run(StoreBrowser.playwrightList(testName.getText(), featurePath.getText(), testProject.getText()), false,
                result -> {
                    if (result.exit() != 0) return;
                    tests = StoreBrowser.playwrightRows(result.out());
                    rows.clear();
                    for (StoreBrowser.PlaywrightRow test : tests) rows.addElement(test.label());
                    if (tests.isEmpty()) rows.addElement("Playwright tests: none (Refresh tests reads playwright --list)");
                });
    }

    private StoreBrowser.PlaywrightRow selectedTest() {
        int index = list.getSelectedIndex();
        return index >= 0 && index < tests.size() ? tests.get(index) : null;
    }

    private void runSelection() {
        if (!playwrightView()) {
            run(StoreBrowser.run(false), false);
            return;
        }
        StoreBrowser.PlaywrightRow test = selectedTest();
        if (test == null && !testName.getText().isBlank()) {
            status.setText("Select a test to run, or clear Test name");
            return;
        }
        run(StoreBrowser.playwrightRun(test == null ? "" : test.key(), featurePath.getText(), testProject.getText()), false);
    }

    private void loadSpec() {
        StoreBrowser.PlaywrightRow test = selectedTest();
        String path = test != null ? test.path() : featurePath.getText().trim();
        if (path.isEmpty()) {
            status.setText("Select a test, or enter a spec path in Feature");
            return;
        }
        openedSpec = "";
        run(StoreBrowser.playwrightShow(path), false, result -> {
            if (result.exit() != 0) return;
            openedSpec = path;
            editor.setEditable(true);
            editor.setText(result.out());
            status.setText("opened " + path);
        });
    }

    private void saveSpec() {
        String path = openedSpec;
        if (path.isEmpty()) {
            status.setText("Load a spec in the Playwright view before saving it");
            return;
        }
        try {
            Path file = Files.createTempFile("store-spec", ".txt");
            Files.writeString(file, editor.getText(), StandardCharsets.UTF_8);
            // put writes these bytes to the spec as they are, then refreshes the --list catalog.
            run(StoreBrowser.playwrightPut(path, file), false, result -> {
                if (result.exit() == 0 && playwrightView()) listTests();
            });
        } catch (Exception failure) {
            status.setText("error: " + failure.getMessage());
        }
    }

    private void refreshView() {
        if (playwrightView()) {
            listTests();
            return;
        }
        String selected = String.valueOf(view.getSelectedItem());
        List<String> args = switch (selected) {
            case "Features" -> StoreBrowser.features();
            case "Scenarios" -> StoreBrowser.scenarios(featurePath.getText());
            case "Steps" -> StoreBrowser.steps(featurePath.getText(), scenario.getText());
            case "Entities" -> StoreBrowser.entities();
            case "History" -> StoreBrowser.history();
            default -> StoreBrowser.files();
        };
        run(args, false);
    }

    private void loadEditor() {
        if (playwrightView()) {
            loadSpec();
            return;
        }
        openedSpec = "";
        String type = entityType.getText().trim();
        String id = entityId.getText().trim();
        if (!type.isEmpty() && !id.isEmpty()) {
            run(StoreBrowser.entityGet(type, id), false);
            return;
        }
        String path = featurePath.getText().trim();
        if (path.isEmpty()) {
            status.setText("Enter a feature path or an entity type and id");
            return;
        }
        run(path.endsWith(".feature") ? StoreBrowser.featureShow(path) : StoreBrowser.fileShow(path), false);
    }

    private void saveFeature() {
        String path = featurePath.getText().trim();
        if (!path.endsWith(".feature")) {
            status.setText("Feature path must end with .feature");
            return;
        }
        try {
            Path file = Files.createTempFile("store-feature", ".feature");
            Files.writeString(file, editor.getText(), StandardCharsets.UTF_8);
            run(StoreBrowser.featurePut(path, file), false);
        } catch (Exception failure) {
            status.setText("error: " + failure.getMessage());
        }
    }

    private void saveEntity() {
        String type = entityType.getText().trim();
        String id = entityId.getText().trim();
        if (type.isEmpty() || id.isEmpty()) {
            status.setText("Entity type and id are required");
            return;
        }
        try {
            Path file = Files.createTempFile("store-entity", ".json");
            Files.writeString(file, editor.getText(), StandardCharsets.UTF_8);
            run(StoreBrowser.entityPut(type, id, entityVersion.getText(), file), false);
        } catch (Exception failure) {
            status.setText("error: " + failure.getMessage());
        }
    }

    private JButton button(String title, String tip, Runnable action) {
        JButton button = WorkbenchTheme.flatButton(title, tip);
        button.addActionListener(event -> action.run());
        return button;
    }

    private void run(List<String> args, boolean conflictsView) {
        run(args, conflictsView, null);
    }

    private void run(List<String> args, boolean conflictsView,
                     java.util.function.Consumer<StoreCliForwarder.Result> after) {
        List<String> forwarded = StoreBrowser.withSandbox(args, String.valueOf(sandbox.getSelectedItem()));
        boolean sandboxList = args.size() >= 2 && "sandbox".equals(args.get(0)) && "list".equals(args.get(1));
        setBusy(true);
        status.setText(String.join(" ", forwarded));
        Path root = project.get();
        new SwingWorker<StoreCliForwarder.Result, Void>() {
            @Override
            protected StoreCliForwarder.Result doInBackground() {
                return forwarder.run(root, forwarded);
            }

            @Override
            protected void done() {
                setBusy(false);
                try {
                    StoreCliForwarder.Result result = get();
                    boolean spec = args.size() > 1 && "playwright".equals(args.get(0)) && "show".equals(args.get(1));
                    // A spec's text goes to the editor only; it is not a list of rows or a JSON document.
                    if (!spec || result.exit() != 0) show(result, conflictsView, sandboxList);
                    else status.setText("exit 0");
                    if (after != null) after.accept(result);
                } catch (Exception failure) {
                    String message = "error: " + failure.getMessage() + " (exit 1)";
                    rows.clear();
                    rows.addElement(message);
                    status.setText(message);
                }
            }
        }.execute();
    }

    private void show(StoreCliForwarder.Result result, boolean conflictsView, boolean sandboxList) {
        String body = result.out() == null ? "" : result.out();
        if (sandboxList && result.exit() == 0) {
            Object selected = sandbox.getSelectedItem();
            sandbox.removeAllItems();
            for (String name : StoreBrowser.sandboxNames(body)) sandbox.addItem(name);
            sandbox.setSelectedItem(selected == null ? "main" : selected);
        }
        if (conflictsView || body.contains("\"conflicts\"")) {
            conflicts.setText(String.join("\n", StoreBrowser.labels(body)));
        } else {
            rows.clear();
            for (String line : StoreBrowser.labels(body)) rows.addElement(line);
            if (body.trim().startsWith("{")) {
                editor.setText(StoreBrowser.editableText(body));
                editor.setEditable(!StoreBrowser.binary(body));
            }
        }
        String err = result.err() == null ? "" : result.err().trim();
        if (result.exit() != 0 || !err.isEmpty()) {
            String visible = StoreCliForwarder.visibleFailure(result);
            if (conflictsView) {
                String current = conflicts.getText() == null ? "" : conflicts.getText();
                if (!current.contains(visible)) {
                    conflicts.setText(current.isBlank() ? visible : current + "\n" + visible);
                }
            } else if (!containsRow(visible)) {
                if (rows.getSize() == 1 && "none".equals(rows.getElementAt(0))) rows.clear();
                rows.addElement(visible);
            }
        }
        status.setText(result.exit() == 0 ? "exit 0" + enabledHint(body) : (err.isEmpty() ? "exit " + result.exit() : err));
    }

    static String enabledHint(String body) {
        if (body == null || !body.contains("\"enabledSource\"")) return "";
        String source = quotedAfter(body, "\"enabledSource\"");
        String enabled = booleanAfter(body, "\"enabled\"");
        if (enabled.isEmpty() && source.isEmpty()) return "";
        return " enabled=" + enabled + " source=" + source;
    }

    private static String quotedAfter(String body, String key) {
        int at = body.indexOf(key);
        if (at < 0) return "";
        int colon = body.indexOf(':', at + key.length());
        if (colon < 0) return "";
        int open = body.indexOf('"', colon + 1);
        if (open < 0) return "";
        int close = body.indexOf('"', open + 1);
        if (close < 0) return "";
        return body.substring(open + 1, close);
    }

    private static String booleanAfter(String body, String key) {
        int at = body.indexOf(key);
        if (at < 0) return "";
        int colon = body.indexOf(':', at + key.length());
        if (colon < 0) return "";
        String rest = body.substring(colon + 1).trim();
        if (rest.startsWith("true")) return "true";
        if (rest.startsWith("false")) return "false";
        return "";
    }

    private boolean containsRow(String visible) {
        for (int i = 0; i < rows.getSize(); i++) {
            if (visible.equals(rows.getElementAt(i))) return true;
        }
        return false;
    }

    private void setBusy(boolean busy) {
        refresh.setEnabled(!busy);
        load.setEnabled(!busy);
        saveFeature.setEnabled(!busy);
        saveEntity.setEnabled(!busy);
        saveSpec.setEnabled(!busy);
        refreshTests.setEnabled(!busy);
        sandboxes.setEnabled(!busy);
        createSandbox.setEnabled(!busy);
        dropSandbox.setEnabled(!busy);
    }
}
