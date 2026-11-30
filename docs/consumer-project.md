# Pickleball Maven Consumer Project Guide

This is the canonical human-readable guide for the executable `maven-consumer-project` example and the basic shape of an external Maven consumer.

The nested consumer intentionally keeps its own Markdown minimal. Detailed usage and AI guidance live in Pickleball core and are packaged into the Maven artifact so an external consumer can materialize version-matched instructions and working reference examples.

## Materialize dependency guidance

From a Maven consumer with Pickleball on the test classpath:

```powershell
.\mvnw.cmd -q org.codehaus.mojo:exec-maven-plugin:3.5.0:java "-Dexec.mainClass=tools.dscode.launcher.PickleballWorkbenchLauncher" "-Dexec.classpathScope=test" "-Dexec.args=export-guidance .pickleball"
```

On other systems the same arguments go to `./mvnw`. Do not require a machine-wide Maven install.

Then read or browse:

```text
.pickleball/current.json
.pickleball/GUIDANCE-MANIFEST.json
.pickleball/AGENT-GUIDE.md
.pickleball/open/
.pickleball/v/<version>/docs/README.md
.pickleball/v/<version>/docs/consumer-project.md
.pickleball/v/<version>/maven-consumer-project/
```

Root `AGENT-GUIDE.md` and `GUIDANCE-MANIFEST.json` are aliases of the current version so the well-known agent pointer stays stable. Canonical files live under `v/<version>/`. Rerun export before Pickleball work even when `.pickleball` already exists. A successful export overwrites current managed files, removes obsolete previously managed files from that version folder, writes `v/<version>/.last-used`, writes `current.json` last with `complete: true`, and best-effort keeps `.pickleball` ignored by Git. `export-guidance` and `use-version` leave every other version tree in place. `use-version --version=<version>` points `current.json` at an already complete export and refreshes the root aliases and `open/` from that tree. A missing export is not invented; run `export-guidance` from that dependency instead. `gc-versions` is the explicit sweep for a tree last used at least 3 days ago. It is not part of export or of switching. If export fails, treat existing generated guidance as potentially stale. Stale means an untrusted export, not an old version tree.

Compatibility note: an older Pickleball release whose exporter predates the manifest lifecycle may leave newer files or a newer manifest behind after a downgrade. Version folders keep each export isolated, so a downgrade reuses `v/<older>/` and rewrites `current.json` rather than mixing docs. Prefer the dependency actually resolved on the test classpath and the files freshly exported by that dependency. `current.json` is a version pointer, not a path to the Maven jar.

AI agents should read `.pickleball/AGENT-GUIDE.md` first after a successful export. Workbench is the one front door: `discover` then `confirm` to find failures. When a Workbench window is already open, drive it with `open-scenario`, `example`, `play`, `execute-step`, `stop`, and `diagnostic-run`. When nobody is watching, use `isolate` / `execute-step`. Do not open the GUI for your own testing. Open it to show a person a specific run, or when they ask. Close it when you are done showing it. While testing for yourself, stay headless. Opening the window loads the run you already have. It does not start a second test. Run the project wrapper (`mvnw` or `mvnw.cmd`, `gradlew` or `gradlew.bat`, or `java -jar` on the wrapper jar). Do not require a machine-wide Maven or Gradle install. Read the short log `.pickleball/agent-log` before a run, after a run, and during a long session, instead of the dense diagnostic log. Use your own run id. When a Workbench window is already open, only one agent drives it. Other agents stay headless on their own run ids. Write start and stop lines. Put purpose and findings on the run record. Use the inbox only for a short note to one named agent. Taking that note deletes it. A note for every agent is a post, not an inbox file, and listing or taking does not delete it. Do not treat `.pickleball/maven-consumer-project/` as the project under test, and do not dump `docs/README.md` or the whole snapshot into first-read context. Human readers can start with `.pickleball/docs/README.md` or the versioned copy; links from those guides to `maven-consumer-project` resolve to the exported version-matched reference files. Unattended collaborative recipes and the human-participation script are `.pickleball/v/<version>/docs/collaborative-self-test.md`. The human script is not an unattended regression.

## Version-matched reference snapshot

`export-guidance` also materializes a curated, read-only snapshot of the canonical Pickleball Maven consumer under `.pickleball/v/<version>/maven-consumer-project/` (root `.pickleball/maven-consumer-project/` on a flat, non-`.pickleball` export). It is a version-matched **reference** of Pickleball's own example consumer for on-demand lookup, not a sandbox and not the consumer project under test. `export-guidance` does not copy the current consumer's own features into `.pickleball` for testing.

