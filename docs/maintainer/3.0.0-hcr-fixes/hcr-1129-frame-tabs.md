# Frame IDs and tab state

The November 29 Windows Chrome retest found that a listed frame ID failed on entry, the human snapshot missed iframe controls, and the tabs list omitted newly opened pages and selection state. The panel snapshot also omitted the selected state of its ARIA tabs.

Use the same live target for frame listing and entry, with the listed CDP ID as an accepted selector alongside existing frame names. A human snap can walk all frames by default or scope to a listed ID with `--frame=<id>`. The HCR-69 catalog selects the shipped `loading.html#frames` fixture and uses `#shadow` for its shadow check.

List Chromium pages from the same inventory as `context-list`. Keep the tab row shape and existing switch and close commands. The selected browser tab identifies the page targeted by protocol commands. Expose the panel tab's own ARIA selection in snap rows. Context lifecycle and Gherkin are outside this change.

Reproduce through live CLI list, enter, eval and human snap, through tab creation and activation, and through the panel's human snap. Keep the existing frame-name and tab-activation checks.
