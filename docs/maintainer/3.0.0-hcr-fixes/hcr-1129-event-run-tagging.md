# HCR-48, 49, 53 and 65 browser event run attribution

The Windows consumer retest on 2026-11-29 saw console, error, network and dialog rows appear under helper or other after those runs read the page. Scoped reads and performance reports missed page activity. Status showed the protocol host's starter even when an agent started capture.

Keep the single backend subscription and the bounded rings and spills. The first matching explicit capture supplies the shared row's run tag. Unclaimed page observations use the host run. A scoped reader receives a copy of future page observations from its first read without changing shared attribution. Command-produced rows keep their explicit owner. Status identifies the requested run or the first explicit capture and exposes the original protocol host run separately. Network capture arms the caller's stream before requests are made. Default reads and reports select the calling run. The explicit shared view, cursor, and older-host report fallback remain supported.

Extend the Windows Chrome tests with two passive readers, an agent-owned capture, scoped console follow, errors and network reads, dialog observation, status and a scoped report with finished requests. Keep Gherkin, browser actions, backend selection and the collaboration event journal outside this change. Dan's headed check covers HCR-48, 49, 53 and 65.