The snapshot includes:

- `pom.xml`;
- the `PickleballTests` runner and `LocalTestSite` browser/service test server;
- executable feature files;
- reusable service-call definitions;
- configuration, data, and file fixtures;
- static local test-site resources; and
- the committed shared/local `profiles*.yaml` and `pickleball*.properties` examples.

It intentionally excludes Maven wrappers, Git/IDE/generated artifacts, the consumer `AGENTS.md` and `.github/copilot-instructions.md` bridges, internal Java verification classes, and maintainer-only `_local2` files. It is reference material, not another consumer project to copy, edit, or run. Make changes in the real consumer project; a future guidance export may replace every managed file in this snapshot. `.pickleball/workbench/live/classes` is a compiled worker overlay, not an editor.

## Purpose

`maven-consumer-project` is both:

1. A normal Maven example consuming Pickleball as a test-scoped dependency.
2. An executable compatibility/integration test for the framework.

Its runner starts a loopback-only local test site so scenarios can exercise Selenium DOM behavior and local REST/SOAP-style calls without an external application.

A Gradle project uses the same runner and features. The Pickleball repository's `gradle-consumer-project` folder is a small Gradle example (dependency, Selenium pin, JUnit Platform test task); see [Getting Started](getting-started.md#gradle-dependency).

Pickleball does not run Playwright Test. A consumer's `*.spec.ts` and `*.spec.js` files are not executed with `@playwright/test` or `npx playwright test`; Pickleball re-runs only `page.goto` / `page.navigate`, `locator(...).textContent()`, and `toHaveTitle` lines from them and fails on any other line. See [Playwright](playwright.md#spec-ingest).

## Requirements and run

- JDK 21
- the project's Maven wrapper: `mvnw`, `mvnw.cmd`, or `java -jar` on `.mvn/wrapper/maven-wrapper.jar`. Pick the script from the OS. Do not require a machine-wide Maven install
- Chrome available to Selenium, or another configured browser

```bash
./mvnw test
```

```powershell
.\mvnw.cmd test
```

`PickleballTests` starts the test server on `127.0.0.1:8765` before Cucumber and stops it afterward.

## Launch the dependency-matched Workbench

The test-scoped Pickleball dependency already contains its controller-only Workbench payload. Agents use the same launcher as `AGENTS.md` and only change `-Dexec.args` (`hint`, `discover`, `confirm`). Hosts that already run Workbench MCP can launch it from the resolved test classpath:

```bash
./mvnw -q org.codehaus.mojo:exec-maven-plugin:3.5.0:java \
  -Dexec.mainClass=tools.dscode.launcher.PickleballWorkbenchLauncher \
  -Dexec.classpathScope=test \
  "-Dexec.args=discover"
```

```powershell
.\mvnw.cmd -q org.codehaus.mojo:exec-maven-plugin:3.5.0:java "-Dexec.mainClass=tools.dscode.launcher.PickleballWorkbenchLauncher" "-Dexec.classpathScope=test" "-Dexec.args=discover"
```

Optional host MCP uses `"-Dexec.args=mcp ."`. Humans who want the Node renderer window can pass `ui .` instead. Do not open the GUI for your own testing. Open it to show a person a specific run, or when they ask. Close it when you are done showing it. While testing for yourself, stay headless. Opening the window loads the run you already have. It does not start a second test. Do not click the JavaFX or WebView UI. When a person already has the window open, the same launcher commands drive that session so the person sees the result. When nobody is watching, `discover`, `confirm`, and `isolate` stay headless. Do not open the GUI for your own testing in order to read `attach.json`. Open it to show a person a specific run, or when they ask. Close it when you are done showing it. While testing for yourself, stay headless. Opening the window loads the run you already have. It does not start a second test. The launcher verifies and extracts the opaque payload beneath `.pickleball/v/<version>/workbench/controller/<sha256>/` when `current.json` is complete (legacy `.pickleball/workbench/` otherwise), resolves controller libraries into the matching `lib/<version>/`, then starts a separate Workbench JVM with `java -cp`. After export, `.pickleball/open/pickleball-workbench` scripts are relocatable openers that resolve a pickleball jar without a baked-in m2/version/project path. `java -jar pickleball-<version>.jar ui .` is the same outer Main-Class. Workbench captures this project's compiled outputs and effective test runtime before creating a separate worker JVM. Only the worker loads the consumer-resolved Pickleball runtime; the Workbench artifact and process contain no core implementation. See `docs/pickleball-workbench.md` for commands, lifecycle, protocol compatibility, and isolation checks. The live-loop order lives in `.pickleball/AGENT-GUIDE.md`.

