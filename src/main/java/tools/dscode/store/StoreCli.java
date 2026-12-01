package tools.dscode.store;

import tools.dscode.common.agentfast.JsonReply;

import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

/**
 * Shared Store CLI. Gradle, Workbench, and MCP only forward here.
 * {@code store status} and {@code store hydrate --dry-run} do not create a
 * database when one is missing.
 */
public final class StoreCli {
    public static final List<String> COMMANDS = List.of(
            "help", "migrate", "sandbox", "branch", "changes", "status", "hydrate", "extract", "hydrate-out",
            "history", "entity", "feature", "category", "file", "glue", "files", "features",
            "scenario", "scenarios", "step", "steps", "conflicts", "pin", "delta", "head",
            "enable", "tag", "var", "query", "sql", "timeline", "retain", "run", "run-classpath",
            "report", "diff", "playwright"
    );

    private StoreCli() {
    }

    public static void main(String[] args) {
        int code = execute(args, System.out, System.err);
        if (code != 0) {
            System.exit(code);
        }
    }

    public static boolean handles(String[] args) {
        return args != null && args.length > 0 && args[0] != null && "store".equals(args[0].trim());
    }

    public static int execute(String[] args, PrintStream out, PrintStream err) {
        PrintStream stdout = out == null ? System.out : out;
        PrintStream stderr = err == null ? System.err : err;
        if (!handles(args)) {
            stderr.println("error: Store CLI expected the store command");
            stderr.println("fix: store help");
            return 2;
        }
        List<String> tokens = new ArrayList<>();
        for (int index = 1; index < args.length; index++) {
            if (args[index] != null) tokens.add(args[index]);
        }
        String command = tokens.isEmpty() ? "help" : tokens.get(0);
        if (command.startsWith("--")) command = "help";
        Path project = project(tokens);
        String rejected = LegacyNames.problem(project);
        if (rejected != null) {
            stderr.println(rejected);
            return 1;
        }
        try {
            StoreScope.bindCommand(tokens);
        } catch (RuntimeException failure) {
            printFailure(stderr, failure.getMessage(), "store help");
            return 1;
        }
        try {
            StoreConflictChoice.sweep(project);
        } catch (java.io.IOException ignored) {
            // A discard sweep must not fail an unrelated store command.
        }
        if (json(tokens)) stdout = JsonReply.wrapping(stdout, "store " + command, project);
        try {
            return switch (command) {
                case "help", "--help", "-h" -> {
                    stdout.print(help());
                    yield 0;
                }
                case "migrate" -> StoreMigrate.cli(tokens, stdout, stderr);
                case "sandbox" -> StoreSandbox.execute(project, tokens, stdout, stderr);
                case "branch" -> StoreBranch.execute(project, tokens, stdout, stderr);
                case "changes" -> StoreChanges.execute(project, tokens, stdout, stderr);
                case "status" -> status(project, json(tokens), stdout);
                case "hydrate" -> hydrate(project, tokens, stdout, stderr);
                case "extract", "hydrate-out" -> extract(project, tokens, stdout, stderr);
                case "history" -> history(project, tokens, stdout, stderr);
                case "entity" -> entity(project, tokens, stdout, stderr);
                case "feature" -> {
                    String featureAction = action(tokens);
                    if (StoreEdit.isFeatureEdit(featureAction)) {
                        yield StoreEdit.execute(project, tokens, stdout, stderr);
                    }
                    yield feature(project, tokens, stdout, stderr);
                }
                case "category", "file" -> StoreEdit.execute(project, tokens, stdout, stderr);
                case "glue" -> {
                    if (tokens.size() > 1 && "compile".equals(tokens.get(1))) yield StoreGlueCompiler.cli(project, stdout, stderr);
                    yield StoreEdit.execute(project, tokens, stdout, stderr);
                }
                case "files" -> files(project, tokens, json(tokens), stdout, stderr);
                case "features" -> features(project, tokens, json(tokens), stdout, stderr);
                case "scenario", "scenarios" -> scenarios(project, tokens, json(tokens), stdout, stderr);
                case "step", "steps" -> steps(project, tokens, json(tokens), stdout, stderr);
                case "conflicts" -> conflictsCommand(project, tokens, stdout, stderr);
                case "pin" -> pinCommand(project, tokens, stdout, stderr);
                case "delta" -> deltaCommand(project, tokens, stdout, stderr);
                case "head" -> headCommand(project, tokens, stdout, stderr);
                case "enable" -> enableCommand(project, tokens, stdout, stderr);
                case "tag" -> tagCommand(project, tokens, stdout, stderr);
                case "var" -> varCommand(project, tokens, stdout, stderr);
                case "query" -> trackCommand(project, tokens, false, stdout, stderr);
                case "sql" -> StoreSql.execute(project, tokens, json(tokens), stdout, stderr);
                case "timeline" -> trackCommand(project, tokens, true, stdout, stderr);
                case "retain" -> retainCommand(project, tokens, stdout, stderr);
                case "run" -> runCommand(project, tokens, stdout, stderr);
                case "report" -> reportCommand(project, tokens, stdout, stderr);
                case "diff" -> diffCommand(project, tokens, stdout, stderr);
                case "playwright" -> tools.dscode.playwrighttest.PwStoreCli.execute(project, tokens, stdout, stderr);
                case "run-classpath" -> runClasspath(tokens, stdout, stderr);
                default -> {
                    stderr.println("error: Unknown Store command: " + command);
                    stderr.println("fix: store help");
                    yield 2;
                }
            };
        } catch (RuntimeException failure) {
            stderr.println("error: " + failure.getMessage());
            stderr.println("fix: store help");
            return 1;
        }
    }

    private static int runClasspath(List<String> tokens, PrintStream stdout, PrintStream stderr) {
        String out = "";
        for (String token : tokens) {
            if (token.startsWith("--out=")) out = token.substring("--out=".length());
        }
        if (out.isBlank()) {
            stderr.println("error: store run-classpath needs --out=<file>");
            stderr.println("fix: store run-classpath --out=build/store-run-classpath.txt");
            return 2;
        }
        String text = System.getenv("PKB_STORE_RUN_CLASSPATH_TEXT");
        if (text == null || text.isBlank()) text = System.getProperty("pkb_store_run_classpath");
        if (text == null || text.isBlank()) {
            stderr.println("error: store run-classpath has no classpath text");
            stderr.println("fix: set PKB_STORE_RUN_CLASSPATH_TEXT or pkb_store_run_classpath");
            return 1;
        }
        try {
            Path destination = Path.of(out);
            if (destination.getParent() != null) Files.createDirectories(destination.getParent());
            if (!text.endsWith("\n")) text = text + "\n";
            Files.writeString(destination, text, StandardCharsets.UTF_8);
        } catch (java.io.IOException failure) {
            stderr.println("error: " + failure.getMessage());
            stderr.println("fix: store run-classpath --out=<writable-file>");
            return 1;
        }
        stdout.println(out);
        return 0;
    }

