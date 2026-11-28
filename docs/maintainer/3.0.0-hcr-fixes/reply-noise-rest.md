# HCR reply noise follow-up

The consumer needed the newest events and a predictable JSON projection. An explicit positive limit on a browser-event read selects the newest matching rows in chronological order. The default read and streaming follow retain oldest-first cursor traversal.

Projection uses comma-separated row keys and preserves the command's default format unless an explicit format is requested. Unknown keys produce an error. The browser-event cursor uses the original sequence even when the projection omits it.

The old projection unit test allowed an assignment token to bypass validation. Projection now rejects that token along with other unknown keys. Form-fill still accepts its separate `id=value` input syntax, covered by `FormFillKindTest`.

Verify against a live Chrome stream with three events and a limit of two. Check projection and unknown names on browser events, find and snap. Check that a limited follow delivers the first unread event and that the cursor still works with a projected row. The earlier compact reply behavior has its own regression tests.

## Store growth on Windows

Measured the Maven consumer's SQLite databases with one data-collection scenario and two distinct tracked run IDs. The first run used a newly rebuilt jar and the second reused that jar. Each row below uses the closed run's database state.

| Point | Main DB bytes | Main free pages (4 KiB) | Change log rows | Run-state DB bytes | Scenario / step / snapshot-entity rows |
|---|---:|---:|---:|---:|---:|
| Before | 2,088,960 | 1 | 240 | 118,784 | 0 / 0 / 0 |
| After run 1 | 2,437,120 | 1 | 628 | 1,265,664 | 1 / 46 / 4,161 |
| After run 2, same jar and sources | 2,637,824 | 1 | 774 | 2,408,448 | 2 / 92 / 8,322 |

Main retained 77 files with 325,315 bytes of raw file content, 57 feature documents, 487 scenarios, 3,559 steps, 71 definitions, and 978 scenario tags. It had zero live deltas or head rows. A new jar rehydrated source rows and logged the replacements. The same-jar run added 146 change rows, all identical before and after, with 165,930 characters of repeated JSON across both columns. Of those rows, 78 came from file updates and 68 came from definition updates. Execution and snapshot growth was in the separate run-state database.

Hydration now skips writes that would reapply the same enabled flag or the same translated pattern and parameter types. The Store regression repeats a hydrate and verifies the change count stays flat, then edits the feature and verifies that the real change still appears. This works on existing databases without a schema migration. Repeating the consumer measurement with the fix left the main database at 2,867,200 bytes and 1,075 change rows across the same-jar repeat.

The normal age-based retention remains available. The sample had only 4 KiB of free pages, so page compaction alone would leave almost all of the measured footprint. The HCR consumer's 135 MB database was unavailable in this worktree. Confirm the proportions there before choosing a reclamation policy for existing rows.
