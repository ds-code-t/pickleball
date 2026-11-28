# HCR item (j) — start and idle timing

The consumer saw `panel-open` take 19.6 seconds after 15 minutes idle while its reply reported 59 ms. Browser `start` took 23 seconds without a stage breakdown. The existing one-JVM `batch` client addresses repeated JVM startup.

## Design

Measure the CLI/controller exchange and browser startup at the boundaries where each process owns the work. With `PKB_CLIENT_TIMING=1`, the client reports JVM age, controller lookup and connect, socket round-trip, time since the previous request, dispatch, and verb duration. It also reports how long a newly spawned controller takes to listen. The launcher and detached host record browser startup stages in their existing logs. The dynamic control guide defines the stage boundaries and which fields overlap. The client still emits the same stdout and batch envelopes. The change adds metadata to the controller's socket reply and preserves its existing fields.

The focused tests use the real loopback controller after a pause and verify that the CLI's first post-idle reply is still usable. A live start/stop test checks that Chrome reaches the requested page and that both logs have timing evidence. The compatibility checks cover the controller lifecycle, legacy timing fields, and the initial blank page. The browser startup and panel measurements use the CLI on Windows against a local HTML fixture with a fresh controller per start, and an external timer around each one-shot invocation.

## Windows measurements

DESKTOP-TUUEDJG, Windows, 2026-11-28, Java 21.0.7 and system Chrome. The one-shot `panel-open --target=page` calls used `PickleballWorkbenchLauncher` on the resolved test runtime classpath. These runs used a scratch project in the worktree. The HCR consumer project and its application URL were outside this run.

| Stage (ms) | Headless, thin client | Headed, thin client | Headed, full launcher |
|---|---:|---:|---:|
| Controller spawn wall | 623 | 559 | 609 |
| Controller ready after spawn | — | — | 444 |
| Start wall | 2,621 | 2,720 | 2,679 |
| Client JVM age at request connect | 120 | 115 | 400 |
| Handle lookup and port probe | 13 | 13 | 9 |
| Request socket connect | 0 | 0 | 0 |
| Controller round-trip | 2,455 | 2,553 | 2,232 |
| Controller dispatch | 11 | 11 | 11 |
| Controller verb | 2,442 | 2,541 | 2,220 |
| Prepare | 50 | 50 | 50 |
| Spawn host | 14 | 14 | 15 |
| Wait for host health | 2,168 | 2,265 | 1,947 |
| Publish session and prepare reply | 54 | 51 | 51 |
| Host JVM and preparation | 395 | 377 | 393 |
| Chrome launch and initial CDP | 365 | 545 | 363 |
| First page | 1,226 | 1,186 | 1,034 |
| Preload and navigate | — | — | 21 |
| Control Engine startup and CDP join | — | — | 977 |
| Surface readiness and install | — | — | 7 |

The first two starts used the initial instrumentation. The third used the detailed first-page fields. Control Engine startup and CDP join took 968–977 ms in the three instrumented headed runs with the existing navigation. To test one small optimization, a temporary host build used Chrome's initial blank document directly, skipping an explicit navigation to it. In three alternating headed pairs through the full launcher, baseline wall times were 2,679 / 2,804 / 2,878 ms, and trial times were 2,921 / 2,886 / 3,113 ms. Browser launch stages varied from 363 to 541 ms with the baseline and from 528 to 738 ms with the trial. The trial showed no savings in these samples. It was left out of the patch.

### First call after idle

A fresh `panel-open --target=page` ran against the same headless Chrome and controller after a 15-minute pause without controller requests. The next call followed immediately. All three replies succeeded.

| Stage (ms) | Before idle | First after idle | Next call |
|---|---:|---:|---:|
| Wall | 487 | 382 | 369 |
| Client JVM age at request connect | 281 | 274 | 267 |
| Handle lookup and port probe | 11 | 10 | 10 |
| Request socket connect | 1 | 0 | 0 |
| Controller idle gap | 326 | 900,342 | 349 |
| Controller round-trip | 142 | 23 | 19 |
| Controller dispatch | 0 | 0 | 0 |
| Controller verb | 141 | 22 | 18 |
| Existing reply `ms` | 135 | 21 | 17 |

## Remaining investigation

The reported 23-second start did not recur in headed or headless Chrome on the local fixture. The largest repeatable stage was the first-page Control Engine startup and CDP join. Any change to reuse or overlap engine startup needs separate verification of engine selection and fallback, live page readiness, and subprocess cleanup. Capture the same timing stages on the HCR application and classpath if the 23-second start returns before attributing it to that join.

The first call after idle completed in 382 ms wall and 22 ms in the controller. One measured idle interval does not explain the HCR 19.6-second observation. Repeat on the original consumer application and launcher command with the same external wall timer. A recurrence with a short controller round-trip points to client or wrapper startup or teardown. A long round-trip can be compared with dispatch and verb times to locate the delay.
