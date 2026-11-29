# HCR-72 Windows Notepad

The 2026-11-29 consumer retest found that the Windows 11 Notepad editor appeared as a matching document but could not be typed into. Close reported success while Notepad was still running. Named attach required a fixture.

Use the native desktop action selector for the explicitly requested editor and retain ambiguity and visibility checks. Treat a Windows name without a fixture as live attach. Close the selected Notepad window gracefully and verify process exit before reporting success. If a prompt or another window keeps the process alive, return closed false and keep the session available for retry. Preserve fixture replay, explicit live attach and other application session semantics.

Exercise the CLI on Windows 11 with a real Notepad window, both document locators, named attach, and close through a persisted session id. Browser actions, other platform backends and Gherkin are outside this change.
