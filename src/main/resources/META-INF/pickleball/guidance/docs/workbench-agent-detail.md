# Workbench agent detail

Moved out of the first-read guide. Read `docs/consumer-agent-guide.md` first. This file keeps the longer notes. Each rule in the first-read guide is stated once there.

Iframe lookup, typing, shell quoting, the capability matrix, and expected timings are in [Iframe-heavy apps](iframe-apps.md).

# Pickleball Consumer Agent Guide

This is the canonical AI-agent contract for projects that consume Pickleball as a Maven dependency.

A consumer project may contain only a short `AGENTS.md` bridge. That bridge uses Pickleball Workbench (`tools.dscode.launcher.PickleballWorkbenchLauncher`) `export-guidance` to materialize the version-matched guidance embedded in the installed Pickleball dependency. When this file is materialized as `.pickleball/AGENT-GUIDE.md`, supporting documentation is under `.pickleball/docs/` and a curated reference snapshot of Pickleball's executable Maven consumer is under `.pickleball/maven-consumer-project/`. Full `docs/` and the snapshot stay exported for on-demand lookup. Do not dump them into first-read context.

## Push channel and warm path

`events --follow --until=text=hello --timeout=30` tails `.pickleball/agent-events.jsonl` and exits 0 on the first match. With no `--cursor` it starts at the end of the file, so earlier lines are not returned. `--cursor=0` still reads from the start. `--until=human` matches a non-agent chat message, an answer, or an agent-UI click, not a keystroke and not a generic page click. `--timeout=0` checks once. `--type` filters `type` or `event`. Own `source=agent` lines are hidden unless `--echo` or `--from=any`. The page calls `pkbSurface` for panel send, click, answer, guide step, and checklist tick (a sensitive answer stores `filled`, not the value). A panel bubble is `sending` at once and `delivered` when that binding accepts it; `chat-poll` marks it `read`. The same three states are on callout buttons, question choices, guide steps, and checklist rows. A click on an agent-placed control pushes that control's own label, not the whole card. `ask-and-wait` splits `--choices` on commas or a JSON array into one button each, returns only the clicked choice, shows `Answer sent: <choice>` for about 1.5 seconds, and still returns an answer that is already stored when the worker call is tight. A guide input step ends on Enter, blur, or a match with `expect` (not a typing pause), finds a digit-leading id, and refuses a missing current target without listing it in the Guide tab. Field step-done badges are removed when the guide ends, and a finished guide leaves that list. Chat shows an unread count while a guide keeps the panel on Guide. An unread agent message stays unread after the chat pops back in. Pin, checklist, and status are cards; a checklist has real checkboxes (`--id` is the placement id, `--check` is the 1-based `data-pkb-check` row). Cards park clear of the top-left logo and can be dragged. After a reload, including `location.href`, the binding is added again. Mutations are opt-in (`window.__pkbPushMutations`) and debounced 50 ms. The stream keeps 20 lines a second and records the rest as one `dropped` line. The same file is the one cursor: `--cursor` is the line to start after, and the reply's `nextCursor` is the next line.

`export-guidance --warm` writes `classpath.cache`, runs `controller-start`, discards one ping, and prints `warm=true`, `classpath=`, `pingMs=`, and `pingExit=`. `pingMs` is that second ping and is the warm-verb measurement (target at most 1 s). That target is a controller that is already up. A fresh JVM that loads the launcher and runs one verb is a different clock (about 1.1-1.2 s on a 2-CPU host). The check for that process allows 2 s and still fails a multi-second stall. The launcher then sends agent verbs to that controller. A down or unreachable controller does not wait and does not auto-start: the verb runs in this process. Liveness is `ProcessHandle` plus a loopback connect, not `/proc`, so Windows and Linux match. `controller-start` uses `classpath.cache` or this program's classes, not a wrapper `java.class.path` that lacks `PkbMain`. `PKB_NO_AGENT_HOP=1` still stays in-process. `live-stop --all` stops the start host, project-scoped orphan Chrome, and the controller, including after other verbs hopped into that controller. It runs in this process and does not leave the host running. It does not stop a Workbench worker. The page engine is Chrome DevTools. `--engine=selenium` and `--browser=selenium` are rejected. `observe --request` keeps `Network.requestWillBeSent` and `observe --response` keeps response and loading rows; `*` keeps that kind. `observe --follow` and log-tail `--follow` read once and return in this process. `events --follow` starts at the beginning of the file unless `--cursor` is set. `selftest ui --component=feedback` checks sending, delivered, and read and does not need Chrome. A failed index keeps the larger of its failure count and the Surefire count. Agent replies drop `PKB-AGENT`, `WARN:`, and `WARNING:` lines. A short id drops a ref longer than 72 characters and a string handle longer than 48 characters. Quotes in those rows lose one escape level.

Reads (`snap`, `find`, `chat-poll`, `ui-poll`, `overlay-poll`, `inspect-page`, `events --follow`) take `--format=lines|json`, `--fields`, `--where`, `--limit`, `--budget`, `--group=type|role`, `--priority=on`, and `--echo=hide`. Projection uses comma-separated, case-sensitive keys and reports unknown names. Keep the default format or select one explicitly with `--format`. Browser event reads project `rows` with `--fields=<a,b>` and select the newest matching rows with an explicit positive limit. On CLI agent replies such as `find` and `snap`, add `--compact` to keep the items and continuation token with less metadata and one error in the reply. Priority order is human, answer, click, mutation, agent, system. Find and snap JSON hits are an element record: `handle`, `identity`, `role`, `name`, `tag`, `bounds`, `backendNodeId`, and `frame`, plus a present `ref`, `visible`, `enabled`, `interactive`, `via`, `shadow`, `shadow_path`, or collaboration key. Snap lines still print `id=`. Text is trimmed and zero-width characters are removed. A shrunk inspect keeps the first phrase and one `- element` line, plus the first xpath.

## Human-value distinction

When instructional text includes a concrete value, quote that value. Write `Enter "abc" in this textbox`, not `Enter abc in this textbox`. Overlays, callouts, guides, question cards, the step editor, chat, the recording script, and HTML report titles paint each quoted span as a `.pkb-value` chip (monospace, bold, a light background). The quote characters stay in the text, so a copy of the sentence still contains `"abc"`. A guide `expect` is quoted inside the step sentence when the sentence does not already quote it. The stored answer from `ask-and-wait` stays the clicked label. The card confirms with `Answer sent: Alpha`.

## Injected-element tagging

Every node Pickleball injects through the API or MCP carries `data-pkb-meta="true"`. `data-pkb-purpose` names the role and may list more than one token: `panel`, `guide`, `placement`, `editor`, `callout`, `recorder`, or `layer`. A placement callout uses `placement callout`. An `id` or `data-pkb-id` is prefixed with `pkb-` only when one is already assigned, and an id that already starts with `pkb-` is left as it is. A magnifier copy stays without an `id`. A highlight restyles the page control and does not tag it.

Recording ignores a tagged node, so a click on the panel, the editor, the recording bar, the dock, a guide, or a placement is not a reusable step. An agent `act --ref` on that control is not a step either. A short id such as `s1.h185` is never the quoted step label; a page control uses its accessible name, or the role alone when it has none. `record --stop` closes the step editor. `record --popin --panel=editor` and `record --popout --panel=editor` after stop report "no active recording" and do not cover the page. Select injected UI with `[data-pkb-meta="true"]` or `[data-pkb-purpose~="panel"]`. Page controls take precedence in ordinary text searches. To inspect agent paint from the helper view, use `snap --include=placements` or `find --query=Pinned-note --purpose=placement`. Snap identifies each placement by kind and ID and shows active highlight and tab badge fields.

## Person-facing names

The panel tabs are Chat, Guide, and Recorder. The tab ids stay `chat`, `steps`, and `record`. The step editor is the Steps window. Minimizing or closing the panel leaves a pill at the bottom-right. Minimizing or closing the step editor leaves a pill at the bottom-left. Either pill reopens that window. The recording bar title is Recording or Paused. Its buttons are Pause or Resume, Keep step, and Drop step. The event actions stay `accept` and `reject`. A finished guide leaves the Guide list and clears its badges. An empty Guide tab says No guide yet. The unread count is hidden while the person is looking at Chat on the page. A drag of the panel, the editor, or a card pushes `{type:card, action:drag, x, y, id}`. Labels use the same light panel chip as the cards.

## Historical dashboard

`dashboard` writes one static HTML file from the embedded store. It does not start a server and it does not change the store. The page has sticky filters (status, feature, entity or case, text, rewind), a colored timeline, and a count of the runs on screen. Clear resets the filters. Clicking a business entity or a case id fills the entity filter. Clicking a common error fills the text filter. A run's links are grouped under Features, Data, Artifacts, and Commit. Open the file from the Tracking tab or from the CLI. The default path is `.pickleball/dashboard/index.html`.

`dashboard query` is the agent read. It prints one JSON object and does not write the store. Use `--from`, `--to`, `--status`, `--feature`, `--entity`, `--text`, `--element`, and `--limit`. `--element` matches step text, scenario keys, artifact paths, entity ids, and log lines. Each run has `name`, `ref`, `status`, `scenarios`, `artifacts`, `data`, and `summary`. MCP `workbench_dashboard_query` forwards the same flags. This is separate from history-query and from the store query read.

`dashboard xref` links the live element to that history. Pass `--id`, `--selector`, or `--role` and `--name`. Every hint must match. The JSON has runs, scenario paths, log excerpts, screenshot paths, and other runs that overlap in time. It always includes summary, overlay, and chat text. Pass the overlay text to the overlay verb, or put the chat text in chat. `--window` writes one HTML file and does not open a browser. MCP `workbench_dashboard_xref` forwards that command.

`dashboard overlap` groups runs that were active at the same time and lists a failure line only when at least two runs in that group share it. A blank finish is a point at the start. Use `--from` and `--to` to keep one window. When a failure looks intermittent, run overlap first, then xref for the element on the page. MCP `workbench_dashboard_overlap` forwards that command.

Unattended recipes and the human-participation script for feedback, the step editor, recording noise, and these dashboard reads are in `docs/collaborative-self-test.md`. The human script is not an unattended regression.

## Tool chooser

Pickleball Workbench is the one front door. It is a Java program launched from the consumer project, not a GUI requirement. Do not open the GUI for your own testing. Open it to show a person a specific run, or when they ask. Close it when you are done showing it. While testing for yourself, stay headless. Opening the window loads the run you already have. It does not start a second test. Do not click the JavaFX or WebView UI.

Run the project's own wrapper. Pick the script from the OS. Do not require a machine-wide Maven or Gradle install. On Windows use `mvnw.cmd` or `gradlew.bat`. Otherwise use `mvnw` or `gradlew`. If that script is absent and the wrapper jar is present, run `java -jar` on `.mvn/wrapper/maven-wrapper.jar` or `gradle/wrapper/gradle-wrapper.jar`. Discover, confirm, and project sync already invoke that wrapper. MCP and launcher tools stay Pickleball actions (`discover`, `confirm`, `isolate`, `execute-step`, `status`, `events`, `stop`, `open-scenario`, `example`, `play`, `pkb_example`, and the other session commands). There is no general Maven or Gradle tool.

The Workbench GUI is only a lightweight head over state and controls that already exist under the hood. Agents have direct access to that state and those controls, and direct control of the GUI controls, so they can collaborate with a person or present data and reports in the window. The GUI must not own behavior the agents cannot reach. Do not click JavaFX or WebView from tests. Do not embed Maven or Gradle. Agents run the project wrapper.

From the consumer project, with Pickleball on the test classpath (`classpathScope=test`), use that wrapper and the same exec invocation as the project pointer; only change `-Dexec.args`:

```text
mvnw -q org.codehaus.mojo:exec-maven-plugin:3.5.0:java "-Dexec.mainClass=tools.dscode.launcher.PickleballWorkbenchLauncher" "-Dexec.classpathScope=test" "-Dexec.args=discover"
```

Windows is the same command with `mvnw.cmd`. A Gradle consumer that exposes the launcher task uses `gradlew` or `gradlew.bat`. The launcher and the wrapper are argument arrays. Do not shell-quote those. Quote only when you paste a value into a PowerShell `-Command` string: single quotes, and an apostrophe is doubled (`WorkbenchShellQuoting`).

After a successful `discover` or `workspace-seed`, one-shots do not start the wrapper. The shared path is `java -cp @classpath.cache tools.dscode.launcher.PickleballWorkbenchLauncher <args>`. `classpath.cache` lives in the Workbench state root (`.pickleball/v/<version>/workbench` when `current.json` is complete, otherwise `.pickleball/workbench`). In PowerShell quote the at-file: `java -cp "@.pickleball/v/<version>/workbench/classpath.cache" tools.dscode.launcher.PickleballWorkbenchLauncher hint`. `.pickleball/open/pickleball-workbench.sh hint` (`.cmd` / `.ps1` on Windows) uses that cache when it is fresh. When the cache is missing or the build file is newer, the opener resolves the test classpath and runs `java -cp`, so a usage error exits 2. `help` with no cache still runs the launcher jar and `WorkbenchCliHelp`; it does not start Maven. `discover`, `confirm`, and `isolate` still use the wrapper when they build or launch a worker. A normal `mvn test` does not read the cache. `.pickleball/resolve-cache/<key>` stores one seeded workspace copy. The key is the property files, the test-class timestamp, the classpath fingerprint, the resolution inputs, and the resolve-cache format plus the running build. A cache written by an older build is not reused. A hit runs the same secret step as a miss: a runner secret with no project property stays a literal, and the same warning is printed. Delete that directory, or one key folder, to make the next seed capture again. A normal `mvn test` does not read the resolve cache.

