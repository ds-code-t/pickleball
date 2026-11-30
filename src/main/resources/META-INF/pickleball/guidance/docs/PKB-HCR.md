# PKB-HCR — pickleball Human Collaboration Regression

**PKB-HCR** is the tag for the manual human-collaboration regression: 75 agent-run tests, stable ids HCR-01 through HCR-75.

After a successful `export-guidance`, load `.pickleball/AGENT-GUIDE.md` first, then the full catalog at `.pickleball/PKB-HCR.md`. The results template is `.pickleball/PKB-HCR-scoreboard.md`. Inside the published jar those files are `META-INF/pickleball/guidance/PKB-HCR.md` and `META-INF/pickleball/guidance/PKB-HCR-scoreboard.md`.

Invoke with `Run PKB-HCR` (the whole catalog), `Run PKB-HCR HCR-12` (one test), or `Run PKB-HCR paired only`. The whole catalog runs only when the project owner explicitly asks.

From the consumer project, run `pkb hcr run` to create the M0 fixtures, a scoreboard skeleton and both notes files in a fresh `.pickleball/hcr/run-*/` directory. Follow the printed S0 commands for the local server and headed session. If `python` on PATH is a Windows Store alias, use the full path to your installed Python executable for the server command. Open the run's `PKB-HCR.md` for paths to its fixtures. See `pkb help hcr`.

For a batch client, run `help batch` to check command coverage before submitting rows. The finite `aria-snap` (HCR-07), `drop` (HCR-42), `emulate` (HCR-56), and `page-history` (HCR-59) calls can each be sent as a JSON argument array.

For HCR-16, target the text question field with `--query=pkb-answer`. Press Enter in that field or click `--query=Send --purpose=card-send` to submit. An answered card keeps the result line for about 1.5 seconds and no longer matches that field or Send button.

For session-local UI polling, take the overlay baseline with `ui-poll` at the start of the session and continue with its cursor. An explicit zero cursor can replay older retained events.

For HCR-27, click a checklist item by name and check its state with `snap --include=placements`. For HCR-60, check that clearing local storage removes the page note and preserves the Pickleball dock key.

For HCR-48, the first `browser-events --follow` observes later page activity for that run. The scoped rows and the `--shared` row for a kind that run subscribed to use the same `run`. Use `--shared` for the combined view or for activity an earlier run already captured. For HCR-49 and HCR-53, read with the same run that started capture.

For HCR-38 and HCR-39, close the live session before running `pkb gc-runs --recordings --events` to clear stale recorder data, collaboration events, session cards, overlay answers, and chat logs. `chat --follow` starts at now; `chat --follow --after=0` replays the stored channel. The chat pane and `snap --include=chat` show this session's newest messages. The generated site includes `index.html` for HCR-59 and `loading.html` for HCR-69. The loading page provides the `mid` frame on `#frames` and the open shadow root on `#shadow`. HCR-47 and HCR-72 run without a project `URL.*` key.

For HCR-75, run `pkb help mcp` for the human-tier server usage and tool list.
