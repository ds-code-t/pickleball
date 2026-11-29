# Dashboard

`dashboard` writes one static HTML file from the embedded store. It does not start a server and it does not create a second database.

Each run row can carry `git_commit` and `feature_path`. The commit is recorded when that run is written. It is not copied onto older runs. An older row with a blank commit stays blank. A feature path is taken from the scenario key when the run is written. Later scenarios in the same run are appended.

`dashboard` only reads the store. It does not add columns, fill commits, or change rows. A database from before those columns still renders. The columns are added when the store itself opens or writes a run.

The page is a rewindable timeline. Markers are colored: run, scenario, case, entity, and error. Filters cover status, feature, entity or case, text, and a rewind range. Clear resets them. The filter bar stays at the top while the lists scroll. A count says how many runs are showing. The text box matches the note, the scenario name, scenario keys, feature paths, and marker text, including a failed step. Clicking a business entity or a case id fills the entity filter. Clicking a common error fills the text filter. Panels list business entities, case ids, common errors, and case types. A run detail shows the status, the passed and failed counts, and the commit when one was stored. Links are grouped under Features, Data, Artifacts, and Commit, and an empty group is omitted. Long lists are drawn in a scrolling window. The page is one file, readable at a typical desktop width, and the columns stack on a narrow window. The script is in the page. Nothing is downloaded at runtime.

Case ids are entities whose type is `Case`. The case type is the `type` or `caseType` field on that entity. Otherwise it is `unspecified`.

Open it from the Workbench Tracking tab (HTML dashboard) or from the CLI. The Workbench button writes the page off the UI thread and opens it in the desktop browser when one is available. The Tracking timeline, query, and Explorer actions stay.

The Tracking button shows progress while exporting and opening the file. If the desktop browser is unavailable or fails to open, the status keeps the generated path for manual opening.

```text
dashboard --project=<dir> [--out=<file>] [--from=<iso>] [--to=<iso>] [--status=<status>] [--feature=<path>] [--run=<id>] [--entity=<Type#id>] [--text=<words>]
```

The default file is `.pickleball/dashboard/index.html`. Feature, data, and artifact links are written relative to the page's folder, so they open from the file. A commit link is present only when the store already recorded a GitHub repository. Secret values are not on the page.

Dashboard polish adds the recorded start and elapsed time to run details. Duration is unavailable when either timestamp is missing or invalid. Use the arrow keys, Home, and End inside an interactive list. The filter bar scrolls with the page in narrow or short windows to leave room for results. Selecting an entity or case matches its full ID. Dashboard and report exports encode literal filename characters such as `#` and `%` in local links, including when the export is in a nested folder.

Run details group tracked steps by scenario execution. A failure marker or an artifact's **Show step** button opens the recorded step, with its status, elapsed time when available, linked artifacts, and entity filters. Imported screenshots with only a run association appear under Artifacts. Run logs show the 50 newest retained entries for the selected run, with message previews up to 500 characters and recorded entity links. Exception signature, scope, and severity appear on the run when recorded.

Feature links include root-level `.spec.ts` and `.spec.js` test scripts. Report HTML export reads legacy Store files without initializing or upgrading them.

Timeline markers are ordered by instant. Equivalent timestamp spellings share a rewind position. The Data group includes source files for entities linked by step usage or through a run log. The entity filter compares types without case and matches IDs exactly.

`dashboard query` prints one JSON object and does not write the HTML file or the store. Filters are `--from`, `--to`, `--status`, `--feature`, `--run`, `--entity`, `--text`, and `--element`. `--element` is a hint matched against step text, scenario keys, artifact paths, entity ids, and log lines. `--limit` defaults to 20 and stops at 100. The object has `op` `query`, `count`, `total`, and `runs`. Each run has `name`, `ref`, `status`, `startedAt`, `finishedAt`, `feature`, `scenarios`, `artifacts`, `data`, and a short `summary`. MCP `workbench_dashboard_query` forwards the same command. It is not `history-query` and it is not `store query`.

Query replies put the newest matches first and use descending run ID to break ties. `total` counts all matches, and `--limit=0` returns only that count. Text also matches stored scenario keys and feature paths. The HTML export keeps up to 2,000 of the newest matching runs. HTML and query time filters include runs whose start falls within the bounds. A date alone means midnight UTC.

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
