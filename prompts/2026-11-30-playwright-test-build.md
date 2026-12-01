Repo: github.com/ds-code-t/pickleball
Working branch: 3.0.0-playwright-test
Base: origin/3.0.0 at 7f2abc073b84444c5acd98492a1937e558eceef2 (already includes the Windows/Chrome live fixes). Do not create a new repo.
Host: Dan's Windows PC DESKTOP-TUUEDJG, worktree C:\Users\Admin\IdeaProjects\pkb-playwright-test
You are Claude Code doing a full Build. Read AGENTS.md and the branch docs first. Those docs win over this prompt if they conflict on existing design. This prompt wins on the new Playwright Test work.

HARD RULES
- Never commit, push, merge, checkout, or switch to master. Never push to 3.0.0. Work only on 3.0.0-playwright-test. Do not open a PR and do not merge this branch into 3.0.0.
- No tags, releases, Maven publishing, force-push, git reset --hard, or ./gradlew --stop (or gradlew.bat --stop). Fetch and rebase onto origin/3.0.0-playwright-test before every push (first push can set upstream). No --no-verify.
- Never weaken, skip, or delete tests. Keep Gherkin syntax. Step annotations stay single string literals. No secrets in cleartext.
- Do not download Playwright browsers. PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1 stays. Do not run npm on the consumer machine at runtime to fetch packages.
- Targeted tests only during implementation. Never run the SHORT regression. Never run the FULL regression. After the last implementation push, STOP and report the head commit. Do not start any end regression.
- Windows-only testing on this PC. Do not add or run Linux/macOS OS tests; if a gap needs them, log it as tech debt in the repo. High parallel for unit tests (aim 50-80 forks); live tests stay liveForks=1. Isolate parallel-unsafe tests; do not weaken them.
- Push after every implementation change. Rewrite docs in place to describe only the implemented design; history goes in release notes.
- Every new behavior needs a consumer-shaped test that fails before the change and passes after, on Windows and Chrome where it is a live behavior.

GOAL
Implement real Playwright Test (@playwright/test) in pickleball 3.0.0. Today pickleball only ingests *.spec.ts / *.spec.js and re-runs three kinds of source line through Playwright for Java. That is not Playwright Test. Do not extend that Java line interpreter and do not shim test/expect/page inside NodeStepHost. Do not expand PlaywrightSpecHost as the executor. Keep the old ingest/PlaywrightSpecHost path working unless a test forces a change; do not delete it in this branch unless keeping it would make the new path lie. If you keep it, docs must not claim it is Playwright Test.

DESIGN DECISIONS (already made; implement these)

Packaging
- Ship pinned npm packages inside pickleball, not a consumer npm install: @playwright/test 1.65.1, playwright 1.65.1, playwright-core 1.65.1 (Apache-2.0). Pin all three so they match Playwright for Java 1.65.1 and the driver-bundle Node.
- Run them with the existing driver-bundle Node (PlaywrightNode / the persistent ~/.pickleball/cache/playwright-node copy). No user Node, no PATH Node, no runtime npm.
- Follow the existing workbench TypeScript / resource packaging pattern in this repo if one fits; otherwise a clearly documented resource/cache layout. verifyPlaywrightPackaging (or a sibling check) must prove the three packages at 1.65.1 are present and that browsers are still not downloaded.
- Update NOTICE and third-party notices. Include playwright-core's own third-party notices. Do not add a second copy of the driver-bundle Node.js license paragraph.
- Missing packages, a missing Node, or a missing browser must fail with error: and fix: text, never a silent fallback and never a browser download.

