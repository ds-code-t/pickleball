package tools.dscode.launcher;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Prepares the local files for one manual Human Collaboration Regression run. */
final class HcrCli {
    private static final String PROJECT_FLAG = "--project=";
    private static final String MANUAL_PATH = "C:\\pkb-manual";
    private static final Pattern FIXTURE = Pattern.compile(
            "(?m)^<!-- hcr-fixture: ([a-z./-]+) -->\n```[a-z]*\n([\\s\\S]*?)^```$");
    private static final Path[] FIXTURE_PATHS = {
            Path.of("site/manual.html"), Path.of("site/manual.js"), Path.of("site/data.json"),
            Path.of("site/data.txt"), Path.of("site/sw.js"), Path.of("site/index.html"),
            Path.of("site/loading.html"), Path.of("a.txt"), Path.of("b.txt"),
            Path.of("guide-steps.json")
    };

    private HcrCli() {
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        if (args.length == 1 || (args.length == 2 && WorkbenchCliHelp.isHelpToken(args[1]))) {
            return WorkbenchCliHelp.answer(new String[]{"help", "hcr"}, out, err);
        }
        if (!"run".equals(args[1]) || args.length > 3
                || (args.length == 3 && (!args[2].startsWith(PROJECT_FLAG)
                || args[2].substring(PROJECT_FLAG.length()).isBlank()))) {
            err.print(WorkbenchCliHelp.structured("invalid hcr arguments", "see help hcr"));
            return 2;
        }
        try {
            String directory = args.length == 3 ? args[2].substring(PROJECT_FLAG.length()) : "";
            Path project = Path.of(directory).toAbsolutePath().normalize();
            if (!Files.isDirectory(project)) {
                err.print(WorkbenchCliHelp.structured("HCR project directory does not exist", "pass --project=<existing directory>"));
                return 2;
            }
            Path run = prepare(project);
            PkbMain.writeUtf8(out, setup(run) + "Scoreboard: " + run.resolve("scoreboard.md") + "\n");
            return 0;
        } catch (IllegalArgumentException failure) {
            err.print(WorkbenchCliHelp.structured("invalid HCR project path", "pass --project=<existing directory>"));
            return 2;
        } catch (IOException failure) {
            err.print(WorkbenchCliHelp.structured("could not prepare HCR run: " + failure.getMessage(),
                    "check project write access and the Pickleball installation"));
            return 1;
        }
    }

    private static Path prepare(Path project) throws IOException {
        String catalog = resource("PKB-HCR.md");
        String scoreboard = resource("PKB-HCR-scoreboard.md");
        Map<Path, String> fixtures = new LinkedHashMap<>();
        var blocks = FIXTURE.matcher(catalog);
        while (blocks.find()) {
            Path path = Path.of(blocks.group(1));
            if (fixtures.putIfAbsent(path, blocks.group(2)) != null) {
                throw new IOException("duplicate M0 fixture " + path);
            }
        }
        for (Path path : FIXTURE_PATHS) {
            if (!fixtures.containsKey(path)) throw new IOException("missing M0 fixture " + path);
        }

        Path runs = Files.createDirectories(project.resolve(".pickleball/hcr"));
        Path run = Files.createTempDirectory(runs, "run-");
        Files.createDirectory(run.resolve("site"));
        for (Path path : FIXTURE_PATHS) {
            Files.writeString(run.resolve(path), fixtures.get(path));
        }
        Files.writeString(run.resolve("PKB-HCR.md"), catalog.replace(MANUAL_PATH, run.toString()));
        Files.writeString(run.resolve("scoreboard.md"), scoreboard.replace(MANUAL_PATH, run.toString()) + "\n" + setup(run));
        Files.createFile(run.resolve("agent-notes.md"));
        Files.createFile(run.resolve("helper-notes.md"));
        return run;
    }

    private static String resource(String name) throws IOException {
        try (var stream = HcrCli.class.getResourceAsStream("/META-INF/pickleball/guidance/" + name)) {
            if (stream == null) throw new IOException("missing packaged " + name);
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
    }

    private static String setup(Path run) {
        return """
                ## S0 — headed setup

                From the consumer project root, use your usual pkb launcher. See PKB-HCR.md for the Maven launcher and popup Chrome setting.
                Quote any catalog argument that contains a path with spaces.
                Run `pkb spine session new --agent=agent-1`.
                In a separate PowerShell window, serve the M0 fixtures:

                ```powershell
                python -m http.server 8765 --bind 127.0.0.1 --directory '%s'
                ```

                A runs `pkb controller-start`, then:

                ```powershell
                pkb start --url=http://127.0.0.1:8765/manual.html --browser=chrome --headed=true --panel --hold=forever --size=1400x900
                pkb doctor
                ```

                When doctor shows health=ok and chrome=present, H runs `pkb session-mode --human=on`, then `pkb snap`.
                Record evidence in agent-notes.md and helper-notes.md in this run directory.
                Teardown: A runs `pkb live-stop --all`, then `pkb controller-stop`, stops the HTTP server, and verifies with `pkb doctor`.

                ## M0 — prepared fixtures

                The site directory contains manual.html, manual.js, data.json, data.txt, sw.js, index.html and loading.html.
                The run directory contains a.txt, b.txt and guide-steps.json.
                Add any project-specific site pages required by your selected HCR cases. Record unavailable cases as not run.
                """.formatted(run.resolve("site").toString().replace("'", "''"));
    }
}
