# 3.0.0 PKB-HCR fixes scoreboard

Source: PKB-HCR run of 2026-11-28 on consumer `myq-release-testing`, Pickleball `199a3576`, Windows, headed Chrome (40 pass, 27 fail, 6 partial, 2 not run). Branch `3.0.0-hcr-fixes` off `3.0.0-spine`. Fixed directly on the box without Grok sessions, highest impact first. Each fix has a test that failed before the fix and passes after it. Box runs are Linux headless Chrome; the Windows and headed check is listed per row.

Round of 2026-11-28 (05:05–05:50 MST): items 10, 16, 20, 23, 17, 19, 24, 18, 12, 13 (slice), 27, 9 (slice), 26 (bounds), 14 (slice), 22 (copy) and the four owner decisions; `3.0.0-spine` fast-forwarded to this branch at the end of the round. Tests marked "not run on the box" are live or Windows-only and are in the combined Windows command.

| Item | Report bug | Status | Commit | Tests (fail before, pass after) | Windows/headed check |
|---|---|---|---|---|---|
| PMR-11 | Parallel isolation | Done | `37f0b5c95` | `:testLive` now 70 classes; `:dom-engine:testLive` runs `ActionSmokeTest`, `LiveChromeObserveEventsTest`, `premap.PreMapStalenessTest` at one fork | Short tier at 24 forks |
| 1 | `aria-snap` printed the password in human mode (HCR-07, security) | Fixed | `94221ffd4` | `AriaSnapRedactTest` (5), `InputLiveTest.ariaSnapMasksPasswordAndOneTimeCode` (aria-snap, `--mode=ai --boxes`, `snap --aria`) | `InputLiveTest` in `:testLive` with headed Chrome |
| 2 | `cdp` and every `pw` verb hung (HCR-50/51) | Fixed (bounded). Root cause of the hang on the Windows live session not reproduced on the box | `b55bf2791` | `PwCdpTimeoutTest` (silent DevTools socket: old code waited 15 s+ and gave a different error) | HCR-50/51 on the PC live `start` session: `cdp --method=Runtime.evaluate --params={"expression":"1"}` and `pw page list` |
| 3 | `input --actions` / `--release` exit 2 `input needs --text`; `input --text --at` typed nothing, empty `--at` was ok (HCR-03/63) | Fixed | `94221ffd4` | `PageJvmRouteTest.inputActionsReleaseAndAtWorkOnTheLiveSession`, `InputLiveTest` | HCR-03, HCR-63 on the PC (A and H) |
| 4 | Human panel chat not pushed: `wait-any --chat=human` timed out, `chat-history` empty until a `chat-poll` (HCR-12) | Fixed | `ed1ea62de` | `HumanChatPushLiveTest.humanPanelMessageIsPushedAndWakesWaitAny` (wait-any timed out at 20 s before), `ChatCursorTest` (unchanged cursor contract: `--after=0` lists all) | Headed panel: type in the panel and press Send, `wait-any --chat=human` fires and `chat-history` shows it |
| 5 | `live-stop` printed `unknown verb live-stop` (teardown) | Fixed | `ed1ea62de` | `LiveStopVerbTest` (2; exit 2 unknown verb before), `VerbCatalogTest`, `WorkbenchAgentUsabilityTest` (catalog golden) | `pickleball live-stop` after a headed `start` |
| 6 | Recorder steps began `, in the "<top-frame CDP id>" IFrame,`; two typings became three steps (HCR-36/37) | Fixed (`--add` text keeps its single leading comma by design) | `b848eda66` | `RecordedFrameStepsTest` (2; failed before with the IFrame prefix and 3 steps), CollaborativeRecordingTest, StepEditorTest, RefinementTest, IframeRecordingTest, NoiseRecordingTest, ScriptQualityTest | Record a typing on a headed page and check the steps |
| 8 | JS dialogs auto-dismissed before the `dialogs` policy (HCR-62) | Fixed | `774538636` | `ContextLiveTest.dialogsPolicyWinsOverTheHostPlaywrightSession` (no dialog row / dismissed before), `ContextLiveTest.covers_command_dialogs` | Headed: `dialogs --policy=prompt:Ann`, `aria-snap`, then trigger a prompt |
| 7 | Stale state across sessions: recorder session `selftest-record`, stale editor/Paused bar on `record --popin` (HCR-13/36/39/40) | Fixed for the code cause (`selftest record` wrote into the real project and never restored it). `wbtest-routine` and the 106 `capture-steps` rows are project data from earlier runs (no code writes them); a `reset-state` verb is not built | `d0c15a420` | `RefinementTest.selftestRecordLeavesTheProjectsRecorderStateAlone` (state changed before), `StepEditorTest` | Headed: `selftest record`, then `record --popin` shows no stale editor |
| 3b | `input --text --at` outside the live session typed nowhere (HCR-03/63 gap) | Fixed | `38a76f016` | `InputLiveTest.textAtFocusesTheTargetOnTheProtocolPath` (`focused` absent before), `ConsumerFixesP3ProtoTest`, `PageJvmRouteTest` | Attached CDP session: `input --text=Zed --at=#u` |
| 11 | `ui-apply --ttl` ignored | Fixed | `079808da4` | `OverlayRuntimeLiveTest.uiApplyTtlRemovesWhatItPlaced` (label stayed before) | Headed: `ui-apply --ttl=10`, label gone after 10 s |
| 12b | `emulate --reset` omitted `network` from `cleared` (the service-worker half of bug 12 is not fixed) | Fixed (reset reply only) | `fe4d3ad96` | `EmulateLiveTest.resetListsTheNetworkItRestored` | none |
| 15 | `guide-back` / `guide-done` events had `by=human` | Fixed | `079808da4` | `OverlayRuntimeLiveTest.guideBackAndDoneEventsAreByAgent` (by=human before) | Headed guide: agent `guide-back`, check `overlay-poll` |
| 28b | Second `lease take` by the same holder said "another holder" | Fixed (message only; the second take is still refused by design). Verified 2026-11-28: a second take by the same holder says "you already hold"; `LeaseAndBlockTest` passed. | `e4824649a` | `LeaseAndBlockTest.secondTakeFailsAndACleanSessionCannotBlockInput` | none |
| G1 | Stale `agent-controller.classpath` and log after export | Fixed | `6d8d67fa0` | `StaleControllerFilesTest` (2; stale files kept before) | none |
| D1 | Catalog and guidance: spine session first; `.pickleball/v/<version>/` paths and no `index.txt`; consumer S0 variant and the repo-only `URL.*` keys; comma quoting; wrong steps HCR-06/16/18/29/37/46; start-session event verbs | Fixed (docs) | `0ba02836a`, `0f0f72319` | validators (`sync_consumer_guidance.py`, `refresh_agent_index.py`, `verify_agent_contract.py`) | none |
| 10 | `--block=true` overlay did not stop a human `act --kind=type` | Fixed (code reading; type, select and press now check for a pickleball block overlay over the field, like click) | `5b27bf4d1` | `HcrLiveFixesTest.blockOverlayRefusesTypingIntoTheBlockedField`, `HcrRoundFourTest.theBlockProbeLooksOnlyForPickleballBlockOverlays` | Headed: `overlay --handle=<Note id> --block=true`, then H `act --kind=type --query=Note` is refused `covered` |
| 16 | `frame --list/--enter/--reset` said `no live browser` on a live `start` | Fixed (frame with no `--target` now defaults to `browser:auto` like snap/find/act) | `5b27bf4d1` | `HcrLiveFixesTest.frameVerbsUseTheLiveBrowserWithoutTarget`, `HcrRoundFourTest.frameUsesTheLiveBrowserLikeTheOtherPageVerbs` | Headed `start`: `frame --list`, `frame --enter=<name>`, `frame --reset` |
| 20 | `act --kind=press --value=Enter` said not applied although the chat line was sent / guide moved | Fixed (a pickleball surface event, such as a chat send or guide step, within 300 ms of the key counts as applied) | `5b27bf4d1` | `HcrLiveFixesTest.enterInThePanelComposerIsApplied`, `HcrRoundFourTest.aSurfaceEventDuringTheSettleCountsAsApplied` | Headed: type in the panel, H `act --kind=press --value=Enter --query=Message` exits 0 |
| 23 | `navigate` reset the dock and panel place; `panel-open --tab=guide` answered `steps`; `--tab=chat` left the panel minimized | Fixed (navigate snapshots the shown state first, the snapshot carries the dock; reply `tab` is the `--tab` name; a `--tab` with no `--minimized` opens the panel) | `5b27bf4d1` | `HcrLiveFixesTest.panelOpenTabNamesUnminimizeAndNavigateKeepsPanelAndDock`, `HcrPanelTabTest` | Headed: drag the panel and dock, `navigate` to the same origin, both stay |
| 17 | Desktop `--exe=notepad.exe` resolved against the project; `desktop type/close --id=<launch id>` said `session not found` in the next call | Fixed (best effort, not run on Windows): a bare name that is not a project file is looked up on `PATH`/`PATHEXT`; live desktop ids are kept in `<tmp>/domengine-desktop-sessions.properties` and re-attached by window name | `f5ff72a82` | `DesktopExeAndIdsTest` (3 run on the box; `notepadResolvesOnTheWindowsPath` Windows only) | PC: `domengine desktop launch --exe=notepad.exe --name=Notepad`, then `desktop type --id=<id> ...` and `desktop close --id=<id>` in separate calls |
| 19 | `browser ports` printed `none` and `attach --discover` found nothing with a live `start` Chrome up | Fixed: both read the project's live-host file and its `/health` `cdp` (`<port> live-start`, candidate `live-start` first) | `fd51a7b55` | `BrowserPortsLiveStartTest` (2), `BrowserAttachTest.discoverListsTheProjectsLiveStartBrowserFirst` | PC: after `start`, `browser ports` and `attach --discover` |
| 24 | Popup `alwaysOnTop.applied=false` (`SetWindowPos`, exit 1) | Fixed (best effort, not run on Windows): the PowerShell had embedded double quotes that Java does not escape on the Windows command line; now quote-free, waits up to 10 s for the main or a child process window, and names exit 2/3 | `50b7aa6be` | `PopupOnTopWindowsTest` (quote-free script run on the box; `theScriptRunsOnWindows` Windows only), `PopupOnTopTest` | PC: `popup-open`, reply `alwaysOnTop.applied=true` and the window stays on top |
| 18 | `upload-request` event `ref` was `#files`, but `upload --ref=#files` failed `unknown target` | Fixed: `act`/`upload --ref` takes a CSS selector (`#`, `.`, `[`, or `css=`) when it is not a known short id | `4a2b25b10` | `HcrRoundFourTest.aCssSelectorIsAcceptedAsAnActRef`, `HcrLiveFixesTest.uploadTakesTheCssRefTheUploadRequestNames` | Headed: on an upload-request, `upload --ref=<event ref> --file=<path>` |
| 12 | Offline emulation did not reach a page a service worker controls | Fixed (CDP): `emulate --network` also applies to the page's service and shared workers (attached on demand) | `7ce9f47d8` | `NetworkTargetsTest`, `EmulateLiveTest.offlineReachesAServiceWorkerControlledPage` (not run on the box) | PC: a PWA page, `emulate --network=offline`, its fetches fail |
| 13 | H and A received different short IDs for Go. A's watch missed H's click, and unknown IDs gave no error. | Fixed. The live target shares one short ID across caller run IDs. Watch and act report unknown IDs immediately. Existing ID syntax and ref expansion are preserved. | `1d562005d` (warning and full-ref slice: `caabbca29`) | `TwoActorRecipeLiveTest` (2), `ConsumerFixesP4WaitTest` (8), `ShortIdScopeWarningTest` (3) | Windows headless Chrome automated. Headed HCR-17 and HCR-24 remain manual checks. |
| 27 | `chat-turn` and `watch` replies had no `wake` / `wakeMs` | Fixed (additive fields; `pushLagMs` stays on mutation rows) | `47bf7f04c` | `WakeFieldsTest`, `LeanReplyTest`, `LiveReplyRulesTest`, `CompactReplyTest` | none |
| 9 | `ask-answer --id` on a visible page card failed; `ask --type` never rendered | Initial bridge slice: `ask-answer` answers a page card like a click (answer event, wake, card closes; any run id may answer; unlisted option exits 2), and `ask --type` also shows the card when a page is live (`shown`). The row below records the store merger. | `ef9bfbaee` | `AskAnswerPageCardTest` (2), `HcrLiveFixesTest.askAnswerAnswersAPageCardAndTypedAsksRender` (not run on the box) | Headed: A `ask --say --choices=Yes,No --id=q1`, H `ask-answer --id=q1 --value=Yes`, A `answer-wait --id=q1` returns Yes and the card closes |
| 9 rest: one card store | Fixed: both ask forms, page submissions, answer commands, and recent card listings use one session store. Existing card reply fields are retained. | `4afcd11f2` | `AskProgressPointTest`, `AskAnswerPageCardTest`, `OverlayReceiptAskTest`, `HcrLiveFixesTest.pageAndTypedQuestionsShareAnswerAndListingState` | Windows targeted run: 17 passed. Headed follow-up: HCR-16 and HCR-18 |
| 26 | `act` replies always reported `bounds` 0,0,0,0 | Partly fixed (bounds half): when the target came without a box the reply reads its live `getBoundingClientRect` | `196d21ce1` | `HcrRoundFourTest.aLiveBoxFillsTheActReplyBounds`, `HcrLiveFixesTest.actReplyBoundsAreTheLiveBox` (not run on the box), `ActHonestyTest` | Headed: `act --ref=<button> --kind=hover`, `element.bounds` has a size |
| 26 rest | Covered button reported visible in snap and find | Fixed. Live browser snap, find and explain agree on visibility and identify the cover. See [design](covered-visibility.md). | `1c01c6b52` | `HcrLiveFixesTest` (10, including the failing-first covered-button fixture), `ActHonestyTest` (6), `ConsumerFixesP3ViewTest` (10), `FormatViewTest` (1), `CompactSnapshotTest` (2), `SnapBudgetTest` (1) | Windows targeted run: 30 passed. Headed HCR-05 remains manual. |
| 14 | Streams started by A spilled under `runs/helper`; `perf --report --run-id=agent` found nothing; `downloads` dir under `runs/helper` | Partly fixed (non-breaking slice): the CLI sends the caller's run id to the event host, so the default `downloads` dir follows the caller; `perf --report` falls back to the host's run spill and says so (`spillRun`, `note`). Rows keep the host's `run` tag | `cb386be85` | `CallerRunTest`, `PerfReportHostRunTest` (2) | PC: H `start`, A `--run-id=agent` `downloads --deny` dir is `runs/agent/downloads`; Legacy host fallback reports `spillRun` |
| 14 rest: rows tagged and spilled per caller run | Fixed. Run capture, read, follow and performance reports use caller-owned rows and spills on one host. The combined view remains available with `--shared`. See [design](per-run-streams.md). | `5c51e6745` | `PerfLiveTest` (5, including the failing-first two-run case), `BrowserEventsLiveTest` (5), `DomPushLiveTest` (9), `PerfReportHostRunTest` (2), `CallerRunTest` (1), `GuidanceCommandGoldenTest` (1) | Windows targeted run: 23 passed. Headed HCR-44 and HCR-65 remain manual. |
| 21 | Helper views missed agent placements, CDP outlines and the Guide badge | Fixed. Snap lists the six visual components and pins, and find can return pins. CDP outlines appear on their targets. The Guide badge is covered with Chat selected. See [design](placements-in-h-views.md). | `pending` | `CollabFixesLiveTest.helperSeesAgentPlacementsOutlineAndGuideBadge`, `OverlayRuntimeLiveTest`, `ConsumerFixesP3ViewTest`, `ElementRecordTest`, `FormatViewTest`, `SurfaceAssetsTest` | Windows focused run: 54 passed, including the headless Chrome fixture. Headed HCR-21, HCR-24, HCR-25 and HCR-27 remain manual. |
| 22 | Magnifier copy made `act --query=Go` ambiguous | Fixed (copy): a hit inside a `data-pkb-copy` (the inert magnifier clone) is dropped when a real hit exists | `b1fc63178` | `HcrRoundFourTest.theMagnifierCopyIsNotASecondTarget`, `ConsumerFixesP3ViewTest` | Headed: `magnifier` on Go, H `act --query=Go` clicks the page Go |
| 22 rest | Unanchored cards landed on page controls and moved as other cards changed | Fixed where a clear viewport position fits. Cards keep that position while it fits. See [design](unanchored-cards.md). | `81ce05e9d` | `OverlayRuntimeLiveTest` (36, including the failing-first card fixture), `PersonFeedbackTest` (5), `SurfaceAssetsTest` (3) | Headed HCR-25 card placement check remains manual. |
| (a) | Slowdowns (CLI client JVM start) | Partly fixed. `pkb batch` reuses one client JVM for controller-routed verbs via stdin or file. | `e3ffb045a` | `BatchClientTest` (standalone envelope parity, flushed stdin replies in one JVM, file input and malformed-row recovery) | none |
| dash-launch-id | Run IDs did not consistently represent a top-level invocation | Fixed | `69070b7e1` | `DashboardTest`, `StoreLinkedTrackingSmokeTest`, `StoreRunTest.warmRunExecutesDatabaseBytesAndMatchesTheNormalEngine`, timeline JavaScript suite, and the Maven outline in native and parallel Cucumber mode | Windows headless Chrome verified a launch lane, totals, palette, and filter persistence across views |

