# Collaborative recording

Record a person and an agent working on the same page, or on a desktop window, and turn that interaction into parameterized dynamic steps.

## Record shape

The editor rebuilds from the current recording boundary and session. A new live browser host starts with a clean recorder draft. Stop removes the recording bar and keeps the finished draft available for review and capture. Capture reads the current or just-stopped recording and can also import an explicit `--events` file.

Each gesture is one JSON object on `.pickleball/agent-events.jsonl` and on `.pickleball/recordings/stream.jsonl`.

| Field | Meaning |
|---|---|
| `event` | Always `interaction`, so `events --follow --type=interaction` matches it. |
| `type`, `kind` | `click`, `input`, `change`, `select`, `key`, `hover`, `drag`, `focus`, or `check`. |
| `source` | `human`, `agent`, or `system`. |
| `id`, `ref` | DOM id, placement id, or short ref when the agent used one. |
| `role`, `name`, `text`, `target` | Accessible role and label. |
| `value`, `oldValue` | Typed or selected value. A password or `sensitive` row stores `filled`, not the secret. |
| `frame` | `top`, a frame id, or `desktop`. |
| `bounds` | `x,y,width,height` when the page reported a box. |
| `window` | Desktop window title when the gesture was not in the browser. |
| `sessionId`, `at`, `eid` | Session, timestamp, and the page event id. |

The page runtime (`pkb-runtime.js`, version `3.0.0-editor`) pushes these through `pkbSurface`. Clicks and checklist ticks are pushed while a person uses the page. Input (debounced), select, change, and Enter/Tab/Escape are pushed only while recording is on (`window.__pkbRecord`). Hover and focus are not recorded unless noise mode is on (`window.__pkbRecordNoise`). Drag is sensed while record mode is on. Pickleball's own UI is never an interaction: the panel, step editor, recording bar, dock, callouts, placements, checklist, pins, and question cards. Those nodes carry `data-pkb-meta="true"` and a `data-pkb-purpose` token (`panel`, `guide`, `placement`, `editor`, `callout`, `recorder`, `layer`, or `toolbar-handle`). An assigned id starts with `pkb-`. The recording filter skips `[data-pkb-meta="true"]` the same way it skips `[data-pkb-agent]`, `[data-pkb-layer]`, and `[data-pkb-record]`. An agent `act --ref=<short id>` on one of those controls is not a step, including Pause, the dock, the panel, and the editor. A short id such as `s1.h185`, and a `ref:` value, is never the quoted step label. When the act is on a page control, the step uses that control's accessible name. A page control that has no accessible name is still recorded, with the role only (`click the Button`). A page mark (`data-pkb-seen`, a highlight, or a guide step) does not make that control own UI. A checklist tick still reaches the agent as `type=check`, not as a script step. Consecutive `input` and `change` events on the same field become one step, using the latest value. Agent `act` and `form-fill` are recorded too, including `used:desktop`.

A person click, type, or other gesture inside a content iframe is recorded as that inner element. The `frame` field is the iframe id, name, or title (`top` on the main document, `desktop` for a desktop verb). The generated step names that frame, for example `in the "billing" IFrame, click the "Pay" Tab`, instead of a hover on the iframe host. The role is kept (`--inject --role=tab` stays a Tab, not a Button). The step name is the accessible name, visible text, or label, not the current field value. `form-fill` is one step for every field. A non-ASCII label stays in the step and in the parameter name. Same-origin frames are wired from the top document. An out-of-process frame is armed through the existing CDP frame list when that session can create a `pkb-surface` world there. Agent `act` inside a frame is unchanged.

`events --follow --type=interaction` tails the same file and exits on the first match. It does not need a Workbench session.

## Verbs

```
record --start [--session=<id>]
record --stop
record --status
record --pause
record --resume
record --script
record --editor
record --edit --index=0 --text=click the "Save" Button
record --move --from=2 --to=0
record --nest --index=1
record --outdent --index=1
record --add --index=1 --text=press "Escape"
record --delete --index=2
record --popout --panel=editor
record --popin --panel=editor
record --popout --panel=chat
record --popin --panel=chat
record --inject --kind=click --query=Approve --role=button
record --rename --from=accountNumber --to=acct
record --literal=note
record --context --text=in the "Billing" Section
record --reject --index=2
record --accept --index=2
record --save --name=checkout
record --load --name=checkout
record --list
record --export --name=checkout --format=feature --out=checkout.feature
record --run --name=checkout --param=acct=42 --param=accountType=Basic
```

