# HCR-51 and HCR-41 consumer retest

The November 29 Windows consumer retest reported that `pw run --steps=@file` treated the drive colon as illegal and that its documented nested flags were ignored. It also reported an act targeting error from `upload --selector=#files` without a protocol.

Strip the file marker before constructing the path. Accept per-step flags in a nested object and continue accepting flat keys, with explicit flat keys taking precedence. Apply the same flag lookup to step execution and timeout calculation. Preserve bare paths and project-relative file resolution.

Keep the two upload forms. A selector-only target requires `--via=playwright|bidi|cdp` and a file. The CLI reports the missing protocol and shows how to supply it. Query/ref uploads and file chooser handling retain their existing dispatch.

Test actual Windows absolute paths through the CLI, both step shapes against Chrome, and the selector-only upload errors before browser dispatch. Check help against the supported forms. Browser transport, Gherkin and its step definitions are outside this change.