Catalog
- Discover tests the way Playwright Test does: run the real CLI with --list against the project's playwright.config.*, respecting testDir, testMatch, projects, grep in config. Include .test.ts / .spec.tsx / .spec.mts and whatever official testMatch includes, not only e2e/ and tests/ *.spec.ts/js.
- Store path, title path, project, line, and enabled flags. Keep store enable. Workbench picker and store scenarios list must show these catalog entries.
- --list JSON is not a documented contract. Prefer list lines and/or reporter onBegin. Pin tests against 1.65.1 list output.
- If the Java PlaywrightTestIngest catalog is kept, fix classify so beforeEach/afterEach are not dropped (off-by-one: name+11 for a 10-char beforeEach, name+10 for a 9-char afterEach). test.skip must not be stored as a test that the old path would run as normal. Prefer the --list catalog as the source of truth for what can be run.

Launch + one parent step
- A pickleball Java step (usable from Gherkin, Workbench, engine, store run) launches the real runner. The entire runner invocation is ONE parent pickleball step, whether it is one test, one file, a folder, or the whole suite. It may be the only step in a scenario or sit between ordinary Java / JS / TS pickleball steps.
- Example shapes to implement (keep Gherkin / single-string step annotations):
  When I run playwright tests "e2e/checkout.spec.ts"
  When I run playwright test "e2e/checkout.spec.ts" at line 42
  When I run playwright tests tagged "@smoke" in project "chromium"
  Also: path, grep, project, workers, headed, shard, last-failed / test-list as CLI forwards. Do not reimplement the runner. Always add the pickleball reporter via --add-reporter so the user's HTML/blob/list reporters stay.
- Spawn via the driver-bundle Node pointing at the shipped @playwright/test cli, not npx, and not a user npm install.

Reporter / nested steps
- Custom reporter using the official reporter API. Stream into the same store run/step tables the dashboard already renders. These nested steps are run history, not editable Gherkin.
- onBegin: record selected tests.
- onTestBegin: open a nested step named in --list style (project, file, title).
- onStepBegin/onStepEnd: nest using TestStep.parent. Always show test.step and hook. Show expect and pw:api as leaves only in verbose mode. Hide boxed fixtures unless verbose. Default must not flood the GUI.
- onTestEnd: close with Playwright's final status, error text, location, attachments.
- onStdOut/onStdErr go to the store run log under the parent and the matching nested step.
- Copy TestResult/TestStep attachments (screenshots, traces, video if present) under the pickleball run directory and link them on the nested step and the parent. Playwright HTML report and trace.zip are first-class artifacts. Default Workbench launch may use --trace=retain-on-failure.
- onEnd/onExit: close the parent, set status, return to the Java step.

Status mapping (pin with tests)
- Test or step or expect failed -> nested FAILED, parent FAILED. First hard failure is enough; later tests may still be recorded.
- Timeout of test, test.step, or globalTimeout -> nested FAILED (timeout), parent FAILED.
- test.skip / test.fixme / statically skipped -> nested SKIPPED. Parent SKIPPED only if every selected test was skipped and none failed. If any passed and none failed: parent PASSED, skipped children visible.
- Serial mode: first fails, later skipped -> parent FAILED.
- Retries: each attempt nested under the test. Playwright's final onTestEnd status wins. If last attempt passes after a failure (flaky), parent PASSED, keep attempts and a flaky mark. Honor --fail-on-flaky-tests if the user passed it, in which case parent FAILED.
- Interrupted -> parent FAILED.
- Process crash, missing @playwright/test, skipped/missing browser, non-zero exit with no events -> parent FAILED with error:/fix:.
- Parent step timeout must exceed the Playwright test timeout and globalTimeout if set. On parent timeout, stop the child runner and fail the parent.

Parameters, variables, artifacts
- Wrapper takes ordinary pickleball parameters and <name> variables. Forward as CLI args (path, grep, project, shard, workers) and as PKB_VARS JSON (or a small env file) that a pickleball fixture can read.

