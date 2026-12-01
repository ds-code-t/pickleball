# Dashboard

`dashboard` writes one static HTML file from the embedded store. It does not start a server and it does not create a second database.

Each run row can carry `git_commit` and `feature_path`. The commit is recorded when that run is written. It is not copied onto older runs. An older row with a blank commit stays blank. A feature path is taken from the scenario key when the run is written. Later scenarios in the same run are appended.

`dashboard` only reads the store. It does not add columns, fill commits, or change rows. A database from before those columns still renders. The columns are added when the store itself opens or writes a run.

**Timeline** opens in Live mode and advances its time window every 15 seconds while the page is visible. The default **Recent runs** scale covers the last hour and extends left as needed to include up to the most recent 20 retained runs. Change that count beside the scale selector. The logarithmic axis gives recent time more room and compresses older history. Select **Linear** for an evenly spaced axis and a fixed one-hour Live window. Live follows the clock of the browser over the exported snapshot. Export again to include new Store records.

- Drag the timeline or press Left and Right while it has focus to pan. Wheel over the chart to zoom around the pointer, or use +/? to zoom around the center. Home and End jump to the oldest and newest edges. Panning, zooming, or rewinding pauses Live. Use **Live** to resume.
- Shift-drag or enable **Select range** and drag to brush a range. The shaded selection and the local **From** and **To** inputs show the same range. Edit either date/time input to set that boundary, or use **Rewind** to keep history through a recorded timestamp. **Clear** opens the full exported range and clears the other filters.
- Switch between **Timeline** and **List** without resetting filters. Both use the same range, status, feature, entity or case, and text filters. **Event types** controls which runs, steps, errors and exceptions, logs and artifacts, and entity and case marks appear in both views. The height and scale controls keep their settings while the page remains open.
- Spread or bring together two fingers on the timeline to zoom around their midpoint. Pinch and wheel zoom use the same time scales and minimum span.
- A finished run appears as a status glyph with a duration tail. A running run or a run with no valid finish appears as a point at its start. The page includes a run when its interval touches the selected range, and includes timestamped evidence when that timestamp falls within the range. Click the run glyph or tail, or use Up and Down on the chart, to open run details. The status legend pairs a color with a symbol and label. History log rows with a recorded Passed, Failed, Running, or Skipped status use the timeline palette. Older rows and rows recorded without a known status use the neutral Recorded style.

A launch is one invocation, such as a Store or Workbench run, an engine call, or a Maven or Gradle test task. A launch can contain several run IDs. Pickleball allocates an ID per invocation and passes it to participating workers and forks. Set JVM properties `pkb_launch_id` and `pkb_launch_name`, or environment variables `PKB_LAUNCH_ID` and `PKB_LAUNCH_NAME`, to supply an ID or display name. Use the same ID for all children of a custom test launcher. Pickleball uses the selected tags or name filter as the label when available, and masks secret-shaped or unsafe labels before recording them.

Choose a **Launch** in either view or click a launch heading to filter to it. List groups run links under their launch, and Timeline shows a time-scaled lane for each launch above the run and evidence marks. Each heading shows matching scenario executions, pass/fail/skip counts, and the elapsed span from the earliest start to the latest recorded end. Overlapping executions contribute to the same elapsed span. Failed takes precedence over Running, then Passed, then Skipped. The headings and lanes use the shared status palette. History without launch metadata appears under **Ungrouped**.

The result count shows matching runs. Text searches notes, scenario names and keys, feature paths, and timestamped evidence in the selected range. Click an entity, case, or common error to fill the corresponding filter. Run details show elapsed time, evidence, and links grouped under Features, Data, Artifacts, and Commit when available. The List and supporting panels render only the rows near the scroll position. The chart renders marks that intersect its viewport. The script and styles are embedded in the export.

Case ids are entities whose type is `Case`. The case type is the `type` or `caseType` field on that entity. Otherwise it is `unspecified`.

Open it from the Workbench Tracking tab (HTML dashboard) or from the CLI. The Workbench button writes the page off the UI thread and opens it in the desktop browser when one is available. The Tracking timeline, query, and Explorer actions stay.

The Tracking button shows progress while exporting and opening the file. If the desktop browser is unavailable or fails to open, the status keeps the generated path for manual opening.

```text
dashboard --project=<dir> [--out=<file>] [--from=<iso>] [--to=<iso>] [--status=<status>] [--feature=<path>] [--run=<id>] [--entity=<Type#id>] [--text=<words>]
```

The default file is `.pickleball/dashboard/index.html`. Feature, data, and artifact links are written relative to the page's folder, so they open from the file. A commit link is present only when the store already recorded a GitHub repository. Secret values are not on the page.