## Owner decisions (Dan, 2026-11-28, t1239u)

These were "owner decision" items in the HCR run; Dan approved all four on 2026-11-28.

| # | Decision (2026-11-28) | Commit | Tests |
|---|---|---|---|
| OD1 (HCR-25) | Each `--human-override` writes one line (who, verb, time, reason) to the session event log `.pickleball/runs/<run-id>/agent/session-events.jsonl`; the composite log location (`<tmp>/pickleball-composite-logs/composite-YYYY-MM-DD.log`, `pkb_composite_log_dir`) is documented in `docs/dynamic-control-api.md` | `441e06a2d` | `HumanLockOverrideLogTest` (2) |
| OD2 (HCR-28) | `start --run-id=X` names the live session X (`[A-Za-z0-9._-]{1,64}`, else exit 2); a `live<12 hex>` id is made only when none is given. `progress` reports `--session`, else the run id, else the live start id | `441e06a2d` | `OwnerDecisionsTest.startUsesTheGivenRunIdAndMakesOneOnlyWhenNoneIsGiven`, `.progressNamesTheRealSession`, `HcrLiveFixesTest.startHonorsTheRunId` |
| OD3 | Read-only `doctor` skips the spine-session gate. This supersedes the 2026-11-26 exempt list for doctor only; `doctor --prune` (mutating) still needs a session | `441e06a2d` | `OwnerDecisionsTest.readOnlyDoctorSkipsTheSessionGateAndPruneDoesNot`, `SessionExemptTest`, `SessionRequiredTest` |
| OD4 | `doctor --prune` removes only session records whose process is gone (live start host file and its consumer session file, worker bridge, legacy `cli-session.json`), prints `removed=` lines and `pruned=<n>`, never touches a record whose pid is alive; spine sessions carry no pid and are not pruned | `441e06a2d` | `OwnerDecisionsTest.pruneRemovesOnlyRecordsWhoseProcessIsGone`, `.pruneLeavesALiveHostAlone`, `GuidanceCommandGoldenTest` (help) |

