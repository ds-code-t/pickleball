# HCR-46 — wait-for searches application text

On November 29, the consumer ran `wait-for --condition=New` with the Chat panel open. The composer placeholder “Shift+Enter for a new line” satisfied the case-insensitive match in 30 ms, before the application added its row.

Exclude Pickleball-owned subtrees from browser page text conditions using the injected UI markers. Preserve case-insensitive matching for bare text, exact matching for `text=`, and the existing CLI flags and replies. `act --condition`, explicit ref waits and collaboration conditions such as `new-message` and `new-control` retain their existing scope.

Exercise the live CLI on Windows Chrome with the real composer open. First assert a timeout with the placeholder present and the page probe absent. Then add the text asynchronously to the page and verify the wait succeeds.
