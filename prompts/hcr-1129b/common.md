STANDING RULES (verbatim, follow strictly):
- Never commit, push or merge to master.
- No tags, releases, Maven publishing or force-push.
- Never weaken, skip or delete tests.
- Keep Gherkin syntax. Step annotations stay single string literals.
- Never run ./gradlew --stop (or gradlew.bat --stop).
- No git reset --hard. Do not use --no-verify. Do not change git config or hooks.
- Fetch and rebase before every push (onto origin/<YOUR BRANCH> only), and push after every change.
- No secrets in cleartext.
- Do not touch files outside this worktree (the normal Gradle cache is fine). Do not touch other worktrees under C:\Users\Admin\IdeaProjects, and do not touch IntelliJ or its java/codex/grok processes.
- Targeted tests only. NEVER run the full regression or the short regression, and never plain `gradlew test` or `gradlew testLive` without --tests. (Two tiers exist: full regression = everything, only when Dan asks; short regression = Chrome on Windows, only at the end of all work. Neither is your job.) If a set of targeted tests fails, batch the fixes and rerun those targeted tests together.
- Windows only (this is Dan's Windows PC, Chrome). Do not run Linux/macOS-only tests.
- Do not run publish tasks yourself (the existing build wiring's publishToMavenLocal dependency during tests is fine).
- Docs describe only the current design, rewritten in place (no "previously" history in user docs).
- Every item assigned to you is REQUIRED. Do not stop early, do not mark anything optional or deferred. Stop only on an honest blocker. If an item is really a design decision for the owner, write it in the roadmap's "Owner decisions" section with the options and your recommendation, implement nothing speculative for it, and continue with the rest.

PARALLELISM
Three or four agents work at the same time in separate worktrees on sibling branches 3.0.0-hcr-1129b-a, -b, -c, -d. Push ONLY to your own branch. Never push to 3.0.0-hcr-1129b, 3.0.0, or master. Do not merge or rebase onto other groups' branches. src/main/resources/tools/dscode/browser/surface/pkb-runtime.js is shared by groups A and B: keep edits local to the functions you fix; do not reformat, rename or move code. In docs/maintainer/3.0.0-hcr-fixes/scoreboard.md edit only your own group's table in the section "Consumer retest 2026-11-29 r2". Do NOT edit docs/release-notes.md (the orchestrator does it). Regenerated guidance/index files will be regenerated again at integration; still run the regeneration scripts so your validators pass.

ENVIRONMENT
- Shell is Windows PowerShell. Unit/contract classes: .\gradlew.bat "-Ppkb.test.forks=16" :test --tests <Class>. Live/browser classes: .\gradlew.bat :testLive --tests <Class> (keep -Ppkb.test.liveForks at its default 1 unless AGENTS.md says a class is safe); dom-engine: .\gradlew.bat :dom-engine:test --tests <Class>. Forks are 16 (not 50-80) because four agents share this 24-core PC. If a new test is not safe to run in parallel (fixed ports, shared folders, shared browser), put it in the serial/live group as AGENTS.md describes instead of weakening it.
- python on PATH is a Microsoft Store stub; use C:\Python313\python.exe.
- If git over HTTPS fails with an SSL certificate error, add -c http.sslBackend=schannel to that git command.
- AGENTS.md is about 120 KB and is auto-loaded only up to 32 KB. Read the WHOLE file with Get-Content (in chunks) before changing code.

READ FIRST, in order: AGENTS.md (whole); docs/maintainer/3.0.0-hcr-fixes/hcr-1129b-roadmap.md (this round's plan; your group's section); docs/maintainer/3.0.0-hcr-fixes/scoreboard.md (especially "Consumer retest 2026-11-29 (branch 3.0.0-hcr-1129, build a5ea386)", which marked several of your bugs Fixed although the consumer retest still fails them); the hcr-1129-*.md design notes named in your section; the consumer report reports/pkb-hcr-2026-11-29-r2.md (source of truth for this round); and docs/dynamic-control-api.md / docs/PKB-HCR.md sections relevant to your items. Branch docs win over anything else.

METHOD (per item, in the order listed for your group)
1. Start with `git status` and `git log --oneline -5`. If the tree has uncommitted changes they are from an earlier attempt at YOUR group: inspect them and continue from them; never discard them.
2. Find the real root cause in code. For bugs that an earlier round marked Fixed, find why the consumer path still fails (different entry point, different page, popout/popin, standalone client vs batch, reload, etc.); keep the earlier work.
3. Write a consumer-shaped repro test that follows the report's commands in the report's order and FAILS before the fix for the right reason. Run it and see it fail.
4. Fix. Rerun the new test plus the existing tests closest to the changed code (targeted only) until green. Never weaken an existing test; if one truly encodes old behavior the design changes, explain why in the design note and keep the assertion meaningful.
5. Write or update one design note per root cause: docs/maintainer/3.0.0-hcr-fixes/hcr-1129b-<slug>.md (consumer symptom, root cause, fix, compatibility, tests, headed check for Dan). Update user/agent docs (docs/dynamic-control-api.md, docs/PKB-HCR.md, guidance, catalog, CLI help) where agent-visible behavior changed, then run the regeneration scripts the validators expect.
6. Run the validators from the repo root and do not push if any fails after you tried to fix it:
   C:\Python313\python.exe scripts/sync_consumer_guidance.py --check
   C:\Python313\python.exe scripts/refresh_agent_index.py --check
   C:\Python313\python.exe scripts/verify_agent_contract.py
7. Update your group's scoreboard rows (status Fixed / Partly fixed / Owner decision, commit SHA, tests with pass counts, headed check for Dan).
8. Commit: git -c user.name=ds-code-t -c user.email=dscode80@proton.me commit -m "hcr-1129b(<group>): <summary>" . Then git fetch origin; if origin/<YOUR BRANCH> exists, git rebase origin/<YOUR BRANCH>; then git push origin HEAD:refs/heads/<YOUR BRANCH> . A pre-push hook allows only your branch, fast-forward only. Push after EVERY fixed item (one or more commits per item), not only at the end.
9. If you run low on turns, land a COHERENT PARTIAL: commit and push what is green, record exactly what is left in the design note and scoreboard. Never leave uncommitted work at the end. Never commit failing tests.
10. Final message (plain text): per item: STATUS (fixed / partial / owner decision / blocked), commit SHAs, tests added, exact targeted test classes run with pass/fail counts, validators result, what is left, and the headed check Dan should run.
