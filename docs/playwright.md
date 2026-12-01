# Playwright: backend, Playwright Test, and attaching to a running browser

Playwright for Java 1.65.1 (Apache-2.0) and its `driver-bundle` (Apache-2.0, with a bundled Node.js under the Node.js license) are normal dependencies of pickleball. They are not inside pickleball's jar. The default remains no browser download: Playwright is created with `PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1` and only joins a browser that is already running, with `chromium().connectOverCDP(...)`. That connect claims the debug port. A port another owner already holds fails with `error:` and `fix:`. Playwright `close` releases that claim. A Selenium driver built by `DriverConstruction.ready` releases its claim on quit only. A single-window close keeps the claim while the browser is still up. JVM shutdown releases a claim still held. `browser.source` of `cdn` or `any` reads the Playwright browser cache first (`PLAYWRIGHT_BROWSERS_PATH`, or `%LOCALAPPDATA%\ms-playwright` on Windows) and may then download through Playwright's installer. A successful download is read back from that cache, and the resolution uses the installed version and binary. When that read-back uses a different version than the one requested or downloaded, the resolution and `BrowserLog` entity `resolve` name `requested=`, `downloaded=`, and `used=`. A numeric prefix match, such as `131` for `131.0.6778.204`, stays quiet. A cache miss after the download keeps the download result. A failed download uses a cached build and logs `resolve cache-fallback`. `local`, a blank source, and a missing browser block do not read that cache and do not download. When `browser.channel` resolved to Playwright, a connect failure fails with `error:` and `fix:` and does not open Selenium. Configs with no `browser.channel` keep the quiet fallback. When `pkb_warm=on` and the gate allows it, the JVM that `spine start` holds opens one CDP connection to `pkb_cdp_endpoint`. `spine start` copies a clean endpoint into `.pickleball/spine/java.args`. A credentialed endpoint is passed as `PKB_CDP_ENDPOINT` and is not written into that file. Configuration is in [Configuration](configuration.md#playwright-backend).

## Step definitions

The same driver-bundle Node runs JavaScript and TypeScript step definitions. `NodeStepHost` in `tools.dscode.launcher` locates that binary through `PlaywrightNode` and spawns `step-host.mjs`. It does not download Node, does not look on `PATH`, does not run npm, and does not copy Node into the pickleball jar. `PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1` stays set. Browsers are still never downloaded.

Project files under `glue/js`, `src/test/resources/glue/js`, and `src/main/resources/glue/js` are those definitions. `defineStep(/pattern/, ...)` is stored with the slashes. `defineStep("pattern", ...)` and `Given("pattern", ...)` store the quoted pattern. `engine step --definition=<id> --text=<step>` runs one of them.

The host and the script exchange one JSON object per line. A step may call `resolveText`, `saveValue`, `getValue`, `softFail`, `secret`, `log`, and `entityGet`. The parsing map stays in Java. `secret` and a secret `entityGet` return `~MASK;` or a reference string. An unknown function fails the step. A bare import such as `left-pad` fails at load with `error: bare import is a rebuild` and `fix: add the package to workbench-ui and rebuild`. Relative imports are loaded from the hydrated file rows.

Node runs erasable TypeScript. `enum`, `namespace`, and parameter properties fail at load with `fix: keep the TypeScript erasable`. There is no TypeScript compiler package in this phase. `pkb_engine_log=host` logs spawn, load, invoke, and the call name. It does not log a secret return value. The engine package does not reference `NodeStepHost`, `PlaywrightNode`, or `step-host.mjs`.

## Playwright Test

Pickleball runs real Playwright Test. `@playwright/test`, `playwright`, and `playwright-core` 1.65.1 are inside the pickleball jar and run with the Node inside the Playwright driver-bundle. A consumer does not install Node, does not run npm or `npx`, and pickleball never downloads a browser (`PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1`). A missing package, a missing driver-bundle Node, or a browser that is not installed fails with `error:` and `fix:`. A project that has its own `node_modules/@playwright/test` must pin 1.65.1, because two versions cannot load in one run.

### The step

The whole runner invocation is one parent pickleball step, whether it selects one test, one file, a folder, or the suite. It can be the only step of a scenario or sit between Java, JavaScript, and TypeScript steps.

```gherkin
When I run playwright tests e2e/checkout.spec.ts
When I run playwright test e2e/checkout.spec.ts at line 42
When I run playwright tests tagged @smoke in project chromium
When I run playwright tests e2e with var url=<pageUrl> verbose
```

The words after the step are paths (Playwright's file filters) and these options, in any order. `<name>` variables are resolved first.

| Words | Playwright |
|---|---|
| `at line <n>` | `<last path>:<n>` |
| `tagged @a` or `tagged @a,@b` | `--grep` for any of the tags |
| `matching "<regex>"`, `not matching "<regex>"` | `--grep`, `--grep-invert` |
| `in project <name>` (repeatable, or `a,b`) | `--project` |
| `with <n> workers`, `headed`, `shard <i>/<n>` | `--workers`, `--headed`, `--shard` |
| `last failed`, `from list <file>` | `--last-failed`, `--test-list` |
| `with <n> retries`, `with timeout <ms>`, `with global timeout <ms>` | `--retries`, `--timeout`, `--global-timeout` |
| `failing on flaky`, `with config <file>`, `with trace <mode>` | `--fail-on-flaky-tests`, `--config`, `--trace` |
| `with var <name>=<value>`, `with vars a=1,b=2` | not a CLI flag; values go to `pkbVars` |
| `verbose` | not a CLI flag; also records `expect`, `pw:api`, and fixture steps |
| any word that starts with `--` | passed unchanged |

The command is `<driver-bundle node> <@playwright/test>/cli.js test <arguments> --add-reporter=<pickleball reporter>`, with the project as the working directory. `--add-reporter` keeps the reporters in `playwright.config.*`. The project is `pkb_playwright_project`, else `pkb_store_project`, else the engine run's project, else the working directory. A bare import of a shipped package resolves from the shipped tree through a Node resolve hook, so a spec needs no `node_modules`. That hook is the runner's only `NODE_OPTIONS`; a `NODE_OPTIONS` in your environment is not passed on and is not changed.

### The browser

When the scenario has a pickleball browser open, or `pkb_cdp_endpoint` (property, then `PKB_CDP_ENDPOINT`) is set, the run shares that browser. Pickleball then forces `--workers=1` and drops `shard`, and logs a note when it replaces a value you asked for. Joining it is the work of the fixtures: a spec that imports `test` from `@pickleball/playwright` connects over CDP, and a spec that imports plain `@playwright/test` launches browsers by Playwright's own rules. With the pickleball fixtures, Playwright's `browser`, `context`, and `page` use the shared browser: `browser` is the shared one, and each test gets its own new context in it. With these fixtures, a project that asks for Firefox, WebKit, or another executable fails before connecting, because its tests would run on pickleball's Chrome and report under the wrong label. For a browser the scenario launched, `browser.close()` only logs a warning, so the Java steps after the run keep the browser.

With no shared browser, Playwright runs on its own rules. `pkb_parallel` is the default `--workers` (these are Playwright worker processes, not JUnit threads), and shards are forwarded. Playwright still uses only an installed browser, such as `use.channel: 'chrome'` or `'msedge'`.

Selenium and Playwright share one browser with the limits in [Selenium and Playwright on the same browser](#selenium-and-playwright-on-the-same-browser): routes, init scripts, bindings, and listeners made by a test do not carry over to the Java steps.

### Fixtures

Import `test` and `expect` from `@pickleball/playwright` to add:

| Fixture | Value |
|---|---|
| `pkbPage` | the page already open in the shared browser (or a new page in its first context); not closed after the test |
| `pkbContext` | the shared browser's first context; not closed after the test |
| `pkbBrowser`, `pkbCdpEndpoint` | the shared browser and its CDP endpoint |
| `pkbVars` | the values from `with var` / `with vars` |

`pkb.step("<step text>", argument)` runs one pickleball step in the scenario that started the run and waits for it. It sends one request to the Java engine over loopback HTTP with a one-run token. Inside a test it is recorded as a nested `test.step` named `pkb.step <text>`. A failed pickleball step fails the test. This is a bridge to pickleball steps, not a way for one spec to call another. Plain `@playwright/test` specs run without these fixtures.

### Results

| Playwright outcome | Parent pickleball step |
|---|---|
| a test, `test.step`, or `expect` fails; a test, step, or global timeout; interrupted; worker crash; config or load error | FAILED |
| serial mode: the first test fails and the rest are skipped | FAILED |
| every selected test skipped (`test.skip`, `test.fixme`) | SKIPPED |
| some passed, some skipped, none failed | PASSED, with the skipped tests visible |
| flaky: failed, then passed on a retry | PASSED, unless `failing on flaky` / `--fail-on-flaky-tests` or `failOnFlakyTests` |
| no test matched | FAILED, unless `--pass-with-no-tests` |
| the runner exits without reporting, or a non-zero exit with no failing test | FAILED with `error:` and `fix:` |

A FAILED step message has `error:`, `fix:`, and the runner log path. On the Cucumber adapter a SKIPPED run keeps the step PASSED and logs `playwright test SKIPPED`.

The parent has its own time limit, `pkb_playwright_timeout` (milliseconds, default two hours). It is raised to exceed the Playwright timeouts plus `pkb_playwright_timeout_grace` (default 60000). The step cap still wins: `pkb_stepMaxTime`, or a shorter `timeout_seconds` on the step, stops the runner at that cap. When the Playwright budget (the global timeout, else test timeout x retries x test rounds) is already larger than the time left, the run fails at once and names both timeouts. On a timeout the runner and its child processes are stopped.

### History, reports, and the dashboard

When the pickleball run is tracked, each selected test is a nested history row under the parent step, named as `--list` names it, with one row per attempt when retries are on. `test.step` and hooks are always nested under their parent. `expect`, `pw:api`, and fixture steps appear only with `verbose`, except a failing one. Standard output and error go to the run log under the test row. Attachments (screenshots, traces, video) are copied into the run folder and linked to the test row and the parent step. These rows are run history, not editable Gherkin.

Each run has a folder `.pickleball/playwright-test/<run>/` with `events.jsonl`, `runner.log`, `summary.json`, and `attachments/`. When the config has the HTML reporter, pickleball finds its report where Playwright writes it (`PLAYWRIGHT_HTML_OUTPUT_DIR` or `PLAYWRIGHT_HTML_REPORT`, else the reporter's `outputFolder` from the config folder, else `playwright-report` beside the nearest `package.json` at or above the config folder, else in the project), and copies it into the run folder as `playwright-report/`, so a later run does not replace it. The runner never opens the report. The [dashboard](dashboard.md) shows the nested rows and links the traces and that report.

### Catalog, CLI, and Workbench

The catalog is Playwright's own `test --list` for the project's `playwright.config.*`, so `testDir`, `testMatch`, `testIgnore`, `projects`, and `grep` decide what is listed, including `.test.ts` and `.spec.tsx`. Pickleball reads the reporter's `onBegin`, not the printed list. Each row keeps its file, title path, project, line, tags, and enabled flag; the flag survives a refresh. `store scenarios list` shows these rows with keyword `Playwright Test`.

```text
store playwright list [--refresh] [--file=<exact path>] [--name=<text>] [--project-name=<name>] [--json]
store playwright refresh [--config=<file>]
store playwright run [--key=<testKey> | --file=<path> [--line=<n>] | --all] [--project-name=<name>] [--grep=<regex>] [--tag=@x] [--workers=<n>] [--headed] [--last-failed] [--verbose] [--trace=<mode>]
store playwright show <path>
store playwright put <path> (--text=<source> | --file=<local file>)
store playwright enable <testKey|path|folder> --on|--off
```

`run` writes one `I run playwright tests ...` step and runs it through the engine in `--project`, with tracking on and `--trace=retain-on-failure` unless another mode is given. With no selection it runs the enabled tests; `--all` also runs tests that are turned off. `show` writes the file bytes. `put` writes bytes as they are (no Gherkin rewrite and no `store feature put`) and then refreshes the catalog. `put` writes only a file the catalog would accept: a name Playwright's default `testMatch` selects, or a JavaScript or TypeScript file the project's own `testMatch` already put in the catalog, never a file under `node_modules`.

The Workbench window and the Store tab list, filter, run, and edit these tests through those commands; see [Pickleball Workbench](pickleball-workbench.md#playwright-tests-in-the-workbench).

## Spec ingest

Spec ingest is separate from [Playwright Test](#playwright-test) and is not Playwright Test. It does not execute the spec's JavaScript. `PlaywrightTestIngest` stores a subset of each spec's source lines as scenario rows, and `PlaywrightSpecHost` re-executes only three kinds of line as Pickleball steps, through Playwright for Java on a browser it joins over `connectOverCDP`: `page.goto` / `page.navigate`, `locator(...).textContent()`, and `toHaveTitle` (the list below). Every other line fails the step. Fixtures are stored as definitions, not instances, and `test.use` is ignored. To run a spec as written, use the `I run playwright tests` step.

`*.spec.ts` and `*.spec.js` that discovery already stored become scenario rows on `store hydrate`. Default discovery stores spec files under `e2e/` and `tests/` and hydrates them enabled, the same as a spec under `features/`. A spec anywhere else that you hydrate with `store hydrate --path=<file>` or an `include` glob is stored with `enabled=0`. Turn one on with `store enable feature <path> --on`, or a whole folder of specs with `store enable folder <dir> --on`; neither rewrites the file. `engine run --store` runs enabled specs and names each matched spec it skipped for `enabled=0`. The original file bytes stay on `files`. They are not rewritten as Gherkin. Each `test()` is one scenario whose keyword is `Playwright` and whose name is the test title. `test.describe("name")` is that scenario's description. The step text is the source line, trimmed. `test.beforeEach`, `test.afterEach`, `test.beforeAll`, and `test.afterAll` are attached to each test in that describe. `test.only` and `test.skip` are tests. `test.use` is left as source.

`test.extend` writes `fixtures` rows. `kind` is `option` when the value has `option: true`, `auto` when it has `auto: true`, and `fixture` otherwise. The built-in names `page`, `context`, and `browser` are rows with `kind=builtin` and empty source. They are definitions, not live instances. `deps` is the comma-separated names from the first `{...}` that contains no colon. An existing store gains the `fixtures` table on open. `store_schema` stays 1. `step_definitions.host` and `language` for a `test()` body are `playwright`. The pattern is the test title.

The page is created when the scenario runs. `PlaywrightSpecHost` in `tools.dscode.launcher` joins a browser that is already listening (`pkb_cdp_endpoint`, then `PKB_CDP_ENDPOINT`) with `chromium().connectOverCDP`. When neither is set, it starts local Chrome through the existing driver construction and attaches to that port. It does not download a browser. `PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1` stays set. The spine stores the handle string `playwright.page`. The Playwright page object stays in the host. The host runs `page.goto` and `page.navigate` as navigation, `.textContent(` as locator text, and `toHaveTitle` as a title check. Any other line fails with `error: unrecognized playwright step` and `fix: use page.goto, locator textContent, or toHaveTitle`.

`pkb_engine_log=ingest` logs `playwright spec <path> tests=<n>`. `pkb_engine_log=host` logs the verb name (`goto`, `textContent`, or `toHaveTitle`), not the return value and not the URL. Specs require the store. `pkb_store=false` still reads Gherkin files only. The engine package does not reference `PlaywrightSpecHost`, `PlaywrightNode`, `step-host.mjs`, or `com.microsoft.playwright`.

## Attach to a running browser

`attach` is the one entry point. `attach --target=browser:cdp=<ws>` works as before. The route flags below resolve to a browser websocket and then run that same join, so the attached browser is a normal live target: pass the printed `--target=browser:cdp=<ws>` to `snap`, `find`, `act`, `panel-open`, and the collab verbs. Routes, in the order to try them:

1. **Channel.** `attach --cdp-endpoint=chrome` (also `chrome-beta`, `chrome-dev`, `chrome-canary`, `msedge`, `msedge-beta`, `msedge-dev`, `msedge-canary`). In the running browser, open `chrome://inspect/#remote-debugging` and enable "Allow remote debugging for this browser instance". No launch flags are needed. Pickleball reads that browser's `DevToolsActivePort` file in your own profile dir (port, then the browser path) and joins `ws://127.0.0.1:<port><path>`, the same way Playwright resolves a channel name.
2. **Playwright Extension.** `attach --extension[=chrome|msedge] [--profile-dir-name=<dir>]`. Installing the [Playwright Extension](https://chromewebstore.google.com/detail/playwright-extension/mmlmfjhmonkocbjadbfplnigmagldckm) is your action in your browser. Approve the connect page, or put the token from the extension's Manage clients page in `PLAYWRIGHT_MCP_EXTENSION_TOKEN`. The token is a secret: pickleball reads it from the environment, passes it only to the child process environment, and never prints, logs, or stores it. The extension route exists only in the Node Playwright CLI, so pickleball runs `cli.js cli -s=pkb-extension attach --extension=<channel>` with the Node inside `driver-bundle`, located by Playwright's own driver resolution. No user Node install and no npm. The extension speaks a relay, not a CDP port, so `snap`, `find`, and `act` do not run on an extension session; drive it with the Playwright CLI session `pkb-extension`.
3. **Explicit endpoints and discovery.** `attach --cdp-endpoint=http://127.0.0.1:9222` (any Chromium with a debugging port, Edge, Electron, or a `ws://` browser URL). `attach --selenium=<host:port>` takes a Selenium session's `goog:chromeOptions.debuggerAddress` (or its `se:cdp` URL). `attach --endpoint=ws://...` connects to a Playwright server; that speaks the Playwright protocol, not CDP, so it serves the Playwright verbs only. `attach --discover` lists candidates from the `DevToolsActivePort` files in your own Chrome and Edge profile dirs and from ports 9222, 9223, 9224, 9229, and 9333 on 127.0.0.1 (`/json/version`). `attach --discover --candidate=<n>` joins one.
4. **Relaunch, last resort.** `relaunch-with-debug --browser=chrome|msedge [--port=9222] --confirm` closes your running browser (a normal close of processes you own) and reopens it with the same profile and `--remote-debugging-port`. In-memory state of unsaved tabs and forms is lost. It refuses without `--confirm`. Chrome 136 and later ignore `--remote-debugging-port` on the default profile; use the channel route there.

`doctor` prints `attachRoutes=channel:yes|no,extension:...,endpoints:...,selenium:...,relaunch:...` from files only. `doctor --attach` also probes 127.0.0.1 and prints `attach=[...]` with each route's state and the exact `fix:` for a missing one.

Firefox attaches only over WebDriver BiDi when it was started with its remote agent; there is no channel or extension route. WebKit has no generic attach.

Safety: no injection into other processes. Discovery reads only `DevToolsActivePort` and endpoint metadata in the current user's own browser profile dirs, never cookies, passwords, or another OS user's files, and probes only 127.0.0.1. A non-local host is used only when you pass it explicitly. Every attach is logged to `.pickleball/logs/attach.log` with the endpoint redacted (query tokens and user info become `<redacted>`).

`bidi script` and `bidi intercept` stay off unless `pkb_selenium_bidi=on` or `browser.selenium.bidi: on`. CLI `bidi script` and `bidi intercept` run in the JVM that holds the Selenium driver, over the same controller hop and live bridge. `bidi grid-attach` stays in the CLI. `bidi script` evaluates on that session through `script.evaluate`. `bidi intercept` takes `--url=<pattern>` or `--all`, returns an intercept id, and replaces a matching body through `network.provideResponse`. The original status stays unless `--status=<code>` is set. `bidi intercept off --id=<id>` removes one intercept. A Playwright session refuses that verb. Recording stays `pw codegen`.

## Selenium and Playwright on the same browser

`BackendHandoff.toPlaywright(driver)` returns the Playwright `Page` for the WebDriver's current URL over the driver's own CDP endpoint. `BackendHandoff.toSelenium(connection, page)` attaches a ChromeDriver with `debuggerAddress` and switches to that page's window; `BackendHandoff.release(driver)` ends it and the browser keeps running. Nothing restarts. Carried over: the browser process, tabs and pages, cookies, storage, and the default context. Not carried over: Playwright route handlers, init scripts, bindings, and listeners (they live in the Playwright client), and Selenium implicit waits, timeouts, and window-handle bookkeeping (they live in the WebDriver session).

## Playwright verbs

Separate CLI calls to `pw` and `cdp` share one attachment to the browser owned by `start`. Warm calls check that attachment and replace it if disconnected. `live-stop` closes it. Calls that leave Playwright routes, an unfinished trace, or a retained context dispose of the attachment after the call to keep that state scoped. Other endpoints can reuse a connection within a single JVM.

`pw <area> <action> [--flags]` runs one Playwright step on the current page of the browser it attaches to: `--target=browser:cdp=<ws>`, `--cdp-endpoint=<channel|url>`, `pkb_cdp_endpoint`, or else this project's live browser (its own profile's `DevToolsActivePort`). With none, the reply is `error: no CDP endpoint for Playwright ...` with a `fix:`. `cdp --method=<Domain.method> [--params=<json>]` sends one raw CDP command to that page. Both are control-tier verbs. The MCP forwarders are `workbench_pw` (area, action, flags, steps, target) and `workbench_cdp` (method, params, target). Replies are JSON with `ok`, `op`, `area`, `action`, and the page `url`; failures are `error:` and `fix:`. Each call is logged to `.pickleball/logs/playwright.log` with the endpoint redacted. Every `pw` and `cdp` call is bounded. The bound is `--timeout-ms=<ms>`, else a step's `--wait-ms` plus 15 s, else 30 s (60 s for `pw run`). Past it the call exits 1 with `error: pw <area> <action> timed out after <ms> ms at <stage>` (or `cdp timed out ...`), where the stage is `endpoint`, `connect`, `page` or the step, plus a `fix:`. The Playwright connection is closed so the next call attaches again.

State that lives in the Playwright client (routes, tracing, the dialog policy, a new context with emulation, HAR replay) lasts for one call. `pw run --steps=<@file | file | JSON array>` runs several steps on one connection, for example `[{"area":"trace","action":"start"},{"area":"page","action":"goto","url":"..."},{"area":"trace","action":"stop","out":"trace.zip"}]`. Files may use an absolute Windows path (for example `--steps=@C:\pkb-manual\trace.json`) or a path relative to the project. Each step can put its options in a `flags` object, for example `{"area":"locator","action":"click","flags":{"selector":"#go"}}`. Flat option keys also work and take precedence over nested values. Selectors are Playwright selectors (`css=`, `xpath=`, `text=`, `role=button[name="Save"]`, `>> nth=0`). The `xpath` on a snap row works as `--selector=xpath=<xpath>`; refs from `snap` are not accepted directly by `pw`.

| Area | Actions and flags |
|---|---|
| page | `list`, `new [--url=]`, `goto --url=`, `close`, `front`, `reload`, `title`, `eval --expr=`; `--page-url=<part>` picks the page |
| context | `list`, `new [emulation flags] [--url=]`, `close` (not the default context) |
| storage | `save --path=<json>`, `load --path=<json> [--url=]` (a new context with that storage state) |
| route | `fulfill --pattern=<glob> [--body= --code= --content-type=]`, `abort --pattern= [--error=]`, `continue --pattern= [--header=name:value]`, `clear --pattern=`; `--url=` navigates after routing |
| har | `record --path=<har> --url=` (a new context records it), `replay --path=<har> [--url=]` |
| wait | `--for=load\|domcontentloaded\|networkidle\|url\|response\|request\|selector --match=<value> [--wait-ms=] [--click=<selector>\|--url=]` |
| locator | `count`, `click`, `fill --text=`, `text`, `value`, `hover`, `check`, `select --text=` with `--selector=` (auto-waiting Playwright locators) |
| trace | `start`, `stop --out=<zip>` (in one `pw run`) |
| video | `--dir= --url=` |
| screenshot | `--out=<png> [--full-page=true] [--selector=]` |
| download | `--click=<selector> --dir=<dir>` |
| upload | `--selector=<input> --path=<file[,file]>` |
| dialog | `accept [--prompt-text=]`, `dismiss`, with `--click=<selector>` to open it; the reply lists `dialogs` |
| emulate | `--viewport=WxH`, `--device=<Playwright device name>`, `--geolocation=lat,lon`, `--locale=`, `--timezone=`, `--color-scheme=dark\|light\|no-preference`, `--offline`, `--user-agent=`, `--permissions=a,b`, `--url=`; the reply has `observed` values read from the page |
| tabs | `list`, `switch --index=<n>` |
| frames | `list`, `switch --frame-name=<name or URL part> [--selector=]` |
| keyboard | `press --keys=Control+A`, `type --text=`, `down`, `up`, with optional `--selector=` to focus first |
| mouse | `move --x --y`, `down`, `up`, `click --x --y`, `wheel --dx --dy`, `drag --from=<selector> --to=<selector>` or `--x --y --x2 --y2` |
| run | `--steps=<@file, file, or JSON array>` |

`net-route --action=modify` sends `rule.body` as the continued request body: Playwright `Route.ResumeOptions.setPostData`, CDP `Fetch.continueRequest` field `postData` (a plain string, not the base64 body `fulfill` uses), and BiDi `network.continueRequest` body `{type:string, value}`. Headers stay merged. A null body keeps the header-only continue. `fulfill` still sets the response body.

Limits over `connectOverCDP`: emulation, storage state, and HAR recording apply to a new context that pickleball creates in the attached browser, not to the page you already had open, and that context closes when the call ends. Video recording needs Playwright's ffmpeg build, which pickleball never downloads, so `pw video` returns `error: video recording is not available over connectOverCDP here ...` with a fix pointing to `pw trace` and `pw screenshot`. Device names come from the playwright-core inside the driver-bundle, read with its bundled Node.