## Not done (needs a redesign or a longer investigation)

| Item | Reason |
|---|---|
| Dashboard timeline physical touch | Physical pinch verification in Windows Chrome remains open. Synthetic pinch is covered by the timeline suite. See [design](dashboard-timeline.md). |
| (a) remaining slowdowns (first call after idle, `start` 23 s) | Partly fixed in `cb6195fff`. Added client, controller and browser startup timings. Windows headed and headless Chrome fixture starts took 2.6–2.9 s with the existing navigation. The first `panel-open` after 15 minutes idle took 382 ms. Both outliers remain open on the HCR consumer application. `BatchClientTest`, `AgentControllerTest`, `ControllerReliabilityTest`, `ConsumerReadyCliTest`, `LiveStopVerbTest`, `TimingFieldsTest`, and `StartLaunchesBrowserTest` passed (33 tests). See [measurements](start-idle-timing.md). |
| (h) Noise | Partly fixed in `6d72375e1` and `1f5726108`. The earlier compact, eval and caller-relative download fixes still apply. The follow-up selects the newest matching rows with an explicit read limit, keeps projection in the original format, rejects unknown projection keys, and stops unchanged hydration writes from growing the Store change log. `BrowserEventsLiveTest`, `FormatViewTest`, `ReplyNoiseTest`, and `ChangesCliTest`. Windows targeted checks passed (53 Gradle tests and four focused Maven runs). No headed check. Remaining: measure the 135 MB HCR Store and decide how to reclaim its existing data. See [measurements](reply-noise-rest.md). |