    public static String help() {
        return """
                Usage: store migrate [--dry-run] [--remove-legacy] [--project=<dir>]
                Usage: store sandbox create <name> [--from=main] [--mode=cow|copy] [--owner=<id>] [--ttl=<duration>] [--project=<dir>]
                Usage: store sandbox promote <name> --to=parent|top --logs=clear|archive [--json] [--project=<dir>]
                Usage: store sandbox list [--json] [--project=<dir>]
                Usage: store sandbox use <name> [--project=<dir>]
                Usage: store sandbox diff <name> [--table=<t>] [--json] [--project=<dir>]
                Usage: store sandbox extract <name> --to=<dir> [--into-project] [--project=<dir>]
                Usage: store sandbox drop <name> [--force] [--project=<dir>]
                Usage: store sandbox prune [--older-than=<duration>] [--owner=<id>] [--dry-run] [--with-history] [--vacuum] [--project=<dir>]
                Usage: store sandbox merge <name> [--policy=fail|branch-wins|main-wins] [--dry-run] [--drop] [--json] [--project=<dir>]
                Usage: store branch fork --from-run=<runId> [--name=<name>] [--json] [--project=<dir>]
                Usage: store branch discard --name=<name> [--force] [--json] [--project=<dir>]
                Usage: store branch promote <name> --to=parent|top --logs=clear|archive [--json] [--project=<dir>]
                Usage: store branch link <name> --parent=<other> --on|--off [--project=<dir>]
                Usage: store branch tree --file=<relative> [--json] [--project=<dir>]
                Usage: store changes [--sandbox=<name>] [--since=<seq>] [--table=<t>] [--limit=<n>] [--json] [--project=<dir>]
                Usage: store status [--project=<dir>] [--json]
                Usage: store pin show [--json] [--project=<dir>]
                Usage: store delta list [--limit=N] [--json] [--project=<dir>]
                Usage: store delta undo [--json] [--project=<dir>]
                Usage: store delta redo [--json] [--project=<dir>]
                Usage: store head show [--json] [--project=<dir>]
                Usage: store head rebuild [--from-archive=<seq>] [--json] [--project=<dir>]
                Usage: store enable <feature|scenario|step|definition|folder> <id> --on|--off [--json] [--project=<dir>]
                Usage: store tag add|remove --feature=<path> --scenario=<ord-or-name> --tag=<tag> [--json] [--project=<dir>]
                Usage: store var list [--json] [--project=<dir>]
                Usage: store var set <name> <value> [--json] [--project=<dir>]
                Usage: store var enable <name> --on|--off [--json] [--project=<dir>]
                Usage: store hydrate [--project=<dir>] [--path=<relative>] [--force] [--dry-run]
                Usage: store extract [--project=<dir>] [--path=<relative>] [--force]
                Usage: store history list [--project=<dir>]
                Usage: store history show <run-id> [--json] [--project=<dir>]
                Usage: store history record <run-id> [--status=<text>] [--scenario=<name>] [--passed=N] [--failed=N] [--note=<text>] [--message=<text>] [--entity=<name>] [--started=<iso>] [--from=<run-index.json>] [--link=Type#id] [--project=<dir>]
                Usage: store history retain [--days=N] [--max-bytes=N] [--project=<dir>]
                Usage: store entity list [--project=<dir>]
                Usage: store entity get <type> <id> [--project=<dir>]
                Usage: store entity put <type> <id> [--version=N] [--payload=<json>] [--payload-file=<path>] [--project=<dir>]
                Usage: store entity remove <type> <id> [--force] [--project=<dir>]
                Usage: store entity export [--force] [--project=<dir>]
                Usage: store entity use <type> <id> [--field=<name>] [--operation=read|write|mention] [--value-ref=<reference>] [--step=<step-exec-id>] [--project=<dir>]
                Usage: store feature put <relative-path> [--text=<gherkin>] [--file=<path>] [--project=<dir>]
                Usage: store feature scenario-add|scenario-modify|scenario-delete|step-add|step-modify|step-delete --feature=<relative-path> [--name=<text>] [--scenario=<ord-or-name>] [--step=<ord>] [--keyword=<Given|When|Then|And|But|*>] [--text=<text>] [--file=<path>] [--confirm] [--force] [--json] [--project=<dir>]
                Usage: store category list|show|put|remove [--id=<name>] [--text=<yaml>] [--file=<path>] [--confirm] [--force] [--json] [--project=<dir>]
                Usage: store file put|delete|show --path=<relative> [--text=<text>] [--file=<path>] [--confirm] [--force] [--json] [--project=<dir>]
                Usage: store glue list|show|put|remove|compile [--path=<relative.java-or-glue/js>] [--text=<source>] [--file=<path>] [--confirm] [--force] [--json] [--sandbox=<name>] [--project=<dir>]
                Usage: store files list [--project=<dir>] [--json]
                Usage: store files show <relative-path> [--project=<dir>] [--json]
                Usage: store features list [--project=<dir>] [--json]
                Usage: store features show <relative-path> [--project=<dir>] [--json]
                Usage: store scenarios list [--feature=<relative-path>] [--project=<dir>] [--json]
                Usage: store steps list [--feature=<relative-path>] [--scenario=<ord-or-name>] [--project=<dir>] [--json]
                Usage: store playwright list [--refresh] [--file=<path>] [--name=<text>] [--project-name=<name>] [--json]
                Usage: store playwright refresh [--config=<file>]
                Usage: store playwright run [--key=<testKey> | --file=<path> [--line=<n>] | --all] [--project-name=<name>] [--grep=<regex>] [--tag=@x] [--workers=<n>] [--headed] [--last-failed] [--verbose] [--trace=<mode>]
                Usage: store playwright show <path>
                Usage: store playwright put <path> (--text=<source> | --file=<local file>)
                Usage: store playwright enable <testKey|path|folder> --on|--off
                Usage: store conflicts [--project=<dir>] [--json]
                Usage: store conflicts show <relative-path> [--json] [--project=<dir>]
                Usage: store conflicts choose <relative-path> --keep=db|file [--json] [--project=<dir>]
                Usage: store query [--entity=Type#id] [--field=<name>] [--step-def=<definition-id>] [--scenario=<key>] [--status=<status>] [--from=<iso>] [--to=<iso>] [--tag=<tag>] [--feature=<path>] [--run=<run-id>] [--text=<log text>] [--limit=N] [--offset=N] [--json] [--project=<dir>]
                Usage: store sql --query=<SELECT> [--text=<exact:|re:|substring>] [--json] [--project=<dir>]
                Usage: store timeline [--from=<iso>] [--to=<iso>] [--entity=Type#id] [--tag=<tag>] [--feature=<path>] [--run=<run-id>] [--text=<log text>] [--cursor=<cursor>] [--before=<cursor>] [--latest] [--limit=N] [--offset=N] [--json] [--project=<dir>]
                Usage: store retain [--days=N] [--max-bytes=N] [--project=<dir>]
                Usage: store run [--project=<dir>] [--dry-run] [--tags=<expr>] [--name=<text>] [--glue=<packages>] [--sandbox=<name>] [--engine] [--script=<file.pkb.json>] [--head=<headId>]
                Usage: store report write --run=<id> --out=<file.pkb.json> [--project=<dir>]
                Usage: store report export --run=<id> --html=<file> [--project=<dir>]
                Usage: store run --script=<file.pkb.json> [--head=<headId>] [--project=<dir>]
                Usage: store diff --run=<a> --run=<b> [--json] [--project=<dir>]
                Usage: store run-classpath --out=<file> [--project=<dir>]
                Files stay the source of truth. The working copy is .pickleball/store/main.db and is gitignored. Opening it starts no process and downloads nothing.
                store sandbox create defaults to --mode=cow. The child records schema_meta sandbox_mode=cow and _pkb_branch parent. Edits are deltas in that child. A delete is a tombstone. A feature list or show on the child includes a parent feature the child has not deleted. --mode=copy is an independent database with no parent. store branch fork --from-run=<runId> creates a cow sandbox and copies that run's commit and head into the pin. The completed run is not updated. The first delta kind is fork. When --name is omitted, the name is the run id lowercased, with other characters replaced by hyphens, at most 48 characters, and prefixed when it would start with a digit. store branch discard --name=<name> deletes a fork whose only delta is that fork. A later delta needs --force. The parent is not changed. store sandbox promote requires --logs=clear|archive. --to=parent writes one expensive delta per changed head row on the parent. --to=top walks parents until main. Promote onto main syncs those files through store extract and skips a both-sides conflict. Promote onto another sandbox does not touch the working tree. --logs=clear deletes that sandbox's run_logs rows. --logs=archive leaves them and prefixes runs.note with archived. Set pkb_store_log=sandbox to log create and promote. The log names the sandbox and does not include payloads.
                sandbox merge compares _pkb_base, the sandbox, and main by hash. The default policy fail writes nothing when any key conflicts, prints a text table, and saves sandboxes/<name>/merge-<time>.json. branch-wins and main-wins resolve those keys. One transaction applies the chosen rows, rebuilds derived feature rows, and re-baselines the sandbox. --dry-run writes nothing. --drop drops the sandbox after a successful merge. store changes lists the _pkb_changes rows for the bound database. --since and --limit page by sequence. pkb_store_changes_days (default 14) is how long store retain and sandbox prune keep those rows. Set pkb_store_log=merge,changes to log them.
                status and hydrate --dry-run do not create a database when it is missing.
                store pin show prints the commit pin (commit sha, time, and dirty). An empty git directory stores an empty sha and dirty 0. store delta list prints the append-only log. store delta undo appends an inverse delta and does not delete the undone row. store delta redo appends a copy of the delta that undo inverted. store head show prints the flattened head and rebuilds it when it is stale. store head rebuild replays the remaining deltas. After a flatten, more than 100 deltas are copied to delta_archive in runstate.db and removed from the source deltas table. store head rebuild --from-archive replays one archived seq and refuses a seq that is still in the live window. A tracked run freezes that head id and the enabled entity hashes in runstate.db and does not copy source.db. Set pkb_store_log=pin,delta to log pin, head, append, undo, redo, fold, and snapshot lines. The snapshot log entity is the run id.
                store status prints reused, rehydrated, and the first 12 characters of the code-source jar hash. A jar hash change deletes source rows and hydrates them again. It does not open runstate.db. Unchanged content hashes increment reused. Inserts and updates increment rehydrated. store enable turns a feature, scenario, step, definition, or folder on or off. Off on a feature, scenario, or folder writes @pkb-ignore through the feature edit path. On removes only that tag. A both-sides edit is refused. Bad Gherkin rolls back. Files outside the feature and glue roots stay in the database with enabled 0. files.norm_path uses backslashes and a lowercase drive letter on Windows. store tag add and remove write scenario_tags in the same transaction as the scenario text. store query --tag still matches scenarios.tags and also matches scenario_tags. store var list, set, and enable read and write run_variables. var set on main writes the properties file back. A sandbox var set updates that database only. A cleartext secret is rejected. Set pkb_store_log=enable to log toggles. The log does not include variable values.
                hydrate copies features, configs, calls, components, resource maps, templates, and store-entities/*.entity files.
                A .feature file also stores scenarios, steps, tags, docstrings, and data tables. The original bytes stay in the file row.
                Unchanged content hashes are skipped. --force rewrites the database rows from files.
                Auto-hydrate on a run happens only when pkb_store=true or store.properties sets enabled=true.
                With that flag on, feature loading reads those database bytes. A path that is not in the database stays on the file. With the flag off, loading does not open the database.
                Entity files are store-entities/<Type>/<id>.entity. The reference is <entity:Type#id.field>. Secret fields must be references such as <password:name> or ~MASK;, never cleartext. secret-fields= in store.properties, or pkb_store_secret_fields, adds names to that list. A long spaceless value on another field warns and is stored. The database is not encrypted.
                entity export writes a changed entity back to its file. It is extract limited to store-entities/. It refuses when the file and the database both changed. --force overwrites the file from the stored bytes.
                entity use records a read, write, or mention on the active tracked step or on --step. value-ref is stored only when it is a reference such as <password:qaDb>, <entity:Type#id.field>, or ~MASK;. Any other text is stored as ~MASK;. A lookup during a tracked step records operation=read the same way and does not open a database when no step is active.
                extract copies stored file bytes back to disk and does not reformat them. hydrate-out is the same command. An unedited row is left untouched. A deleted file is not recreated unless that row was edited or --force is set.
                history stores a run summary in the database. It does not change diagnostic reports or pkb_reportretention. store history show --json prints an agent envelope whose items include snapshot.head_id. The text form also prints snapshot head <id> when a snapshot row exists. --from copies outcome and counts from a run-index.json file and links screenshot files under that directory. Those files are not deleted or rewritten. --link=Type#id writes log_entity_links for that log row. The message text is not scanned. retain drops runs older than --days and then the oldest runs until the note, scenario, and message bytes fit --max-bytes. Retaining a run does not delete the diagnostic report files. store retain is that same retain.
                store sql runs one SELECT. WITH followed by SELECT is allowed. A semicolon outside a string, or any other statement, exits 2 with error: and fix:. --text filters the rows in Java. re: is a Java regular expression, not SQLite REGEXP. exact: matches one cell. Any other --text value is a substring. Opening the store creates the schema, so SELECT 1 works before hydrate.
                store query and store timeline read linked executions, usages, log links, and artifacts. They do not create a database. --json is one agent envelope (v=1). The previous object, with command, count, total, limit, offset, then rows or events, is the one items entry. command, count, total, and rows are not repeated on the envelope. Keys inside that object stay in that order. total is the full filtered count on every page, including a --cursor page. timeline --cursor resumes after the previous event. timeline --before rewinds to the page before that cursor. timeline --latest is the newest page. --tag, --feature, --run, and --text filter by tag, feature path, run id, and log or step text. --feature keeps step and usage rows whose scenario key contains that path. --tag keeps step and usage rows for a scenario whose tags match, by file path and scenario line, and a Scenario Outline example row still belongs to that outline. An Examples tag matches only that Examples block, from its Examples line to the next Examples block or the next scenario. A feature tag matches every scenario in that file. A log row stores the run's scenario name, not a scenario path, so a tag or feature filter does not keep it by key. A blank scenario name is stored blank and is not replaced with the scenario key, so a tag or feature filter still does not keep that log row. A timeline run row stays when that run touched a match. A run row has no scenario path. Rewind is view-only over recorded history. It does not undo browser or service side effects.
                The store driver is org.xerial:sqlite-jdbc:3.47.2.0. When the store is enabled and that driver is missing, status, hydrate, extract, and the auto-hydrate hook fail with the driver message and do not fall back to the files. A missing native library can be pointed at an executable directory with -Dorg.sqlite.tmpdir. Nothing is downloaded.
                feature put writes that .feature text into the database. It sets db_edited, leaves last_synced_hash, and replaces the stored scenarios, steps, tags, docstrings, and data tables in the same transaction. Bad Gherkin is rejected and the previous rows stay. The file is not changed until store extract. Use --file for multiline text. store scenario put and store step put are rejected. A database row whose content hash moved while db_edited is still 0 is an untracked DB edit. hydrate reports it and will not overwrite it unless --force is set.
                category, file, glue, and feature scenario-add, scenario-modify, scenario-delete, step-add, step-modify, and step-delete are the shared edit model. --json prints one agent envelope. The previous object (ok, command, family, action, store, path, id, dbEdited, conflict, confirmRequired, applied, items, text, message, error, and fix) is the one items entry. remove and delete require --confirm and do not write without it. Validation runs before a write. A conflict or an untracked DB edit on that path is refused unless --force is set. When Store is off the command writes the file and does not open the database. When Store is on, put uses the same db_edited write as feature put. Set pkb_store_log=edit to log each edit. The log is date-stamped, per entity, and size-capped.
                entity put uses that same write, so the entity file row and the entity table stay together.
                files, features, scenarios, and steps are read-only. They do not create a database. --json prints one agent envelope. The previous object is the one items entry. Text mode prints labels. store conflicts lists an untracked database edit and a row edited on both sides. store conflicts show prints the file text and the database text. A secret field is printed as its stored reference. store conflicts choose --keep=db writes the database bytes to the file and sets last_synced_hash. --keep=file replaces the database row from the file and clears db_edited. The discarded text goes under .pickleball/store/discarded/. A file older than 24 hours, or one whose start marker names another JVM, is deleted on the next store command. There is no merge. Set pkb_store_log=conflict to log the path, the choice, and the discarded file name.
                Discovery reads include, exclude, max-file-size (default 1048576), binary-policy (include or skip, default include), and large-file-bytes (default 262144, 0 means every binary) from store.properties. System properties pkb_store_include, pkb_store_exclude, pkb_store_max_file_size, pkb_store_binary_policy, and pkb_store_large_file_bytes win over that file. hash-only is not a policy. An empty include keeps the fixed directories. Exclude is added to the defaults, which already skip .git, target, build, .pickleball, and common binary extensions. include tracks those binaries. A file over the size limit is ignored unless it is a large binary reference. A binary is an extension on that list, a null byte, or a high control-byte ratio. A large binary whose bytes equal the Git blob at HEAD is a reference: empty raw content, location, sha256, git blob, git commit, and byte size. Any other tracked binary is stored. Reading a reference checks the file hash and then git cat-file blob. If both fail the error names the path, hash, and commit and prints a fix: line. A write that changes a referenced file copies the bytes into that branch (binary_ref=0, location=db). Extract leaves an unchanged reference and reports binary_ref_changed when the file on disk no longer matches. store status prints refs= and owned-large= and does not create a database. Hydrate prints ignored= for skipped files. --path still applies the limits. --path --force is the only bypass. Set pkb_store_log=discover,git,refs to log each reason.
                store run executes from the database on a warm JVM. It sets pkb_store=true and uses the pickleball-test-engine, the same engine as a normal run. --tags, --name, and --glue become pkb_tags, pkb_name, and pkb_glue. It prints one line per scenario (`scenario PASSED|FAILED <name>`) and one line per step (`step PASSED|FAILED <text>`). Each run gets its own id, the same shape as a diagnostic run id, unless the caller already set pkb_run_id or a diagnostic run is already active. An in-process PickleballEngine.run mints its own id the same way and clears a self-minted id when that call returns. Java glue is fingerprinted by path, size, and modification time. A change compiles once with mvnw test-compile or gradlew testClasses, then restarts the worker. The classpath is pkb_store_run_classpath or the Workbench classpath.cache. --dry-run prints the plan and writes nothing. Full Gradle or Maven remains the CI build. Set pkb_store_log=run to log the worker. --engine forwards the same selection to the native engine CLI and does not start the Cucumber runner.
                """;
    }

