# HCR-62 dialog policy ownership

The November 29 consumer retest on headed Chrome 157 returned null for `prompt:Ann` and reported the alert under `ask` dismissed within 8 ms. The earlier regression closed direct Playwright connections before the dialog opened.

Exercise the HCR order with the default transport, a live browser, and the clients that inspect it still attached. Verify the prompt result and use an explicit response after observing the alert under `ask`. Preserve the existing policy names, replies and next-opening semantics. The scope is Pickleball-managed clients and JavaScript dialogs.

The regression returned null with an independent direct CLI Playwright connection still attached. The protocol host already guarded its own Playwright connection, including the connection used by `aria-snap` and `ws-route`. The direct `pw` and `cdp` commands cache a separate connection. Register a passive context-level listener on that connection and on contexts those commands create. Explicit direct dialog actions can still answer dialogs. With no Pickleball policy, direct inspection leaves the dialog to the person or an explicit answer. External clients keep control of their own dialog handlers.

On Windows, the new default-transport test passed with the direct and protocol-host Playwright clients attached. An independent CDP connection could still accept the alert after a 300 ms hold under `ask`. Both existing dialog tests and the direct Playwright dialog test passed. Dan can rerun HCR-62 in the headed consumer with the clients still attached.