## Codex round (2026-11-28, branch `3.0.0-codex-fixes`)

Implemented by the Codex CLI on Dan's Windows PC, one fresh run per item; each run wrote a design note in this folder, a failing-first test, ran targeted Windows tests and the three validators. Merged into the spine after log audit and diff review (no guardrail violations).

| Item | Status | Commits | Design note |
|---|---|---|---|
| (a) Slowdowns: `pkb batch` and start/idle timing (item j) | Partly fixed. Batch client and stage timings shipped. The HCR outliers still need a consumer reproduction. | `e3ffb045a`, `ea7e356dc`, `cb6195fff`, `3bc78e6af` | `batch-client.md`, `start-idle-timing.md` |
| (b) 9 rest: one card store | Fixed | `4afcd11f2`, `1a5b564d7` | `one-card-store.md` |
| (c) 13 rest: shared short ids, unknown id errors | Fixed | `1d562005d`, `fc08aea62` | `short-id-scope.md` |
| (d) 14 rest: per-run event streams and spills (`--shared` for the combined view) | Fixed | `5c51e6745`, `37fc581d6` | `per-run-streams.md` |
| (e) 22 rest: unanchored cards keep clear of controls | Fixed | `81ce05e9d`, `1d756a573` | `unanchored-cards.md` |
| (f) 26 rest: covered controls `visible=false` + `coveredBy` in snap/find/explain | Fixed | `1c01c6b52`, `9d401a51a` | `covered-visibility.md` |
| (g) 21: placements in H views | Fixed | `ac9fcf6da`, `713a94ab7` | `placements-in-h-views.md` |
| (h) Reply noise (item i leftovers) | Partly fixed. Compact replies, eval exception, caller-relative download path, newest-N browser reads, field projection, and redundant Store writes addressed. Reclamation of the existing HCR Store remains open. | `6d72375e1`, `603889e55`, `1f5726108`, `30ed11bbd` | `reply-noise.md`, `reply-noise-rest.md` |

Windows targeted tests for the Codex round (PowerShell, from the repo root):

