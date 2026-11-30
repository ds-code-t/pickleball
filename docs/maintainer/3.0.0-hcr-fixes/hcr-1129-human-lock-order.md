# HCR-03 human lock precedence

On the 2026-11-29 consumer retest of build `a5ea386`, a locked helper ran `input --actions=@element.json` and got exit 1 with `unsupported: input on chrome/bidi`. The CLI checked the lock without passing the action chain to it.

Pass the same action chain the protocol route reads to the existing CLI lock check before forwarding input. A locked call with an element origin exits 2 with `not human input` on every transport. Unlocked calls and accepted owner overrides still reach the existing transport checks. Override logging, browser capabilities, and Gherkin are outside this change.

Extend `InputLiveTest` with the file-backed HCR command against Chrome. Request BiDi on a CDP-only fixture to reproduce the consumer error. Check the unlocked and owner-override responses alongside the locked response. Run the related tier, scroll, logging and collaboration tests. Dan can rerun the element-origin step of HCR-03 in headed Chrome.

Before the fix, the new test reproduced exit 1 with `unsupported: input on chrome/bidi`. The broader check also found that the existing tier registry test fails because the CLI inventory lists `live-start` and `live-stop` without tier entries. Those files match build `a5ea386`.