Discover and confirm print one summary line and, unless `--quiet`, `console=.pickleball/runs/<id>/console/`. They do not print `# pkb-console` lines or the worker log. Direct/warm and the wrapper use that same report. `--quiet` prints only that summary line, plus `error:` and `fix:` when the launch itself failed. It also drops stderr lines that start with `WARN:` or `WARNING:` (a literal secret in the configs copy, a runner secret, a `--runvar` replacement) and still prints `fix:`. Tags, workspace, run id, the retained profile, and `NEXT:` stay off stdout; the console files and the snapshot are still written. An ordinary test failure is `summary status=FAILED` with no `error:` / `fix:`. `error:` / `fix:` is only a launch fault: the wrapper died before any scenario, or a failed run recorded zero steps. The cause is the last `Caused by:` line. A missing step count is not zero. Passed and failed counts on that summary are this launch only, so a PASSED line does not keep an earlier attempt's failures. Confirm accepts `--run-id` of a seeded workspace when no Discover snapshot exists. A second discover or confirm on a still-RUNNING run id moves the previous diagnostic tree to `attempts/<n>/diagnostic`; the summary and `query` count the new attempt only. A second discover, or isolate on a finished discover, is refused and that tree is not moved. confirm on that id still launches and does not move it. Confirm uses that run's snapshot, not a later snapshot stored for the same agent. A runner-computed secret that is not in project properties is stored as the value and warned from `hint` and `workspace-seed`. `query` writes the agent id from `--agent` or from that run's `record.json`.

Same launcher for `hint`, `discover`, `confirm`, `plan`, `resolve-runvars`, `workspace-show`, `workspace-edit`, `workspace-seed`, `short-log`, `note`, `inbox`, `finish`, `presence`, `post`, `history`, `gc-runs`, `gc-versions`, `use-version`, `isolate`, `execute-step`, `status`, `events`, `stop`, `open-scenario`, `example`, `play`, `from-here`, `pause`, `insert-step`, `update-step`, `diagnostic-run`, `save`, `refresh`, `session-sync`, `worker-start`, `worker-restart`, `worker-stop`, `open-window`, `close-window`, `show-run`, `inspect-page`, `find-element`, `session list`, `session info`, `session hold`, and `session release` — change `exec.args` only. Agent browser control uses the same launcher: `observe`, `launch`, `windows`, `tabs`, `chat-send`, `chat-history`, `chat-poll`, `highlight`, `unhighlight`, `overlay`, `overlay-poll`, `overlay-remove`, `html-write`, `html-replace`, `html-insert`, `html-remove`, `html-cleanup`, `popup-open`, `popup-status`, `popup-close`, `capture-scenario`, and `capture-steps`.

`help` (or `--help`) prints that catalog. `help <command>` and `help --flag` print one usage line from `WorkbenchCliHelp` (the only usage table). An unknown command exits 2, names the closest command, and does not start the controller. The `fix:` line is that command, not another copy of `help`. A usage failure is `error:` then `fix:`. Deprecated `--runId`, `--agentId`, and `--to=all` still work and print one `notice:` line on stderr. `session info|hold|release --run-id=<id>` is the session id (not a diagnostic run id) and prints `notice: session <verb> --run-id is the session id`. `diagnostic-run --run=<id>` is the diagnostic pack. `--run-id` selects the live session and is the pack only when `--run` is omitted. `workspace-show`, `resolve-runvars`, `hint`, `plan`, `status`, and `events` take `--json` and then print one JSON object with no preamble. Launch timing is appended to `.pickleball/runs/<id>/launch-timing.txt` and stays off stderr unless `PKB_WORKBENCH_TIMING=1` or `-Dpkb_workbench_timing=true`.

The Workbench window is a view of a run you already have. `open-window --run-id=<id>` opens the one window on that run. `show-run --run-id=<id>` loads that run's record, logs, reports, and config. The window's run dropdown reads the same `.pickleball/runs/` directory. Neither command starts a test. `close-window` closes the window and leaves the run directory, a headless run, and the short log in place. A dedicated `ui` process exits when that last window closes. A window opened with `open-ui` inside a live controller does not exit that process. Play, step, and stop apply only to the one live run. Another agent may view a different run read-only and does not become a second driver of the live session. There is no Gherkin step that opens the window. An agent that can only run a scenario and cannot call the launcher cannot open it.

1. **Discover** — `-Dexec.args=discover` (optional `--tags` / `--name` / `--example` / `--retention` / `--select` / `--plan` / `--refresh` / `--agent` / `--runvar key=value`). Workbench seeds `.pickleball/runs/<run-id>/workspace/` once and launches with `-Dpkb_workspace` plus selection keys. The project browser is kept. `CHROME_HEADLESS` is used only when the project names no browser. `pkb_parallel=auto` stays `auto` in the workspace and is resolved at launch. A blank `pkb_reportingmode` is set to `diagnostic` on that copy before `--runvar` edits, so Discover writes `run-index.json` with a retained `pkb_run_profile`. An explicit mode is left alone. Override retention with `--retention=all|failed|none` (`--retention <value>` also works). Repeatable `--runvar` writes a non-selection key into the workspace and a selection key onto that launch. `environment` is stored as `pkb_environment`. A conflict warns and the flag wins. That flag is Workbench discover, confirm, and isolate only. It does not change a normal `mvn test`. It runs the consumer test through the project wrapper. Do not start a live worker to run the whole suite. Then read `run-catalog.json` and the retained `pkb_run_profile`. Trust `environment` and `browser` on `record.json`, and the same tokens on the summary line. `plan` (or `discover --plan`) resolves the same filters, including `path/file.feature:line`, and does not build or open a browser.
2. **Confirm** — `-Dexec.args=confirm --tags=... --name=... --example=...` uses the Discover run's workspace. Narrow tags, name, and example are selection keys for that launch. Never supply `pkb_run_profile` as input. `pkb_overriderunvars` is deprecated for Workbench and is not how confirm launches. `pkb_example` is not a tag. A normal Scenario counts as row 1. `--example='1 2 5 3.4 7-11'` keeps those Examples rows in each selected scenario. A classpath path with `%20`, or a Windows `\`, is decoded before that filter reads the feature. One unreadable feature is skipped with a warning and does not abort the run.
3. **Live debug** — When nobody is watching, `-Dexec.args=isolate` (alias `session-start`) starts one long-lived headless Workbench session from the last Discover snapshot and prints `ACK SESSION`. When a Workbench window is already open, do not start another session. Drive that session with the same commands so the person sees the result: `open-scenario`, `example`, `play`, `from-here`, `execute-step`, `pause`, `stop`, `diagnostic-run`, and the worker, save, and refresh commands. `example` is the same Examples-row filter as `pkb_example`. Play shows the first source-order match. Headless `pkb_example` still runs every match. Then `-Dexec.args=execute-step --text='...'`, `status`, `events`, and `stop`. Each launcher exec exits; the session stays up. A live session writes `.pickleball/runs/<run-id>/session/descriptor.json`. `session list` and `session info <sessionId> [--json]` print that file. `session hold <sessionId>` blocks the next step until `session release <sessionId>`. Use the descriptor to attach the DOM engine (in-repo Java control engine) to the browser Pickleball already owns. When the optional provider is on, the descriptor's `compositeSessionDir` is `.pickleball/runs/<runId>/session/composite` and `compositeSessionId` is the attached id. Join that session; do not attach a second time: `java -cp <resolved-consumer-classpath> tools.dscode.launcher.PickleballWorkbenchLauncher domengine --session-dir <compositeSessionDir> query --session <compositeSessionId> --css 'body'`. `composite` in older examples is the same verb set. Read [Direct-control handoff](direct-control-handoff.md) before attaching. Detach without closing the browser. A normal `mvn test` does not write the descriptor. `isolate` and `session-start` seed a missing `--run-id` from the project and then start the session. `workspace-seed --from-run` still copies a discover run.
4. **Emit the human handoff, then edit real consumer source** — write `.pickleball/investigations/<id>/` then in chat print the six-line bottom-line block (Gherkin/business first) plus `.pickleball/investigations/<id>/report.html`. Do not dump MCP transcripts, TRACE, or PNG analysis.

`hint` (alias `discover-hint`) is `-Dexec.args=hint` and prints how to seed, show, and edit `.pickleball/runs/<run-id>/workspace/runvars.properties` and `workspace/configs`, then launch with `-Dpkb_workspace` plus selection keys. It does not print a recommended `pkb_runvars` string. It still prints a dry-run resolve preview that does not start tests, and `NEXT: run discover`. That preview is not the launch. Discover seeds a workspace. `pkb_overriderunvars` is deprecated for Workbench. It still works for a plain `mvn test` that does not set `pkb_workspace`. Do not mix that deprecated input with `pkb_runvars` or `pkb_profile` on a Workbench launch. Do not open the GUI for your own testing. Open it to show a person a specific run, or when they ask. Close it when you are done showing it. While testing for yourself, stay headless. Opening the window loads the run you already have. It does not start a second test. If `workbench_*` tools already exist they are the same session, not a setup step.

Do not treat resolve-runvars as the environment Discover will use. After you edit the workspace, that preview is stale. A fresh preview matches a fresh normal launch: it constructs the consumer runner when that class is on the test classpath, so `globalTestDefaults()` and `globalTestProperties()` are included, and it reads property files only through `ProjectPropertySources` (classpath ISO-8859-1 on a normal launch, so UTF-8 bytes for é are not é; Workbench also reads project-root and `src/test/resources` files as UTF-8, and those same bytes are é). The preview prints the Workbench default `pkb_reportingmode=diagnostic`. A bad property file fails the command. The preview does not start tests. Discover launches from the saved copy, and hooks are not applied again. Trust the run record after Discover. `record.json` `environment` is the resolved value, or the token `unset` when `pkb_environment` was not set. `finish --status` accepts `PASSED`, `FAILED`, `EMPTY`, `TIMEOUT`, or `STOPPED`. `execute-step` without text exits 2 before it looks for a session. `play`, `from-here`, `pause`, `save`, `refresh`, `session-sync`, and `worker-start` / `worker-restart` / `worker-stop` are the same session commands the player window calls. With a healthy session they return `ACK`. Without one they exit 1 and do not start a test. `isolate --session-file=<path>` waits on that file; the default is the run's own session file.

### Workspace

Workbench resolves run vars once into `.pickleball/runs/<run-id>/workspace/runvars.properties` and copies configs to `workspace/configs`. Every launch mode passes only `-Dpkb_workspace` plus selection keys (`pkb_tags`, `pkb_name`, `pkb_example`, `pkb_features`, `pkb_parallel`, `pkb_run_id`, `pkb_agent_id`). Edit those files before the next start. The GUI Config tab and the run-var panel write the same files, atomically, and warn instead of overwriting a change already on disk.

- `workspace-show --run-id=<id>` prints `workspace=`, `fingerprint=`, the run vars, and each config path. A blank value is `""`. Every value is `source=hook`, `source=properties`, `source=default`, or `source=cli/override`. ` computed` is only a hook value (including a description built from user, machine, locale, and Java vendor, and a runner-set secret). Reseed those. A plain secret value prints as `<redacted>`. The `fix:` line names the runner hook when the key is not in a project property file, and names that file when it is. A stored `${protected:key}` or `$(protected:key)` prints as written. The same redaction is used for the `workspace-edit` replace warning, the discover and confirm `workspace-runvars=` line, and MCP tool JSON.
- `workspace-edit --run-id=<id> --runvar=key=value` writes a run var. `--config=<relative> --text=<body>` writes one config file. `--expect=<fingerprint>` from `workspace-show` refuses the write when the workspace changed.
- `workspace-seed --run-id=<id>` captures the consumer runner. `--from-run=<id>` copies an earlier workspace. `--reseed` replaces the existing one. `hint` prints the same uncompiled-runner warning as seed: compile tests, then `workspace-seed --reseed`. Hooks run at capture, not again at launch. A retained `pkb_run_profile` omits a `${protected:key}` that is not in project properties. The workspace file still keeps a runner secret that has no project property. A resolve-cache hit keeps that same literal and prints that same warning. `isolate` and `session-start` seed a missing `--run-id` from the project before the session starts and print `seeded run-id=`. The first isolate still copies the workspace, and that copy is the slow part. A one-scenario `discover` or `confirm` on a cold host is the scenario run. A live page uses `start` and does not wait on a worker restart. After the classpath cache exists, `java -cp @classpath.cache` is the fast path for a later one-shot. These notes do not claim a faster copy.

The project browser is kept. `CHROME_HEADLESS` is used only when the project names no browser. `pkb_parallel=auto` stays `auto` in the file and is resolved when the run starts. Isolate does not force `pkb_parallel=1`. One scenario is a selection, not a forced parallel count. The six context keys (`pkb_glue`, `pkb_features`, `pkb_datapath`, `pkb_callpath`, `pkb_componentpath`, `pkb_configpath`) are always written. A missing one is an error at launch. A blank value is allowed. Secrets in run vars are stored as `${protected:key}`, never the value. A literal secret in the configs copy is a warning and is not rewritten.

The current diagnostic attempt is `.pickleball/runs/<run-id>/diagnostic`. A second discover or confirm on a still-RUNNING run id moves the previous tree to `attempts/<n>/diagnostic`. A second discover, or isolate on a finished discover, is refused and that tree stays in `diagnostic/`. confirm on that id still launches and does not move it. A session isolate that exited before it was healthy moves `session/session.log` to `session/attempts/<n>/session.log`. Query, summary, and events read the current attempt only. When the index lists this attempt's scenarios, the summary counts those directories and ignores earlier folders left in place. A failed `execute-step` prints one JSON object whose `message` and `stackHead` are the real cause and are never null on a failure. `stackHead` is the first frame outside Pickleball and Cucumber when one exists; `cause` is the top `Caused by:` line, not the stack dump. `query errors` is one row per failure; the step row carries that root cause, including an undefined step. `failedScenarios=` on the summary line is a JSON array of at most 10 names. When the scenario identity has them, a name is followed by `path:line` and `example <line>`. Further names are `failedScenariosMore=N`, and the full list is `query errors`. Usage errors exit 2 with `error:` and `fix:` from `java -cp`, from `java -jar`, and from Linux `mvnw`. Stock `mvnw.cmd` returns 1. A Windows script that needs the exact code matches `error:` or uses `java -cp`. If the exec plugin rewrites `System.exit`, the launcher still halts with the JVM status. Apache `mvn.cmd` turns every non-zero JVM status into 1. `help` is served from the thin controller jar and does not load Jackson. `execute-step --text` warns and names `--text-b64` and `--text-file` when the text looks quote-stripped. Quoting is not fixed. Default `events` lines append `PASSED` or `FAILED` and `id=`. `SUCCESS` is `PASSED`. A Java method signature is not an outcome. `status` while idle prints `status=idle` and `elapsed-step-ms=idle`. An uncompiled launch writes `compile` and `seed-fork` in `launch-timing.txt` between `index` and `maven-start`.

