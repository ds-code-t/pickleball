CONTEXT
You are working in a git worktree of github.com/ds-code-t/pickleball at C:\Users\Admin\IdeaProjects\pkb-hcr-1129b-c, branch 3.0.0-hcr-1129b-c (created from origin/3.0.0-hcr-1129b). YOUR BRANCH = 3.0.0-hcr-1129b-c. You are GROUP C of the 2026-11-29 r2 HCR fix round. You own the desktop engine, client startup/journal and performance.

YOUR ITEMS (all required; bug numbers are from reports/pkb-hcr-2026-11-29-r2.md; details in the roadmap's Group C table), in this order:
1. Bug 7 (HCR-72): desktop `type` (reply names "Text editor") and `close` work, but H's `snap --target=desktop:app=Notepad` lists neither the edit control nor the typed text. Make the desktop snap of the current Windows 11 Notepad (AppX, RichEdit/Document control) list the edit control and its text (subject to the existing redaction rules). Real Notepad is on this PC; a live Windows test that opens Notepad, types, snaps and closes it is expected (see hcr-1129-desktop-notepad.md and LiveDesktopTest).
2. Bug 10 (HCR-17): (a) a client printed a SQLite AccessDeniedException stack trace from PickleballWorkbenchLauncher.finish -> CrossStore.writeJournal while other clients ran; the journal write must tolerate a locked/denied file (retry briefly or drop the journal row with one short stderr line under a debug toggle, never a stack trace, never a changed exit code). (b) Standalone clients took 15.8 s wall time for a 12 ms reply, and 29.5 s for a 9.6 s wait, while `batch` clients ran. Measure client wall time with and without a concurrent `batch` client, find where the time goes (lock waits, journal, JVM startup, store open), and fix it if the fix is clear and safe.
3. Slowdowns (profile all; land only clear, safe wins; record before/after wall times on this PC in docs/maintainer/3.0.0-hcr-fixes/hcr-1129b-slowdowns.md and the scoreboard):
   - `cdp` / `pw` about 3.4 s standalone and about 1.5 s each in `batch` (other verbs about 150 ms).
   - first `aria-snap` 10.2 s.
   - `start` 15 s.
   - `live-stop --all` about 10 s (the last round cut teardown 6.5 s -> 2.8 s on the box test; see hcr-1129-slowdowns.md).
   - `popup-open` + `popup-close` 17 s in one batch.
   - single-request `batch` rising from about 1 s early in the session to 3-5 s later in the same session (look for growing logs/journals/history scans per request).
   Measure with a real headed or headless Chrome session on this PC through the CLI the way the consumer does (start, then the verbs, then live-stop), at least 3 runs each, median. Add a regression test where a fix has a testable mechanism (e.g. the per-request cost no longer scales with history size); do not add flaky timing asserts.

Design-note slugs suggestion: hcr-1129b-desktop-notepad-snap, hcr-1129b-client-journal, hcr-1129b-slowdowns.
