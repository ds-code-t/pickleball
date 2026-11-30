# hcr-1129c: r2 slowdowns

Times are MST. Consumer numbers are from the r2 report (Windows, headed Chrome 157). Local numbers are from Dan's Windows PC.

| Item | Before | After | Change | Test |
|---|---|---|---|---|
| Standalone `cdp` journal open | about 1.45 s (bare SQLite open about 330 ms) | about 1.3 s (bare open about 160 ms) | a6086727d: open SQLite on its driver instead of `DriverManager` | `JournalDriverLoadTest` (failed before), `CrossStoreTest` |
| `live-stop` (headed fixture) | about 3.0 s | about 2.4-2.5 s | 49291fd70: skip the Windows profile process query once Chrome's lockfile is gone | `LiveStopVerbTest` |
| `overlay-poll` / `ui-poll` receipt writes (`batch` creep) | one read and rewrite of the receipt file per stored click: 11 writes for 12 stored clicks | one write per poll | `OverlayReceipts.ackAll` acknowledges every id with one read and one write; `AgentControl` collects the ids first | `OverlayPollReceiptsLiveTest` (fails with the old per-click loop: 11 writes) |

The receipt rewrite grew with the session, because every poll acknowledged every stored click again. That matches the consumer's single-request `batch` creeping from about 1 s to 3-5 s. The rows, their order, and each `read_at` stamp are the same as one `ack` per id.

## STATUS

- Done: journal open, `live-stop`, receipt batching (above).
- Remaining: `start` 15 s, first `aria-snap` 10.2 s, standalone `cdp`/`pw` about 3.4 s, `popup-open` + `popup-close` 17 s. These are not yet profiled to a safe fix.
