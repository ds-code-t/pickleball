# PKB-HCR — pickleball Human Collaboration Regression

**PKB-HCR** is the tag for the manual human-collaboration regression: 75 agent-run tests, stable ids HCR-01 through HCR-75.

After a successful `export-guidance`, load `.pickleball/AGENT-GUIDE.md` first, then the full catalog at `.pickleball/PKB-HCR.md`. The results template is `.pickleball/PKB-HCR-scoreboard.md`. Inside the published jar those files are `META-INF/pickleball/guidance/PKB-HCR.md` and `META-INF/pickleball/guidance/PKB-HCR-scoreboard.md`.

Invoke with `Run PKB-HCR` (the whole catalog), `Run PKB-HCR HCR-12` (one test), or `Run PKB-HCR paired only`. The whole catalog runs only when the project owner explicitly asks.

For a batch client, run `help batch` to check command coverage before submitting rows. The finite `aria-snap` (HCR-07), `drop` (HCR-42), `emulate` (HCR-56), and `page-history` (HCR-59) calls can each be sent as a JSON argument array.

For HCR-16, target the text question field with `--query=pkb-answer`. Press Enter in that field or click `--query=Send --purpose=card-send` to submit.

For HCR-27, click a checklist item by name and check its state with `snap --include=placements`. For HCR-60, check that clearing local storage removes the page note and preserves the Pickleball dock key.

For HCR-48, HCR-49 and HCR-53, use the same run ID for capture and reads. Scoped browser-event reads return that run's observations from the time it started capturing. Use `--shared` for the combined view across runs or to inspect prior observations from another run.
