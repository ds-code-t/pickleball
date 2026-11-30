# hcr-1129c-a: r2 bug 2 (HCR-20) and bug 13 (HCR-46)

Times are MST.

## Bug 2 (HCR-20): the guide input step row never reached `ui-poll`

### Consumer symptom

H typed into Email, pressed Enter, and clicked Go. H saw step 1 complete and step 2 become current. A's `ui-poll` and `ui-poll --cursor=0` listed step 2 and guide-done, but never `step g1 s=1 how=input`.

### Root cause

The page runtime was correct. The Enter keydown finished step 1, and `guideAdvance` pushed the row through the `pkbSurface` binding and the `window.__pkbEvents` queue. The row was lost on the host side.

`PageSurfaces.drainLiveInputs(project, runId)` drains the shared binding queue (`PUSHED`) and the page queues. It writes each event to `.pickleball/runs/<runId>/agent/overlay-events.jsonl` for the run whose verb did the draining. `ui-poll` and `overlay-poll` drain the queues, but so do several other verbs. A browser `snap` (through `AgentControl.recentCards`), `chat-read`, and `ask-and-wait` all drain them too. In HCR-20, H runs `snap --include=guide` between Enter and the Go click to check the guide. That snap wrote the `s=1` row into H's run. Step 2 and guide-done were pushed after that, and A's waiting `ui-poll` drained them into A's run.

The headless test `humanInputStepRowReachesUiPollBeforeTheClickStep` had no H verb between the two steps. Step 1 finished on blur during the Go click, so all three rows reached A. That is why the previous round could not reproduce it. Windows and headed Chrome were not factors.

### Fix

Each drained page collaboration event is one observation of the shared page. `PageSurfaces.noteReader` records every run that issues an agent verb through `AgentControl.execute` on that host. It keeps the newest 16 runs per project in the host JVM. The drain paths (`flushPushed`, `drainIsolated`, `drainTab`) call `recordShared`. That writes the row to the draining run's journal, then a copy to each other reader's journal. The per-file eid dedupe still collapses the binding copy and the queue copy. The card answer (`AskCards.answer`) and the `overlay input` chat echo run once, for the draining run only. Popup bridge events are unchanged.

### Compatibility

A run now also sees page collaboration rows that another run's verb drained. Those rows were already shared page events, and each row keeps its `run` and `by` tags. Rows drained before a run issued its first verb are not back-filled. Cursors stay per run.

### Tests

- `RetestFixesLiveTest.inputStepRowReachesTheAgentAfterTheHelperSnapsBetweenSteps` follows the consumer order: A runs `guide`; H runs `act` type, `act --kind=press --value=Enter`, `snap --include=guide`, then `act` click Go; A runs `ui-poll` and `ui-poll --cursor=0`. Before the fix it failed with only `s=2` and guide-done in A's rows. After the fix it passes. The whole class passes (11 tests).
- Regression passes: AgentDataFoundationTest, AgentExpansionTest, AskAnswerPageCardTest, AskProgressPointTest, BrowserStateTest, CliForwardToWorkerTest, FormatViewTest, LeanReplyTest, OverlayPollCursorTest, OverlayReceiptAskTest, PersonFeedbackTest, PolishRoadmapTest, PopupInputEventsTest, SessionHistoryGcTest, StartDrivesPageTest, WorkbenchPagesTest. The live set is listed in STATUS.

### Headed check

Run HCR-20 as written, including H's `snap --include=guide` after Enter. `ui-poll --cursor=0` lists `step g1 s=1 how=input by=human`.

## Bug 13 (HCR-46): `wait-for --condition=New` returned in 62 ms once

Not reproduced, and no code change. Each hypothesis below was tried live on headless Chrome through the CLI verbs.

