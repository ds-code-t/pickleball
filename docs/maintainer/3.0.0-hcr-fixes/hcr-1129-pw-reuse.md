# Reuse the live Playwright connection

The 2026-11-29 consumer retest measured about seven seconds for each standalone `cdp` or `pw` command. Each launcher JVM made its own Playwright attachment to the same browser.

Use the existing authenticated live-browser host to execute both verbs for its browser. Keep a Playwright attachment in that host, serialize calls into it, and dispose of it with the host. Inspect the browser connection before a warm call and replace a dead attachment before sending the command. Preserve deadlines, replies, endpoint selection, and call-scoped Playwright state. Explicit targets outside the live browser continue to use the direct route. Startup of standalone clients and browser startup are outside this change.

The host checks the existing human lock and uses the caller's working directory for file arguments. An invocation that leaves routes, an unfinished trace, or a retained context disposes of its attachment so that state cannot carry over. A timed-out verb is canceled and its attachment discarded without replaying the verb.

Exercise separate CLI processes against one headless Windows Chrome session. Count actual `connectOverCDP` calls, record elapsed times, and repeat after `live-stop` and restart. Run the existing timeout and Playwright/CDP tests.

The initial Windows fixture recorded 1,512 ms for `cdp` and 1,506 ms for the following `pw` call, with two attachments. The first passing run recorded 2,448 ms cold and 1,170 ms warm, with one attachment before stop and one after restart. These timings include CLI process startup and describe this local fixture. Attachment count is the regression assertion.