```
.\gradlew.bat "-Ppkb.test.forks=1" :test --tests BatchClientTest --tests VerbCatalogTest --tests WorkbenchCliCoverageGateTest --tests GuidanceCommandGoldenTest --tests ControllerReliabilityTest --tests AskAnswerPageCardTest --tests AskProgressPointTest --tests OverlayReceiptAskTest --tests PersonFeedbackTest --tests RetestFixesLiveTest --tests ShortIdScopeWarningTest --tests ShortIdPlacementTest --tests AgentDataFoundationTest --tests LeanReplyTest --tests ConsumerFixesP4CliTest --tests FieldReportRegressionTest --tests PerfReportHostRunTest --tests CallerRunTest --tests SurfaceAssetsTest --tests ActHonestyTest --tests ConsumerFixesP3ViewTest --tests FormatViewTest --tests CompactSnapshotTest --tests ReplyNoiseTest --tests ConsumerFixesP3CliTest --tests TimingFieldsTest --tests ElementRecordTest --tests ChangesCliTest --tests CucumberIngestTest --tests StoreHydrateTest --tests PolishRoadmapTest --tests ConsumerReadyCliTest --tests StartLaunchesBrowserTest :testLive --tests ContextLiveTest --tests LiveStopVerbTest --tests AgentControllerTest --tests AskIdTest --tests CollabFixesLiveTest --tests HcrLiveFixesTest --tests TwoActorRecipeLiveTest --tests ConsumerFixesP4WaitTest --tests PerfLiveTest --tests BrowserEventsLiveTest --tests DomPushLiveTest --tests OverlayRuntimeLiveTest --tests SnapBudgetTest --tests FormFillKindTest --tests InputLiveTest :dom-engine:test --tests DesktopExeAndIdsTest
```

Manual headed checks named by the items: HCR-16 and HCR-18 (b), HCR-17 and HCR-24 (c), HCR-44 and HCR-65 (d), HCR-25 (e), HCR-05 (f). Items (g) and (h) had no headed check run; check the Guide badge with Chat selected in helper views (g).

## Codex dashboard polish (2026-11-28, branch `3.0.0-codex-dashboard`)

Implemented by the Codex CLI on Dan's Windows PC (four items: dash, dash-timeline, dash-launch, dash-launch-id). Audited and merged into `3.0.0-spine`, then fast-forwarded `3.0.0`, after log and diff review. Design notes: [dashboard polish](../3.0.0-dashboard-polish.md), [timeline](dashboard-timeline.md), [launch grouping](dashboard-launch.md). Contract: `docs/dashboard.md`.

| Item | Status | Commits | What landed |
|---|---|---|---|
| dash | Fixed | `9b478f0d6` `9c65f0b0c` `5539f41c2` `cfe8d0204` `0986e8c15` `e714e1439` | HTML/query/link polish: local export links, query match counts and interval compare, evidence links to steps and entities, non-blocking Tracking export, historical xref/report links, timeline ordering and evidence filters |
| dash-timeline | Fixed (launch leftovers completed later) | `b81f5b85d` `a2d196ecc` | Live rewindable timeline with a list/timeline toggle, shared filters, drag and keyboard pan, wheel zoom, brush time range, duration tails, configurable height |
| dash-launch | Fixed (grouping completed in dash-launch-id) | `c474135f1` `60f1a7f0c` | Two-finger pinch zoom (synthetic tests; physical touch still open) and recorded log status colors using the shared palette |
| dash-launch-id | Fixed | `69070b7e1` `817a7f0d7` | One `pkb_launch_id` (optional `pkb_launch_name`) per top-level invocation, inherited by workers and forks, stored on every `scenario_executions` row; list and timeline launch filter, lanes, aggregates, and status colors. Legacy rows appear as Ungrouped |

Windows targeted tests reported by Codex for launch grouping: `DashboardTest` 26, `StoreLinkedTrackingSmokeTest` 4, `StoreRunTest` 1, `StoreExecutionRecordingTest` 7, `StoreRunWorkerArgsTest` 1, `PickleballEngineTest` 3, `StoreSchemaTest` 5, `StoreSchemaUpgradeTest` 2, `ConsumerMavenTestRunnerTest` 11, `PickleballWorkbenchLauncherTest` 12, `WorkbenchAgentCommandsTest` 39, `WorkbenchWorkerManagerTest` 12, plus 9 `dashboard-timeline.test.cjs` tests, two Maven outline passes, and a headless Chrome check of the exported page.

```
.\gradlew.bat "-Ppkb.test.forks=1" :test --tests DashboardTest --tests StoreLinkedTrackingSmokeTest --tests StoreRunTest --tests StoreExecutionRecordingTest --tests StoreRunWorkerArgsTest --tests PickleballEngineTest --tests StoreSchemaTest --tests StoreSchemaUpgradeTest --tests ConsumerMavenTestRunnerTest --tests PickleballWorkbenchLauncherTest --tests WorkbenchAgentCommandsTest --tests WorkbenchWorkerManagerTest --tests ReportScriptTest
```

Also `node src/test/js/dashboard-timeline.test.cjs`. Remaining manual checks: pinch on a physical touch device in Windows Chrome; headed Tracking-button desktop launch. Other open findings (query profiling, unkeyed log attribution, exception-cluster drill-down, historical source views) stay in the polish notes.

## Consumer retest 2026-11-29 (branch `3.0.0-hcr-1129`, build `a5ea386`)

