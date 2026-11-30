# Human-tier MCP launcher help

The r2 consumer retest found that `pkb help mcp` only printed the generic command name. WorkbenchCliHelp had no dedicated MCP entry, though the server already supported the human tier.

The help entry describes how to select the human tier, lists its tools, and explains that the server refuses control-tier calls. It records the full-catalog default and the configuration alternatives. The server and its tier rules retain their behavior.

The real launcher test first failed on the missing usage text. The documented-help golden covers the complete topic. The existing HumanTierMcpTest checks tool listing and refusal.

For the consumer check, run `pkb help mcp`, then connect an MCP client using `mcp <project> --tier=human`. Confirm that `tools/list` includes `workbench_snap` and a direct call to `workbench_form_fill` is refused. A headed browser is only needed to exercise live page tools in HCR-75.
