# HCR item (a) — batch client

The Windows consumer run saw a median 2.66 s wall time per CLI call against 20–150 ms on the server. Client start accounted for about 25 of the 37 minutes spent on 613 calls.

Add `pkb batch [--file=<path>]` to the client and launcher. Each UTF-8 input line is a JSON array containing one verb and its arguments. Read stdin by default and flush one NDJSON envelope after each request, so an agent can choose the next request based on the previous reply. Reuse the thin client's existing per-command controller request and the controller's existing verb handler. Accept controller-routed agent verbs and `controller-ping`. Start the project controller separately. Preserve existing envelopes and place plain output in an envelope when needed. Continue after an individual failure and return the first nonzero exit code at EOF.

The feature is additive. Existing one-shot calls, the controller wire protocol, and MCP retain their contracts. Controller lifecycle, launcher-only commands, and live streaming output stay outside batch.

The first-call idle spike and the 23 s browser `start` are left open. The reported idle sample spent only 59 ms on the server, and the browser-start sample does not isolate a stage. Neither report identifies a separate targeted fix.

Test with a real loopback controller. Compare batch and standalone envelopes apart from timing, feed a long batch to one client process, verify replies before stdin closes, and cover file input and recovery after a failed row.
