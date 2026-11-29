# Dashboard launch follow-up

The previous timeline pass left launch identity, launch filters and totals, recorded log status, and two-finger touch zoom open. The HCR report has no separate dashboard failure row.

Touch zoom captures both contacts and uses their original midpoint as the time anchor, keeping it under the current midpoint as the fingers move. Wheel and touch use the same scale and resolution bounds. Timeline and List continue to share the selected range. Test with synthetic pointer events at both scales, including cancellation and the minimum span.

Launch work requires verifying invocation boundaries and recording multi-scenario fixtures before adopting an existing id. Launch metadata and log status must be additive and masked, and compatible with read-only exports of older stores. The other dashboard findings are outside this item.

Touch pinch landed in c474135f1. Physical touch on the exported file in Windows Chrome remains open.

StoreHistory.record is the run-log producer. It stores a canonical status when the draft supplies a known outcome. The run-state schema adds a blank default, and read-only exports also handle a database that has never upgraded. DashboardTest verifies the stored status and HTML data. The JavaScript suite verifies the palette and classes for known and unknown statuses.

Launch grouping still needs a verified invocation boundary. StoreExecution.RunLease covers the top-level PickleballEngine API when it mints an id, but leaves caller-set ids and active diagnostic ids in place. The Cucumber trace plugin records on step events and has no invocation-level lease. The lazy fallback in StoreExecution.runId writes a JVM property, so grouping by run_id alone cannot distinguish all repeated invocations. Add failing-first multi-scenario tests for native API, native suite, and Cucumber suite, including repeated invocations and caller-set run IDs. Then persist a separate per-invocation id and masked name, expose the shared launch filter and scenario aggregates, and apply the common palette to group status.
