# HCR-13, HCR-38 and HCR-39 recorder state

On the November 29 consumer retest, moving Chat opened the recorder with 191 historical steps. Stop still painted a Paused bar, and capture replayed old clicks.

A recording owns events from its start boundary and session. Pop commands preserve the current draft and panel placement. Stop keeps the finished draft available and removes the recording bar. Implicit capture uses the current or just-stopped recording. Explicit event-file imports remain available.

Rotate the shared event journal at 16 MiB, retaining one previous segment, and add gc-runs --recordings --events after the live host closes. Cleanup is project-local. Saved routines, run payloads and browser profiles are outside the recorder cleanup scope.

Test the CLI pop, editor, capture and cleanup sequence with historical rows, plus rotation and live panel state after stop. Run focused Windows recorder and launcher tests.