`--script` prints dynamic steps. A typed account number in the "Account Number" textbox becomes:

```gherkin
Then , enter "<accountNumber>" in the "Account Number" Textbox
```

A multi-select `Premium|Plus` becomes two `select` phrases. An empty value stays a parameter with an empty example. A value that contains a quote stays in the parameter example; the step text keeps `<name>`. `--literal` puts that example in the step and exits 2 when the parameter name is unknown. `--rename` changes that exact parameter name, not a later `name2`. `--context` is a `#` comment above the steps, not text inside a step. `record --run` replays the concrete steps with `act` when a browser page is already open. With no page it still writes the replay files, says `parameters applied`, and the `fix` is `execute-steps --file=` that steps file. A person interaction is also appended to `.pickleball/recordings/stream.jsonl`.

Repeated input on the same control keeps the last value. Focus is not a step. A drag needs a drop target (`dragAndDrop the "From" Button the "To" Button`).

## Save, export, replay

Routines are JSON files under `.pickleball/recordings/routines/<name>.json`. They survive a new process. `--export --format=feature` writes a Scenario Outline whose steps are dynamic steps and whose Examples row is the recorded values. `--run --param=name=value` substitutes those placeholders, writes `.pickleball/recordings/replay/<name>.feature`, and writes `execute-step` rows in `<name>.steps.json`. Replay uses the same dynamic-step path as any other feature. `<name>` is an Examples or mapping placeholder, not a new syntax.

The in-page bar (`window.__pkbUi.record`) shows the script while recording. A quoted value in that script, and in each editor row, is a `.pkb-value` chip. The row text still contains the quotes. The title is the word Recording or Paused. The buttons are Pause or Resume, Keep step, and Drop step. Keep step and Drop step still push the actions `accept` and `reject`. Pause, Resume, Keep step, and Drop step use the same `sending` then `delivered` feedback as the panel. Those buttons push `type:record` onto the event stream. The bar sits above the Steps pill.

## Step editor

`record --start` opens a floating step editor (`data-pkb-editor`, `window.__pkbUi.editor`). `record --stop` closes that editor and its popped-out window, and a later arm of the stopped script does not open it again. A paused recording keeps the editor. It lists each generated step with a short id (`s1`, or `m1` for a step you added). The panel matches the chat panel: drag the header to move it, drag an edge or corner to resize, and collapse it to a Steps pill docked at the bottom-left. Closing it leaves that pill, and the pill reopens the editor. The agent panel tabs are Chat, Guide, and Recorder. Closing that panel leaves a pill at the bottom-right that reopens it. Light, dark, and reduced motion follow `panel.css`.

The list stays live. A new human or agent interaction appends. A desktop `act` (`surface=desktop`) is the same kind of row.

Editing writes the routine back. Indexes are 0-based.

| Action | Command | Page |
|---|---|---|
| Rewrite | `record --edit --index=<n> --text=<phrase>` | Click the text, type, Enter or blur |
| Reorder | `record --move --from=<n> --to=<n>` | Drag the handle. Alt+Up / Alt+Down |
| Nest | `record --nest --index=<n>` | Nest button, Tab, or drop on the right half of a row |
| Outdent | `record --outdent --index=<n>` | Outdent button or Shift+Tab |
| Add | `record --add [--index=<n>] [--text=<phrase>]` | Add step, or Ctrl+Enter / Cmd+Enter |
| Delete | `record --delete --index=<n>` | Delete button, or Ctrl+Backspace / Cmd+Backspace |

A phrase without a leading comma gets one, so it stays a dynamic step. Nesting is a leading colon, the same shape as [nested steps](nested-steps.md):

```gherkin
Then , click the "Open" Button:
: And , click the "Save" Button
```