1. **The pre-reload document.** CDP `Page.reload` returns before the new document commits. I held the reload response for 3 s with a local HTTP server, left a `New row` button in the old document, then ran `page-history --reload`, `panel-open`, and `wait-for --condition=New`. Chrome holds CDP commands for that page until the new document commits. `panel-open` waited about 3 s, and a `wait-for` issued directly after the reload also waited until the new document was there. Either way it read the new page and timed out correctly. Ruled out for `page-history --reload` and `--reload=hard`. `navigate` to the same URL sends `Page.navigate`, which returns after commit, and was ruled out the same way.
2. **The panel's own text.** The composer placeholder (`Shift+Enter for a new line`) is the only "new" text in the panel, and the recorder note only shows while recording. The layer carries `data-pkb-layer`, and the composer input carries `data-pkb-meta=true`. Both are set synchronously before the node is attached. `excludeInjectedUi` drops either marker before matching, so no DOM read can see the placeholder unmarked. The chat pop-out window marks its `html` element with `data-pkb-meta`.
3. **Stale caches.** `TargetVerb.tree` reads `DOM.getDocument` fresh on every poll. `PreMapLookup` keys its offline maps by tree identity and its live maps by session, document version, and tree. It only narrows candidates, so it cannot add a hit. No reply cache or de-duplication exists in `HostLanes`, `LiveBrowserHost`, or `AgentController`. Each controller request has its own thread and buffers.
4. **Replayed placements.** `UiState` replays labels, pins and cards from their saved `outerHTML`, which keeps the markers. None of the HCR fixture or catalog texts before HCR-46 contain "new" outside the panel.
5. **Repeated consumer sequence.** I started with `--panel` and ran chat, a label, a pin, a DOM capture, `Add row`, and `wait --condition=new-control`. Then I reloaded (`page-history --reload`, `--reload=hard`, or `navigate`), ran `panel-open --tab=chat --minimized=false`, and ran H's `wait-for --condition=New --timeout=600`. 12 iterations, 0 early returns. 12 more with a fast server and no panel: 0 early returns.

Still open: the reply from the 62 ms run was not kept. The next consumer run should save the full `wait-for` reply and run `find --query=New --fields=role,name,tag,frame` right after an early return. That names the node that matched.

### Second pass: a confirmed early-return path, and the matched node in the reply

The exact 62 ms consumer cause is still not proven, because that reply was lost. But a code read found a matching path that does return early, and a live test reproduced it.

A bare-text wait (`wait-for --condition=New`) polls `locate`. When no hit is a page hit, `locate` adds `namedWords`, which matches a word anywhere in `HtmlTree.textOf(node)`. That text includes `<script>`, `<style>`, `<noscript>` and `<head>`/`<title>` text, and `excludeInjectedUi` only removed nodes with a `data-pkb-*` marker. So any `new` in an inline script (`new Date()`), a style comment, or the title made `html` or `body` match on the first poll. `waitForPageTextIgnoresTitleScriptStyleAndPkbElements` failed before the fix: `ok:true` after 184 ms with title `What is new` and no "New" text in the body. The `text=` path already skipped script, style and head, so the two forms disagreed.

Fix (`TargetVerb`):

- `excludeNonPageText` replaces `excludeInjectedUi` for page text conditions. It also drops any `pkb-*` element and `head`, `title`, `script`, `style`, `noscript` and `template` before matching.
- A met bare-text wait adds `matched` to the reply: `tag`, `role`, `name`, `text` (120 chars), `id`, `own`, `displayed`, `frame`. The next unexpected early return names its node from the reply itself.
- `act --condition` keeps its existing scope (`pageTextOnly=false`), and title, url and ref conditions are unchanged.

Compatibility: a bare-text wait no longer matches unrendered text. A wait on a document title uses `title=`, which is unchanged.

## STATUS

- Bug 2: fixed (`RetestFixesLiveTest.inputStepRowReachesTheAgentAfterTheHelperSnapsBetweenSteps`).
- Bug 13: the consumer run is still not reproduced. A confirmed early-return path (unrendered head, script and style text) is fixed, and the reply now carries `matched` (`HcrLiveFixesTest.waitForPageTextIgnoresTitleScriptStyleAndPkbElements`).
- Docs: `docs/dynamic-control-api.md` (`ui-poll` shared overlay stream; `wait` page text scope and `matched`) and `docs/agent/feature-map.md`.
