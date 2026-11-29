# HCR-14 per-run browser event streams

The 2026-11-29 retest changed shared attribution and default read scope. See [browser event run attribution](hcr-1129-event-run-tagging.md) for the current design.

The consumer started Chrome as helper. A second caller started event capture as agent, but its rows and performance data appeared under helper. The earlier fix forwarded caller identity, corrected the default download directory, and reported when perf fell back to the host spill.

Keep one protocol backend subscription. A run can request the browser event kinds it wants to capture. Asynchronous browser events are observations of a shared browser, so each subscribed run receives a copy tagged with its run ID. A command-produced measurement such as a vitals sample belongs to its caller. Read and follow select the caller when a run ID is supplied, and an unscoped read or explicit shared view keeps the combined stream. The host sequence remains the cursor across views. The shared view keeps one row per event, even when multiple runs receive a copy. Unclaimed observations stay in the shared view and use the host run tag. The shared spill is under `.pickleball/proto/` and `perf --report --shared` reads it. Each run has its existing daily spill filename with independent rotation. Keep the legacy report fallback for old hosts and keep the project collaboration push channel and browser-wide controls outside this change.

Test two caller run IDs on one Windows Chrome protocol host. Verify per-run tags, event filtering, separate spills and reports, and the combined read. Rerun the existing browser events, perf, caller identity, and legacy report checks. Headed follow-up uses HCR-44 and HCR-65.