`pkb_overriderunvars` is deprecated. It still works for a plain `mvn test` or `gradlew test` that does not set `pkb_workspace`. Do not use it for Workbench.

Caveats of a `java -cp` capture:

- Surefire-only POM values (`systemPropertyVariables`, `argLine`) are not visible. Type them into the workspace.
- Hook-computed time, environment, and random values are frozen at capture. Delete the key or run `workspace-seed --reseed`.
- Hook side effects outside `pkb_*` system properties do not run again at launch.
- A protected reference reads the project property at launch.

A normal `mvn test` / `gradlew test` does not set `pkb_workspace`, so its resolution is unchanged.

Do not copy consumer features into `.pickleball` as a sandbox.

### Run coordination

Read the short log `.pickleball/agent-log` before a run, after a run, and during a long session, instead of the dense diagnostic log. Use your own run id. When a Workbench window is already open, only one agent drives it. Other agents stay headless on their own run ids. Agents are not daemons. Write start and stop lines. Put purpose and findings on the run record. Use the inbox only for a short note to one named agent. Taking that note deletes it. A note for every agent is a post (`post --write --to=all`), not an inbox file, and listing or taking does not delete it.

`discover`, `confirm`, and `isolate` accept optional `--run-id`, `--agent` (or `--agent-id`), `--group`, `--sequence`, `--who`, and `--why`. They write the start line and `.pickleball/runs/<run-id>/record.json`. The isolation unit is the run id. One agent may own many run ids. Uncoordinated agents each get their own id. Two runs never share a folder, a config copy, a session file, or a browser profile. A private runs directory is only for an agent run or a Workbench run. A normal `mvn test` does not create `.pickleball/runs`, does not set `user-data-dir`, and keeps `reports/cucumber-report.html`. Reports, diagnostic packs, scratch, and a headless session file for an agent or Workbench run stay under that run directory. Each parallel local Chrome or Edge worker gets its own `browser-profile/<worker>` directory. Remote drivers and a consumer-supplied `user-data-dir` are not that directory and are left alone. `finish` and `stop` only write `stoppedAt` and a stop line. They do not delete the run directory, the profile, the session file, or the log. `close-window` keeps that behavior. `gc-runs` is the explicit payload sweep. It is not run from finish. `--retention` does not call `gc-runs`. Delete `browser-profile/<worker>` only when that run has a stop line, nothing has the profile open, and no agent holds the run. Chrome `SingletonLock` and an Edge `lockfile` both mean the profile is open. Not when Cucumber returns, and not on finish alone. Keep dense evidence for the run open in Workbench and for the last failed run. The last failed run is the latest stopped run whose status is FAILED, or a STOPPED record with a failure count, a failed-scenario flag, or a non-empty failure summary. `finish` writes FAILED when that run had failures and STOPPED only when it did not. Other stopped run payloads may be removed 24 hours after `stoppedAt`. Always leave `record.json`, the sparse index, and `pkb_run_profile` (the resolved RunVar snapshot, not the Chrome directory). Never delete a run with no stop line, a `RUNNING` run, another agent's held run, a live session, a live worker, or the run the open window is showing. Two sweepers removing the same expired payload must be safe. A Workbench run stores run vars and a configs copy under `.pickleball/runs/<run-id>/workspace/`. `workspace-seed` writes it before the first launch. The test JVM does not copy configs into the run when it starts. The stored `pkb_configpath` stays the project path unless you edit the workspace. Change a run's configs in `workspace/configs`, with `workspace-edit`, or in the Workbench Config tab. Do not edit the project config files for one run. Saving in the tab writes the workspace copy and does not write the project. A normal `mvn test` does not set `pkb_workspace` and still reads the project files. Discover and Workbench, including a person collaborating with an agent, default `pkb_compositeReport=false` and `pkb_scenarioReport=false`. A normal test still writes both HTML reports. An explicit `true` writes that report again. Agents keep diagnostic logs. `finish --run-id=<id> --learned=<one line>` and `stop --run-id=<id>` write the stop line. `short-log` prints recent lines. `note --text=<one line>` appends a note. `inbox --write --to=<agent-id> --text=<one line>` leaves directed mail; `inbox --list` does not delete it; `inbox --take --agent=<id>` deletes that note. `inbox/any` is not a broadcast. Use `post` for that. Same launcher; only change `-Dexec.args`. Project wrapper only (`mvnw` or `mvnw.cmd`, `gradlew` or `gradlew.bat`, or `java -jar` on the wrapper jar). Do not require a machine-wide Maven or Gradle install.

One window has one driver. Each agent uses its own run id. Launcher commands are one-shot and exit. A 10-minute presence sweep is optional and cannot be enforced.

### Board

Three files. Do not merge them into the inbox.

1. Presence. `.pickleball/presence/<agent-id>.json` has the agent id, `lastSeen`, and current run ids. Update it when you want: `presence --touch --agent=<id> [--run-id=<id>]`, `presence --list`, `presence --sweep`. An active agent may drop a row whose `lastSeen` is older than 15 minutes. That drop removes the row only. It does not delete posts, runs, profiles, or `history.log`. A missing heartbeat means not on the board, not clear their work. Two sweepers are idempotent.
2. Posts. `.pickleball/posts/<id>.json` has id, from, to (an agent id or `all`), optional run id, one line, `createdAt`, `updatedAt`, `expiresAt`, and optional `ackedBy`. `post --write --to= --text= [--run-id] [--ttl=]`, `post --list`, `post --renew --id=`, `post --sweep`. Every agent may list them. Do not delete on read. Ack is optional and is not required to clear. Default expiry is 24 hours from the last update, not from the first write. The author may set a shorter expiry. One hour is appropriate for "I have the window." Short expiry is not the default. Renew by updating `updatedAt` and `expiresAt`. A missing or unreadable timestamp counts as expired. After expiry, any active agent may delete that post file. Two deletes of the same file are fine. Deleting a post does not delete the run, the profile, the presence row, or `history.log`. A post is a hint, not a lock. Readers treat it as possibly stale even if it is new.
3. Summation log. `.pickleball/history.log` is append-only. One short line: version, files, fix, branch, commit, merge, run id. `history --append --text=` and `history --tail`. A missing run directory is normal. Trim from the front when the file exceeds 10 MB. Not a mailbox. Do not put keep-alives here.

The short log `.pickleball/agent-log` stays the 3-day coordination tape. Appending does not take a file lock. On prune, a dropped run whose directory remains keeps a one-line stub so the index does not vanish. Do not put fix history in the short log. Do not add a lock a crashed agent can hold.

### .pickleball has two owners

Do not collapse `.pickleball` under `v/`.

Jar cache, regenerable from the resolved dependency:

- `.pickleball/v/<current>/` guidance, docs, the maven-consumer-project snapshot, `workbench/controller/<sha256>`, and `workbench/lib/<version>`
- `.pickleball/open/`
- root aliases `AGENT-GUIDE.md` and `GUIDANCE-MANIFEST.json`
- `current.json` written last: `pickleballVersion`, `complete`, `updatedAt`

Project history. It must survive `export-guidance` and a version bump. It stays at the `.pickleball` root:

- `runs/<run-id>/`
- `agent-log`
- `inbox/`
- `investigations/`
- `presence/`, `posts/`, `history.log`

`.pickleball/workbench/` is the legacy fallback when `current.json` is missing or not usable. Session, attach, and last-discover stay under `v/<version>/workbench` for the version that owns them. When `current.json` is complete, the next launch uses `v/<current>/workbench`. Switching the pointer does not destroy the other version's workbench tree. Do not describe both layouts as current.

Export cleanup is a manifest diff of generated files in that version folder. `export-guidance` and `use-version` do not delete any other `v/<other-version>/` tree. `gc-versions` is the explicit version sweep. It is not a daemon, and it is not run from `export-guidance`, `use-version`, or finish. It may delete `v/<version>/` only when that version is not named by a usable `current.json`, its last use is at least 3 days ago, no RUNNING run was started with it, and that version's workbench tree has no live session, attach, or worker. A missing or unreadable `v/<version>/.last-used` counts as last used now, so an old tree is not deleted on the first sweep. If `v/<current>/` is missing at launch, the message is `run export-guidance`. `gc-versions` records `gc-versions removed v/<version>` in `history.log`. Deleting the tree removes that version's guidance, controller, libs, and workbench state only. It does not delete `runs/`, `investigations/` (including a legacy `v/<version>/investigations` tree), `presence/`, `posts/`, `inbox/`, `agent-log`, or `history.log`. Two sweepers deleting the same expired tree must be safe. Never delete `current.json`, `open/`, or the `v/<current>/` tree named by a usable pointer.

A version tree is last used when `export-guidance` completes it or `use-version` points `current.json` at it. That time is `v/<version>/.last-used`. A switch in the same session updates `.last-used`, so the tree cannot expire while it is being tested. An unused version tree is expired, not stale.

`use-version --version=<version>` switches the pointer to an already complete `v/<version>/` export. It rewrites `current.json`, refreshes root `AGENT-GUIDE.md` and `GUIDANCE-MANIFEST.json`, and refreshes `open/` from that tree. It does not re-copy a sibling version and does not delete the tree being left. If that version tree is missing or not a complete export, it prints that `export-guidance` from that dependency is required and leaves `current.json` unchanged. The last `use-version` or `export-guidance` wins the pointer. Switching the pointer does not stop a run, delete a run, delete a browser profile, or clear presence, posts, inbox, investigations, or `history.log`. A run records the version it started with and is not retargeted when the pointer moves. An agent switches versions in one session with `use-version`, or with `export-guidance` from the dependency it wants.

New investigation handoffs always go to `.pickleball/investigations/<id>/`. Do not delete an existing `v/<version>/investigations` tree. If the root path for an id is absent, read the legacy versioned path. `export-guidance` leaves both trees alone.

### Selection, snapshots, and status

`discover` and `confirm` echo the parsed tags and name. They use a hash-checked feature index (`feature-index.v3`, record version 4, shared with the catalog). The catalog is that index; it does not parse the tree again. `plan` prints `indexMs`. When the index can narrow the selection, discover passes `prefilteredFeatures` to top-level Cucumber discovery as one `-Dpickleball.workbench.topFeatures` argument (a long list stays `@top-features.txt`). The Java index is the only implementation. A consumer-project timing (56 files, 405 scenarios, 139 ms cold, 18 ms warm) did not justify a separate sidecar. `scripts/time_feature_scan.py` repeats that whole scan (cold refresh, then warm) on `maven-consumer-project`, or on another project path. That argument is not written into `pkb_features`. The configured `pkb_features` stays in the worker runvars, so a nested `SCENARIO` / `COMPONENT` / `CALL` / `RUN` still calls `CucumberScanUtil.listPickles` against the full configured feature set. A scenario in another feature file is found, including a path that contains spaces and a Windows `wd-file:C:/...` path. `--no-narrow` and `--full-scan` skip the top-level list. An unreadable feature, or a tag expression the index does not compile (`xor` is one), also falls back to a full scan. Cucumber does not accept `xor`. The warning includes the working escaped form `--tags=@smoke\ xor\ @wip` (one literal tag). The tags string sent to Maven is rewritten to `(A or B) and not (A and B)`. An already escaped expression is left as written. `and` / `or` / `not` are unchanged. Full scan is not required for a nested scenario in another file; it remains for an unreadable feature or this kind of tag expression, and that path still walks the whole suite. Configured `pkb_glue` is not replaced by narrowing. A retained profile that looked like it had less glue than the runner was not confirmed as a failure. The index treats `Example:` as a scenario and `Scenarios:` as an examples table, ignores docstring bodies, and always includes a file it cannot model, including a `# language:` header other than `en` or a real Gherkin keyword from another dialect. A free-text description such as `Note:` does not force inclusion. The cache schema is `feature-index.v3`. A sidecar `feature-index.v3.stat` records size and last-modified time. A warm select skips the file bytes when both match. A size or time change still hashes, and a new hash still reparses. `--refresh` ignores the sidecar. That index is not the Cucumber runner. A normal `mvn test` still scans the way it always has and does not read `pickleball.workbench.topFeatures`. A select that changes nothing does not rewrite the index. Discover and confirm append `workbench launch` lines to `runs/<id>/launch-timing.txt` (launcher clock and test-JVM clock are separate). A narrowed list longer than 4,000 characters is stored in `top-features.txt` and passed as `@` that file so Windows can start Maven.