    private static int trackCommand(Path project, List<String> tokens, boolean timeline, PrintStream out, PrintStream err) {
        try {
            StoreTrack.Filter filter = new StoreTrack.Filter(
                    option(tokens, "--entity="),
                    option(tokens, "--field="),
                    option(tokens, "--step-def="),
                    option(tokens, "--scenario="),
                    option(tokens, "--status="),
                    option(tokens, "--from="),
                    option(tokens, "--to="),
                    option(tokens, "--cursor="),
                    integer(option(tokens, "--limit="), 50),
                    integer(option(tokens, "--offset="), 0),
                    option(tokens, "--before="),
                    option(tokens, "--tag="),
                    option(tokens, "--feature="),
                    first(option(tokens, "--run="), option(tokens, "--run-id=")),
                    option(tokens, "--text="),
                    has(tokens, "--latest"));
            String body = timeline
                    ? StoreTrack.timeline(project, filter, json(tokens))
                    : StoreTrack.query(project, filter, json(tokens));
            out.print(body);
            if (!body.endsWith("\n")) out.println();
            return 0;
        } catch (Exception failure) {
            err.println("error: " + (failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage()));
            err.println(timeline ? "fix: store timeline --json" : "fix: store query --json");
            return 1;
        }
    }

    private static int retainCommand(Path project, List<String> tokens, PrintStream out, PrintStream err) {
        try {
            int days = integer(option(tokens, "--days="), StoreHistory.days());
            long maxBytes = whole(option(tokens, "--max-bytes="), StoreHistory.maxBytes());
            StoreHistory.RetainResult result = StoreHistory.retain(project, days, maxBytes);
            out.println(result.line());
            boolean present = StorePaths.ready(project);
            out.println("database " + (present ? "present" : "missing"));
            out.println("reports kept");
            return 0;
        } catch (Exception failure) {
            err.println("error: " + failure.getMessage());
            err.println("fix: store history retain");
            return 1;
        }
    }

    private static int reportCommand(Path project, List<String> tokens, PrintStream out, PrintStream err) {
        String verb = action(tokens);
        try {
            if ("write".equals(verb)) return ReportScript.write(project, tokens, out, err);
            if ("export".equals(verb)) return ReportScript.export(project, tokens, out, err);
        } catch (Exception failure) {
            err.println("error: " + (failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage()));
            err.println("fix: store help");
            return 1;
        }
        err.println("error: Unknown Store command: report " + verb);
        err.println("fix: store help");
        return 2;
    }

    private static int diffCommand(Path project, List<String> tokens, PrintStream out, PrintStream err) {
        try {
            return ReportScript.diff(project, tokens, out, err);
        } catch (Exception failure) {
            err.println("error: " + (failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage()));
            err.println("fix: store diff --run=<a> --run=<b> --json");
            return 1;
        }
    }

    private static int runCommand(Path project, List<String> tokens, PrintStream out, PrintStream err) {
        String script = option(tokens, "--script=");
        if (script != null && !script.isBlank()) {
            try {
                return ReportScript.runScript(project, tokens, out, err);
            } catch (Exception failure) {
                err.println("error: " + (failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage()));
                err.println("fix: store run --script=<file.pkb.json>");
                return 1;
            }
        }
        if (has(tokens, "--engine")) {
            List<String> forwarded = new ArrayList<>();
            forwarded.add("engine");
            forwarded.add("run");
            forwarded.add("--store");
            forwarded.add("--project=" + project.toAbsolutePath().normalize());
            copyOption(tokens, forwarded, "--name");
            copyOption(tokens, forwarded, "--glue");
            copyOption(tokens, forwarded, "--feature");
            return tools.dscode.engine.EngineCli.execute(forwarded.toArray(String[]::new), out, err);
        }
        boolean dry = has(tokens, "--dry-run");
        List<String> extra = StoreRun.selection(
                option(tokens, "--tags="),
                option(tokens, "--name="),
                option(tokens, "--glue="),
                tokens
        );
        try {
            StoreRun.Outcome outcome = StoreRun.execute(project, extra, dry);
            if (!outcome.out().isEmpty()) out.print(outcome.out());
            if (!outcome.err().isEmpty()) err.print(outcome.err());
            if (!dry) {
                out.println("store run exit=" + outcome.exit() + " reused=" + outcome.reused()
                        + " millis=" + outcome.millis() + " " + outcome.plan().line());
            }
            return outcome.exit();
        } catch (Exception failure) {
            err.println("error: " + (failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage()));
            err.println("fix: compile the project once, then store run --dry-run");
            return 1;
        }
    }

    private static void copyOption(List<String> tokens, List<String> forwarded, String name) {
        String prefix = name + "=";
        for (String token : tokens) {
            if (token.startsWith(prefix)) forwarded.add(token);
        }
    }