A deleted generated step does not come back. An edited phrase stays even if the live value would have changed. `record --save` stores `steps` and `depths`. `record --load` puts that list back in the editor. `record --export` and `record --run` keep the colons. The next `record --start` clears the draft so the new session starts empty.

The page pushes the same actions as `type:record` events (`edit`, `move`, `nest`, `outdent`, `add`, `delete`). The next `record` command absorbs them into `.pickleball/recordings/state.json`. Buttons use `sending`, then `delivered` when the push channel takes the event.

## Pop out and pop in

`record --popout --panel=editor` and `record --popout --panel=chat` mark that panel as its own browser window while a recording is active (`recording` or `paused`). `record --popin --panel=editor|chat` puts it back on the page. The editor keeps the position and size it had. The chat window shows this session's newest messages. Pop in and pop out keep a `read` mark and a message that is still `sending`, and the pane scrolls to the newest line. After `record --stop`, `record --popin --panel=editor` and `record --popout --panel=editor` report `no active recording`, leave the panel map unchanged, and do not show the editor. Chat pop-out and pop-in stay available.

The page opens a named window (`pkb-step-editor` or `pkb-chat-panel`) and syncs it with `postMessage`. Pop in is on that window and on the pill left on the page. If the original page is refreshed or navigated, the runtime looks for the named window and reattaches. If the window is already gone, it closes the blank leftover and shows the panel on the page again.

MCP: `workbench_record_editor`, `workbench_record_edit` (`action` is `edit`, `move`, `nest`, `outdent`, `add`, or `delete`), and `workbench_record_pop` (`action` is `popout` or `popin`, `panel` is `editor` or `chat`).

## MCP

`workbench_record_start`, `workbench_record_stop`, `workbench_record_status`, `workbench_record_script`, `workbench_record_save`, `workbench_record_load`, `workbench_record_list`, `workbench_record_export`, `workbench_record_inject`, `workbench_record_refine`, `workbench_record_editor`, `workbench_record_edit`, and `workbench_record_pop` call the same `record` verb. `workbench_agent_command` with `op: record` does too.

## Desktop

A desktop `act` while recording stores `source:agent`, `surface:desktop`, and `window`. The generated phrase is the same dynamic step (`click the "Save" Button`). The window stays on the interaction row. There is no OS-wide hook; the agent records the desktop verb it just ran, and a fixture or live tree is the target.

## Consumer example

`maven-consumer-project/src/test/resources/features/recorded-collaboration.feature` is the shape `record --export --format=feature` writes. It navigates to `URL.dynamicSteps` (`configs/URL.yaml` → `http://127.0.0.1:8765/dynamic-steps.html`), enters a name, selects a color, clicks Submit, and checks the displayed text. The local page is `maven-consumer-project/src/test/resources/site/dynamic-steps.html` (First Name, Favorite Color, Submit, and the live Name and Favorite Color lines). The same page is the dynamic-steps playground. The Examples rows are the recorded values (`Ava`/`Green`, `Mia`/`Blue`). The feature comment is the editor contract: `record --editor`, `--edit`, `--move`, `--nest`, `--add`, `--delete`, `--popout --panel=editor|chat`, and `--popin`. Use that file. Do not add a second feature for the same path. Replay still goes through `record --run --param=name=value`, which writes `.pickleball/recordings/replay/<name>.feature`.

## Clean up recorder state and events

Close the live session, then run `pkb gc-runs --recordings --events`. Add `--dry-run` to list every path first; it deletes nothing. The recording flag clears the draft state and interaction stream. The events flag clears `.pickleball/agent-events.jsonl` and its rotated segment, the session card store, overlay answers and receipts, and chat logs (the active `.jsonl` and rolled siblings). Cursor files and lock files stay. Use both for a clean recorder, capture, and chat. Saved routines, run payloads, browser profiles, and exported files remain available. Deleting only `.pickleball/recordings` leaves the shared event journal, cards, and chat logs behind.

The active journal rotates on append at 16 MiB and keeps one previous segment as `agent-events.jsonl.1`. Poll cursors continue across rotation. Save evidence you need beyond the two retained segments.