Workers and browser
- Default remains join an existing browser, no download. Mid-scenario (a live pickleball Chrome already up, pkb_cdp_endpoint / connectOverCDP): force --workers=1 and no shard. Provide fixture pkbPage / pkbContext that chromium.connectOverCDP and reuses the existing page or a new context in that browser. Do NOT close the browser on teardown when pickleball launched it. Document that test code calling browser.close() is a footgun; guard it if you can without breaking a spec that owns its own browser.
- Standalone whole-suite wrapper that is the only step, when no live pickleball browser is in use, may use Playwright's process workers. Map pkb_parallel to --workers as a default only (document that these are Playwright process workers, not JUnit threads). Still do not download browsers. If Playwright would need its own browser and none is installed / none is already running, fail with error:/fix:.
- After the wrapper returns, Java steps keep using the same CDP endpoint. Document the existing Selenium <-> Playwright handoff limits; do not pretend routes/init scripts/bindings carry over.

Optional bridge the other way
- A helper/fixture pkb.step("...") / similar that sends one JSON request to the already-running Java engine (same idea as NodeStepHost line protocol) and waits. Log it as a nested step under the current Playwright test.step if one is opened around the call. This is a supported bridge, not spec-calls-spec.

GUI
- Workbench main picker and Store tab Run must list and run catalogued Playwright tests (filters for name/file/project).
- Specs stay .spec.ts / .spec.js / official testMatch files. GUI opens the file bytes in the existing editor, saves bytes back to the path. No Gherkin rewrite, no store feature put. After save, refresh the --list catalog. Save must not require .feature and must not strip test.only or other Playwright syntax.
- Dashboard shows the run and links traces/HTML reports. Nested-step views are run history, not the editor.

Implementation order (all phases mandatory; nothing optional)
1. Package the three npm 1.65.1 packages, Node launch of the real CLI, NOTICE/third-party, packaging verification, error:/fix: when missing. No browser download. Consumer-shaped test.
2. Catalog via --list. Store + picker listing. Fix or replace Java ingest bugs noted above. Fail-before/pass-after that .test.ts and config testDir are found.
3. Wrapper step + reporter for ONE spec file, --workers=1, Windows and Chrome, pickleball Chrome over CDP. Nested test.step/hook. Parent fails on a failed expect. test.skip is skipped. Attachments linked. Variables forwarded. Prove fail-before (current head: a real test() click/expect does not run as Playwright Test) and pass-after.
4. Status mapping table, retries/flaky, skip-only, timeout, crash, missing package. Tests for each.
5. Mid-scenario CDP reuse with Java steps before and after, workers=1, browser not closed. pkbPage fixture. Tests.
6. Standalone workers mapping from pkb_parallel, grep/tag/project/line/last-failed CLI forwards, Workbench + Store Run wiring, editor save of spec bytes + catalog refresh.
7. pkb.step bridge. Docs rewrite: docs/playwright.md, docs/consumer-project.md, Workbench and dashboard docs, AGENTS.md as needed, release notes. Remove the "pickleball does not run Playwright Test" claims and replace with the implemented design.
8. Targeted tests for everything changed, on this Windows PC. Then STOP. Report head SHA. Do not run SHORT or FULL regression.

Between phases run only targeted tests for what that phase changed. A failed targeted test stops that phase until fixed. Do not mark anything deferred.

Also copy a short maintainer note to docs/maintainer/3.0.0-playwright-test.md describing the implemented design only, once it exists. Do not leave the investigation's "on hold / does not run" text in branch docs.

SCOREBOARD at the end of every reply and when you stop:
- branch, HEAD SHA, commits pushed
- phases done / not done, with evidence (test class names, pass/fail, log paths under C:\Users\Admin\codex-logs\pw-test\)
- packaging: how the 19 MB JS is shipped, NOTICE changes, confirmed no browser download
- any test you could not make fail-before/pass-after
- blocker if any

Start by fetching origin/3.0.0, confirming HEAD of this worktree is 7f2abc073 or a descendant on 3.0.0-playwright-test only, reading AGENTS.md and docs/playwright.md, then implementing phase 1.