    private static int status(Path project, boolean json, PrintStream out) {
        boolean enabled;
        String source;
        try {
            enabled = StoreConfig.enabled(project);
            source = StoreConfig.source(project);
        } catch (IllegalArgumentException failure) {
            out.println("error: " + failure.getMessage());
            return 1;
        }
        Path db = StorePaths.store(project);
        String shown = StorePaths.display(project, db);
        boolean present = StorePaths.ready(project);
        boolean driver = StoreDatabase.driverPresent();
        String enabledLine = "enabled=" + enabled + " source=" + source;
        if (!driver && enabled) {
            StoreLog.log(project, "status", "files", "missing-driver " + shown + " source=" + source);
            if (json) {
                out.println("{\"database\":\"" + (present ? "present" : "missing") + "\",\"path\":\""
                        + jsonEscape(shown) + "\",\"driver\":false,\"enabled\":" + enabled
                        + ",\"enabledSource\":\"" + jsonEscape(source) + "\",\"error\":\""
                        + jsonEscape(StoreDatabase.MISSING_DRIVER) + "\"}");
            } else {
                out.println(enabledLine);
                out.println(StoreDatabase.MISSING_DRIVER);
            }
            return 1;
        }
        StoreLog.log(project, "status", "files", (present ? "present " : "missing ") + shown + " source=" + source);
        List<StoreSources.Skip> skipped = discoverySkips(project);
        if (!present) {
            if (json) {
                out.println("{\"database\":\"missing\",\"path\":\"" + jsonEscape(shown) + "\",\"driver\":" + driver
                        + ",\"files\":0,\"enabled\":" + enabled + ",\"enabledSource\":\"" + jsonEscape(source) + "\""
                        + gitJson(project, null) + skipJson(skipped));
            } else {
                out.println(enabledLine);
                out.println("Store database missing: " + shown);
                if (!driver) out.println("store driver is not on the classpath");
                printGit(out, project, null);
                printSkips(out, skipped);
            }
            return 0;
        }
        if (!driver) {
            out.println(enabledLine);
            out.println("Store database missing: " + shown);
            out.println("store driver is not on the classpath");
            printSkips(out, skipped);
            return 1;
        }
        try (StoreDatabase database = StoreDatabase.open(project)) {
            HeadMaterializer.quiet(database.connection(), project);
            UniversalEntity.refreshPin(database.connection(), project);
            int version = database.schemaVersion();
            String reused = metaOrZero(database.connection(), "hydrate_reused");
            String rehydrated = metaOrZero(database.connection(), "hydrate_rehydrated");
            String jarFull = UniversalEntity.meta(database.connection(), "jar_hash");
            if (jarFull == null || jarFull.isBlank()) jarFull = StoreHashes.jarHash();
            String jar = jarFull.length() <= 12 ? jarFull : jarFull.substring(0, 12);
            int files = count(database, "SELECT COUNT(*) FROM files");
            int scenarios = count(database, "SELECT COUNT(*) FROM scenarios");
            int entities = count(database, "SELECT COUNT(*) FROM entities");
            int runs = count(database, "SELECT COUNT(*) FROM runs");
            int conflicts = StoreQuery.conflicts(project, database.connection()).size();
            int binaryRefs = count(database, "SELECT COUNT(*) FROM files WHERE binary_ref = 1");
            long largeBytes = StoreDiscovery.load(project).largeFileBytes();
            int ownedLarge = count(database, "SELECT COUNT(*) FROM files WHERE binary_ref = 0 AND source_type = 'binary' AND byte_size >= " + largeBytes);
            String hydrateCommit = tools.dscode.store.sql.SqlDialect.lastHydrateCommit(database.connection());
            if (json) {
                out.println("{\"database\":\"present\",\"path\":\"" + jsonEscape(shown) + "\",\"schemaVersion\":"
                        + version + ",\"files\":" + files + ",\"scenarios\":" + scenarios
                        + ",\"entities\":" + entities + ",\"runs\":" + runs
                        + ",\"conflicts\":" + conflicts + ",\"driver\":true,\"enabled\":" + enabled
                        + ",\"enabledSource\":\"" + jsonEscape(source) + "\",\"binaryRefs\":" + binaryRefs
                        + ",\"refs\":" + binaryRefs + ",\"ownedLarge\":" + ownedLarge
                        + ",\"hydrateCommit\":\"" + jsonEscape(hydrateCommit) + "\""
                        + ",\"reused\":" + reused + ",\"rehydrated\":" + rehydrated
                        + ",\"jar\":\"" + jsonEscape(jar) + "\""
                        + gitJson(project, database) + skipJson(skipped));
            } else {
                out.println(enabledLine);
                out.println("Store schema " + version);
                out.println("reused=" + reused + " rehydrated=" + rehydrated + " jar=" + jar);
                out.println("files " + files);
                out.println("scenarios " + scenarios);
                out.println("entities " + entities);
                out.println("runs " + runs);
                out.println("conflicts " + conflicts);
                out.println("binaryRefs " + binaryRefs);
                out.println("refs=" + binaryRefs + " owned-large=" + ownedLarge);
                printGit(out, project, database);
                printSkips(out, skipped);
                out.println("database " + shown);
                out.println("store=embedded");
                out.println("hydrate generation " + hydrateCommit);
            }
            return 0;
        } catch (SQLException failure) {
            out.println("error: " + failure.getMessage());
            return 1;
        }
    }

    private static String gitJson(Path project, StoreDatabase database) {
        StoreGit.Snapshot git = StoreGit.capture(project);
        int changed = changed(project, database);
        return ",\"git\":{\"commit\":\"" + jsonEscape(git.commit())
                + "\",\"branch\":\"" + jsonEscape(git.branch())
                + "\",\"remote\":\"" + jsonEscape(git.remote())
                + "\",\"githubRepo\":\"" + jsonEscape(git.githubRepo())
                + "\",\"dirty\":" + git.dirty()
                + ",\"changed\":" + changed + "}";
    }

    private static void printGit(PrintStream out, Path project, StoreDatabase database) {
        StoreGit.Snapshot git = StoreGit.capture(project);
        int changed = changed(project, database);
        out.println("git.commit " + git.commit());
        out.println("git.branch " + git.branch());
        out.println("git.remote " + git.remote());
        out.println("git.githubRepo " + git.githubRepo());
        out.println("git.dirty " + git.dirty());
        out.println("git.changed " + changed);
    }

    private static int changed(Path project, StoreDatabase database) {
        if (database == null) return 0;
        try {
            return StoreGit.changed(project, StoreFiles.index(database.connection()).values());
        } catch (SQLException failure) {
            return 0;
        }
    }

    private static List<StoreSources.Skip> discoverySkips(Path project) {
        try {
            return StoreSources.scan(project, List.of(), false).skipped();
        } catch (Exception failure) {
            return List.of();
        }
    }

    private static void printSkips(PrintStream out, List<StoreSources.Skip> skipped) {
        out.println("skipped " + skipped.size());
        int limit = Math.min(5, skipped.size());
        for (int index = 0; index < limit; index++) {
            StoreSources.Skip skip = skipped.get(index);
            out.println("sample " + skip.path() + " " + skip.reason());
        }
    }

    private static String skipJson(List<StoreSources.Skip> skipped) {
        StringBuilder json = new StringBuilder();
        json.append(",\"skipped\":").append(skipped.size()).append(",\"skipSamples\":[");
        int limit = Math.min(5, skipped.size());
        for (int index = 0; index < limit; index++) {
            if (index > 0) json.append(',');
            StoreSources.Skip skip = skipped.get(index);
            json.append("{\"path\":\"").append(jsonEscape(skip.path()))
                    .append("\",\"reason\":\"").append(jsonEscape(skip.reason())).append("\"}");
        }
        json.append("]}");
        return json.toString();
    }

