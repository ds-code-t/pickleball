# HCR human-tier MCP tools

On the 2026-11-29 headed consumer retest of build a5ea386, the missing-feature note was: an H client over MCP cannot use `call` (control tier). That is HCR-75 (M-MC-01). H's `pkb call workbench_snap` exits 2 because `call` itself is control tier. The catalog already says a human role needs an MCP client that sends human-tier tools. The default Workbench MCP server listed every tool, including control-tier tools, and it did not advertise first-class tools for `wait`, `wait-for`, `chat-read`, `explain`, `capture`, `screenshot`, `doctor`, or `help`. `workbench_snap`, `workbench_find`, `workbench_act`, `workbench_input`, `workbench_aria_snap`, and `workbench_browser_screenshot` were already human-tier.

## Chosen behavior

`pkb help mcp` prints the human-tier flag, tool list, control-tier refusal, and configuration alternatives.

`mcp <project> --tier=human` (or `pkb_mcp_tier` / `PKB_MCP_TIER=human`; the flag wins) advertises only tools whose `VerbTiers.toolTier` is `human`. Calling a registered control-tier tool on that server is refused with `error:` and `fix:` and is not forwarded. Omitting the tier keeps the full catalog. An unknown tier is rejected. The server name stays `pickleball-workbench`.

New tools forward the same verbs the CLI already treats as human:

| Tool | Verb | Path |
|---|---|---|
| `workbench_wait` | `wait` | live page (`session` / `sessionId`) |
| `workbench_wait_for` | `wait-for` | live page |
| `workbench_chat_read` | `chat-read` | live page; `last`, `markRead` → `--mark-read` |
| `workbench_explain` | `explain` | live page |
| `workbench_capture` | `capture` | live page; `out` |
| `workbench_screenshot` | `screenshot` | live page; `out` |
| `workbench_doctor` | `doctor` | `POST /v1/verb` (`prune`, `runId`) |
| `workbench_help` | `help` | `POST /v1/verb` (optional `verb`) |

`wait` accepts `condition`, `since`, `from`, and `timeout`, matching `wait --condition=new-message --since --from`. Page tools post `op` to the start host or isolate worker. They do not post `call`.

The panel stays control tier (`panel-open`, `panel-close`, `panel-state`, `chat`, `chat-send`). H drives an open panel with `workbench_act` (`kind=type` or `click`, `query` Message or Send, `purpose=message` or `send`) and reads it with `workbench_chat_read`. `click`, `type`, and `snapshot` stay control-tier registry names. `call` stays control tier, including `call workbench_snap` while the session is human-locked.

## Compatibility

The two-argument tool catalog and `mcp <project>` with no tier are unchanged. Existing replies, flags, and tool names stay. Descriptions still end with `Tier: human.` or `Tier: control.` from `VerbTiers`. Gherkin and step annotations are unchanged. `VerbTiers` membership is unchanged, so the inventory tiers column stays equal to the registry.

## Out of scope

Control-tier panel, chat-send, form-fill, navigate, eval, and start tools are not added to the human list and are not re-tiered. A human-named wrapper that forwards a control verb is not added. Native dialogs, the OS file chooser, the popup, and the Workbench GUI stay known gaps. `doctor` and `help` still need a live worker for `POST /v1/verb`; the tool itself is on the human surface.

## Test

`HumanTierMcpTest` builds an MCP tool client with tier `human` against a fake start host. It lists only human-tier tools, invokes snap, act type (the panel composer), wait, and chat-read without `call`, and refuses `workbench_form_fill` before any forward. The unrestricted client still lists `workbench_form_fill`. `call` remains control in `HumanTierTest`.
