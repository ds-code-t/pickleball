# HCR-26 covered visibility

The consumer found a covered button reported as visible and interactive by snap and find while explain reported it as invisible.

Use the existing explain center hit-test to report the same browser visibility in all three verbs. Keep the matched row and its ID, enabled flag, and interactive classification. A covered row reports visible=false and includes coveredBy so callers can distinguish a cover from hidden layout. Keep covered matches in the human view, as before, so agents can see why an existing control is unavailable. Reuse the same check on each read so the state clears when the obstruction moves or is removed.

This covers live browser rows. Desktop and offline snapshots, click dispatch, and cross-document or pixel-level occlusion are outside this change. A failed live hit-test keeps layout visibility. The probe uses the element center within its own document and honors pointer hit-testing.

Test the live CLI against a fixture with a positioned overlay. Verify snap and find agree with explain, then remove the cover and verify the same control becomes visible again. Run the nearby visibility, formatting, and action tests on Windows. The headed consumer check is to repeat snap, find, and explain while a button is covered.