    private static String jsonEscape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "\\r").replace("\n", "\\n");
    }

    private static int hydrate(Path project, List<String> tokens, PrintStream out, PrintStream err) {
        List<String> paths = new ArrayList<>();
        for (String token : tokens) {
            if (token.startsWith("--path=")) paths.add(token.substring("--path=".length()));
        }
        boolean dryRun = has(tokens, "--dry-run");
        boolean force = has(tokens, "--force");
        try {
            StoreHydrator.Result result = StoreHydrator.hydrate(
                    project, new StoreHydrator.Options(paths, force, dryRun));
            out.println(result.line());
            for (String notice : result.notices()) err.println(notice);
            for (String conflict : result.conflictPaths()) err.println("conflict: " + conflict);
            boolean present = StorePaths.ready(project);
            out.println("database " + (present ? "present" : "missing"));
            return result.conflicts() > 0 ? 1 : 0;
        } catch (Exception failure) {
            err.println("error: " + failure.getMessage());
            err.println("fix: store hydrate --dry-run");
            return 1;
        }
    }

    private static int extract(Path project, List<String> tokens, PrintStream out, PrintStream err) {
        List<String> paths = new ArrayList<>();
        for (String token : tokens) {
            if (token.startsWith("--path=")) paths.add(token.substring("--path=".length()));
        }
        boolean force = has(tokens, "--force");
        try {
            StoreExtractor.Result result = StoreExtractor.extract(project, new StoreExtractor.Options(paths, force));
            out.println(result.line());
            for (String conflict : result.conflictPaths()) err.println("conflict: " + conflict);
            boolean present = StorePaths.ready(project);
            out.println("database " + (present ? "present" : "missing"));
            return result.conflicts() > 0 ? 1 : 0;
        } catch (Exception failure) {
            err.println("error: " + failure.getMessage());
            err.println("fix: store extract");
            return 1;
        }
    }

    private static int files(Path project, List<String> tokens, boolean json, PrintStream out, PrintStream err) {
        String action = action(tokens);
        try {
            if (action.isEmpty() || "list".equals(action)) {
                List<StoreQuery.FileSummary> files = StoreQuery.files(project);
                StoreLog.log(project, "query", "files", "list " + files.size());
                if (json) out.println(StoreQuery.filesJson(files));
                else {
                    out.println("files " + files.size());
                    for (StoreQuery.FileSummary file : files) {
                        out.println(file.path() + "  " + file.sourceType()
                                + "  edited=" + (file.edited() ? "yes" : "no")
                                + "  bytes=" + file.bytes());
                    }
                }
                return 0;
            }
            if ("show".equals(action)) {
                String path = arg(tokens, 2, "files show needs a relative path");
                StoreQuery.FileDetail detail = StoreQuery.file(project, path);
                if (detail == null) {
                    err.println("error: file not found: " + StorePaths.normalizeRelative(path));
                    err.println("fix: store files list");
                    return 1;
                }
                if (detail.text() != null) {
                    detail = new StoreQuery.FileDetail(detail.summary(), FileRules.redact(detail.text()), detail.base64());
                }
                StoreLog.log(project, "query", detail.summary().path(), "show");
                if (json) out.println(StoreQuery.fileJson(detail));
                else printFile(out, detail);
                return 0;
            }
            err.println("error: Unknown Store files command: " + action);
            err.println("fix: store files list");
            return 2;
        } catch (Exception failure) {
            String message = failure.getMessage() == null ? "files failed" : failure.getMessage();
            int fixAt = message.indexOf("\nfix:");
            if (fixAt >= 0) {
                err.println("error: " + message.substring(0, fixAt));
                err.println(message.substring(fixAt + 1));
            } else {
                err.println("error: " + message);
                err.println("fix: store files list");
            }
            return 1;
        }
    }

    private static int features(Path project, List<String> tokens, boolean json, PrintStream out, PrintStream err) {
        String action = action(tokens);
        try {
            if (action.isEmpty() || "list".equals(action)) {
                List<StoreQuery.FeatureSummary> features = StoreQuery.features(project);
                StoreLog.log(project, "query", "features", "list " + features.size());
                if (json) out.println(StoreQuery.featuresJson(features));
                else {
                    out.println("features " + features.size());
                    for (StoreQuery.FeatureSummary feature : features) {
                        out.println(feature.path() + "  " + feature.name() + "  scenarios=" + feature.scenarios());
                    }
                }
                return 0;
            }
            if ("show".equals(action)) {
                String path = arg(tokens, 2, "features show needs a relative path");
                StoreQuery.FeatureSummary feature = StoreQuery.feature(project, path);
                if (feature == null) {
                    err.println("error: feature not found: " + StorePaths.normalizeRelative(path));
                    err.println("fix: store features list");
                    return 1;
                }
                StoreQuery.FileDetail detail = StoreQuery.file(project, feature.path());
                String text = detail == null || detail.text() == null ? "" : detail.text();
                List<StoreQuery.ScenarioRow> scenarios = StoreQuery.scenarios(project, feature.path());
                StoreLog.log(project, "query", feature.path(), "feature show");
                if (json) out.println(StoreQuery.featureJson(feature, text, scenarios));
                else {
                    out.println("path " + feature.path());
                    out.println("name " + feature.name());
                    out.println("language " + feature.language());
                    out.println("tags " + feature.tags());
                    out.println("scenarios " + feature.scenarios());
                    for (StoreQuery.ScenarioRow scenario : scenarios) {
                        out.println("scenario " + scenario.ord() + " " + scenario.keyword() + " " + scenario.name());
                    }
                    out.println("text");
                    out.print(text);
                    if (!text.endsWith("\n")) out.println();
                }
                return 0;
            }
            err.println("error: Unknown Store features command: " + action);
            err.println("fix: store features list");
            return 2;
        } catch (Exception failure) {
            err.println("error: " + failure.getMessage());
            err.println("fix: store features list");
            return 1;
        }
    }

    private static int scenarios(Path project, List<String> tokens, boolean json, PrintStream out, PrintStream err) {
        String action = action(tokens);
        if ("put".equals(action) || "update".equals(action) || "edit".equals(action) || "set".equals(action)) {
            return rejectStructured(err);
        }
        if (!action.isEmpty() && !"list".equals(action)) {
            err.println("error: Unknown Store scenarios command: " + action);
            err.println("fix: store scenarios list");
            return 2;
        }
        try {
            List<StoreQuery.ScenarioRow> scenarios = StoreQuery.scenarios(project, option(tokens, "--feature="));
            StoreLog.log(project, "query", "scenarios", "list " + scenarios.size());
            if (json) out.println(StoreQuery.scenariosJson(scenarios));
            else {
                out.println("scenarios " + scenarios.size());
                for (StoreQuery.ScenarioRow scenario : scenarios) {
                    if (StoreQuery.PLAYWRIGHT_TEST_KEYWORD.equals(scenario.keyword())) {
                        out.println(scenario.path() + "  " + scenario.ord() + "  " + scenario.keyword() + "  " + scenario.description()
                                + (scenario.enabled() ? "" : "  enabled=0"));
                        continue;
                    }
                    out.println(scenario.path() + "  " + scenario.ord() + "  " + scenario.keyword() + "  " + scenario.name());
                }
            }
            return 0;
        } catch (Exception failure) {
            err.println("error: " + failure.getMessage());
            err.println("fix: store scenarios list");
            return 1;
        }
    }

    private static int steps(Path project, List<String> tokens, boolean json, PrintStream out, PrintStream err) {
        String action = action(tokens);
        if ("put".equals(action) || "update".equals(action) || "edit".equals(action) || "set".equals(action)) {
            return rejectStructured(err);
        }
        if (!action.isEmpty() && !"list".equals(action)) {
            err.println("error: Unknown Store steps command: " + action);
            err.println("fix: store steps list");
            return 2;
        }
        try {
            List<StoreQuery.StepRow> steps = StoreQuery.steps(
                    project, option(tokens, "--feature="), option(tokens, "--scenario="));
            StoreLog.log(project, "query", "steps", "list " + steps.size());
            if (json) out.println(StoreQuery.stepsJson(steps));
            else {
                out.println("steps " + steps.size());
                for (StoreQuery.StepRow step : steps) {
                    out.println(step.path() + "  " + step.scenario() + "  " + step.ord() + "  " + step.keyword() + "  " + step.text());
                }
            }
            return 0;
        } catch (Exception failure) {
            err.println("error: " + failure.getMessage());
            err.println("fix: store steps list");
            return 1;
        }
    }

    private static int pinCommand(Path project, List<String> tokens, PrintStream stdout, PrintStream stderr) {
        String verb = action(tokens);
        if (!"show".equals(verb)) {
            stderr.println("error: Unknown Store pin command: " + (verb.isEmpty() ? "pin" : verb));
            stderr.println("fix: store pin show");
            return 2;
        }
        try (StoreDatabase database = StoreDatabase.open(project)) {
            tools.dscode.store.sql.Binding scope = StoreScope.current();
            boolean fork = scope != null && !scope.primary();
            UniversalEntity.Pin pin = fork
                    ? UniversalEntity.loadPin(database.connection())
                    : UniversalEntity.refreshPin(database.connection(), project);
            String headId = UniversalEntity.loadPinHead(database.connection());
            String branch = StoreScope.label(scope);
            if (json(tokens)) {
                stdout.println("{\"commitSha\":\"" + jsonEscape(pin.commitSha())
                        + "\",\"committedAt\":\"" + jsonEscape(pin.committedAt())
                        + "\",\"dirty\":" + pin.dirty()
                        + ",\"headId\":\"" + jsonEscape(headId)
                        + "\",\"branch\":\"" + jsonEscape(branch) + "\"}");
            } else {
                stdout.println("commit " + pin.commitSha());
                stdout.println("committedAt " + pin.committedAt());
                stdout.println("dirty " + (pin.dirty() ? 1 : 0));
                if (!headId.isBlank()) stdout.println("head " + headId);
                stdout.println("branch " + branch);
            }
            return 0;
        } catch (Exception failure) {
            stderr.println("error: " + failure.getMessage());
            stderr.println("fix: store pin show");
            return 1;
        }
    }

    private static int deltaCommand(Path project, List<String> tokens, PrintStream stdout, PrintStream stderr) {
        String verb = action(tokens);
        if (!"list".equals(verb) && !"undo".equals(verb) && !"redo".equals(verb)) {
            stderr.println("error: Unknown Store delta command: " + (verb.isEmpty() ? "delta" : verb));
            stderr.println("fix: store delta list");
            return 2;
        }
        try (StoreDatabase database = StoreDatabase.open(project)) {
            Connection connection = database.connection();
            if ("list".equals(verb)) {
                int limit = integer(option(tokens, "--limit="), 100);
                List<DeltaLog.Delta> deltas = DeltaLog.list(connection, limit);
                if (json(tokens)) {
                    StringBuilder body = new StringBuilder();
                    body.append("{\"deltas\":[");
                    for (int index = 0; index < deltas.size(); index++) {
                        DeltaLog.Delta delta = deltas.get(index);
                        if (index > 0) body.append(',');
                        body.append("{\"seq\":").append(delta.seq())
                                .append(",\"kind\":\"").append(jsonEscape(delta.kind()))
                                .append("\",\"table\":\"").append(jsonEscape(delta.table()))
                                .append("\",\"pk\":\"").append(jsonEscape(delta.pk()))
                                .append("\"}");
                    }
                    body.append("]}");
                    stdout.println(body);
                } else {
                    stdout.println("deltas " + deltas.size());
                    for (DeltaLog.Delta delta : deltas) {
                        stdout.println("seq " + delta.seq() + " " + delta.kind() + " "
                                + delta.table() + " " + delta.pk());
                    }
                }
                return 0;
            }
            long seq = "undo".equals(verb)
                    ? DeltaLog.undo(connection, project)
                    : DeltaLog.redo(connection, project);
            if (json(tokens)) stdout.println("{\"seq\":" + seq + ",\"kind\":\"" + verb + "\"}");
            else stdout.println(verb + " seq=" + seq);
            return 0;
        } catch (Exception failure) {
            stderr.println("error: " + failure.getMessage());
            stderr.println("fix: store delta list");
            return 1;
        }
    }

    private static int headCommand(Path project, List<String> tokens, PrintStream stdout, PrintStream stderr) {
        String verb = action(tokens);
        if (!"show".equals(verb) && !"rebuild".equals(verb)) {
            stderr.println("error: Unknown Store head command: " + (verb.isEmpty() ? "head" : verb));
            stderr.println("fix: store head show");
            return 2;
        }
        String fromArchive = option(tokens, "--from-archive=");
        if (fromArchive != null && !"rebuild".equals(verb)) {
            stderr.println("error: --from-archive belongs on store head rebuild");
            stderr.println("fix: store head rebuild --from-archive=<seq>");
            return 2;
        }
        if (fromArchive != null) {
            long seq;
            try {
                seq = Long.parseLong(fromArchive.trim());
            } catch (NumberFormatException failure) {
                stderr.println("error: archive seq must be a positive integer");
                stderr.println("fix: store head rebuild --from-archive=<seq>");
                return 1;
            }
            try (StoreDatabase database = StoreDatabase.open(project)) {
                HeadMaterializer.rebuildFromArchive(database.connection(), project, seq);
                stdout.println("archive seq=" + seq + " head " + UniversalEntity.HEAD_ID);
                return 0;
            } catch (Exception failure) {
                String message = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
                if (message.startsWith("error:")) stderr.println(message);
                else {
                    stderr.println("error: " + message);
                    stderr.println("fix: store head rebuild --from-archive=<seq>");
                }
                return 1;
            }
        }
        try (StoreDatabase database = StoreDatabase.open(project)) {
            Connection connection = database.connection();
            if ("rebuild".equals(verb) || UniversalEntity.headStale(connection)) {
                HeadMaterializer.rebuild(connection, project);
            }
            boolean stale = UniversalEntity.headStale(connection);
            long through = UniversalEntity.cursor(connection);
            String jar = UniversalEntity.text(connection,
                    "SELECT jar_hash FROM heads WHERE head_id = ?", UniversalEntity.HEAD_ID);
            if (jar == null) jar = "";
            String rawRows = UniversalEntity.text(connection,
                    "SELECT COUNT(*) FROM head_rows WHERE head_id = ?", UniversalEntity.HEAD_ID);
            int rows = rawRows == null ? 0 : Integer.parseInt(rawRows.trim());
            if (json(tokens)) {
                stdout.println("{\"headId\":\"" + UniversalEntity.HEAD_ID + "\",\"stale\":" + stale
                        + ",\"through\":" + through + ",\"jar\":\"" + jsonEscape(jar)
                        + "\",\"rows\":" + rows + "}");
            } else {
                stdout.println("head " + UniversalEntity.HEAD_ID);
                stdout.println("stale " + (stale ? 1 : 0));
                stdout.println("through " + through);
                stdout.println("jar " + jar);
                stdout.println("rows " + rows);
            }
            return 0;
        } catch (Exception failure) {
            stderr.println("error: " + failure.getMessage());
            stderr.println("fix: store head show");
            return 1;
        }
    }

    private static int enableCommand(Path project, List<String> tokens, PrintStream stdout, PrintStream stderr) {
        if (tokens.size() < 3 || tokens.get(1).startsWith("--") || tokens.get(2).startsWith("--")) {
            stderr.println("error: store enable needs a kind and an id");
            stderr.println("fix: store enable <feature|scenario|step|definition|folder> <id> --on|--off");
            return 2;
        }
        String kind = tokens.get(1);
        String id = tokens.get(2);
        boolean on = has(tokens, "--on");
        boolean off = has(tokens, "--off");
        if (on == off) {
            stderr.println("error: store enable needs --on or --off");
            stderr.println("fix: store enable " + kind + " " + id + " --on|--off");
            return 2;
        }
        boolean enabled = on;
        try {
            switch (kind) {
                case "feature" -> {
                    if (StorePaths.isSpec(id)) enableSpec(project, id, enabled);
                    else GherkinRewrite.setIgnored(project, id, 0, !enabled);
                }
                case "scenario" -> enableScenario(project, id, enabled);
                case "step" -> enableStep(project, id, enabled);
                case "definition" -> enableDefinition(project, id, enabled);
                case "folder" -> enableFolder(project, id, enabled);
                default -> {
                    stderr.println("error: Unknown Store enable command: " + kind);
                    stderr.println("fix: store enable <feature|scenario|step|definition|folder> <id> --on|--off");
                    return 2;
                }
            }
            StoreLog.log(project, "enable", id, (enabled ? "on" : "off") + " " + kind);
            if (json(tokens)) {
                stdout.println("{\"ok\":true,\"command\":\"enable\",\"kind\":\"" + jsonEscape(kind)
                        + "\",\"id\":\"" + jsonEscape(id) + "\",\"enabled\":" + enabled + "}");
            } else {
                stdout.println("enable " + kind + " " + id + " " + (enabled ? "on" : "off"));
            }
            return 0;
        } catch (IllegalArgumentException failure) {
            stderr.println("error: " + failure.getMessage());
            stderr.println("fix: store enable " + kind + " " + id + " --on|--off");
            return 1;
        } catch (Exception failure) {
            stderr.println("error: " + failure.getMessage());
            stderr.println("fix: store enable " + kind + " " + id + " --on|--off");
            return 1;
        }
    }

    private static void enableScenario(Path project, String id, boolean enabled) {
        int hash = id.lastIndexOf('#');
        if (hash <= 0 || hash == id.length() - 1) {
            throw new IllegalArgumentException("scenario id is <feature>#<ord-or-name>");
        }
        String feature = id.substring(0, hash);
        String selector = id.substring(hash + 1);
        if (selector.chars().allMatch(Character::isDigit)) {
            GherkinRewrite.setIgnored(project, feature, Integer.parseInt(selector), !enabled);
        } else {
            GherkinRewrite.setTag(project, feature, selector, GherkinRewrite.IGNORE_TAG, !enabled);
        }
    }

    private static void enableStep(Path project, String id, boolean enabled) throws Exception {
        String[] parts = id.split("#");
        if (parts.length != 3) throw new IllegalArgumentException("step id is <feature>#<scenarioOrd>#<stepOrd>");
        int scenario = Integer.parseInt(parts[1]);
        int step = Integer.parseInt(parts[2]);
        try (StoreDatabase database = StoreDatabase.open(project);
             var statement = database.connection().prepareStatement(
                     "UPDATE steps SET enabled = ? WHERE file_path = ? AND scenario_ord = ? AND ord = ?")) {
            statement.setInt(1, enabled ? 1 : 0);
            statement.setString(2, parts[0]);
            statement.setInt(3, scenario);
            statement.setInt(4, step);
            if (statement.executeUpdate() == 0) throw new IllegalArgumentException("step not found: " + id);
        }
    }

    private static void enableDefinition(Path project, String id, boolean enabled) throws Exception {
        try (StoreDatabase database = StoreDatabase.open(project);
             var statement = database.connection().prepareStatement(
                     "UPDATE step_definitions SET enabled = ? WHERE definition_id = ?")) {
            statement.setInt(1, enabled ? 1 : 0);
            statement.setString(2, id);
            if (statement.executeUpdate() == 0) throw new IllegalArgumentException("definition not found: " + id);
        }
    }

    /** A {@code *.spec.ts} or {@code *.spec.js} file is a database flag. Its bytes are not rewritten. */
    private static void enableSpec(Path project, String path, boolean enabled) throws Exception {
        try (StoreDatabase database = StoreDatabase.open(project)) {
            if (!tools.dscode.engine.adapter.playwright.PlaywrightTestIngest.setEnabled(database.connection(), path, enabled)) {
                throw new IllegalArgumentException("spec is not in the store: " + path + " (run store hydrate)");
            }
        }
    }

    private static void enableFolder(Path project, String folder, boolean enabled) throws Exception {
        String relative = StorePaths.normalizeRelative(folder);
        Path directory = project.resolve(relative);
        if (!java.nio.file.Files.isDirectory(directory)) {
            throw new IllegalArgumentException("folder not found: " + relative);
        }
        List<Path> features;
        try (var walk = java.nio.file.Files.walk(directory)) {
            features = walk.filter(path -> path.getFileName().toString().endsWith(".feature")).sorted().toList();
        }
        List<String> specs;
        try (StoreDatabase database = StoreDatabase.open(project)) {
            specs = tools.dscode.engine.adapter.playwright.PlaywrightTestIngest.storedSpecsUnder(database.connection(), relative);
        }
        if (features.isEmpty() && specs.isEmpty()) {
            throw new IllegalArgumentException("folder has no features or stored specs: " + relative);
        }
        for (String spec : specs) enableSpec(project, spec, enabled);
        for (Path file : features) {
            String path = StorePaths.normalizeRelative(project.toAbsolutePath().normalize()
                    .relativize(file.toAbsolutePath().normalize()).toString());
            GherkinRewrite.setIgnored(project, path, 0, !enabled);
        }
        String key = StorePaths.normPath(relative);
        try (StoreDatabase database = StoreDatabase.open(project);
             var statement = database.connection().prepareStatement("""
                     INSERT INTO folders(folder_key, norm_path, enabled) VALUES (?, ?, ?)
                     ON CONFLICT(folder_key) DO UPDATE SET enabled = excluded.enabled, norm_path = excluded.norm_path
                     """)) {
            statement.setString(1, key);
            statement.setString(2, key);
            statement.setInt(3, enabled ? 1 : 0);
            statement.executeUpdate();
        }
    }

    private static int tagCommand(Path project, List<String> tokens, PrintStream stdout, PrintStream stderr) {
        String verb = action(tokens);
        if (!"add".equals(verb) && !"remove".equals(verb)) {
            stderr.println("error: Unknown Store tag command: " + (verb.isEmpty() ? "tag" : verb));
            stderr.println("fix: store tag add|remove --feature=<path> --scenario=<ord-or-name> --tag=<tag>");
            return 2;
        }
        String feature = option(tokens, "--feature=");
        String scenario = option(tokens, "--scenario=");
        String tag = option(tokens, "--tag=");
        if (feature == null || feature.isBlank() || scenario == null || scenario.isBlank() || tag == null || tag.isBlank()) {
            stderr.println("error: store tag needs --feature, --scenario, and --tag");
            stderr.println("fix: store tag " + verb + " --feature=<path> --scenario=<ord-or-name> --tag=<tag>");
            return 2;
        }
        try {
            GherkinRewrite.setTag(project, feature, scenario, tag, "add".equals(verb));
            String token = tag.startsWith("@") ? tag : "@" + tag;
            StoreLog.log(project, "enable", feature + "#" + scenario, ("add".equals(verb) ? "tag-add " : "tag-remove ") + token);
            if (json(tokens)) {
                stdout.println("{\"ok\":true,\"command\":\"tag\",\"action\":\"" + verb + "\",\"feature\":\""
                        + jsonEscape(feature) + "\",\"scenario\":\"" + jsonEscape(scenario)
                        + "\",\"tag\":\"" + jsonEscape(token) + "\"}");
            } else {
                stdout.println("tag " + verb + " " + feature + "#" + scenario + " " + token);
            }
            return 0;
        } catch (RuntimeException failure) {
            stderr.println("error: " + failure.getMessage());
            stderr.println("fix: store tag " + verb + " --feature=<path> --scenario=<ord-or-name> --tag=<tag>");
            return 1;
        }
    }

    private static int varCommand(Path project, List<String> tokens, PrintStream stdout, PrintStream stderr) {
        String verb = action(tokens);
        try {
            return switch (verb) {
                case "list" -> varList(project, json(tokens), stdout);
                case "set" -> varSet(project, tokens, stdout, stderr);
                case "enable" -> varEnable(project, tokens, stdout, stderr);
                default -> {
                    stderr.println("error: Unknown Store var command: " + (verb.isEmpty() ? "var" : verb));
                    stderr.println("fix: store var list|set|enable");
                    yield 2;
                }
            };
        } catch (IllegalArgumentException failure) {
            stderr.println("error: " + failure.getMessage());
            stderr.println("fix: store var list|set|enable");
            return 1;
        } catch (Exception failure) {
            stderr.println("error: " + failure.getMessage());
            stderr.println("fix: store var list|set|enable");
            return 1;
        }
    }

    private static int varList(Path project, boolean json, PrintStream stdout) throws Exception {
        try (StoreDatabase database = StoreDatabase.open(project)) {
            List<StoreRunVariables.Row> rows = StoreRunVariables.list(database.connection());
            if (json) {
                StringBuilder body = new StringBuilder();
                body.append("{\"command\":\"var list\",\"count\":").append(rows.size()).append(",\"vars\":[");
                for (int index = 0; index < rows.size(); index++) {
                    if (index > 0) body.append(',');
                    StoreRunVariables.Row row = rows.get(index);
                    body.append("{\"name\":\"").append(jsonEscape(row.name()))
                            .append("\",\"value\":\"").append(jsonEscape(row.value()))
                            .append("\",\"enabled\":").append(row.enabled())
                            .append(",\"source\":\"").append(jsonEscape(row.sourceFile())).append("\"}");
                }
                body.append("]}");
                stdout.println(body);
            } else {
                stdout.println("vars " + rows.size());
                for (StoreRunVariables.Row row : rows) {
                    stdout.println(row.name() + " enabled=" + (row.enabled() ? 1 : 0)
                            + " source=" + row.sourceFile() + " value=" + row.value());
                }
            }
            return 0;
        }
    }

    private static int varSet(Path project, List<String> tokens, PrintStream stdout, PrintStream stderr) throws Exception {
        if (tokens.size() < 4 || tokens.get(2).startsWith("--") || tokens.get(3).startsWith("--")) {
            stderr.println("error: store var set needs a name and a value");
            stderr.println("fix: store var set <name> <value>");
            return 2;
        }
        String name = tokens.get(2);
        String value = tokens.get(3);
        boolean main = StoreScope.current().primary();
        try (StoreDatabase database = StoreDatabase.open(project)) {
            StoreRunVariables.set(database.connection(), project, name, value, main);
        }
        if (StoreSecrets.highEntropy(value) && !StoreSecrets.secretName(project, name)) {
            stderr.println(StoreSecrets.warning(name));
        }
        if (json(tokens)) {
            stdout.println("{\"ok\":true,\"command\":\"var set\",\"name\":\"" + jsonEscape(name)
                    + "\",\"wroteFile\":" + main + "}");
        } else {
            stdout.println("var set " + name + (main ? " file" : " sandbox"));
        }
        return 0;
    }

    private static int varEnable(Path project, List<String> tokens, PrintStream stdout, PrintStream stderr) throws Exception {
        if (tokens.size() < 3 || tokens.get(2).startsWith("--")) {
            stderr.println("error: store var enable needs a name");
            stderr.println("fix: store var enable <name> --on|--off");
            return 2;
        }
        String name = tokens.get(2);
        boolean on = has(tokens, "--on");
        boolean off = has(tokens, "--off");
        if (on == off) {
            stderr.println("error: store var enable needs --on or --off");
            stderr.println("fix: store var enable " + name + " --on|--off");
            return 2;
        }
        try (StoreDatabase database = StoreDatabase.open(project)) {
            StoreRunVariables.enable(database.connection(), project, name, on);
        }
        if (json(tokens)) {
            stdout.println("{\"ok\":true,\"command\":\"var enable\",\"name\":\"" + jsonEscape(name)
                    + "\",\"enabled\":" + on + "}");
        } else {
            stdout.println("var enable " + name + " " + (on ? "on" : "off"));
        }
        return 0;
    }

    private static int conflictsCommand(Path project, List<String> tokens, PrintStream out, PrintStream err) {
        String action = tokens.size() > 1 && !tokens.get(1).startsWith("--") ? tokens.get(1) : "";
        try {
            if ("show".equals(action)) return conflictShow(project, tokens, out, err);
            if ("choose".equals(action)) return conflictChoose(project, tokens, out, err);
            return conflicts(project, json(tokens), out, err);
        } catch (StoreConflictChoice.Usage failure) {
            err.println("error: " + failure.getMessage());
            err.println("fix: " + failure.fix());
            return 2;
        } catch (StoreConflictChoice.Refusal failure) {
            err.println("error: " + failure.getMessage());
            err.println("fix: " + failure.fix());
            return 1;
        } catch (IllegalArgumentException failure) {
            err.println("error: " + failure.getMessage());
            err.println("fix: store conflicts show <relative-path>");
            return 2;
        } catch (Exception failure) {
            err.println("error: " + failure.getMessage());
            err.println("fix: store conflicts");
            return 1;
        }
    }

    private static int conflictShow(Path project, List<String> tokens, PrintStream out, PrintStream err)
            throws Exception {
        if (tokens.size() < 3 || tokens.get(2).startsWith("--")) {
            err.println("error: store conflicts show needs a relative path");
            err.println("fix: store conflicts show <relative-path>");
            return 2;
        }
        StoreConflictChoice.View view = StoreConflictChoice.show(project, tokens.get(2));
        out.println(json(tokens) ? StoreConflictChoice.showJson(view) : StoreConflictChoice.showText(view));
        return 0;
    }

    private static int conflictChoose(Path project, List<String> tokens, PrintStream out, PrintStream err)
            throws Exception {
        if (tokens.size() < 3 || tokens.get(2).startsWith("--")) {
            err.println("error: store conflicts choose needs a relative path");
            err.println("fix: store conflicts choose <relative-path> --keep=db|file");
            return 2;
        }
        String keep = option(tokens, "--keep=");
        if (keep == null || keep.isBlank()) {
            err.println("error: store conflicts choose needs --keep=db|file");
            err.println("fix: store conflicts choose <relative-path> --keep=db|file");
            return 2;
        }
        StoreConflictChoice.View view = StoreConflictChoice.choose(project, tokens.get(2), keep);
        if (json(tokens)) out.println(StoreConflictChoice.chooseJson(view, keep));
        else out.print(StoreConflictChoice.chooseText(view, keep));
        return 0;
    }

    private static int conflicts(Path project, boolean json, PrintStream out, PrintStream err) {
        try {
            List<StoreQuery.Conflict> conflicts = StoreQuery.conflicts(project);
            StoreLog.log(project, "query", "conflicts", "list " + conflicts.size());
            if (json) out.println(StoreQuery.conflictsJson(conflicts));
            else {
                out.println("conflicts " + conflicts.size());
                for (StoreQuery.Conflict conflict : conflicts) out.println(conflict.message());
            }
            return conflicts.isEmpty() ? 0 : 1;
        } catch (Exception failure) {
            err.println("error: " + failure.getMessage());
            err.println("fix: store conflicts");
            return 1;
        }
    }

    private static void printFile(PrintStream out, StoreQuery.FileDetail detail) {
        StoreQuery.FileSummary file = detail.summary();
        out.println("path " + file.path());
        out.println("sourceType " + file.sourceType());
        out.println("edited " + (file.edited() ? "yes" : "no"));
        out.println("bytes " + file.bytes());
        out.println("contentHash " + file.contentHash());
        out.println("lastSyncedHash " + file.lastSyncedHash());
        if (detail.text() != null) {
            out.println("text");
            out.print(detail.text());
            if (!detail.text().endsWith("\n")) out.println();
        } else {
            out.println("binary yes");
        }
    }

    private static String action(List<String> tokens) {
        if (tokens.size() < 2 || tokens.get(1).startsWith("--")) return "";
        return tokens.get(1);
    }

    private static int feature(Path project, List<String> tokens, PrintStream out, PrintStream err) {
        String action = tokens.size() < 2 || tokens.get(1).startsWith("--") ? "" : tokens.get(1);
        if ("scenario".equals(action) || "step".equals(action) || "scenarios".equals(action) || "steps".equals(action)) {
            return rejectStructured(err);
        }
        if (!"put".equals(action)) {
            err.println("error: Unknown Store feature command: " + (action.isEmpty() ? "feature" : action));
            err.println("fix: store feature put <relative-path> --file=<path>");
            return 2;
        }
        try {
            String path = arg(tokens, 2, "feature put needs a relative path");
            if (!path.toLowerCase(java.util.Locale.ROOT).endsWith(".feature")) {
                throw new IllegalArgumentException("feature put needs a .feature path: " + path);
            }
            byte[] raw = featureBytes(project, tokens);
            StoreFiles.Row row = StoreContent.put(project, path, raw);
            out.println("feature " + row.path() + " edited=1 bytes=" + row.raw().length);
            return 0;
        } catch (Exception failure) {
            err.println("error: " + failure.getMessage());
            err.println("fix: store feature put <relative-path> --file=<path>");
            return 1;
        }
    }

    private static int rejectStructured(PrintStream err) {
        err.println("error: " + StoreContent.STRUCTURED_EDIT);
        err.println("fix: store feature put <relative-path> --file=<path>");
        return 1;
    }

    private static byte[] featureBytes(Path project, List<String> tokens) throws java.io.IOException {
        String text = option(tokens, "--text=");
        String file = option(tokens, "--file=");
        if (text != null && file != null) {
            throw new IllegalArgumentException("feature put accepts --text or --file, not both");
        }
        if (file != null) {
            Path path = Path.of(file);
            if (!path.isAbsolute()) path = project.resolve(file);
            if (!Files.isRegularFile(path)) {
                throw new IllegalArgumentException("feature file not found: " + file);
            }
            return Files.readAllBytes(path);
        }
        if (text != null) return text.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        throw new IllegalArgumentException("feature put needs --text or --file");
    }

    private static int history(Path project, List<String> tokens, PrintStream out, PrintStream err) {
        String action = tokens.size() < 2 || tokens.get(1).startsWith("--") ? "list" : tokens.get(1);
        try {
            return switch (action) {
                case "list" -> {
                    List<StoreHistory.Run> runs = StoreHistory.list(project);
                    if (runs.isEmpty()) out.println("runs 0");
                    for (StoreHistory.Run run : runs) {
                        out.println(run.id() + " " + run.status() + " " + run.startedAt()
                                + " passed=" + run.passed() + " failed=" + run.failed());
                    }
                    yield 0;
                }
                case "show" -> {
                    String id = arg(tokens, 2, "history show needs a run id");
                    StoreHistory.Run run = StoreHistory.find(project, id);
                    if (run == null) {
                        err.println("error: run not found: " + id);
                        err.println("fix: store history list");
                        yield 1;
                    }
                    if (json(tokens)) {
                        out.println(RunSnapshot.historyJson(project, run));
                    } else {
                        out.println("run " + run.id() + " status " + run.status());
                        out.println("started " + run.startedAt());
                        out.println("scenario " + run.scenario());
                        out.println("passed " + run.passed());
                        out.println("failed " + run.failed());
                        if (!run.note().isBlank()) out.println("note " + run.note());
                        String headId = RunSnapshot.headId(project, id);
                        if (!headId.isBlank()) out.println("snapshot head " + headId);
                        for (StoreHistory.LogLine line : StoreHistory.logs(project, id)) {
                            out.println(line.loggedAt() + " " + line.entity() + " " + line.message());
                        }
                    }
                    yield 0;
                }
                case "record" -> {
                    String from = option(tokens, "--from=");
                    StoreHistory.Draft imported = from == null ? null : StoreHistory.fromDiagnostic(project, from);
                    String id = historyId(tokens, imported);
                    StoreHistory.Run run = StoreHistory.record(project, new StoreHistory.Draft(
                            id,
                            first(option(tokens, "--started="), imported == null ? null : imported.startedAt()),
                            first(option(tokens, "--status="), imported == null ? null : imported.status()),
                            first(option(tokens, "--scenario="), imported == null ? null : imported.scenario()),
                            integer(option(tokens, "--passed="), imported == null ? 0 : imported.passed()),
                            integer(option(tokens, "--failed="), imported == null ? 0 : imported.failed()),
                            first(option(tokens, "--note="), imported == null ? "" : imported.note()),
                            first(option(tokens, "--entity="), imported == null ? "run" : imported.entity()),
                            option(tokens, "--message=")),
                            historyLinks(tokens));
                    out.println("run " + run.id() + " status " + run.status());
                    if (from != null) {
                        int artifacts = StoreArtifacts.linkRetained(project, run.id(), from, null);
                        out.println("artifacts " + artifacts);
                    }
                    yield 0;
                }
                case "retain" -> {
                    int days = integer(option(tokens, "--days="), StoreHistory.days());
                    long maxBytes = whole(option(tokens, "--max-bytes="), StoreHistory.maxBytes());
                    StoreHistory.RetainResult result = StoreHistory.retain(project, days, maxBytes);
                    out.println(result.line());
                    boolean present = StorePaths.ready(project);
                    out.println("database " + (present ? "present" : "missing"));
                    yield 0;
                }
                default -> {
                    err.println("error: Unknown Store history command: " + action);
                    err.println("fix: store help");
                    yield 2;
                }
            };
        } catch (Exception failure) {
            err.println("error: " + failure.getMessage());
            err.println("fix: store history list");
            return 1;
        }
    }

    private static List<StoreHistory.Link> historyLinks(List<String> tokens) {
        List<StoreHistory.Link> links = new ArrayList<>();
        for (String token : tokens) {
            if (!token.startsWith("--link=")) continue;
            String body = token.substring("--link=".length()).trim();
            int hash = body.indexOf('#');
            if (hash <= 0 || hash >= body.length() - 1 || body.indexOf('#', hash + 1) >= 0) {
                throw new IllegalArgumentException("history link must be Type#id");
            }
            links.add(new StoreHistory.Link(body.substring(0, hash), body.substring(hash + 1)));
        }
        return links;
    }

    private static String historyId(List<String> tokens, StoreHistory.Draft imported) {
        if (tokens.size() >= 3 && !tokens.get(2).startsWith("--")) return tokens.get(2);
        if (imported != null && imported.id() != null && !imported.id().isBlank()) return imported.id();
        throw new IllegalArgumentException("history record needs a run id");
    }

    private static String option(List<String> tokens, String prefix) {
        for (String token : tokens) {
            if (token.startsWith(prefix)) return token.substring(prefix.length());
        }
        return null;
    }

    private static String first(String chosen, String fallback) {
        return chosen == null || chosen.isBlank() ? fallback : chosen;
    }

    private static int integer(String raw, int fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException failure) {
            throw new IllegalArgumentException("expected an integer: " + raw);
        }
    }

    private static long whole(String raw, long fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        try {
            return Long.parseLong(raw.trim());
        } catch (NumberFormatException failure) {
            throw new IllegalArgumentException("expected an integer: " + raw);
        }
    }

    private static String arg(List<String> tokens, int index, String message) {
        if (index >= tokens.size() || tokens.get(index).startsWith("--")) {
            throw new IllegalArgumentException(message);
        }
        return tokens.get(index);
    }

    private static int entity(Path project, List<String> tokens, PrintStream out, PrintStream err) {
        String action = tokens.size() < 2 ? "help" : tokens.get(1);
        boolean force = has(tokens, "--force");
        try {
            return switch (action) {
                case "list" -> {
                    List<StoreEntities.Entity> entities = StoreEntities.list(project);
                    if (entities.isEmpty()) out.println("entities 0");
                    for (StoreEntities.Entity entity : entities) {
                        out.println(entity.type() + " " + entity.id() + " " + entity.version());
                    }
                    yield 0;
                }
                case "get" -> {
                    String type = arg(tokens, 2);
                    String id = arg(tokens, 3);
                    StoreEntities.Entity entity = StoreEntities.get(project, type, id);
                    if (entity == null) {
                        err.println("error: entity not found: " + type + " " + id);
                        err.println("fix: store entity list");
                        yield 1;
                    }
                    out.write(StoreEntities.canonicalFile(entity.type(), entity.id(), entity.version(), entity.payloadJson()));
                    yield 0;
                }
                case "put" -> {
                    String type = arg(tokens, 2);
                    String id = arg(tokens, 3);
                    String payload = payload(project, tokens);
                    Integer version = version(tokens);
                    StoreEntities.Entity entity = StoreEntities.put(project, type, id, version, payload);
                    out.println("entity " + entity.type() + " " + entity.id() + " version " + entity.version());
                    yield 0;
                }
                case "remove" -> {
                    String type = arg(tokens, 2);
                    String id = arg(tokens, 3);
                    if (!StorePaths.ready(project)) {
                        err.println("error: entity not found: " + type + " " + id);
                        yield 1;
                    }
                    boolean removed = StoreEntities.remove(project, type, id, force);
                    if (!removed) {
                        err.println("error: entity not found: " + type + " " + id);
                        yield 1;
                    }
                    out.println("removed " + type + " " + id);
                    yield 0;
                }
                case "export" -> {
                    StoreEntities.ExportResult result = StoreEntities.export(project, force);
                    out.println(result.line());
                    for (String conflict : result.conflictPaths()) err.println("conflict: " + conflict);
                    yield result.conflicts() > 0 ? 1 : 0;
                }
                case "use" -> {
                    String type = arg(tokens, 2);
                    String id = arg(tokens, 3);
                    StoreEntities.Usage usage = StoreEntities.note(
                            project,
                            option(tokens, "--step="),
                            type,
                            id,
                            option(tokens, "--field="),
                            option(tokens, "--operation="),
                            option(tokens, "--value-ref="));
                    out.println("usage " + usage.usageId() + " " + usage.operation() + " "
                            + usage.type() + "#" + usage.id()
                            + " field=" + (usage.field() == null ? "" : usage.field())
                            + " ref=" + usage.valueRef());
                    yield 0;
                }
                default -> {
                    err.println("error: Unknown Store entity command: " + action);
                    err.println("fix: store help");
                    yield 2;
                }
            };
        } catch (Exception failure) {
            err.println("error: " + failure.getMessage());
            err.println("fix: store help");
            return failure.getMessage() != null && failure.getMessage().startsWith("conflict:") ? 1 : 1;
        }
    }

    private static String arg(List<String> tokens, int index) {
        if (index >= tokens.size() || tokens.get(index).startsWith("--")) {
            throw new IllegalArgumentException("entity command needs a type and an id");
        }
        return tokens.get(index);
    }

    private static Integer version(List<String> tokens) {
        for (String token : tokens) {
            if (token.startsWith("--version=")) return Integer.valueOf(token.substring("--version=".length()));
        }
        return null;
    }

    private static String payload(Path project, List<String> tokens) throws java.io.IOException {
        for (String token : tokens) {
            if (token.startsWith("--payload=")) return token.substring("--payload=".length());
            if (token.startsWith("--payload-file=")) {
                String raw = token.substring("--payload-file=".length());
                Path file = Path.of(raw);
                if (!file.isAbsolute()) file = project.resolve(raw);
                return Files.readString(file);
            }
        }
        throw new IllegalArgumentException("entity put needs --payload or --payload-file");
    }

    private static String metaOrZero(Connection connection, String key) throws SQLException {
        String value = UniversalEntity.meta(connection, key);
        if (value == null || value.isBlank()) return "0";
        return value.trim();
    }

    private static int count(StoreDatabase database, String sql) throws SQLException {
        try (var statement = database.connection().createStatement();
             var rows = statement.executeQuery(sql)) {
            return rows.next() ? rows.getInt(1) : 0;
        }
    }

    private static void printFailure(PrintStream err, String message, String fix) {
        String text = message == null || message.isBlank() ? "Store command failed" : message;
        String error = text;
        String hint = fix;
        int split = text.indexOf('\n');
        if (split >= 0) {
            error = text.substring(0, split);
            String rest = text.substring(split + 1).trim();
            if (rest.startsWith("fix:")) hint = rest.substring(4).trim();
        }
        if (error.startsWith("error:")) error = error.substring(6).trim();
        err.println("error: " + error);
        err.println("fix: " + hint);
    }

    private static Path project(List<String> tokens) {
        for (int index = 0; index < tokens.size(); index++) {
            String token = tokens.get(index);
            if (token.startsWith("--project=")) {
                return Path.of(token.substring("--project=".length())).toAbsolutePath().normalize();
            }
            if ("--project".equals(token) && index + 1 < tokens.size()) {
                return Path.of(tokens.get(index + 1)).toAbsolutePath().normalize();
            }
        }
        return Path.of("").toAbsolutePath().normalize();
    }

    private static boolean json(List<String> tokens) {
        return has(tokens, "--json");
    }

    private static boolean has(List<String> tokens, String flag) {
        return tokens.contains(flag);
    }
}
