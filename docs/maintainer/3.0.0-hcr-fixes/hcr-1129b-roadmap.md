# HCR 2026-11-29 r2 fix round (`3.0.0-hcr-1129b`)

Source: [reports/pkb-hcr-2026-11-29-r2.md](../../../reports/pkb-hcr-2026-11-29-r2.md), the consumer retest of build `6ac7644` on `myq-release-testing` (Windows, headed Chrome 157). Failing: HCR-13, 20, 33, 36, 43, 56. Partial: HCR-48, 72.

Integration branch `3.0.0-hcr-1129b` (off `3.0.0` at `6ac7644f4`). Each group works on its own worktree and sub-branch `3.0.0-hcr-1129b-<group>` and pushes only there. The orchestrator merges the sub-branches into `3.0.0-hcr-1129b` and then into `3.0.0`. Never `master`.

Several bugs repeat items marked Fixed in the `3.0.0-hcr-1129` round (see the scoreboard). Treat those as incomplete on the consumer path: keep the earlier work, find why the consumer path still fails, and extend the test to follow the consumer's commands.

## Rules for every group

- Every bug gets a consumer-shaped repro test (the report's commands, in the report's order) that fails before the fix and passes after it. Never weaken, skip or delete tests.
- Every item in the group is required. Nothing is optional unless it is listed under Owner decisions. A design question becomes an owner decision with the options written down; do not guess it.
- Targeted tests only during implementation. The short regression (Chrome on Windows) and the full regression are not run by the groups.
- Docs describe only the current design, rewritten in place.
- Update only your group's rows in the scoreboard section "Consumer retest 2026-11-29 r2". The orchestrator writes the release-notes lines at integration.
- `pkb-runtime.js` is shared by groups A and B. Keep edits local to the function you fix; do not reformat or move code.

## Groups and suspected root causes

Locations are where the code for each symptom lives at `6ac7644`. Each group confirms the actual cause in its design note before fixing.

### Group A: chat, history, cleanup and attribution (Grok)

| Bug | Symptom | Where | Regression risk |
|---|---|---|---|
| 1 | Chat pane after `record --popout/--popin --panel=chat` shows the oldest 10 log rows, not the session's | Chat pane hydration in `pkb-runtime.js` and the chat read it calls (`ChatLog`, `ChatCursor`); `snap --include-chat` uses the same read | Chat cursor contract (`ChatCursorTest`: `--after=0` still lists all) |
| 14 | `gc-runs --recordings --events` leaves old cards, overlay answers and chat spine rows | `WorkbenchAgentCommands.gcRuns`, the card/answer stores, and the chat spine | Deleting live data; the dry run must list exactly what is removed |
| 6 | Page events caused by H are tagged `run=helper`, so A's scoped `browser-events --follow` sees nothing; `--shared` tags an A-started DOM row `run=helper` | Acting-run tag in `pkb-runtime.js` (`set by act for the next moments`) and the event host's run filter | HCR-48/49 scoped reads (`BrowserEventsLiveTest`) |
| 12 | A just-answered question card still matches `act --query=pkb-answer` for about 1.5 s | Card result display in `pkb-runtime.js` and the `act --query` match | HCR-16 card tests |
| 15 | `ui-poll` check rows say `by=human`; `events` and the catalog say `source=human` | `UiBatch` row formatting | Golden replies; keep the old key only if a doc says why |
| 13 | `wait-for --condition=New` once returned in 62 ms right after a reload and `panel-open` | `TargetVerb` wait-for text read during a reload (layer filtering from `hcr-1129-wait-for-layer.md`) | Intermittent: the test must force the reload race, not rely on timing luck |
| 2 | Guide `input` step completion row (`step g1 s=1 how=input`) is never emitted to `ui-poll` | Guide step tracking in `pkb-runtime.js` and the `UiBatch` row path | HCR-20 click steps |
| Gap | HCR-48 scope note | `docs/PKB-HCR.md` (and the guidance copy) | Rewrite to match the bug 6 fix |