Runner defaults include:

- glue `com.example.pickleball`;
- features `classpath:features`;
- config mapping root `configs`;
- plugin `pretty`;
- tags `@all`;
- browser `chrome`.

Normal Pickleball source precedence applies unless controlled `pkb_runvars` are active. Public normal precedence from strongest to weakest is JVM `-D`, `globalTestProperties()`, `pickleball_local.properties`, `pickleball.properties`, then `globalTestDefaults()`.

## Project layout

```text
maven-consumer-project/
├── pom.xml
├── src/test/java/com/example/pickleball/PickleballTests.java
├── src/test/java/com/example/pickleball/support/LocalTestSite.java
├── src/test/resources/features/
├── src/test/resources/calls/
├── src/test/resources/configs/
├── src/test/resources/data/
├── src/test/resources/site/
├── src/test/resources/profiles.yaml
├── src/test/resources/profiles_local.yaml
├── src/test/resources/pickleball.properties
└── src/test/resources/pickleball_local.properties
```

Important locations:

- runner and consumer element vocabulary — `PickleballTests.java`;
- local browser/service test server — `LocalTestSite.java`;
- executable scenarios — `src/test/resources/features`;
- reusable service calls — `src/test/resources/calls`;
- shared `<configs...>` data — `src/test/resources/configs`;
- structured/scenario data — `src/test/resources/data`;
- local static test site — `src/test/resources/site`;
- shared named profiles — `src/test/resources/profiles.yaml`;
- local named-profile overrides — `src/test/resources/profiles_local.yaml`;
- shared Pickleball properties — `src/test/resources/pickleball.properties`;
- local Pickleball property overrides — `src/test/resources/pickleball_local.properties`.

When this guide is read from `.pickleball/docs/consumer-project.md`, the same paths are available beneath `.pickleball/maven-consumer-project/` as version-matched reference material.

## What the consumer exercises

The executable project covers Selenium navigation/selection/actions/assertions/dialogs, dynamic/chained steps, nested steps and conditionals, keyboard expressions, mapping/templates/files/Data Elements, component scenarios, reusable scenario selection, REST/SOAP service calls, date/time utilities, configuration/profile/controlled-RunVar behavior, diagnostic evidence/retention/comparison, and consumer-hosted internal Java compatibility checks.

## Focused runs

Common suite tags include `@all`, `@regression`, `@smoke`, `@browser`, and `@data`. Functional areas include `@navigation`, `@forms`, `@catalog`, `@mapping`, `@resources`, `@workflow`, `@keyboard`, `@dialogs`, and `@components`.

Controller/protocol migration checks must remain focused: use `@control-bridge` and/or `@step-override-bridge`, set `pkb_parallel=80` when practical, and do not run `@all` for Workbench isolation work.

```bash
./mvnw test -Dpkb_tags="@forms and @state-assertions"
./mvnw test -Dpkb_tags="@workflow and @nested-steps and not @block-conditionals"
./mvnw test "-Dpkb_example=1 2 5 3.4 7-11"
```

`pkb_example` runs after `pkb_tags` and `pkb_name`. It keeps Examples rows. It is not a tag. A normal Scenario counts as row 1. The same selector is `--example` on Workbench `discover`, `confirm`, and `isolate`.

Human `PickleballTests` defaults remain `pretty` and `@all`. Agents launching a bounded confirmation should not reuse those defaults. Use Workbench `confirm`. The project browser is kept. `CHROME_HEADLESS` is only the fallback when the project names none:

```bash
./mvnw -q org.codehaus.mojo:exec-maven-plugin:3.5.0:java "-Dexec.mainClass=tools.dscode.launcher.PickleballWorkbenchLauncher" "-Dexec.classpathScope=test" "-Dexec.args=confirm --tags=@the-failing-tag --name='The failing scenario' --example='1 2 5 3.4 7-11'"
```

