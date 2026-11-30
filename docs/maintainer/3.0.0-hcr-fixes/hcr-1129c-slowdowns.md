# hcr-1129c: r2 slowdowns

Times are MST. Consumer numbers are from the r2 report (Windows, headed Chrome 157). Local numbers are from Dan's Windows PC.

| Item | Before | After | Change | Test |
|---|---|---|---|---|
| Standalone `cdp` journal open | about 1.45 s (bare SQLite open about 330 ms) | about 1.3 s (bare open about 160 ms) | a6086727d: open SQLite on its driver instead of `DriverManager` | `JournalDriverLoadTest` (failed before), `CrossStoreTest` |
| `live-stop` (headed fixture) | about 3.0 s | about 2.4-2.5 s | 49291fd70: skip the Windows profile process query once Chrome's lockfile is gone | `LiveStopVerbTest` |
| `overlay-poll` / `ui-poll` receipt writes (`batch` creep) | one read and rewrite of the receipt file per stored click: 11 writes for 12 stored clicks | one write per poll | `OverlayReceipts.ackAll` acknowledges every id with one read and one write; `AgentControl` collects the ids first | `OverlayPollReceiptsLiveTest` (fails with the old per-click loop: 11 writes) |
| Exit of every CLI call that made an HTTP request (`cdp`, `pw`, `aria-snap`, `popup-*`, `start`) | warm standalone `cdp`/`pw` 1,230-1,290 ms; warm `aria-snap` about 1,200 ms; a 4-request `pw` batch 1,370 ms | 750-775 ms; 770-810 ms; 910 ms | 9fe7af882: `ExitHttpClients` shuts the tracked `HttpClient`s down when the launcher ends. An open client keeps its selector thread in native `select()`, and HotSpot waits about 30 ticks for native threads at exit (about 0.5 s on Windows; a bare probe was 805 ms with the client open, 281 ms shut down) | `LauncherExitHttpTest` (failed before: a selector thread survived `main`), `ExitHttpClientsTest` |
| `Playwright.create` in each new JVM (start host on the first `cdp`/`pw`, protocol host on the first `aria-snap`) | 820-883 ms: the 100 MB driver-bundle `node.exe` is copied to a new temp folder every time | about 405 ms | 47a06893b: one copy under `~/.pickleball/cache/playwright-node`, passed as `PLAYWRIGHT_NODEJS_PATH`. First standalone `cdp` on a fresh start host 2,107 ms to about 1,230 ms | `PlaywrightNodeCacheTest` (failed before: Node ran from the temp copy) |
| `popup-open` when the host JVM cannot start | 20 s on Windows (8 s elsewhere) waiting for a `host.json` no process writes; an unquoted `host.argfile` killed the host for any path with a space | returns when the spawned host has exited | 3a91e2c9c: quoted argument file; the wait ends when no host is left | `PopupHostOpenTest` (both methods took about 20 s and failed before) |

The receipt rewrite grew with the session, because every poll acknowledged every stored click again. That matches the consumer's single-request `batch` creeping from about 1 s to 3-5 s. The rows, their order, and each `read_at` stamp are the same as one `ack` per id.

## STATUS

- Done: journal open, `live-stop`, receipt batching, CLI exit with an open HTTP client, the per-JVM Playwright Node copy, and the `popup-open` dead-host wait (above).
- Not reproduced locally: `start` 15 s, first `aria-snap` 10.2 s, `popup-open` + `popup-close` 17 s. The update below lists the measured findings and what to collect on the consumer.

### Update 2026-11-30 (`3.0.0-hcr-1129c-b`)

Local measurements: Windows 11, Java 21.0.7, headed Chrome 157, local fixture page, the full launcher on the root test classpath (about 30 KB), a fresh scratch project, and an external wall timer. They are not the consumer's MyQ numbers. Before the three wins above, this fixture measured: `start` 2.5-2.8 s, first `aria-snap` 2.8 s and later 1.2 s, standalone `cdp` 2.1 s cold and 1.2 s warm, `pw` 1.26 s, and a `batch` of `popup-open` + `popup-close` 2.25 s (open about 1.3 s, close about 0.4 s through the direct API). The consumer's 15 s, 10.2 s, 3.4 s, and 17 s did not reproduce here.

Correctness fix found while measuring (b2dde0806): `live-stop` leaves the protocol host running on the stopped Chrome. After the next `start`, `aria-snap` and every other protocol verb failed with `TargetClosedError` until `browser-events --stop`. A host whose loopback CDP port is closed is now replaced on the live `start` browser. `LiveStopVerbTest.ariaSnapAfterRestartUsesTheNewBrowser` failed before. The replacement costs one host start (first `aria-snap` after a restart about 3.0 s here).

Findings not changed (measured, not safe or not proven):

- `start`: the largest stage is the Control Engine join (`controlEngineJoinMs` 840-850 ms, a separate engine JVM). The host health wait is 1.8-1.9 s, of which host JVM preparation is about 380 ms and Chrome launch about 370 ms. Overlapping the engine JVM with Chrome launch could save most of the join, but engine selection, fallback, and cleanup need their own verification (as `start-idle-timing.md` already says). On the consumer, collect `.pickleball/logs/live-browser.log` and `consumer-cli.log` `start-timing` lines for one 15 s start before changing it.
- First `aria-snap`: the protocol host is a new JVM on the caller's classpath. Host JVM to `host started` is about 1.2 s here, then Playwright create, attach, and snapshot about 0.7 s. The Node cache removed one copy of `node.exe` from that path. Starting the protocol host during `start` would hide the rest, but adds a process to every `start`. The consumer's 10.2 s points at a larger per-JVM cost on that PC (the consumer classpath, and antivirus on the per-JVM `node.exe` copy that the cache now removes). Re-measure on the consumer first.
- `cdp`/`pw` in `batch` (about 1.5 s each on the consumer, about 0.8 s for the first in a batch here): the first one in a batch JVM loads the HTTP and TLS client classes and posts to the start host; later ones in the same batch take about 20 ms. Nothing else is fixed-cost.
- `popup-open` + `popup-close`: not reproduced (Edge or Chrome, headed, always-on-top on: about 1.3 s + 0.4 s). If the consumer's `popup-open` returned `state=closed`, the argument-file fix above is the likely cause; otherwise `closeAndWait` waits up to 10 s for Chrome to release the popup profile and starts killing holders 2 s before that bound. Capture `.pickleball/runs/<run>/agent/popup/popup.log` and the `popup-close` `exited` field on the consumer.