| Bug | Status | Commit | Tests | Headed check |
|---|---|---|---|---|
| 1 (hcr-a1), HCR-22 | Fixed | `fb9e8c556` | Windows Chrome 157 `:testLive`: `HcrLiveFixesTest` 13 passed, `ContextLiveTest` 17 passed, `OverlayRuntimeLiveTest` 37 passed | Dan to rerun HCR-22 in headed Chrome. Verify that the panel, toolbar, pin and current guide step return after both reload flags. |
| 2 (hcr-a2), HCR-03 | Fixed | `7e7e12095` | Windows Chrome `:testLive`: `InputLiveTest` 13 passed (new test reproduced the original exit 1 before the fix), `TwoActorRecipeLiveTest` 2 passed. `:test`: `HumanLockOverrideLogTest` 2 passed, `ActScrollTest` 2 passed, `RetestFixesLiveTest` 9 passed, `HumanTierTest` 5 passed and 1 existing tier-registry failure for `live-start` and `live-stop`. | Dan to rerun HCR-03 in headed Chrome. The locked `input --actions=@element.json` should exit 2 with `not human input`. |
| 3 (hcr-a3), HCR-62 | Fixed | `92ea99809` | Windows Chrome `:testLive`: `ContextLiveTest` 18 passed (new default-transport regression reproduced null before the fix), `PwCommandLiveTest` 17 passed. `:test`: `DialogBlocksBindingTest` 1 passed, `JavaScriptDialogTest` 6 passed, `DocGapsTest` 6 passed. | Dan to rerun HCR-62 in headed Chrome. Keep the Playwright clients attached and verify `Dialog: Ann` and that the alert stays open under `ask`. |
| 4 (hcr-a4), HCR-13, 38, 39 | Fixed | `16b16f401` | Windows `:test`: `CollaborativeRecordingTest` 1, `RecordedFrameStepsTest` 2, `GcRunsDryRunTest` 1, `AgentExpansionTest` 51, `PushAndViewTest` 6, `GuidanceCommandGoldenTest` 1, `WorkbenchCliCoverageGateTest` 3 passed. Windows Chrome `:testLive`: `RefinementTest` 7, `StepEditorTest` 3, `CollabFixesLiveTest` 10 and `ChatCursorTest` 5 passed. `BrowserLostRunIdTest` had 1 failure on the pre-existing host-ID assertion before exercising the journal. Four new regressions failed before the fix. | Dan to rerun HCR-13, HCR-38 and HCR-39 in headed Chrome. Verify Chat pop preserves read marks, the editor shows the current draft, stop reports recording off, and post-cleanup capture is empty. |
| 5 (hcr-b5), HCR-48, 49, 53, 65 | Fixed | `e109d1dc8` | Windows `:testLive`: `BrowserEventsLiveTest` 7, `PerfLiveTest` 6, `ErrorsLiveTest` 2 passed. `:test`: `BrowserEventsBidiLiveTest` 3 passed, 1 skipped by the Firefox availability check. `NetLiveTest` 5, `CallerRunTest` 1, `PerfReportHostRunTest` 2, and `GuidanceCommandGoldenTest` 1 passed. Both new regressions failed before the fix. | Dan to rerun HCR-48, 49, 53 and 65 in headed Chrome. Check scoped console, errors, network and dialog rows, the caller's completed requests in the perf report, and agent capture status. |
| 6 (hcr-b6), HCR-43 | Fixed | `40ecd49e1` | Windows Chrome `:testLive` `HcrLiveFixesTest` 14 passed and `OverlayRuntimeLiveTest` 37 passed. `:test` `UiStateTest` 4 passed and `GuidanceCommandGoldenTest` 1 passed. The new case reproduced missing labels and pins before the fix. | Dan to rerun HCR-43 in headed Chrome and verify labels and pins alongside the panel, dock and chat. |
| 7 (hcr-b7), HCR-46 | Fixed | `154e62229` | Windows Chrome `:testLive`: `HcrLiveFixesTest` 16, `TargetAgnosticApiTest` 9, `FrameActTest` 1, and `OneCallActTest` 5 passed. The new composer case reproduced an early success before the fix. | Dan to rerun HCR-46 in headed Chrome with Chat open. Verify the text wait stays pending until Add row adds the page text. |
| 8 (hcr-b8), HCR-56 | Fixed | `d9eca6451` | Windows Chrome `:testLive`: `EmulateLiveTest` 9 and `RouteLiveTest` 12 passed. `:test`: `BrowserProtocolsTest` 6, `NetworkTargetsTest` 1, and `GuidanceCommandGoldenTest` 1 passed. The new regression fetched fresh data through the worker before the fix. | Dan to rerun HCR-56 in headed Chrome with a controlling worker. Use `emulate --network=offline` with automatic transport, click Load data and check for `Data: failed`, then reset and verify the next click loads data. |
| 9 (hcr-b9), HCR-72 | Fixed | `ba2de59bf` | Windows Notepad AppX 11.2609.11.0, `:dom-engine:test`: `DesktopExeAndIdsTest` 7 passed, `DesktopLaunchTest` 2 passed, `DesktopOneMatchTest` 2 passed, `OneMatchTest` 5 passed, `LiveDesktopTest.ownedEditTypeReadsBackTheValuePattern` 1 passed. All three new cases reproduced the corresponding failures before the fix. | Dan to rerun HCR-72 in headed Windows. Attach by name, type by role with and without `--name="Text editor"`, and verify process exit whenever close reports success. |
| 10 (hcr-b10), HCR-16 | Fixed | `ca28b70d3` | Windows Chrome `:testLive` `HcrLiveFixesTest` 19 passed and `OverlayRuntimeLiveTest.askConfirmReturnsTheChoice` 1 passed. `:test` `PersonFeedbackTest` 5, `AskAnswerPageCardTest` 2, `OverlayReceiptAskTest` 2, and `GuidanceCommandGoldenTest` 1 passed. All three new cases reproduced the consumer failures before the fix. | Dan to rerun HCR-16 in headed Chrome with Chat open and check card Send, Enter and sensitive-answer redaction. Generic page-field Enter remains in hcr-c-input. |
| 11 (hcr-c-input), HCR-16/20 | Fixed | `3898a5d01` | Windows Chrome `:testLive`: `HcrLiveFixesTest` 19 passed and 1 Chrome startup timeout (`actReplyBoundsAreTheLiveBox` passed on retry), `InputLiveTest` 13 passed. The new page-field test reproduced `not applied` before the fix. `:test`: `ActHonestyTest` 6, `HcrRoundFourTest` 6 and `GuidanceCommandGoldenTest` 1 passed. `:dom-engine:test`: `LiveChromeActionSmokeTest` 4 passed. `:dom-engine:testLive`: `ActionSmokeTest` 2 passed. | Dan to rerun headed HCR-16 and HCR-20. Check that Enter submits the card with Chat open and completes the page-field guide step with `applied:true`. |
| 12-14 (hcr-c-frame-tabs), HCR-69/59/33 | Fixed | `0461d9be2` | Windows Chrome `:testLive`: selected `ContextLiveTest` methods 3, selected `HcrLiveFixesTest` methods 3, `FrameInReplyTest` 2 passed. `:test`: `ConsumerFixesP2CliTest` 7, `ElementRecordTest` 3, `OopifAutoAttachTest` 1, `GuidanceCommandGoldenTest` 1 passed. `:dom-engine:test`: `SessionEventsTest` 5 passed. | Headed HCR-69 frame and shadow checks and HCR-59 tab inventory, activation and context close passed. HCR-33 snap reflected both selected states after `panel-open`. The headed helper click dispatched but left Guide selected. Rerun the physical Chat tab click in the consumer. |
| 15, 20 (hcr-c-pw-upload), HCR-51/41 | Fixed | `102025a59` | Windows `:test`: `DocGapsTest` 8, `PwCdpTimeoutTest` 2, `ExecuteStepsPwTest` 2, `GuidanceCommandGoldenTest` 1 passed. Windows Chrome `:testLive`: `PwCommandLiveTest` 19 and `ContextLiveTest` 19 passed. Four new cases failed before the fix. | Headed Chrome passed the absolute Windows `@file` batch with nested and flat flags, trace ZIP creation, the missing-`--via` error, and CDP upload readback. Dan can rerun HCR-51 and HCR-41 on the consumer build. |
| 16-18 (hcr-c-events), HCR-18/02/49 | Fixed | `c705c219b` | Windows `:test`: `CrossStoreTest` 7, `HumanLockOverrideLogTest` 2, `UiBatchTest` 2, `OverlayPollCursorTest` 2, `GuidanceCommandGoldenTest` 1 passed. Windows Chrome `:testLive`: two selected `HcrLiveFixesTest` methods, `ConsumerFixesP4WaitTest` 8 and `InputLiveTest` 13 passed. All three new cases reproduced the reported failures before the fix. | Headed Chrome passed scoped replay with a seeded Go click, one forwarded owner audit row, and two concurrent `errors` clients journaling with a locked DLL fixture. Dan can rerun HCR-18, HCR-02 and HCR-49 with the consumer clients. |
| 19, 21, 22 (hcr-c-ui), HCR-27/60/03/45 | Fixed | `ddd6958d9` | Windows Chrome `:testLive`: selected `HcrLiveFixesTest` 5, selected `ContextLiveTest` 3 and `DomPushLiveTest` 9 passed. `PlacementNowTest` had 3 passes and 1 placement-order failure also reproduced on `d0eb0ecc3`. `:test`: `ElementRecordTest` 3, `CollabRowsTest` 3, `ActHonestyTest` 6, `OwnStorageFilterTest` 1, `RetestFixesLiveTest.checklistRowsAreNotPageCandidates` 1 and `GuidanceCommandGoldenTest` 1 passed. All five regression checks reproduced the reported symptoms before the fix. | Five focused headed Chrome checks passed for HCR-27, HCR-60, HCR-03 and HCR-45. Dan can rerun these cases on the consumer build. |
| Catalog batch coverage (hcr-d-batch), HCR-07/42/56/59 | Fixed | `dea25d2eb` | Windows `:test`: `BatchClientTest` 4, `VerbCatalogTest` 7, `GuidanceCommandGoldenTest` 1, `WorkbenchAgentUsabilityTest` 10, `WorkbenchCliCoverageGateTest` 3, `BidiSessionGateTest` 2, and `SessionRequiredTest` 2 passed. Windows Chrome `:testLive`: selected `ContextLiveTest` methods 3, `InputLiveTest.covers_command_aria_snap` 1, and `EmulateLiveTest.covers_command_emulate_options` 1 passed. Both new regressions failed before the fix. | Dan to rerun HCR-07, HCR-42, HCR-56, and HCR-59 with the corresponding finite browser calls sent through batch. See [design](hcr-1129-batch-verbs.md). |
| Catalog and missing feature (hcr-d-wait-since), HCR-11 | Fixed | `788b00cec` | Windows Chrome `:testLive`: `HumanChatPushLiveTest` 2, `ChatCursorTest` 5, and `ConsumerFixesP2WaitTest` 3 passed. `:test`: `RetestFixesLiveTest` 9 and `GuidanceCommandGoldenTest` 1 passed. The new two-client test timed out with an explicit cursor before the fix. | The headed Chrome fixture replayed the stored question, delivered the human reply to chat-turn, and showed no duplicate on the next poll. Dan can rerun HCR-11 on the consumer build. See [design](hcr-1129-wait-since.md). |
| Playwright connection reuse (hcr-d-pw-reuse), HCR-50/51 | Fixed | `cac35c662` | Windows `:test`: `PwCdpTimeoutTest` 2, `ExecuteStepsPwTest` 2, `DocGapsTest` 8, `ProtocolSelectorPlaywrightTest` 5, `DebugPortAttachTest` 2, `ConsumerFixesP2CliTest` 7, `GuidanceCommandGoldenTest` 1, `HumanLockOverrideLogTest` 2 passed. Windows Chrome `:testLive`: `LiveStopVerbTest` 4, `PwCommandLiveTest` 19, `PlaywrightCdpLiveTest` 2, `ContextLiveTest` 21 passed. The new CLI test failed before the fix with two attachments. It passed with one attachment per live browser and measured 2,155 ms cold and 1,157 ms warm including CLI startup. | Dan can repeat separate HCR-50/51 commands in headed Chrome and check for one `connectOverCDP` log entry before stop and one new entry after restart. See [design](hcr-1129-pw-reuse.md). |
| Reply noise and catalog (hcr-d-noise-docs), HCR-04/16/25/38/39/43/47/48/49/53/65/69/72 | Fixed | `4bfd073e5` | Seven CLI checks reproduced the original reply failures. Windows `:test`: `ReplyNoiseTest` 5, `LeanReplyTest` 7, `HousekeepingRoadmapTest` 8, `WorkbenchStructuredErrorTest` 5, `GuidanceCommandGoldenTest` 1, `WorkbenchAgentUsabilityTest` 10, `CompositeVerbsCliTest` 1 selected, `OverlayPollCursorTest` 2, `WorkbenchSessionQueryTest` 4, and `WorkbenchCliProcessCoverageTest` 1 selected passed. Windows `:testLive`: `CollabFixesLiveTest` 3 selected, `PerfLiveTest` 6, and `WorkbenchCliSurfaceCoverageTest` 8 selected passed. All three documentation validators passed. See [design](hcr-1129-noise-docs.md) for the compatibility contract. | Dan can rerun HCR-04, 25, 43, 48 and 65 in headed Chrome for the fixture tokens, six placement rows, successful timeout and external artifact paths. |
| Slowdowns (hcr-d-slow), unnumbered slowdown section, HCR-07 and S0/M0 teardown | Partly fixed | `48f5364a6` | Windows `:dom-engine:test` selected `ChromeProcessTest` 1, `:test` `SessionHealthWaitTest` 11, and `:testLive` `LiveStopVerbTest` 5, `InputLiveTest` 13, `HumanChatPushLiveTest` 2, `ConsumerFixesP4WaitTest` 8 passed. Headed fixture stop wall improved from 6,494 to 2,819 ms. | Dan can rerun `live-stop --all` on headed MyQ after HCR-07 and confirm both owned processes exit. Standalone startup, cold ARIA, start latency and wait exit lag remain open. See [design](hcr-1129-slowdowns.md). |
| MCP human-tier tools (hcr-d-mcp), HCR-75 (M-MC-01), missing-feature line | Fixed | `a2492a077` | Windows `:pickleball-workbench:test` `HumanTierMcpTest` 1, `SharedSessionMcpTest` 1, `WorkbenchMcpServerTest` 24, `WorkbenchApplicationTest` 17 passed. `:test` `HumanTierTest.humanMcpToolNamesStayOnTheRegistryTier` 1 passed. `HumanTierTest.everyCliVerbAndMcpToolHasATierInTheOneRegistry` still fails on the existing `live-start` and `live-stop` inventory gap and was not changed. The new test failed first because the human list had no `workbench_wait`. Validators passed. | No headed browser check. Dan can point an H MCP client at `mcp --tier=human` and call `workbench_snap`, `workbench_act`, `workbench_wait`, and `workbench_chat_read` without `call`. `pkb call workbench_snap` under the human lock still exits 2. Panel open/close/state stay control tier. See [design](hcr-1129-mcp-human-tier.md). |
| Missing feature (hcr-d-hcr-run), S0/M0 and scoreboard | Fixed | `d7d035e6d` | Windows `:test`: `WorkbenchCliProcessCoverageTest.hcrRun*` 2 passed after both failed before implementation. `GuidanceCommandGoldenTest` 1, `VerbCatalogTest` 7, `WorkbenchAgentUsabilityTest` 10 and `WorkbenchCliCoverageGateTest` 3 passed. The packaged JAR prepared a scoreboard from the working directory. All three documentation validators passed. See [design](hcr-1129-hcr-run.md). | Dan can run `pkb hcr run` from the consumer root, serve the generated site, and verify the printed S0 steps open the panel in headed Chrome and let H take the first snapshot. |

