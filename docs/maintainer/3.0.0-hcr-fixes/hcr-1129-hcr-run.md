# HCR setup helper

The 2026-11-29 consumer report lists `hcr run` under Missing features. Agents had to reconstruct S0, copy M0 fixture snippets and start a fresh scoreboard by hand.

Add `pkb hcr run [--project=<dir>]` to the consumer launcher. Each invocation prepares a fresh directory under `.pickleball/hcr/` with the catalog's M0 files, the exported scoreboard template and both notes files. Print the remaining S0 commands, including serving the local fixtures and starting headed Chrome. The helper leaves browser startup, the human lock, optional consumer fixtures and the regression itself to the documented roles. Existing launchers and manual setup remain supported. The helper needs no secrets and invokes no Git, Maven or browser processes.

Exercise the real launcher in a temporary project. Verify the S0/M0 output, fixtures, scoreboard rows, independent runs and help discovery. Run the existing help and inventory checks. Dan can use the printed commands for the headed handoff.