Dashboard polish adds the recorded start and elapsed time to run details. Duration is unavailable when either timestamp is missing or invalid. Use the arrow keys, Home, and End inside an interactive list. The filter bar scrolls with the page in narrow or short windows to leave room for results. Selecting an entity or case matches its full ID. Dashboard and report exports encode literal filename characters such as `#` and `%` in local links, including when the export is in a nested folder.

Run details group tracked steps by scenario execution. A failure marker or an artifact's **Show step** button opens the recorded step, with its status, elapsed time when available, linked artifacts, and entity filters. Imported screenshots with only a run association appear under Artifacts. Run logs show the 50 newest retained entries for the selected run, with message previews up to 500 characters and recorded entity links. Exception signature, scope, and severity appear on the run when recorded.

A step that ran [Playwright Test](playwright.md#playwright-test) shows its nested run history under it: tests, attempts, `test.step` and hooks (and `expect` and `pw:api` leaves of a verbose run), each with its status, error (up to 500 characters), and linked attachments, up to 1,000 rows per step. The run's artifacts link its traces, its runner log, and the run's own copy of the Playwright HTML report. Nested rows are history, not an editor.

Feature links include root-level `.spec.ts` and `.spec.js` test scripts. Report HTML export reads legacy Store files without initializing or upgrading them.

Timeline markers are ordered by instant. Equivalent timestamp spellings share a rewind position. The Data group includes source files for entities linked by step usage or through a run log. The entity filter compares types without case and matches IDs exactly.

`dashboard query` prints one JSON object and does not write the HTML file or the store. Filters are `--from`, `--to`, `--status`, `--feature`, `--run`, `--entity`, `--text`, and `--element`. `--element` is a hint matched against step text, scenario keys, artifact paths, entity ids, and log lines. `--limit` defaults to 20 and stops at 100. The object has `op` `query`, `count`, `total`, and `runs`. Each run has `name`, `ref`, `status`, `startedAt`, `finishedAt`, `feature`, `scenarios`, `artifacts`, `data`, and a short `summary`. MCP `workbench_dashboard_query` forwards the same command. It is not `history-query` and it is not `store query`.

Query replies put the newest matches first and use descending run ID to break ties. `total` counts all matches, and `--limit=0` returns only that count. Text also matches stored scenario keys and feature paths. The HTML export keeps up to 2,000 of the newest matching runs. CLI export and query time filters include runs whose start falls within the bounds. The page's interactive range uses interval overlap within that exported snapshot. A date alone means midnight UTC.

```text
dashboard query [--project=<dir>] [--from=<iso>] [--to=<iso>] [--status=<status>] [--feature=<path>] [--run=<id>] [--entity=<Type#id>] [--text=<words>] [--element=<hint>] [--limit=<n>]
```

`dashboard xref` links one element to that history. Pass `--id`, `--selector`, or `--role` and `--name`. When more than one hint is set, every hint must match. The JSON lists the runs, scenario paths, log excerpts, screenshot paths, and other runs whose time overlaps. A blank finish is a point at the start. Two points overlap only when the timestamps are equal. A point overlaps a range when the start is at or before the point and the point is at or before the end. The object always includes `summary`, `overlay`, and `chat`. Pass `overlay` to the overlay verb, or send `chat` in chat. `--window` writes one HTML file (`.pickleball/dashboard/xref.html` unless `--out` is set) and does not open a browser. The file has no network and no script. The store is not written. MCP `workbench_dashboard_xref` forwards the same command.

```text
dashboard xref [--project=<dir>] [--id=<id>] [--selector=<selector>] [--role=<role>] [--name=<name>] [--limit=<n>] [--window] [--out=<file>]
```

`dashboard overlap` groups runs whose times overlap and lists the failure text shared by at least two runs in a group. A blank finish is a point at the start. Two points overlap only when the timestamps are equal. A point overlaps a range when the start is at or before the point and the point is at or before the end. `--from` and `--to` keep runs whose interval meets that window. A failure line is a failed step, or a log line on a failed run. The store is not written. MCP `workbench_dashboard_overlap` forwards the same command. For an intermittent failure, run `dashboard overlap` first, then `dashboard xref` for the element on the page.

Overlap and xref compare the instants recorded in ISO timestamps. Equivalent offsets and fractional spellings match at inclusive boundaries. Overlap considers all retained runs and returns groups in start order.

Xref searches all retained runs and returns the newest matches first. Screenshot paths are preserved exactly in JSON and linked from the optional HTML window.

Overlap compares complete failure lines before shortening the displayed excerpts.

```text
dashboard overlap [--project=<dir>] [--from=<iso>] [--to=<iso>] [--limit=<n>]
```

Deferred: central hosting, Java source views, and case opened or closed events.