Windows uses `.\mvnw.cmd` with the same arguments. When a Workbench window is already open, `open-scenario`, `example`, `play`, `execute-step`, `stop`, and `diagnostic-run` drive that session. Do not open the GUI for your own testing. Open it to show a person a specific run, or when they ask. Close it when you are done showing it. While testing for yourself, stay headless. Opening the window loads the run you already have. It does not start a second test. Read the short log `.pickleball/agent-log` before a run, after a run, and during a long session, instead of the dense diagnostic log. Use your own run id. Only one agent drives an open window. Other agents stay headless on their own run ids.

After the run, read `pkb_run_profile` from `run-catalog.json` / `run-index.json` / `summary.json`. That is the complete resolved RunVar list. Do not assume omitted `pkb_runvars` keys equal project `pickleball.properties`.

The consumer `pom.xml` also defines Maven profiles such as:

```bash
./mvnw test -Pall
./mvnw test -Psmoke
./mvnw test -Pforms
./mvnw test -Pworkflow
./mvnw test -Pcomponents
```

Feature files remain authoritative for exact scenario tags.

Surefire `testFailureIgnore` is `${maven.test.failure.ignore}`, and that property defaults to `false`. A normal `./mvnw test` still fails the build when a scenario fails. `-Dmaven.test.failure.ignore=true` and `.mvn/maven.config` are honored. A literal `<testFailureIgnore>false</testFailureIgnore>` would ignore both. Workbench still reports `summary status=FAILED` and exits 1 when the run index says the scenario failed.

## Named profiles and controlled RunVars

Reusable profiles live in `profiles.yaml`; local property-level overrides for matching profile names can live in `profiles_local.yaml`. Select one or more profiles with `pkb_profile`; selected names compose left-to-right and later profiles win.

For deterministic automation or AI reruns, use `pkb_runvars` as direct input:

```bash
./mvnw test "-Dpkb_runvars=pkb_tags=@smoke, pkb_browser=CHROME_HEADLESS"
```

or expanded members:

```text
pkb_runvars.pkb_tags=@smoke
pkb_runvars.pkb_browser=CHROME_HEADLESS
```

A partial controlled input inherits only missing project execution-context RunVars: `pkb_glue`, `pkb_features`, `pkb_datapath`, `pkb_callpath`, `pkb_componentpath`, and `pkb_configpath`. Explicit blank members suppress that inheritance. Optional normal values do not leak into the controlled run.

`pkb_run_profile` is the deterministic final serialized RunVar output. External direct `pkb_run_profile` input is rejected; use `pkb_runvars`.

See `docs/configuration.md` and `docs/ai-run-configuration.md`.

## Config mapping path

Prefer the source-qualified configuration syntax regardless of source location:

```text
<config:URL.forms>
<config:users.admin>
```

Legacy `<configs.URL.forms>` / `<configs.users.admin>` remains supported.

`pkb_configpath` changes where that mapping is loaded from. Missing/blank uses the classpath resource `configs`. Runtime configs are loaded only after final RunVar/profile resolution, so `<configs...>` cannot be used to resolve `pkb_configpath` or another RunVar.

Changed in 2.1.15. A path with no prefix is a classpath resource, including a path that contains a slash. `qa/configs` is the resources folder. `wd-file:src/test/resources/qa/configs` is that folder under the working directory. `wd-file:/opt/...` is an absolute directory. `file:/opt/...` is the classpath resource `opt/...`. There is no project-root prefix. A `file:/...` or unprefixed `/...` path that is not on the classpath fails with a hint: use `wd-file:/...` for a filesystem path. A relative miss and a missing `wd-file:` path stay empty. The same table applies to `pkb_features`, `pkb_datapath`, and `<file:...>`. The default `pkb_datapath` is `data`. The on-disk data folder remains `src/test/resources/data/`. `pkb_callpath` and `pkb_componentpath` keep their previous path rules.

| Prefix | Meaning |
|---|---|
| (none) | resources folder (classpath) |
| `file:` | resources folder (classpath), same as no prefix |
| `classpath:` | resources folder (classpath) |
| `wd-file:X` | `<working directory>/X` |
| `wd-file:/X` | absolute path `/X` |

## Path settings

A comma always splits a path setting and is never part of a folder name. Blank entries and a trailing comma are dropped. A value with no comma is one path. `pkb_datapath` uses the first root that has the document. `pkb_configpath` deep-merges in order; a later leaf replaces an earlier one, and a later non-object replaces the tree. `pkb_features` and `pkb_glue` keep their existing list behavior.

