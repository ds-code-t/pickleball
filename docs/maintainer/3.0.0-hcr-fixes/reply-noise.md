# HCR reply noise

The consumer reported that a three-row find took roughly 1 KB, with recent cards, cursor summaries, state, timing, duplicate document versions, and errors echoed to stderr with a full usage page.

Add an opt-in `--compact` presentation for CLI agent-envelope replies. Keep the default schema and stderr behavior for existing clients. Compact output keeps items, the continuation token, the elapsed time in ms, and one error with a short recovery hint. Explicit help remains available.

Browser eval should report the JavaScript exception without its stack trace. Explicit downloads directories resolve against the invoking CLI working directory before the request crosses into the browser host. The default download directory stays with the calling run. Desktop launch already resolves explicit executable paths from the invoking process directory and falls back to PATH for bare program names.

Keep browser-events ordering and field projection semantics for a separate compatibility change. Store size and eval expression file input are outside this item.

Verify compact and default replies against a desktop fixture, a failing compact reply with empty stderr, a thrown exception in headless Chrome, and a download directory supplied relative to the caller. No manual headed check is needed for reply formatting.

Compact formatting happens at the CLI output boundary after the existing reply budget is applied. Protocol-only commands, pre-dispatch errors, and direct MCP replies use their existing output paths. The legacy stderr echo remains on default agent replies for compatibility. Compact clients can combine the flag with an explicit line or JSON format.
