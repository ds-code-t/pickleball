# HCR-44 and HCR-48 page-event attribution

The 2026-11-29 r2 consumer retest tagged console and error rows `run=helper`. A's `browser-events --follow --kinds=console` without `--start` printed nothing, and only `--shared` showed them. An A-started DOM row was `run=agent` in the scoped read and `run=helper` in `--shared`.

A DOM watch, network capture, or logpoint records that one kind on the caller's stream. A later scoped read treated a non-empty kind set as finished capture settings and did not add the kinds the read asked for, so console rows stayed on the host run. The combined view then used the host run whenever the caller was not an explicit `--start` capture.

A scoped read or follow on a run that has not called `--start` now subscribes that run to the kinds it names, or to every kind when it names none. An explicit `--start` keeps its kinds. The combined row uses the run that named the kind, so a DOM watch and a console follow agree with `--shared`. A broad `--start` does not replace that named subscription. With no named subscription, the first explicit capture still supplies the combined tag, then the only observing run, then the host run. Command-produced rows keep their caller.

`browser-events --start --kinds=` and a later passive read keep the existing capture. `--shared` remains the combined view and the place to read activity captured earlier by another run.

Tests: `EventAttributionTest` (the DOM-then-console sequence failed on `run=helper` before the fix) and `BrowserEventsLiveTest`. Dan's headed check: with the helper session up, A runs `browser-events --start --dom --selector=#rows`, H clicks Add row, and both A's scoped DOM read and `--shared` say `run` for A's run. A then runs `browser-events --follow --kinds=console` while H clicks Log. The follow prints the console row with A's run, and `--shared` uses that same run.