`validate` reads the feature index and matches steps with the same Cucumber expressions the runner uses. Consumer glue is the compiled class, loaded with the resolved test classpath, so a superclass or parameter type that lives only in a dependency jar still loads. Repeated annotations and non-English `io.cucumber.java.<lang>` annotations register. A source newer than its class file prints `WARN: compiled glue is older than its source: <path>` and the step still matches. A literal prefix stops before `?`, `*`, or a `{n,m}` quantifier and drops that character. An unescaped `|`, a Cucumber `/` alternation, optional text, and a leading `(?i)` keep no prefix past that point. Pickleball core step patterns are included. Scenario Outline placeholders are replaced from each example row before that match. It prints `undefined:`, `ambiguous:`, or `unresolved:`, progress (`validate progress stage=glue` then `stage=steps`), and one `validate undefined=N ambiguous=N unresolved=N noop=N elapsedMs=N capped=true|false` line. Plain `validate` lists every empty consumer step body as `noop:` with `noop:true` and exits 1 when any are found. `--noop` is still accepted. `--noop --tags` filters the feature scan and lists those noops. A method with a real body is not listed. `pkb_noop_glue=fail` fails that step on execute instead of a warning. `--runvar=pkb_noop_glue=fail` is written to `.pickleball/workbench/runvar-overrides.properties` so a worker that is already up sees it on the next step. The same value in the workspace runvars or in `pkb_runvars` also fails the step. A suite stops at 2000 steps with `fix: narrow validate with --tags or --name`. It does not start Maven, a browser, or a worker. Framework steps (`TRACE`, `ASSERT`, `RUN`, a leading comma, and the other built-in heads) are defined. A `RUN SCENARIO` target is resolved against the unfiltered index. Exit 0 is clean, 1 is a finding, 2 is usage. A warm `validate` stays under 2 seconds.