Design and regression details are in [hcr-1129-reload-layer.md](hcr-1129-reload-layer.md).

Human lock design and regression details are in [hcr-1129-human-lock-order.md](hcr-1129-human-lock-order.md).

Dialog policy design and regression details are in [hcr-1129-dialog-policy.md](hcr-1129-dialog-policy.md).

Recorder scope, event rotation and cleanup details are in [hcr-1129-recorder-events.md](hcr-1129-recorder-events.md).

Page-event attribution and scoped read details are in [hcr-1129-event-run-tagging.md](hcr-1129-event-run-tagging.md).

Same-origin navigation replay and regression details are in [hcr-1129-navigate-labels.md](hcr-1129-navigate-labels.md).

Page text filtering and regression details are in [hcr-1129-wait-for-layer.md](hcr-1129-wait-for-layer.md).

Offline service-worker emulation and regression details are in [hcr-1129-offline-sw.md](hcr-1129-offline-sw.md).

Notepad design and regression details are in [hcr-1129-desktop-notepad.md](hcr-1129-desktop-notepad.md).

Text question card design and regression details are in [hcr-1129-question-card.md](hcr-1129-question-card.md).

Native Enter design and regression details are in [hcr-1129-press-enter.md](hcr-1129-press-enter.md).

Frame and tab design and regression details are in [hcr-1129-frame-tabs.md](hcr-1129-frame-tabs.md).

