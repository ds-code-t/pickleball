# Checklist, storage, find bounds and wait mode

The November 29 headed Chrome retest found two matches for checklist item Three, missing checklist checked state in a placements snap, loss of the dock key after clearing local storage, zero find bounds, and a pushed wait labeled as polling.

Prefer a checklist checkbox over its own wrapping label in name queries. Preserve ambiguity between distinct controls and keep checklist checked state in placement projections. Measure missing find geometry with the same live box probe as act. Report push mode when the mutation watch is installed and poll mode on the existing fallback.

Bulk local and session storage clearing preserves the reserved `pkb-*` and `pkb_*` namespaces. An explicit `--include-pkb` restores full clearing for these stores. Other storage kinds, storage state files, and Gherkin are outside this change.

Exercise the live CLI paths for checklist query and checked state, storage clear, find versus act geometry, and a new control added during a wait. Verify HCR-27, HCR-60, HCR-03 and HCR-45 in headed Chrome.

Checklist positioning is outside this item. The `PlacementNowTest.pinsAndChecklistStackAndCheckOnlyTheChosenRow` assertion that the checklist starts below the second pin failed from `d0eb0ecc3` until `3.0.0-win-live-fixes`, which makes default cards prefer their own column (see [unanchored cards](unanchored-cards.md)).