Discover and confirm overlap the feature index with classpath resolve. A cache hit (`resolved-classpath.v1`, hash of `pom.xml` and the lock files, and a `target/` or `build/` output directory) skips the wrapper and overlaps seed. A live-worker classpath is not that cache. `launch-timing.txt` records `stage=index start`, `stage=index end`, and `stage=overlap` (`index+compile`) when the stages start, before compile finishes. It also records `stage=maven cache-hit elapsedMs=` and `stage=fallback` when the warm JVM or the parallel stages miss. Set `-Dpkb_workbench_speed=sequential` or `PKB_WORKBENCH_SPEED=sequential` to force the old one-after-another wrapper path. The first `isolate` and `session-start` use that same cache, so a hit does not compile again and does not pay the old ~112 s Maven stage. The controller prints `progress stage=index`, `progress stage=index-end`, and either `progress stage=sync`, `progress stage=materialize`, `progress stage=copy-base files=<n> bytes=<n> ms=<n>`, `progress stage=copy-live files=<n> bytes=<n> ms=<n> links=<n> copies=<n>`, `progress stage=digest files=<n> bytes=<n> ms=<n>`, and `progress stage=hash jars=<n> reused=<n> hashed=<n> bytes=<n>` (a cache hit keys jars by path, size, mtime, and file identity. A jar first seen while its mtime is still within 2 seconds of now is recorded with a content hash, which stays that jar's token. Bytes are read again when a later start is still inside that window, or when inode or ctime changed under the same size and mtime; once it is outside that window the same token is kept and its recorded time is refreshed; `hashed` is how many. On Windows, fileKey() and ctime are not available, so the key is effectively path, size, and mtime plus the 2 s rule. `maven skipped=unchanged` when the pom hash matches) or `progress stage=classpath-cache hashed=false` (an unchanged start, no jar hash). Every stage line in one read is kept, including `index-end`, so the health wait is not one opaque stage. Live session start target is under 60 seconds. `open-window` reuses a healthy `cli-session` (`controller=shared`) instead of a second controller JVM.

`stop` kills the warm JVM (`warm-jvm.v1`) and its process tree. A session-start timeout does too, and so does a session process that exits before it is healthy. Controller `session` and `isolate` do the same on stop and shutdown. The warm JVM stays up across separate CLI commands until `stop`, session teardown, or idle. A one-shot CLI process is not an owner. Owner death applies only to a long-lived owner: the Workbench UI, the MCP host, or the session process. Idle does not fire during a run. The limit is `pkb_workbench_warm_idle_timeout` (system property, `PKB_WORKBENCH_WARM_IDLE_TIMEOUT`, dotted `pkb_runvars.pkb_workbench_warm_idle_timeout`, or a compact `pkb_runvars` member). The default is 900 seconds. Blank, non-numeric, or non-positive stays 900. The value is read when the warm JVM starts. `-Dpkb_workbench_speed=sequential` still skips it.

`--select src/test/resources/features/checkout.feature:42` is a Cucumber path and line. Repeat the flag for another line. `plan` prints each hit as `path:line scenario name`, and an Examples row adds `example` plus `header=value`. An empty plan warns and does not start Maven. `--refresh` reparses every feature into the index.

Tag expressions on this command line are `@tag` with `and`, `or`, and `not`, and parentheses. The name after `@` is case-sensitive. Include with `and`. Exclude with `not`. `@all` and the other suite-profile tags are not agent tags. Do not put `@all` on `@agent-pointer-eval`. An expression that contains spaces must be quoted (`--tags='@A and not @B'`). Maven `exec` and PowerShell split an unquoted `-Dexec.args` value on spaces. Workbench then exits non-zero before `plan`, `discover`, `confirm`, `isolate`, or any other command runs, and the error shows the reconstructed expression (`@A and not @B`). Quote it, or pass `--tags-file=<path>` or `--tags-b64=<base64 of the UTF-8 expression>`. A later option such as `--run-id=x` is not part of the expression. An unmatched quote or parenthesis fails immediately with `Tag quoting error`. An invalid `--name` regular expression fails with `Name quoting error`. This check is the Workbench command line only. It does not change how `pkb_tags` and `pkb_name` are parsed inside a test.

The shared `last-discover.json` is the latest discover. A later agent that omits `--agent` replaces it, and the next `confirm` or `isolate` without `--agent` replays those filters. Pass `--agent=<id>` so that agent keeps `last-discover-agent-<id>.json`. Each run also keeps `last-discover-run-<id>.json`. Confirm prefers the agent file, then that run’s file, then the shared file. Discover prints the profile for the run it just finished, not whichever catalog row was written last.

Maven `target/` and Gradle `build/` are generated. Workbench sync reads that output when it builds the worker classpath and `.pickleball` `live/classes`. Those trees are sync input, not the project. Do not hand-edit them. Change source and let the project wrapper rebuild.

A Workbench discover or confirm that selects nothing prints `status=EMPTY`, the effective tags, name, example, and browser, and exits non-zero. It does not print `status=PASSED`. The run record status is `EMPTY`. If you did not pass `--learned`, the record says which filters matched nothing. Diagnostic mode still reports `NO_TESTS`. A normal Cucumber run is unchanged. When scenarios did run, a wrapper exit of 0 is not enough: `maven.test.failure.ignore` stays 0 after a failure. A PASSED `run-index.json` does not hide a Surefire or Gradle report whose failures or errors are greater than 0, and a testsuites wrapper is not added to the nested testsuite count. The example consumer POM binds Surefire `testFailureIgnore` to `${maven.test.failure.ignore}` (default `false`) so `-D` and `.mvn/maven.config` are not hidden by a literal `false`. A normal `mvn test` still fails the build. The current run's `run-index.json` (`outcome`, `counts.failed`, `counts.errors`) sets `summary status=`, `record.json` (`failureCount`, `failedScenario`, `failureSummary`), and the launcher exit. An `ERROR` outcome counts. The index may be `diagnostic/<run-id>/run-index.json`, `diagnostic/run-index.json`, or `reports/diagnostic-runs/<run-id>/run-index.json`, including a Windows path. A worker record that already says `PASSED` is corrected from that index. If that index is missing, a Surefire or Gradle XML report from this run is used, including `errors`, then the wrapper exit code. A full scan with no scenario directory still reports `scenarios=` and `steps=` from the index, or from the console summary, instead of zero.

`--step-timeout=<seconds>` applies to `execute-step` and is measured from that call. `discover` and `confirm` reject it: use `--run-timeout`; per-step limits apply to `execute-step`. `--run-timeout=<seconds>` on `discover` or `confirm` records `TIMEOUT` for the whole Maven run. On `execute-step` it is measured from the run's `startedAt`. A timed-out step is still running; use `stop --force`. They are not `pkb_stepMaxTime`. A timed-out `discover` or `confirm` kills the wrapper and its child processes. `stop --force` kills the worker and browser process tree the same way and records `STOPPED`. `stop` without `--force` still waits. `--stop-after=<step>` is the live alias of the one-shot breakpoint. `status` and `events` print `sleep-gap=<milliseconds>ms at <instant>`, or `sleep-gap=none`. That line is a machine sleep or stall from the session heartbeat. It is not a Gherkin sleep step.

`No healthy Workbench session` names why: `never-started`, `still-starting`, `crashed`, or `missing-session-file`. Session start logs `start` only after the session is healthy. `pkb_workbench_worker_start_timeout` (system property, `PKB_WORKBENCH_WORKER_START_TIMEOUT`, dotted `pkb_runvars.pkb_workbench_worker_start_timeout`, or a compact `pkb_runvars` member; default 300; blank, non-numeric, or non-positive stays 300) limits both the worker start and the `isolate` / `session-start` health wait. The forked controller is given that same value. `open-window` still waits 60 seconds. `copy-base`, `copy-live`, and `digest` print `files=`, `bytes=`, and `ms=` between `materialize` and `hash`. `copy-live` hardlinks each file in `base/classes` into `live/classes` on the same thread pool as the copy path, and copies that file when the link fails. That line also prints `links=<n> copies=<n>`. A provider that refuses links copies the rest of that tree without trying another link. Any other link error copies that file only and later files still try a link. After `digest`, the controller writes `progress stage=worker-spawn` on the worker stderr log immediately after the consumer process starts. The worker writes `progress stage=jvm-main` as the first line of main, then `progress stage=classpath-scan` before classpath and glue initialization. The first successful CLI `GET /health` writes `progress stage=worker-ready` on the session log. `paused` still also records `worker-ready` on the worker log. `base/classes` remains the owned snapshot. Do not edit a linked file under `live/classes`; writes belong in `generated-classes`. The class-file fingerprint is the relative path, size, and mtime and does not read class bytes. Jars still use the racy-window content hash. A later isolate of the same run id moves `session.log` and `startup-progress.json` to `runs/<id>/session/attempts/<n>/` before it truncates them. `n` uses the same next-attempt count as a discover diagnostic archive, in this session directory. `isolate` and `session-start` with a new `--run-id` and no workspace file seed that run from the project, print `seeded run-id=<id>`, and then start the session. A seed that fails still prints `error: no workspace for run id <id>` and `fix: Run workspace-seed or discover for that run id.` and does not start the controller. If the process still exits early, the parent prints the last error line from the new session log as `error:` and `fix:`. `validate` rejects a flag it does not use, including `--quiet`, with `error:` and `fix:`. `discover` and `confirm` still accept `--quiet`. While session start waits, stdout prints `session-start progress elapsed=<ms>ms stage=<stage>` about every 12 seconds. The stage is the latest `progress stage=` line in the session log or a worker stderr log. Before any marker the stage is `starting / Maven resolve or feature index`. The controller then prints `index`, then `index-end`, then `sync`, `materialize`, and `hash` (`hashed=<n>`, a jar first seen inside the 2 s window is recorded with a content hash; later jar bytes are read only while that window is still open or inode or ctime changed; once the mtime is outside the 2 s window the same token is kept and its recorded time is refreshed. On Windows, fileKey() and ctime are not available, so the key is effectively path, size, and mtime plus the 2 s rule.) or `classpath-cache`. A health timeout names the stage, the elapsed time, per-stage durations, the last 20 lines of the relevant log, and how to raise the limit. Stage enter times are written to `runs/<id>/session/startup-progress.json`. A worker startup timeout still names the elapsed time, the stage (`compile`, `classpath`, `worker-launch`, `anchor-parse`, or `paused`), and the last worker output. That setting is Workbench only.

After a Workbench run, read `runs/<id>/workbench/summary.json` for step, status, assertion result, and duration. `runs/<id>/workbench/trace-index.json` maps a step to its byte range in the trace. The same summary is also beside each scenario directory. A pass whose `events.jsonl` was removed by `--retention=failed` still has the scenario name, status, and duration from the core summary. `summary steps=` still counts that scenario from `steps.executed` when the step list is empty, for retention `all`, `failed`, and `none`. The run index fills `steps=` only when that sum is 0. Step lines are present when `events.jsonl` was kept. A core `summary.json` that already exists is left alone. Console text for that run is `runs/<id>/console/<scenario>.txt`, copied from the wrapper stdout and stderr. A `Scenario:` or `Scenario Outline:` line matches that scenario even when `# file:line` follows, including a Windows path or a path with spaces. Text that matches no scenario is `unassigned.txt`. A Workbench discover or confirm (`pkb_run_purpose` starting with `workbench-`) prefixes each console line with `# pkb-console ` and the URL-encoded scenario name, matched exactly, so `Pend` does not take a line from `Pend case`. That prefix covers `print`, `println`, `printf`, `print(char[])`, and `write(byte[])`, including a Logback or Log4j2 console appender that already captured the original stream, one print that contains several lines, and a thread started while the scenario is running. The saved console file keeps the text and does not keep the `# pkb-console` prefix. `unassigned.txt` is omitted when every line matched. A normal `mvn test` does not install that tap, so its output stays the same. The console file contains what the wrapper printed. Failure text can include `final XPath`, `raw match count`, `visible count`, `rejection`, and expected versus actual. The core event and trace files are not rewritten.

`inspect-page` lists interactive elements and the Pickleball phrase that would target each one. It takes no category. `find-element --category=Button --text=Save` prints the XPath the execution dictionary would build, the raw match count, and the visible count. `find-element --query=<selector>` (and `inspect-page --query=<selector>`) forwards that engine selector instead of a category. Omitted `--exposure` is `human` for that query only. `--exposure=lower` is the opt-in and is not remembered. `--limit=<n>`, `--explain`, and `--promote-visual` are forwarded with it. `left-of`, `right-of`, `above`, `near`, and `below` in that selector are visual distance. They are not the Gherkin `after` / `before` document order. `--explain` adds rank and score. `--promote-visual` binds an image match to a node when it can. A hit that stays visual is labeled `visualOnly` and is not a DOM node. `--limit` returns handles for one later act. It does not click the batch. `--html=<file>` is an offline fallback labelled `source=offline-html` (well-formed XML, HTML5 doctype allowed). It does not run the engine query. Without `--html`, both commands use the live session (`source=live-session`) and do not click. No session prints `start a session first` and exits 2. The live query polls for 30 seconds. If it is still running, or the session reports `TIMEOUT`, the command prints `status=TIMEOUT` and exits 3. It does not exit 0 with no hits. Exit 1 is a failed query. A wrapped I/O failure on any of these commands includes the `IOException` cause.

The workspace configs copy is a plain copy of the project configs (real values, valid YAML) so the worker can load them. The project config is unchanged. A literal secret in that copy is a warning. Run vars store protected references instead. Redaction for logs and reports stays a separate path and does not rewrite that copy.

`pkb_browser` is a name in the `configs` mapping, not a browser binary. Workbench keeps the project browser. `CHROME_HEADLESS` is used only when the project names none. A normal `mvn test` uses the project value. A workspace edit of `pkb_browser` is what the next Workbench launch uses.

`gc-runs` deletes expired run payloads and stopped browser profiles that nothing holds. It is not part of `finish`, and `--retention` does not invoke it. `--dry-run` prints `would-remove` paths and deletes nothing. After closing the live session, use `gc-runs --recordings --events` to clear the recorder draft, interaction stream, shared event journal, session cards, overlay answers, and chat logs. `--retention=all|failed|none` only changes what that Workbench discover or confirm keeps. Discover’s default is `failed`.

### Live isolation loop

Drive a live browser and talk to a person with `start --url=<page> --browser=chrome`, then panel-open --target=page, then `chat-send`, then `chat_wait`, then `live-stop`. `start` opens Chrome and returns after `GET /health` reports ok. Headed follows the display: headless only when the graphics environment is headless or the browser name contains headless. `live-start` is the same command. `live-stop` stops that host and Chrome and does not stop a Workbench worker. `frame --list`, `frame --reset`, and `frame --enter` share the target selector. `--reset` clears the entered frame and the page driver. The page engine is Chrome DevTools. `--engine=selenium` is not supported. A click waits while a covering loading mask is up and fails if it does not clear. `act --timeout` is that wait in milliseconds. A spinner, a loading class, or data-loader=spinner is a covering mask. The click is applied when the page or that element's text, selection, class, checked, or value changes. A counter-only handler stays quiet (`applied:false`, `dispatched:true`). `act --kind=hover` on a visible element is `applied:true` and `dispatched:true`. A step that enters an iframe names that frame and puts the driver back. `inspect-page` lists interactive elements and the current frame. `act --condition` accepts `title=`, `text=`, `url=`, and `ref=<id>:selected`. The host file is `.pickleball/live-browser/current.json`. A live worker bridge wins over that host for page verbs. Run `doctor` for chrome, session, health, headed, pid, page attachment, and whether a worker is present. Chat history and chat-poll use the cursor armed when that session started. The warm path is `java -cp @classpath.cache tools.dscode.launcher.PickleballWorkbenchLauncher`. That cache is not a second copy.

After Discover has found the failing scenario, use the session that is already open when a person is watching. The same commands update that window. When nobody is watching, `isolate` starts a headless Workbench session if one is not already healthy. Later launcher commands are one-shot HTTP clients against that session (127.0.0.1). Default `--wait` on `execute-step` prints `STILL_WORKING` while a browser wait is in flight, then `DONE <id> SUCCESS|FAILED`. `--ack-only` prints ACK and exits. Do not open the GUI for your own testing. Open it to show a person a specific run, or when they ask. Close it when you are done showing it. While testing for yourself, stay headless. Opening the window loads the run you already have. It does not start a second test. Do not click the JavaFX or WebView UI.

1. `-Dexec.args=isolate` (or `session-start`) — starts the session from the last Discover snapshot and prints `ACK SESSION ...`. The health wait uses `pkb_workbench_worker_start_timeout` (default 300 seconds). While it waits, stdout prints `session-start progress elapsed=<ms>ms stage=<stage>` about every 12 seconds. A timeout names the stage, the elapsed time, and the log.
2. `-Dexec.args=execute-step --text='...'` — queues Gherkin on the paused worker. `--ack-only` returns immediately; default `--wait` polls `status`. The ACK line echoes the text. A failure is one JSON object: `text`, `phrase`, `message`, `stackHead`, and `cause` (the top `Caused by:` line, not the stack dump). `stackHead` is the first frame outside Pickleball and Cucumber when one exists. When the shell would strip inner quotes, pass `--text-file=<path>` or `--text-b64=<base64 of the UTF-8 step>`. `execute-step --text` with no double quotes warns and names `--text-b64`, including a step such as `*, save E.`. A phrase missing a required value throws `syntax error: missing value` instead of a null failure. `--text-file=<absolute>` and `--text-file <absolute>` are the same path. A Windows `C:\...` path is the file, not the project. A trailing newline or `\r\n` is not part of the step.
3. `-Dexec.args=status` or `status <id>`; `-Dexec.args=events`. With no `--run-id`, these commands and `execute-step` use the only live session under `.pickleball/runs`. Several live sessions must be named with `--run-id`. `events` prints step and phrase lines (paged, default 20). Each default line appends `PASSED` or `FAILED` when the step has a failure record or a status (`SUCCESS` is `PASSED`) and `id=` (the execute-step command id, or else the event sequence). A Java method signature is not an outcome. A line with neither status nor failure record is unchanged. `--hooks` prints the raw objects. `status=idle` and `elapsed-step-ms=idle` unless a `BEFORE_STEP` hook is still open or a session command is in flight. A bare `RUNNING` mark is not a step. `/health` `running` is true only while a command is in flight. `EXECUTE_STEP` and `AFTER_STEP` close the step. `status=running` while it is open. The warm JVM exits when `warm-jvm.v1` disappears. `stop` kills the pid in `warm-jvm.pid` when that handle file is already gone.
4. `-Dexec.args=stop` (or `kill`) when finished.
5. Confirm with Workbench `confirm` (`-Dexec.args=confirm --tags=... --name=... --example=...`). Read the pack with `query` / `wb_*`. `workbench_diagnostic_catalog`, `workbench_diagnostic_run`, and `workbench_diagnostic_summary` are deprecated aliases of those tools.
6. Emit the human handoff with `workbench_investigation_emit` or `DiagnosticCli emit-investigation`. In chat print the six-line bottom-line block, then the `report.html` path. If a UI session is attached, at most two `wb://` links may follow. If no UI, omit `wb://`.

`execute-step` / `workbench_execute_step` returns a structured `SUCCESS` / `FAILED` / `UNAVAILABLE` result. A FAILED Gherkin hypothesis does not end the worker and does not fail the paused scenario. `workbench_step_resolve` maps one Gherkin step to its Java definition (or `DYNAMIC` / `OVERRIDE` / `UNMATCHED`) without executing it. Page events with `afterSequence` and a small `limit` (default 100, max 500). Live buffer edits do not require `workbench_sync` and do not write the original `.feature` until explicit Save (`workbench_request_save`). Worker restart without rebuild already exists (`workbench_worker_restart`). Step Overrides compile worker-side (`workbench_step_override_compile`).

### Generated trees are not the project

- `.pickleball/maven-consumer-project/` is a version-matched **read-only** reference snapshot of Pickleball's own example consumer. Do not copy, edit, or execute it as the project under test.
- `.pickleball/workbench/live/classes` is the compiled overlay for the worker classpath. Do not use it as an editor.
- `.pickleball/investigations/` is project history, not generated guidance. New handoffs always go there. A legacy `v/<version>/investigations/<id>` tree is still readable when the root path for that id is absent. `export-guidance` leaves both trees alone.
- `export-guidance` does **not** copy this consumer's own features into `.pickleball` for testing. It still materializes full `docs/` plus the example-consumer snapshot for on-demand/human use.

## Agent data and the persistent controller

`controller-start` starts one process for this project. The handle is `.pickleball/agent-controller.json` (pid, port, token). The warm client is `java -cp <classpath> tools.dscode.launcher.PkbMain <verb>`. That class does not load the rest of Pickleball. It sends one JSON line and reads one JSON line. Each standalone call starts a client JVM. `controller-stop` exits that process and deletes the handle. `controller-status` prints running=true or running=false. `controller-ping` returns the envelope and does not run a page verb. A verb with no controller runs in-process and returns immediately. It does not wait 30 seconds and it does not start a controller. MCP and the live worker bridge (`POST /v1/agent/command` when `.pickleball/workbench/live-bridge.json` is alive) still run the same verbs. MCP view tools (`workbench_snap`, `workbench_find`, `workbench_act`, `workbench_wait`, `workbench_wait_for`, `workbench_chat_read`, `workbench_explain`, `workbench_capture`, `workbench_screenshot`, `workbench_form_fill`, `workbench_watch`, `workbench_chat_turn`, `workbench_ui_verify`, `workbench_capture_steps`, `workbench_browser_page`) post to that bridge, or to the `start` host, when `session` or `sessionId` names it. `mcp <project> --tier=human` advertises only human-tier tools (`snap`, `find`, `act`, `wait`, `wait-for`, `chat-read`, `explain`, `capture`, `screenshot`, `doctor`, `help`, `input`, `aria-snap`, and `browser_screenshot`). Control-tier tools, including `call`, `form-fill`, `navigate`, and `panel-open`, stay off that list. `workbench_doctor` and `workbench_help` post to `POST /v1/verb`. A live session does not require a paused interactive worker. An unknown MCP session is `unknown session` and does not attach to another process. With no id the worker wins when its pid is alive, otherwise the start host. `budget`, `limit`, `timeout`, and `depth` accept a whole number or that number as a string. Other MCP counts (events afterSequence and limit, inspect maxElements and limit, leaseSeconds, record index, ui ttl, ui_poll after and wait) accept a number or a string. A whole number is forwarded as digits, not `2.0`. A blank record field is omitted. An omitted refine action is inferred, and an omitted pop action is popout. A bad value is an MCP error with `error` and `fix`. `execute-step` still needs the paused worker. CLI `--session` is the same id and, unlike MCP, falls back to the current live session when the id is not that worker or host. The log is `.pickleball/agent-controller.log`. The controller JVM uses UTF-8 for stdout and stderr. Socket replies escape non-ASCII as `\uXXXX`, and the client writes UTF-8 bytes, so `café` and `名前` survive `chat-send` and `chat-history`.

For repeated calls to the running controller, use `java -cp <classpath> tools.dscode.launcher.PkbMain batch`. Send one UTF-8 JSON argument array per line and read one flushed NDJSON envelope per request. Keep stdin open for follow-up calls or use `batch --file=<path>` for a prepared list. See `docs/dynamic-control-api.md` for input and exit status.

Every call returns one envelope. The fields are v, ok, op, ms, state, sum, items, next, trunc, and err. state is session, browser (up or down), frame, and lease (held or none). It is present on success and on failure. err is null on success. On failure it has code, msg, fix, and candidates when the match was ambiguous. An ambiguous `act` lists those candidates. stale_ref says to pass `--refind=chain`. no live browser says to run `start`. A known verb also has `tier` (`human` or `control`). When the call has a run id or an agent id, the envelope also has `caller` (the run id, or the agent id when the run id is blank). A failure whose text matches a known case also has `code` and `retryable`. The codes are `E_NOT_FOUND` (retryable), `E_AMBIGUOUS`, `E_STALE_REF` (retryable), `E_TIER`, `E_UNSUPPORTED_TARGET`, `E_NOT_APPLIED_UNVERIFIED` (retryable), and `E_BUDGET` (retryable). `err.code` stays the human message. A timeout stays `timeout` and has no `code`. `wait-any` returns the first of a new answer, a chat line (`human`, `agent`, or `any`), or a click on a short id, and names which one fired. `items` is the one copy of the first list (`lines`, `messages`, `events`, `chat`, `hits`, `ops`, or `placements`). An equal duplicate is dropped. A different list, such as `ui-poll` chat beside overlay events, stays. `elapsedMs` may still be present.

`next` is one opaque per-channel cursor (`c.` plus chat id, event index, overlay index, and channel). Pass it back as `--cursor`. The same token reads that channel again and does not move another channel. A chat token does not replay ui-poll from zero, and ui-poll does not advance the chat cursor. A numeric overlay index is also kept as seq. `cursors` names channel, chat, ui, events, and token. Every push row in `.pickleball/agent-events.jsonl` has `sessionId`.

A hit keeps its long ref: value and adds a short id such as s1.h42. The short ID follows that DOM node (the backend ID), including when the document version changes. Callers on the same live target share short IDs across run IDs. Pass the ID to `wait-any --watch=<id>:click` or `act`. An unknown short ID returns an error with the ID and a lookup hint. `ref` expands the short id to the full value. Default snap lines use the short id. A ref longer than 40 characters, including a file URL, is published as `ref:d<hash>:<backend>` so the line still has `[ref=]` and `act` can use it. A data: page uses that same short form. Desktop versions stay `ref:desktop:N:backend`. `--target`, `--ref`, and `--within` accept the short id, and so do `form-fill`, `highlight`, `border`, `magnifier`, `spotlight`, and `label`. A placement does not turn that id into the accessible name. It uses the element id when the node has one, otherwise `frame:backend`, and the live page bridges that backend node. `act --query` accepts the same short id. `form-fill` also accepts a visible label. It is stale_ref when that node is removed, when its role or name no longer matches, or when that document's URL or loader changes. Frame ids are the CDP frame id `frame --list` prints for that document, including an out-of-process id the parent tree omitted. An XPath or a blank frame is `top`.

`snap` lines are `- role "name" [ref=...] id=s1.h42 visible=true enabled=true interactive=true frame=top`, and the list is `items`. The quoted name is the accessible name when the browser has one, otherwise the visible text, `aria-label`, `aria-labelledby`, `alt`, `title`, the `<label for>` text, the placeholder, or a button value, clipped at 80 characters. `find` uses that same name. An icon inside an anchor, including a glued prefix such as account_circleDan or account-circleDan, resolves to that link. A visible label prefers the control when a non-interactive copy of the same name is also present. An anchor with no explicit role is `link`. A tab, link, menuitem, checkbox, radio, switch, textbox, combobox, or searchbox is included with the buttons. `--within` accepts a ref, a short id, a backend id, or an element id (`box` or `#box`). `--depth` is the number of levels under that node: depth 1 is the node's own children. A document, a shadow root, and html, body, and head do not use a level, so a button inside a shadow host or an iframe is still depth 1. `--group=role` (the default) headers are `# role`. `--group=type` headers are the tag, so a `tab` on a `div` is `# div` instead of `# tab`. `--priority=on` orders button, link, tab, then the other controls, and each line gains `priority=`. `--format=lines` prints the envelope as lines and is smaller than JSON. Each item is a readable line, not a raw JSON object. `--format=json` returns object items (a snap row has `name` and `role`). The default print stays JSON of the line strings. `--fields` returns only the named keys. `--where` and `--limit` narrow the rows. `--budget` caps the JSON reply (at most 16 KB) and sets `trunc.on` when rows are dropped. The default cap is 200 lines and 16 KB. Overflow sets truncated and writes the full text under `.pickleball/agent-full/`. A bare token is letters, digits, and `_./:@+-`. A newline or a non-ASCII value is a JSON string. Diff lists stay inside that same cap.

## Composite verbs

Separate `cdp` and `pw` calls share the Playwright attachment for a live `start` browser. Use `pw run` when steps need to share tracing, routing, or dialog handling. `live-stop` ends the attachment.

One command opens a ready browser. `start --url-key=URL.app --browser=chrome --headed --hold --panel --size=1280x800` navigates, optionally opens the panel, and prints the envelope with session, browser, and frame. `live-start` is that same `start`. `--url` is a literal. `fixture:panel` is a data URL with a Save button. A missing URL key is exit 2. `--env=` still publishes session variables.

`call chat-send --text=hello` forwards one MCP tool name to the shell verb. Args may be `--args-file=args.json`, `--args-b64=`, or `--args=-` on stdin. The controller is the same `.pickleball/agent-controller.json` from `controller-start`. A tool with no shell verb returns unavailable. `call` cannot call itself.

`chat-turn --text=ready --until=human --timeout=120` sends as the agent, then waits for a human message. A message the panel already shows as Read is not returned (`ReadMarks` plus the page `readIds`). Popping the chat back in keeps each bubble's read state and counts only agent messages that are not Read. `--until=answer` or `--until=click` waits for that page event. Timeout is seconds, 0 to 120, and accepts a trailing `s` or `ms`. The agent line is delivered first: every reply, including a timeout, carries `sentId` and `status` (`delivered` when the page runtime took the bubble, `stored` when no page was there). Only a human message stored after `sentId` is the reply; an older unread human message is listed under `earlier` with `earlier:true` and does not end the wait. `chat-send` only sends; it never waits. `chat-read [--last=<n>]` (default 20) lists the last messages as the person sees them, each with `read`, plus `recent`, the page's last question cards and their state (`open`, `answered`, `closed`, `timed-out`). It is read-only: the chat cursor does not move and nothing is marked read unless `--mark-read=true`, so a 2 s poll does not ack the pane. The panel draws one bubble per message: a composer line and its stored copy, or a replay after navigation, is merged by id and by author plus text within 20 s. The unread badge counts agent messages the person has not seen; a message shown while the Chat tab is open, or replayed into a new page, is seen. `ask --min-show=<ms>` keeps an unanswered card up at least that long when a timeout or close comes earlier; an answer still closes it. A timed-out `ask-and-wait` or `answer-wait` leaves its card in the trail as `timed-out`. The fix on timeout is `chat-send --source=human`, then `chat-turn` again. The reply lists that message once, on `messages` (the envelope `items` copy is the same row, not a second `lines` list). The HTTP wait is the verb timeout plus 15 seconds, capped at 180. If that post ends while the worker pid is still alive, the error is `timeout`, not `live worker unreachable`. `live worker unreachable` means the worker process is gone.

`act --query=Save --pick=1` finds and acts in one snapshot, so the ref cannot go stale between find and click. `--pick` is a 1-based index, the accessible name, or a unique role (`role=button` or `button`). Two hits with the same role stay ambiguous. A blank pick with several hits stays ambiguous. The success reply includes checked (visible, enabled, covered) and settleMs 500. explain and act share that shown-or-not visibility: visible is the element, and applied false with reason no visible change is the effect. A covered target is not visible on either reply.

`ui-verify` lists every placement: visible, rect, and overlaps. No live browser is exit 1, with fix `run start --url= --browser=`.

`execute-steps --file=steps.json --stop-on-fail` runs a JSON array of op and args, or lines of `verb text`. A line whose first token is `pw` runs through `PwCommand`. A Given, When, Then, And, But, or `*` line stays on the Gherkin runner. Each other step uses the same path as typing that verb. Page verbs (`snap`, `frame`, `act`, and `click`) post to the live worker when `.pickleball/workbench/live-bridge.json` or the start host is up, so `state.browser` stays `up` and the step does not answer `no live browser` from the short-lived CLI. `doctor` runs in this process and its `chrome=`, `frame=`, and `leaseLeft=` lines are on that step. The outer envelope `state.frame` is the last step frame. `--stop-on-fail` stops at the first non-zero exit and sets `stopped` true with sentence `steps stopped`. Without that flag a failure still finishes the file, `stopped` stays false, and the sentence is `steps failed`.

`capture-steps --events=<file> --out=<json>` writes `{op,args}` for `execute-steps --file`. Click rows become `act` with `kind=click`. An answer with a ref becomes `act` with `kind=type`. An answer with no ref becomes `chat-send`. A sensitive answer is dropped. The same rows are read from `.pickleball/agent-events.jsonl`. An empty capture still writes `[]`, count 0, and sentence `no steps captured`.

`record --start` arms collaborative recording and opens the in-page step editor. The page pushes clicks and checks while a person uses the page. Input, select, change, and Enter/Tab/Escape are pushed only while recording is on. Hover, focus, and drag are pushed only while recording is on. A person click or type inside a content iframe is that inner element and frame, not a hover on the iframe host. Hover and focus are dropped by default. The panel, step editor, recording bar, and other Pickleball UI are not recorded. Consecutive edits of one field are one step. Roles are preserved (`--inject --role=tab` stays a Tab). Names use the accessible label, not the field value. `form-fill` is one step. Each row has `event=interaction` plus target, value, frame, source, and `sessionId`. `events --follow --type=interaction` reads them. Agent `act` and `form-fill`, including desktop, are recorded beside the person. `record --script` prints dynamic steps and turns typed values into `<name>` parameters. `record --editor` returns the editor rows (`id`, `index`, `text`, `depth`). `record --edit`, `--move`, `--nest`, `--outdent`, `--add`, and `--delete` write that list back; a later interaction still appends. Nesting is a leading colon. `record --save --name=`, `record --load`, `record --list`, and `record --export --format=feature` keep a routine under `.pickleball/recordings`. `record --run --param=name=value` substitutes parameters. Pause, resume, accept, and reject are on the in-page record bar. The editor is collapsible, resizable, and draggable. Keyboard: Alt+Up/Down reorder, Tab/Shift+Tab nest, Ctrl+Enter or Cmd+Enter add, Ctrl+Backspace delete. `record --popout --panel=editor|chat` and `record --popin` move the step editor or the chat panel into its own browser window and back while recording or paused. After `record --stop` the editor is closed, and an editor pop-in or pop-out reports "no active recording". Chat pop-in stays available. A refreshed page reattaches a named chat window or shows the chat panel on the page again. An editor window is not reattached after stop. See [collaborative-recording.md](collaborative-recording.md).

A live `magnifier` copies the target into the oval, including computed color, font, and size, and scales that copy around its center so the label stays inside the oval. The copy is inert and has no id, name, or inline handler. Near-white text is darkened so it stays readable on the white oval. When that copy cannot be taken the oval says `target not captured`. A native magnifier stores that same fallback caption.

`act --kind=hover` is applied when the node is displayed, including a same-origin iframe and a visibility probe that did not return. A hidden node, or one the tree marks not displayed, stays `applied:false`.

`watch --ref=s1.h1 --until=visible` polls until mutation, change, visible, hidden, `text=`, or click. `mutation` and `change` include same-origin iframe documents and any child frame session auto-attach has recorded, so a tab click that rewrites an iframe is visible. A replaced iframe document and a changed selected tab count even when that document's counter starts at zero. A miss is timeout. With no `--until`, watch still returns the first matching event.

`chat_wait` returns human messages only. `--from=any` or `--from=all` disables that filter. `--channel` selects the session channel (default run, under `.pickleball/runs/<session>/agent/chat/`). The cursor still advances past the agent's own lines, so the next wait does not return them.

`doctor` prints leaseLeft, orphans, frame, and placed, plus chrome, session, and health. `chrome=present` only while the recorded Chrome pid is alive. `state.browser` is `up` only when the worker is alive or both the start host and that Chrome pid are alive, so a dead Chrome process is `down` even if the host JVM is still up. `lease` is held only for a live worker or an unexpired hold; `leaseLeft=0` is `lease=open` and envelope `lease=none`. `live-stop` deletes `.pickleball/consumer-session.json`. `ui-poll` emits `browser_lost` once. `--hold=30s` arms the lease. Orphans are Chrome processes for this project that are not the current host. `selftest ui --cpu` looks up Chrome on PATH, then Windows Program Files and LOCALAPPDATA, macOS applications, and the usual Linux paths. The idle sample is 2 seconds. `selftest` stays in this process when a start host is up, so the bench does not replace that page. Page verbs still post to the host. `DOMENGINE_CHROME` is used only when that file exists. `selftest record` clicks and types inside a fixture iframe and checks the script and the recording stream.

## First-read

Keep first-read small. After a successful export:

1. Follow the consumer project's own instructions first; they remain authoritative for project-specific behavior.
2. Stay in this guide's tool chooser: Workbench `discover` when the failing scenario is unknown, then `confirm` with narrow tags, name, and `pkb_example`. When a Workbench window is already open, drive it with `open-scenario`, `example`, `play`, `execute-step`, `stop`, and `diagnostic-run`. When nobody is watching, use `isolate` then `execute-step` / `status` / `events` / `stop`. Do not open the GUI for your own testing. Open it to show a person a specific run, or when they ask. Close it when you are done showing it. While testing for yourself, stay headless. Opening the window loads the run you already have. It does not start a second test. Run builds through the project wrapper (`mvnw` or `mvnw.cmd`, `gradlew` or `gradlew.bat`, or `java -jar` on the wrapper jar). Do not require a machine-wide Maven or Gradle install.
3. Inspect the **real** consumer `pom.xml`, Pickleball runner subclass, features, configuration, data, mappings, and test support before changing them.
4. Open a specific exported guide only when that topic is needed, for example `docs/dynamic-steps.md`, `docs/diagnostic-reporting.md`, `docs/configuration.md`, or `docs/ai-run-configuration.md`.
5. Do not assume the Pickleball core source repository is present. A normal consumer may only have the Maven dependency.

Do not read `docs/README.md`, the whole `maven-consumer-project/` snapshot, or Workbench GUI pages as first actions. Those remain available on demand.

The exported documentation and Maven consumer reference are version-matched to the Pickleball artifact on the consumer's test classpath. Prefer them over instructions or examples copied from another release.

## Generated guidance lifecycle

Treat `.pickleball` as generated dependency guidance, not as a durable source of truth by itself. Do not skip `export-guidance` merely because the directory already exists. The consumer bridge intentionally reruns the exporter before Pickleball work so the Maven dependency currently resolved on the test classpath remains authoritative.

A successful `export-guidance .pickleball` run:

- writes version-matched managed guidance files under `.pickleball/v/<pickleballVersion>/`, including documentation and the Maven consumer reference snapshot;
- copies root `AGENT-GUIDE.md` and `GUIDANCE-MANIFEST.json` as aliases of that version so the well-known agent pointer stays stable;
- writes relocatable Workbench openers under `.pickleball/open/`;
- writes `.pickleball/current.json` last (`pickleballVersion`, `complete`, `updatedAt`) — a version pointer, not a path to the dependency jar;
- records last use on `v/<version>/.last-used`;
- removes files managed by the previous manifest that are no longer shipped in that version folder, while leaving unrelated files alone, including `.pickleball/investigations/` and any other `v/<other-version>/` trees; and
- best-effort ensures `.pickleball` is ignored by Git, preferring an existing `.gitignore` and then repository-local `.git/info/exclude`.

Any Pickleball execution (`PickleballRunner`, `java -jar pickleball.jar`, Workbench launcher) lazily materializes the running jar's version folder if it is missing. It unpacks from the running jar; it never copies a sibling version folder. Direct `java -jar pickleball-X.jar` pins `current.json` to X. Open scripts set `PKB_OPEN_BOOTSTRAP=1` so Java hops to the pinned jar when `current.json` is complete.

The exporter does not create/commit a new `.gitignore`, alter the Git index, or untrack files that were already committed. If export fails, treat generated guidance as potentially stale. Stale means an untrusted export: `complete: false`, a missing `current.json`, or a failed export. It does not mean an old run. It does not mean an old version tree. An unused version tree is expired, not stale. An agent switches versions in one session with `use-version --version=<version>`, or with `export-guidance` from the dependency it wants. The manifest records the last completed export; it is not a substitute for rerunning the exporter.

Compatibility note: an older Pickleball release whose exporter predates the manifest lifecycle may leave newer files behind after a downgrade. Version folders keep each export isolated. Prefer the dependency actually resolved on the test classpath and files freshly exported by that dependency.

## Generated Maven consumer reference

`.pickleball/v/<version>/maven-consumer-project/` (and the root alias path `.pickleball/maven-consumer-project/` on flat exports) is a generated, read-only reference snapshot of the canonical Maven consumer used by Pickleball itself. It preserves repository-relative paths so links from the exported Markdown documentation continue to resolve locally. It is not the consumer project under test and is not a writable sandbox.

The snapshot intentionally includes the consumer `pom.xml`, Pickleball runner, local browser/service test server, executable feature files, service-call definitions, configuration/data fixtures, local test-site resources, and the committed shared/local profile and property examples. It intentionally excludes Maven wrappers, Git/IDE/generated artifacts, the consumer `AGENTS.md` bridge, internal Java verification classes, and maintainer-only `_local2` files.

Use the snapshot only to answer questions such as how a working feature, profile, property file, service call, configuration resource, browser fixture, or runner is structured. Do not copy, modify, or execute files under `.pickleball/maven-consumer-project/` as the project under test. Make requested changes in the consumer project's own source tree. A later `export-guidance` run may overwrite or remove every managed reference file. `export-guidance` does not copy the consumer's own features into `.pickleball` for testing.

## Scenario authoring and fixes

When changing a consumer scenario:

- Prefer existing documented Pickleball syntax and executable examples.
- Use the version-matched `maven-consumer-project/` reference when it provides a working example of the same syntax or configuration.
- Do not invent a new Gherkin phrase when a Pickleball step or supported dynamic-step form already expresses the behavior.
- Preserve standard Cucumber behavior and project-specific custom glue.
- Inspect related mappings, component scenarios, service-call definitions, configuration, and test-site support before assuming a failing line is self-contained.
- Make the smallest change supported by evidence.
- Rerun the narrowest useful scenario/tag selection first, then broaden validation when needed.

### Preferred reusable RUN authoring

When a scenario invokes reusable regular scenarios, component scenarios, or service calls, prefer one table-driven `RUN` step with one row per invocation. Rows may mix the runnable kinds in the same step:

```gherkin
When RUN
  | RunType            | RunKey | Run Tags         |
  | SCENARIO           | setup  | %setup           |
  | COMPONENT SCENARIO | login  | %login-component |
  | SERVICE CALL       | health | %health-full-url |
```

Treat `RunType` as the complete kind plus multiplicity. Valid values are `SCENARIO`, `SCENARIOS`, `COMPONENT SCENARIO`, `COMPONENT SCENARIOS`, `SERVICE CALL`, and `SERVICE CALLS`. Short aliases: `COMPONENT` / `COMPONENTS`, and `CALL` / `CALLS` / `SERVICE` / `SERVICES`. RUN step text stays uppercase and case-sensitive. Table cells are uppercased. Singular forms error (`error:` / `fix:`) when more than one scenario matches. Plural forms allow several. Full words are unchanged. Singular/plural validation is per row, not a property of the whole table. A nonblank table `RunType` overrides any inline type for that row.

`pkb_datapath` and `pkb_configpath` accept the same comma lists as `pkb_features` and `pkb_glue`. Data lookup uses the first root that contains the document. Configs are deep-merged left to right. See the path table in `docs/consumer-project.md`. `pkb_callpath` and `pkb_componentpath` stay on Cucumber path rules.

A live `session-start` that times out destroys the process, then forcibly destroys the tree, and deletes the session file. The message is `error:` / `fix:` and names the stage, the log tail, and `-Dpkb_workbench_worker_start_timeout`. The worker's inner deadline is shorter than that outer wait. Startup timing is on the worker log and `.pickleball/agent-log`.

A FAILED `execute-step` or headless `play` / `from-here` prints one `error:` line. `--json` includes `code`, `message`, `cause`, and `valueText` from the bridge result.

Stock Apache `mvn.cmd` (any version, including 3.2.0 and 3.3.x) and stock `mvnw.cmd` return 1. `java -cp`, `java -jar`, and Linux `./mvnw` exit 2. A Windows script that needs the exact code must match the `error:` line or use `java -cp`.

Use parameterized step text as shorthand when it eliminates the table or moves a value common to every row out of the table. For example:

```gherkin
When RUN SCENARIO
  | Run Tags |
  | %tagA    |
```

and:

```gherkin
When RUN SCENARIO: %tagA
```

The same rule applies to a quoted inline `RunKey`: table `RunKey` wins when nonblank; otherwise the inline key is the shared fallback. Do not expand a concise table into several adjacent `RUN` steps merely because the rows use different `RunType` values.

A keyed deferred `RUN` stores its result only after the selected scenario subtree completes. Save explicit `RETURN` when present; otherwise save the completed default scenario root. Normal RunMap/NodeMap collection semantics apply, so repeating an ordinary top-level `RunKey` appends results and an unindexed read resolves the latest item. Do not assume a keyed `RUN` exposes a live pre-execution scenario-root reference.

Use supporting guides as appropriate, especially `docs/dynamic-steps.md`, `docs/component-scenarios.md`, `docs/service-call-scenarios.md`, `docs/mapping-and-templating.md`, `docs/data-values-and-elements.md`, `docs/configuration.md`, and `docs/cucumber-compatibility.md`.

## Configuration and controlled RunVars

Treat these as distinct concepts:

- `default_profile` — internal reference snapshot of normal resolved project RunVars;
- `pkb_runvars` — preferred controlled-run **input**;
- `pkb_run_profile` — canonical resolved RunVar **output** retained for diagnostics/replay.

Never supply `pkb_run_profile` or `pkb_run_profile.<pkb_var>` as input. They are reserved internal derived-output names; Pickleball rejects external use. Use `pkb_runvars` or `pkb_runvars.<pkb_var>` for controlled execution.

### Default AI test-launch rule

When you launch Pickleball tests and the intended execution settings are known, run the project's wrapper (`mvnw` or `mvnw.cmd`, `gradlew` or `gradlew.bat`, or `java -jar` on the wrapper jar) and use `pkb_runvars` as the authoritative input. Pick the script from the OS. Do not require a machine-wide Maven or Gradle install. Put intentional tag/name selection, browser, evidence/logging controls, and other non-secret RunVar changes inside `pkb_runvars`; do not default to ambient optional project settings or separate JVM `-Dpkb_*` RunVars. Use `pkb_profile` or ordinary JVM RunVar overrides only when the task specifically tests those configuration semantics or the user asks for them. Keep protected secrets and diagnostic lineage outside `pkb_runvars`.

For an agent's bounded confirmation (not the human runner defaults), include diagnostic evidence controls, keep the project browser (`CHROME_HEADLESS` only when the project names none), and high parallelism when more than one scenario will run. Edit those values in the run workspace. Documented keys:

```text
pkb_browser=<browser ladder>
pkb_parallel=<conservative JVM estimate or auto>
pkb_reportingmode=diagnostic
pkb_loglevel=warn
pkb_reportretention=failed
pkb_compositeReport=false
pkb_scenarioReport=false
```

Use the narrowest `pkb_tags` / `pkb_name` / `pkb_example` that isolate the failure. `pkb_example` selects Examples rows after tags and name. It is not a tag. A normal Scenario counts as row 1, and `--example='1 2 5 3.4 7-11'` is the list form. Do not add the `pretty` plugin; it is console noise for agents. Discover defaults to `pkb_reportretention=failed`, which keeps dense evidence for failing scenarios and does not retain it for passing ones. Override with Workbench `--retention=all|failed|none`. Workbench `hint` prints the estimated integer `pkb_parallel` and the selected browser for the current project/JVM. `pkb_parallel=auto` also resolves to that estimate at run start and stamps the integer into `pkb_run_profile`.

Local Chrome and Edge do not need a `driverExecutable`. Selenium Manager runs first (`pkb_driver_download_native=false` stops that network use for the launch). If the manager cannot fetch a driver, a best-effort download may cache one. Discovery, a 403, a certificate failure, or an antivirus lock is a log line, not a test error. Do not treat that log as a product failure, and do not add a proxy example under `configs`. `pkb_driver_download_proxy=false` turns the fallback off. A URL in that property is redacted in `pkb_run_profile` and diagnostics. Remote browsers are unchanged.

These are documented agent defaults, not `PickleballTests` human defaults (`pretty`, `@all`, often headed Chrome). Example confirmation after Discover:

```text
mvnw -q org.codehaus.mojo:exec-maven-plugin:3.5.0:java "-Dexec.mainClass=tools.dscode.launcher.PickleballWorkbenchLauncher" "-Dexec.classpathScope=test" "-Dexec.args=confirm --tags=@the-failing-tag --name='The failing scenario'"
```

After any diagnostic run, read `pkb_run_profile` from the pack. That is the complete resolved RunVar list, including inherited execution-context paths and the integer parallel count. Do not treat omitted workspace keys as equal to project `pickleball.properties`. Confirm and isolate launch the workspace. They do not pass `-Dpkb_runvars` or `-Dpkb_overriderunvars`. Neither silently re-resolves from project defaults, and neither supplies `pkb_run_profile` as input. `pkb_overriderunvars` is deprecated and remains only for a plain run that does not set `pkb_workspace`.

A selected profile or partial `pkb_runvars` input inherits only missing project execution-context RunVars:

```text
pkb_glue
pkb_features
pkb_datapath
pkb_callpath
pkb_componentpath
pkb_configpath
```

Optional RunVars such as browser, tags, reporting, logging, and ReportPortal values do not leak into a controlled run merely because normal configuration contains them.

Explicit JVM `-Dpkb_*` RunVars are different from ambient project defaults: they are intentional runtime overrides and remain active with a selected profile or controlled run. With a selected profile they override the same profile key; with `pkb_runvars`, the controlled value wins any conflict.

For those six inherited keys, missing means inherit, nonblank means override, and blank/null means suppress inheritance. A blank remains a blank tombstone in the retained final `runProfile`, because replaying that blank is what tells the underlying Pickleball subsystem to use its historical fallback behavior instead of re-inheriting a project value.

`pkb_configpath` selects the source loaded beneath the configuration mapping. Prefer `<config:...>` references such as `<config:URL.forms>`; legacy `<configs...>` references remain supported. Missing/blank `pkb_configpath` uses the classpath resource `configs`. Runtime config data cannot resolve profiles, `pkb_runvars`, or the path that loads the configs themselves. A normal run and a private-run copy resolve the same value to the same folder. A root `configs/` directory is chosen when `wd-file:` points at it.

Changed in 2.1.15. `pkb_features`, `pkb_datapath`, `pkb_configpath`, and `<file:...>` use one prefix rule. A path with no prefix is a classpath resource, including a path that contains a slash. `qa/configs` is the resources folder. `wd-file:src/test/resources/qa/configs` is that folder under the working directory. `wd-file:/opt/...` is an absolute directory. `file:/opt/...` is the classpath resource `opt/...`. There is no project-root prefix. A `file:/...` or unprefixed `/...` path that is not on the classpath fails with a hint: use `wd-file:/...` for a filesystem path. A relative miss and a missing `wd-file:` path stay empty. The default `pkb_datapath` is `data`. `wd-file:features` is passed to Cucumber as `file:features`. `pkb_callpath` and `pkb_componentpath` keep their previous path rules.

| Prefix | Meaning |
|---|---|
| (none) | resources folder (classpath) |
| `file:` | resources folder (classpath), same as no prefix |
| `classpath:` | resources folder (classpath) |
| `wd-file:X` | `<working directory>/X` |
| `wd-file:/X` | absolute path `/X` |

## Diagnostic investigation protocol

When Pickleball diagnostic evidence exists, use the shallowest evidence layer that completely answers the question. Do not advance to denser evidence merely because it exists.

For AI-controlled diagnostic runs, keep terminal logging minimal. Diagnostic mode captures TRACE-through-ERROR evidence independently of console `pkb_loglevel`, so prefer `pkb_loglevel=warn` or `error` when appropriate. Use terminal output primarily for Maven, compilation, JVM, dependency, command-line, or other startup failures; use structured diagnostic artifacts after the run begins successfully.

Use this escalation order:

1. `run-catalog.json` to choose relevant runs. Each catalog entry includes the retained `pkb_run_profile` when present.
2. Selected `run-index.json` and `clusters.json` for outcomes, scenario identity, failure grouping, capabilities, retention, step rollups, the complete `runProfile`, profile fingerprints, and representative visual references.
3. Selected scenario `summary.json` when additional sparse detail is needed, including the same `runProfile`.
4. Relevant `events.jsonl` only when exact step/lifecycle/order/INFO+ detail remains unanswered.
5. Existing `comparisonToPrevious` or Pickleball run/fingerprint comparison before opening screenshots.
6. A representative PNG only when semantic visual meaning must be understood.
7. `trace.jsonl.gz` or interrupted `trace.jsonl` only when structured/INFO+ evidence is insufficient.

Stop reading as soon as the current layer answers the investigation. Do not recursively ingest an entire diagnostic run.

From a live Workbench session, prefer `wb_runs`, `wb_get`, `wb_query`, `wb_search`, `wb_props`, and `wb_errors` (or the launcher `query`) for layers 1–3 instead of globbing `reports/diagnostic-runs`. `workbench_diagnostic_catalog`, `workbench_diagnostic_run`, and `workbench_diagnostic_summary` are deprecated aliases of `wb_runs` and `wb_get`. They return the same compact JSON and do not dump `events.jsonl`, traces, or screenshot bytes. A call appends one `query` line to `.pickleball/agent-log`.

Prefer the launcher when you are not already inside an MCP session: `query runs`, `query get --run-id=<id>`, `query query --run-id=<id> --kind=event`, `query search --text=<words>`, `query props --run-id=<id>`, `query errors --run-id=<id>`, and `query tail --run-id=<id>` (newest lines first). The same six calls are MCP tools `wb_runs`, `wb_get`, `wb_query`, `wb_search`, `wb_props`, and `wb_errors`. `query tail` is launcher-only. They are forwarders to `DiagnosticQuery`. A page is compact JSON, ids rather than file dumps, and `where` is the relative file that answered. `query search` rebuilds `reports/diagnostic-runs/diagnostics.db` when that file exists, the optional `sqlite-jdbc` driver is visible, and a source is newer, then answers from the index. A non-UTF-8 log is decoded with replacement characters; the file is named in `decodeWarnings` and the rest of the search still returns. One scenario is one row: the index id and the summary directory are merged, and `name` is filled. `query errors` fills `stackHead` from the failure event and drops an empty `scenario_end`. Step `text` has no BOM and no zero-width characters. The driver is not on a normal `mvn test` classpath. Delete the database, or run without the driver, to read the JSON files instead. When the page is short, read `truncated` (`...+N more, use cursor`) and pass `--cursor` / `cursor`. Do not open `trace.jsonl` or PNG bytes unless a later layer still needs them. Details: `docs/diagnostic-query.md`.

After isolation and the diagnostic rerun, emit a small human handoff. JSON is the source of truth; HTML is a local render of that JSON plus at most two screenshots linked from the existing diagnostic pack. Do not copy the diagnostic run into `.pickleball/investigations/`. Do not embed PNG bytes in investigation JSON. Do not create a Git repo under `.pickleball`. Do not `git checkout` or reset the consumer HEAD from Workbench.

### Bottom-line chat after emit

Every human-facing explanation of a Pickleball test run ends with a **bottom line**. Humans must not scroll a long trace to reconstruct what happened.

Mandatory reading order (same order in chat after emit, `report.html`, Workbench Report tab, and this guide):

1. **Gherkin / business language** — what the scenario was trying to do, what went right or wrong, in user terms.
2. **Where** — parent scenario `feature:line`, then nested COMPONENT / CALL / data files.
3. **Cause vs failed assertion** — if an earlier step created the bad state, that earlier step is the cause.
4. **Then** lower-level Java, JSON/YAML, HTTP, git, environment.

After `workbench_investigation_emit`, print this block — not a dump:

```text
Bottom line: <one sentence in Gherkin/business language>
Where: <feature:line Scenario "Name">
        → COMPONENT "…"  <path:line>
        → data  <json-or-yaml-path>
Cause: <originating earlier step if cascade, else the failed step> — <why>
Git:   <path @ commit date by author — suspect / not a suspect / not tested / not checked>
Next:  <fix proposed | not fixed | needs a human decision>
Report: .pickleball/investigations/<id>/report.html
```

If a UI session is attached, at most two `wb://` links may follow. If no UI, omit `wb://`. No MCP transcripts, TRACE dumps, or PNG analysis in chat.

### Peek vs Play

| Action | Effect |
|---|---|
| Picker “Play this scenario” | Replace the live Gherkin buffer. |
| Explorer / Report / `workbench_go` from a **retained run** | Open a **peek** tab. Prefer the pack-local `source/files/` copy. Do **not** replace the live buffer. Do not write. |

Java from a retained run: show the Step definition panel first. If `definition.sourcePath` is a real **consumer** file, open a **read-only Workbench text tab**. Never open framework sources from the JAR. Paths stay inside the consumer project. A missing target is a visible miss, not a blanked live editor.

A local “revert” hypothesis pastes the pack copy into the live buffer and uses `execute-step`. Do not Save. Do not change HEAD.

### `workbench_go`

One navigation tool. Do not add generic IDE, git, or process MCP tools.

```text
workbench_go(link)
```

`link` fields: `to` (`explorer` | `editor` | `mapping` | `report` | `terminal`), `runId`, `eventSeq`, `nodeId`, `path`, `line`, `column`, `kind` (`feature` | `component` | `step` | `call` | `data` | `java`), `mapReference`, `key`, `investigationId`, `section`, `label`.

The same fields parse from `wb://explorer?run=&seq=&node=` (and the other `to` values). UI attach plus a control lease are required to move the window. Headless: validate and echo the resolved target. `label` may feed `workbench_set_current_action`. The tool does not write files. Report clicks, explorer Open, and MCP share one Java resolver.

### Source pack (read, do not check out)

Dense retained runs copy only the files that scenario actually used under `reports/diagnostic-runs/<run>/source/`:

```text
referenced.json          # path, role, sha256, vsHead: clean|dirty|untracked|no-git
referenced.patch.gz      # filtered `git diff HEAD -- <those paths>` when dirty
files/<project-relative> # full copies of the allowed set (even when they match HEAD)
live-buffer.feature      # only if isolate ran unsaved Gherkin that differs from disk
```

Allowed set: used `.feature` files (parent plus nested components named by events); consumer Java **step definition** sources named by `definition.sourcePath` (not helpers, not framework); JSON/YAML the scenario actually accessed.

Keep existing `source-provenance.json` (`pkb_gitsnapshot=metadata|diff|none`, default `metadata`). Do not use whole-tree `consumer-working-tree.patch.gz` as recovery. There is no fourth `pkb_gitsnapshot` mode and no shadow git under `.pickleball`. Flush is `pkb_reportretention` / delete the run folder.

Agent git suspects are a local procedure against the consumer repo (`git log -n 5 -- <path>`). There is no MCP git tool. Workbench never checks out the consumer repo.

## Visual evidence rules

- Never open a PNG merely to determine whether two screenshots differ.
- Prefer already-recorded `comparisonToPrevious` for adjacent screenshots.
- For cross-run or explicit comparison, use `DiagnosticCli`, `DiagnosticRunComparator`, or `VisualFingerprintComparator`.
- Do not manually decode `.pkbf` files or invent another image-comparison algorithm.
- `decodedPixelsExactlyEqual=true` establishes rendered-pixel equality.
- `IDENTICAL` ends a visual-difference investigation unless the image itself is required.
- Other similarity categories establish that pixels differ and their magnitude; open a representative PNG only when interpreting what visibly changed matters.
- Raw PNG byte inequality does not prove rendered pixels differ.

## Diagnostic utility commands

The agent-facing name is Workbench. From a consumer project where Pickleball is on the test classpath, use the project wrapper (`mvnw` or `mvnw.cmd`) and the same launcher as the project pointer. Only change `-Dexec.args`. Do not require a machine-wide Maven or Gradle install.

```text
mvnw -q org.codehaus.mojo:exec-maven-plugin:3.5.0:java "-Dexec.mainClass=tools.dscode.launcher.PickleballWorkbenchLauncher" "-Dexec.classpathScope=test" "-Dexec.args=export-guidance .pickleball"
"-Dexec.args=hint"
"-Dexec.args=discover [--tags <expr>] [--name <expr>] [--example <rows>]"
"-Dexec.args=confirm [--tags <expr>] [--name <expr>] [--example <rows>]"
"-Dexec.args=isolate [--example <rows>]"
"-Dexec.args=execute-step --text='Given stay'"
"-Dexec.args=status"
"-Dexec.args=events"
"-Dexec.args=stop"
```

Workbench `export-guidance` copies bundled guidance through JDK-only `PickleballLocalStore` (also used by `java -jar pickleball-<version>.jar export-guidance .pickleball`). `DiagnosticCli.export-guidance` delegates to that store. Hint and the comparison/rebuild utilities still go through DiagnosticCli on a full consumer classpath:

```text
DiagnosticCli guidance
DiagnosticCli export-guidance [output-directory]
DiagnosticCli discover-hint [project]
DiagnosticCli resolve-runvars [project]
DiagnosticCli emit-investigation <investigation-json-or--> <consumer-project-root>
DiagnosticCli compare-runs <left-run-index> <right-run-index> [output-json]
DiagnosticCli compare-fingerprints <left.pkbf> <right.pkbf> [output-json]
DiagnosticCli rebuild <diagnostic-runs-root-or-run-root>
```

`DiagnosticCli help`, `--help`, and `-h` print that DiagnosticCli list and state that Workbench is the agent entry.

Use Workbench `export-guidance` to materialize the complete version-matched documentation plus curated Maven consumer reference, `hint` for the workspace seed and `-Dpkb_workspace` launch keys (not a recommended `pkb_runvars` string), `workspace-show` / `workspace-edit` / `workspace-seed` to edit the run workspace, `discover` / `confirm` to find failures, and `isolate` / `execute-step` / `status` / `events` / `stop` for live debug. `CHROME_HEADLESS` is only the fallback when the project names no browser. `emit-investigation` writes `.pickleball/investigations/<id>/investigation.json` and `report.html`. After emit, print the six-line bottom-line block and the relative HTML path. Use `workbench_go` only to navigate an attached leased UI or to validate a target headless; it does not write files.

## Controlled diagnostic reruns

When an investigation requires a rerun and the intended execution settings are known:

1. Start from the selected run's retained `runProfile` in `run-index.json`.
2. Replay that retained final RunVar set through compact `pkb_runvars` or expanded `pkb_runvars.<pkb_var>` members.
3. Never mix compact and expanded `pkb_runvars` forms. Never supply `pkb_run_profile` as input.
4. Preserve explicit blank assignments from the retained profile.
5. Change only RunVars required by the current hypothesis.
6. Do not reconstruct optional effective RunVars by manually combining defaults, property files, profiles, system properties, and Cucumber aliases when a retained profile is available.
7. Supply diagnostic lineage separately through `pkb_investigation_id`, `pkb_run_purpose`, `pkb_parent_run_id`, `pkb_baseline_run_id`, and `pkb_changed_variables`.
8. Treat lineage as descriptive investigation context, not proof of an execution/source difference.
9. Use `pkb_changed_variables` only for canonical execution RunVar names intentionally changed, such as `pkb_browser` or `pkb_tags`. Do not put source paths, feature files, commits, test-data changes, reasons, profile controls, or derived fields in `pkb_changed_variables`.
10. If source changes but final execution RunVars should remain identical, omit `pkb_changed_variables` and describe the goal in `pkb_run_purpose`.
11. Evidence/logging controls such as `pkb_reportingmode`, `pkb_reportretention`, `pkb_diagnostic_output`, `pkb_platformlog`, `pkb_gitsnapshot`, and `pkb_loglevel` are RunVars; declare them when intentionally changed.
12. After the rerun, verify `runProfileFingerprint`, compatibility field `directRunProfile`, and actual source/comparison evidence before attributing differences.
13. Use `runProfileFingerprint`, not `configurationHash`, as the equality signal for the final RunVar set.
14. Never expand protected values into logs, prompts, committed files, or diagnostic evidence.
15. To freeze a Workbench run, seed the workspace, edit `runvars.properties` and `workspace/configs`, then launch. `pkb_overriderunvars` is deprecated. It still works for a plain `mvn test` that does not set `pkb_workspace`. Absent that input, and absent `pkb_workspace`, resolution is unchanged. Do not mix `pkb_overriderunvars` with `pkb_runvars` or a composing `pkb_profile`. Compare `runProfileFingerprint` after the run. The workspace fingerprint is `workspaceFingerprint` on `record.json`.

Example controlled replay:

```text
-Dpkb_runvars="<retained runProfile with only intended edits>"
-Dpkb_investigation_id=<investigation>
-Dpkb_parent_run_id=<parent>
-Dpkb_baseline_run_id=<baseline>
-Dpkb_run_purpose=<hypothesis>
-Dpkb_changed_variables=pkb_browser
```

See `docs/ai-run-configuration.md` for the full profile/RunVar contract and `docs/diagnostic-lineage-metadata.md` for lineage semantics.

## Pickleball syntax documentation

The exported `docs/` tree is the version-matched reference for all supported Pickleball behavior and syntax. Open a specific guide when the live loop or a diagnostic layer requires that topic; do not start by reading `docs/README.md` as a dump. Its links to the working consumer resolve into the exported `maven-consumer-project/` reference snapshot. In particular:

- dynamic Gherkin/action/assertion syntax — `docs/dynamic-steps.md`;
- element vocabulary/selectors — `docs/custom-element-definitions.md`;
- mappings/templates — `docs/mapping-and-templating.md`;
- Data Elements and values — `docs/data-values-and-elements.md` and `docs/data-element-query-runtime.md`;
- reusable component scenarios and canonical `RUN` authoring — `docs/component-scenarios.md`;
- service calls and `RUN`/`CALL:` result semantics — `docs/service-call-scenarios.md`;
- nested flow and conditionals — `docs/nested-steps.md`, `docs/block-conditionals.md`;
- reserved element names, Step Repetition, and Step Duration — `docs/reserved-element-names.md`;
- keyboard expressions — `docs/key-parser-dsl.md`;
- execution/configuration/profiles — `docs/configuration.md`, `docs/ai-run-configuration.md`;
- resource/config mapping — `docs/config-files-and-resource-mapping.md`;
- Cucumber compatibility — `docs/cucumber-compatibility.md`;
- Workbench live session, skip / resources-only sync, and the live worker — `docs/pickleball-workbench.md`;
- diagnostics and lineage — `docs/diagnostic-reporting.md`, `docs/diagnostic-lineage-metadata.md`.

Do not guess Pickleball syntax when the version-matched guide or executable consumer reference can answer it.

## Human-readable consumer guidance

Use `docs/consumer-project.md` on demand for the Maven consumer layout, local test site, common tag entry points, diagnostic usage, and example commands. Human readers can start with `docs/README.md` and open files under `maven-consumer-project/` in the IDE to inspect the version-matched working features, configuration, calls, data, runner, and test-site examples. Agents should not treat those as first-read.

## When the core Pickleball repository is also present

If the consumer is nested inside the Pickleball source repository, repository-level `AGENTS.md` may impose additional maintainer rules for framework changes. Those core-maintainer rules are additive and do not replace this consumer-facing contract.

For a normal external consumer, do not assume those core files exist.

A warm launch adds `-o` (Maven) or `--offline` (Gradle) once the project has compiled test classes. If that offline launch fails only because a build plugin or provider was never downloaded (output contains `in offline mode` or `has not been downloaded from it before`), `discover` and `confirm` re-run the same command once without the offline flag and write `stage=maven-retry-online` to `launch-timing.txt`. Any other failure is reported as is. A normal `mvn test` is unchanged.
