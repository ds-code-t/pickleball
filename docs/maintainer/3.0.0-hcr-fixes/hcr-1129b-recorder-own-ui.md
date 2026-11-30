# HCR-1129b recorder own UI and short-id labels

Consumer symptom (bug 4, HCR-36): while recording, H's `act --kind=click --ref=s1.h185` on the recording bar's Pause button became `And , click the "s1.h185" Button`. The recorder's own control was a step, and the short id was the label.

## Root cause

Person clicks on tagged chrome are dropped in `pkb-runtime.js` (`ours`). Agent `act` is recorded later by `RecordControl.noteAgent`. That path used `--query`, then `--name`, then `--ref` as the step name. `act --ref=s1.h185` has no query, so the short id was quoted. A blank role becomes Button. `StepGenerator.ownRow` only dropped rows already marked `own` or `meta`, or ids starting with `pkb-` or `ask-`. It did not look at `data-pkb-purpose`, and it did not reject a short id.

## Fix

An act whose target is pickleball chrome is not an interaction. Chrome is `data-pkb-meta=true`, `data-pkb-record`, `data-pkb-layer`, `data-pkb-agent`, `data-pkb-editor`, `data-pkb-panel`, a `pkb-` id, a `pkb-` tag, or any `data-pkb-purpose` token (`recorder`, `panel`, `editor`, `toolbar-handle`, and the rest). `act --purpose=` is the same exclusion. The act reply sets `own: true` and copies `purpose` onto `element` when the node is chrome. A page mark (`data-pkb-seen`, a highlight, a guide step, `data-pkb-handle`) does not make the control chrome.

A short id (`s1.h185`) or a `ref:` value is never a step label. A page control acted by ref uses the accessible name on `element`. With no accessible name the step names the role only (`click the Button`).

## Compatibility

Page clicks, iframe clicks, and `act --query=<accessible name>` stay the same. `record --inject` still records the phrase the caller wrote, except a short id in that phrase is not quoted. Hover and focus stay out unless noise mode is on.

## Tests

`RecordedFrameStepsTest.pauseRefIsNotAStepAndAShortIdIsNotALabel` follows `act --ref=s1.h185` on Pause, then a page button by ref (`Go`), then a nameless button by ref, plus panel, editor, and dock rows. Before the fix the script was `click the "s1.h185" Button` and the chrome labels. `HcrRoundFourTest.recordingChromeIsOwnAndAPageMarkIsNot` checks the chrome walk. Closest existing classes: `RecordedFrameStepsTest`, `CollaborativeRecordingTest`, `ScriptQualityTest`, `NoiseRecordingTest.scriptDropsOwnUiHoverAndFocusAndMergesOneField`, `ElementRecordTest`.

## Headed check for Dan

HCR-36. Start recording, click Go, then `act --kind=click --ref=<short id of Pause>`. `record --script` has the Go click and does not quote the Pause id or say Pause. A page control acted by short id is quoted by its accessible name.