### Group B: navigation state, recorder, editor and dialogs (Grok)

| Bug | Symptom | Where | Regression risk |
|---|---|---|---|
| 3 | Labels and pins lost on `navigate` to another same-origin page and not restored on back | Same-origin replay from `hcr-1129-navigate-labels.md` (works only for the same URL) | HCR-43 same-URL case must stay green |
| 9 | `navigate` resets dock and panel position (collapsed flag kept) | Dock state under `pkb-dock` in `pkb-runtime.js` (per-origin localStorage) | Bugs 3 and 9 likely share the restore path |
| 4 | Click on the recording bar's Pause with `act --ref=s1.h185` is recorded as `And , click the "s1.h185" Button` | Recorder exclusion of Pickleball's own UI, and label fallback to the short id | `RecordedFrameStepsTest`, `NoiseRecordingTest` |
| 11 | Step editor stays open after `record --stop` and reappears on `record --popin --panel=editor`, covering page controls | Step editor (`pkb-step-editor`) lifecycle in `pkb-runtime.js` | HCR-38/39 editor tests |
| 8 | No way to answer a dialog already open under `dialogs --policy=ask` | `DialogCommands` | Owner decision only on the verb shape if no existing verb fits; the recovery itself is required |
| 16 | `act --kind=press End` replies `not applied` with no visible change | Press result check in the act path (`hcr-1129-press-enter.md`) | Enter fixes from HCR-16/20 |
| 5 | `emulate --network=offline` lets HTTP-cache hits through; auto reply omits `via` | `RouteCommands` emulate (`setOffline`, `Network.emulateNetworkConditions`) | `EmulateLiveTest`, the service-worker offline fix |
| Gaps | HCR-56 and HCR-62 catalog steps | `docs/PKB-HCR.md` (and the guidance copy) | Match the bug 5 and 8 fixes |

### Group C: desktop, client lag and slowdowns (Grok)

| Item | Symptom | Where |
|---|---|---|
| 7 | `snap --target=desktop:app=Notepad` lists neither the edit control nor the typed text | `dom-engine` desktop snapshot (`DesktopSnapshotProducer`, `WindowsUia`); `hcr-1129-desktop-notepad.md` |
| 10 | SQLite `AccessDeniedException` stack from `PickleballWorkbenchLauncher.finish` → `CrossStore.writeJournal`; standalone clients take 15.8 s wall for a 12 ms reply while `batch` clients run | `CrossStore.writeJournal`, client startup and lock waits |
| Slowdowns | `cdp`/`pw` 3.4 s standalone, first `aria-snap` 10.2 s, `start` 15 s, `live-stop --all` about 10 s, `popup-open` + `popup-close` 17 s, single-request `batch` creeping from 1 s to 3–5 s | Profile each one on Windows and record before and after times. Land only clear, safe wins; the rest go to the slowdowns note as measured findings |

### Group D: catalog and fixture gaps (Codex)

| Gap | Change |
|---|---|
| HCR-29 | `hcr run` site and M0 `manual.html` place Go from the viewport so it needs no manual repositioning |
| HCR-59, HCR-69 | `hcr run` site includes `index.html` and `loading.html` |
| `help mcp` | Documents `--tier=human` |

## Owner decisions

Filled in by the groups and the orchestrator when an item needs a design call.

- Bug 8 verb shape: the open dialog is answered with `dialogs --answer=accept|dismiss|prompt:<text>`. Alternatives: a policy change answers the open dialog too (changes the documented "next opening" rule), or a separate verb. Kept as `--answer` until Dan decides.
- Bug 5: offline now bypasses the HTTP cache on CDP, which is stricter than a real offline browser (a real one still serves fresh cache hits). Alternative: keep cache hits and change HCR-56 to run `net-cache --disable` first.