`pkb_componentpath` and `pkb_callpath` follow Cucumber path rules (project-relative defaults `src/test/resources/component` and `src/test/resources/calls`). `pkb_features`, `pkb_datapath`, and `pkb_configpath` follow the prefix table above.

| Setting | Hook setter | Comma list | Default | Prefix rules |
|---|---|---|---|---|
| `pkb_features` | `PKB_props.features` | yes | (project) | Pickleball prefix table |
| `pkb_glue` | `PKB_props.glue` | yes | (project) | package names, not path prefixes |
| `pkb_datapath` | `PKB_props.dataPath` | yes, first match | `data` | Pickleball prefix table |
| `pkb_configpath` | `PKB_props.configPath` | yes, merged later-wins | `configs` | Pickleball prefix table |
| `pkb_callpath` | `PKB_props.callPath` | yes | `src/test/resources/calls` | Cucumber path rules |
| `pkb_componentpath` | `PKB_props.componentPath` | yes | `src/test/resources/component` | Cucumber path rules |

## Diagnostic reporting

Enable the AI-oriented evidence pipeline with:

```properties
pkb_reportingmode=diagnostic
```

Diagnostic runs default beneath `reports/diagnostic-runs`. For AI-driven execution, keep console verbosity low because structured diagnostic capture is independent of console `pkb_loglevel`; prefer `pkb_loglevel=warn`, or `error` when appropriate.

Use the shallowest evidence that answers the question:

```text
run-catalog.json
-> selected run-index.json / clusters.json
-> selected scenario summary.json
-> targeted events.jsonl
-> visual comparison metadata / fingerprint comparison
-> representative screenshot only when semantic interpretation matters
-> deep trace only when higher-level evidence is insufficient
```

Do not recursively ingest an entire run.

### Diagnostic CLI

```text
.\mvnw.cmd -q org.codehaus.mojo:exec-maven-plugin:3.5.0:java "-Dexec.mainClass=tools.dscode.launcher.PickleballWorkbenchLauncher" "-Dexec.classpathScope=test" "-Dexec.args=hint"
"-Dexec.args=discover"
"-Dexec.args=confirm --tags=@the-failing-tag --example=1.1"
DiagnosticCli compare-runs <left-run-index> <right-run-index> [output-json]
DiagnosticCli compare-fingerprints <left.pkbf> <right.pkbf> [output-json]
DiagnosticCli emit-investigation <investigation-json-or--> <consumer-project-root>
DiagnosticCli rebuild <diagnostic-runs-root-or-run-root>
```

See `docs/diagnostic-reporting.md` for evidence details.

## Controlled AI/automation reruns

When evidence supports a bounded rerun:

1. Read the selected run's retained `runProfile`.
2. Replay it through `pkb_runvars` (compact or expanded).
3. Preserve blank assignments.
4. Change only RunVars required by the hypothesis.
5. Supply lineage separately through `pkb_investigation_id`, `pkb_run_purpose`, `pkb_parent_run_id`, `pkb_baseline_run_id`, and `pkb_changed_variables`.
6. Use `pkb_changed_variables` only for canonical RunVar names intentionally changed; omit it for source-only fixes.
7. Verify `runProfileFingerprint` and source/comparison evidence afterward.

`pkb_parent_run_id` is the immediate predecessor; `pkb_baseline_run_id` is the stable comparison anchor. The diagnostic field `directRunProfile` is retained for schema compatibility and indicates that direct controlled RunVars were active.

## Consumer-specific element vocabulary

`PickleballTests` demonstrates extending the execution dictionary without custom Cucumber steps. The example registers `Test Panel`, `Product Card`, and `Status Badge`, and overlays the built-in `Close Button` for the local test site. The feature suite continues to use Pickleball's reusable dynamic steps, including built-in names such as `Radio Button`.

## Notes

- Pickleball is intentionally test-scoped.
- The runner class name ends in `Tests` for Maven Surefire discovery.
- Standard Cucumber and consumer Java glue can coexist with Pickleball dynamic steps.
- Port `8765` must be available for the example test server.
- Nested README/AGENTS files are minimal adapters; detailed guidance and version-matched reference examples are owned by Pickleball core and exported from the dependency.

Human readers can use `docs/README.md` for the complete version-matched Pickleball syntax/documentation map and `maven-consumer-project/` for the corresponding working reference files. Agents should not treat those as first-read.
