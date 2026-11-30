CONTEXT
You are working in a git worktree of github.com/ds-code-t/pickleball at C:\Users\Admin\IdeaProjects\pkb-hcr-1129b-d, branch 3.0.0-hcr-1129b-d (created from origin/3.0.0-hcr-1129b). YOUR BRANCH = 3.0.0-hcr-1129b-d. You are GROUP D of the 2026-11-29 r2 HCR fix round. This is a small group: catalog/fixture gaps. Be economical with usage: read only what you need beyond the required reading.

YOUR ITEMS (all required; from the "Catalog and guidance gaps" section of reports/pkb-hcr-2026-11-29-r2.md), in this order:
1. `hcr run` creates a site without `index.html` and `loading.html`, which HCR-59 and HCR-69 use. Make `pkb hcr run` (HcrCli) create both, matching what the PKB-HCR catalog steps for HCR-59 and HCR-69 expect. Test: extend the existing hcr run test (find it via HcrCli / hcr-1129-hcr-run.md) to assert both files exist with the content those steps need.
2. HCR-29 still needs Go repositioned by hand: the M0 `manual.html` and the `hcr run` fixture don't place Go from the viewport. Place Go relative to the viewport (per the HCR-29 catalog step) so no manual repositioning is needed. Test the generated markup/CSS.
3. `help mcp` does not mention `--tier=human`. Document `mcp --tier=human` (human-tier tool list, control-tier tools refused) in `help mcp` (WorkbenchCliHelp) and keep docs consistent (see docs/maintainer/3.0.0-hcr-fixes/hcr-1129-mcp-human-tier.md). Update the CLI help golden test if one exists (the golden must change to the new text; that is not weakening).
Do NOT edit the HCR-48, HCR-56 or HCR-62 catalog steps (groups A and B own them).

Design note: docs/maintainer/3.0.0-hcr-fixes/hcr-1129b-hcr-run-gaps.md.
