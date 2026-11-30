# HCR 2026-11-29 slowdowns

The headed MyQ consumer reported 9.5–23.7 s for `live-stop --all`, 9.6 s for the first `aria-snap`, and 11 s for `start`. Across 246 standalone calls, the median client start was 2.87 s. One `wait-any` measured 27.8 s wall for 10.5 s of work while batch clients ran.

## Windows browser teardown

The Chrome teardown path runs Windows `taskkill /T` for the root and each captured child, then repeats that list after the root exits. Each subprocess is awaited serially, including calls for already-exited targets. Keep the captured handles and check liveness immediately before launching each helper. Keep project-scoped profile discovery for reparented browsers. The CLI flags, replies, and ownership checks stay compatible.

Measure repeated cleanup on an exited Windows process and measure a fresh headed fixture's standalone `start`, first and second `aria-snap`, and `live-stop --all`. Verify Chrome and the host are gone after the stop. Run targeted lifecycle, ARIA, and wait tests.

## Measurements

Windows, Java 21.0.7, installed Chrome, and a local HTML fixture. The standalone samples use the full launcher from a fresh scratch project and include client startup and exit. These are single before/after fixture samples. The report used the MyQ application and consumer classpath.

| Wall time | Before | After |
| --- | ---: | ---: |
| `live-stop --all` | 6,494 ms | 2,819 ms |
| 24 cleanup calls on an exited process | 10,191 ms | 501 ms |
| `start` | 3,508 ms | 3,392 ms |
| First `aria-snap` | 2,844 ms | 3,316 ms |
| Second `aria-snap` | 1,193 ms | 1,231 ms |

The first teardown benchmark failed on the baseline at 10,191 ms. The final regression uses JDK process-start events to assert zero `taskkill` launches during the timed region so machine load cannot cause a false failure. The headed fixture asserts that both the recorded Chrome and start host exit. Its first baseline run captured all timings and passed those exit assertions, then failed temporary-directory cleanup because `aria-snap` had started a separate protocol host. The final fixture closes that protocol host after measuring and verifying the stop.

## Remaining investigation

- Standalone launch still has one JVM per invocation. The prior [batch client](batch-client.md) and expanded verb coverage address repeated startup on eligible calls. A lighter general launcher needs a separate compatibility review of project parsing, pinning and controller fallback.
- `aria-snap` starts the protocol host and attaches Playwright on cold use, then captures current accessibility and redaction data from the live page. The fixture shows a cold gap but does not reproduce 9.6 seconds. Separate protocol-host boot, Playwright attach, and snapshot/redaction timing on MyQ before changing startup. Reusing an attachment across the protocol host and start host would also need coverage of dialog ownership and ARIA-ref continuity. The landed [`cdp` and `pw` reuse](hcr-1129-pw-reuse.md) is separate.
- The fixture starts in about 3.4 seconds. The health loop polls every 100 ms after checking for a live-host record, and a health request has a 2-second timeout. The observed fixture does not isolate a multi-second readiness overshoot. Use the existing [start-stage timings](start-idle-timing.md) on MyQ to determine whether host readiness, browser startup or application load accounts for the 11-second sample.
- The existing wait tests cover delivery and timeout. They do not establish where the reported exit lag occurred. Repeat the standalone `wait-any` with the original batch load and compare the timestamp of the reply and client-timing line with child-process exit and wrapper exit. That separates request handling, JVM shutdown, and the consumer wrapper before changing the exit path.
