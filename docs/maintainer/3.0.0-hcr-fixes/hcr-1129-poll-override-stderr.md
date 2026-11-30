# Card polling, override audit, and journal stderr

The 2026-11-29 Windows consumer retest found that a card poll included a Go click, one owner override generated two audit rows, and the SQLite native loader printed a cleanup stack while another client was running.

Scope card replies by exact event ID while preserving answer recovery and overlay cursor advancement. Unfiltered polls retain their existing chat and host-event delivery. Keep the CLI authorization check and let the dispatcher audit accepted overrides on that path. The CLI audits commands it handles directly.

Filter the Windows SQLite loader diagnostic for deleting an inaccessible or in-use JDBC DLL when CrossStore starts with Logback or JUL. Other driver messages still pass through those loggers. A failed journal write still reports its error and fix, and explicit cross-store commands still return failures. Flags, the envelope and the audit row format stay compatible. This change leaves SQLite's native extraction, page error attribution and the Gherkin suite outside its scope.

The targeted regressions use a live CLI card with a seeded Go click, a forwarded owner override, and a fresh journal client with an undeletable SQLite DLL fixture. The headed follow-up is HCR-18, HCR-02 and HCR-49 with concurrent CLI clients.