Playwright batch and upload design and regression details are in [hcr-1129-pw-upload.md](hcr-1129-pw-upload.md).

Card polling, override audit and journal diagnostics are documented in [hcr-1129-poll-override-stderr.md](hcr-1129-poll-override-stderr.md).

Checklist query, placement state, storage clear, find bounds and wait mode are documented in [hcr-1129-checklist-storage-find.md](hcr-1129-checklist-storage-find.md).


## Consumer retest 2026-11-29 r2 (branch `3.0.0-hcr-1129b`, build `6ac7644`)

Roadmap: [hcr-1129b-roadmap.md](hcr-1129b-roadmap.md). Each group updates only its own table.

### Group A

| Bug | Status | Commit | Tests | Headed check |
|---|---|---|---|---|
| 1, 14 | Open | | | |
| 6, HCR-48 note | Open | | | |
| 12 | Open | | | |
| 15 | Open | | | |
| 13 | Open | | | |
| 2 | Open | | | |

### Group B

| Bug | Status | Commit | Tests | Headed check |
|---|---|---|---|---|
| 3, 9 | Open | | | |
| 4 | Open | | | |
| 11 | Open | | | |
| 8, HCR-62 note | Open | | | |
| 16 | Open | | | |
| 5, HCR-56 note | Open | | | |

### Group C

| Item | Status | Commit | Tests | Before / after |
|---|---|---|---|---|
| 7 | Open | | | |
| 10 | Open | | | |
| Slowdowns | Open | | | |

### Group D

| Gap | Status | Commit | Tests | Headed check |
|---|---|---|---|---|
| HCR-29 Go placement | Open | | | |
| hcr run `index.html`, `loading.html` | Open | | | |
| `help mcp` `--tier=human` | Open | | | |
