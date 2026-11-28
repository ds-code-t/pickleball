# HCR item 13 — Shared short element IDs

H found Go as s1.h7 and A found the same button as s2.h3. A could not reliably wait for H's click using the handed-off ID, and a typo could wait until timeout.

Allocate the existing sN.hN IDs per live target, using the CDP page socket for a browser and the attached desktop session for a desktop. A caller can pass the ID to another run attached to the same host. Keep the existing short ID syntax, in-memory expansions, full refs and stale-element checks. A host restart still requires a fresh lookup. Human-mode permissions and leases remain per caller.

Reject unknown short IDs before entering wait-any and before act tries to interpret one as a locator. Register the exact DOM node with the page runtime during the wait. The runtime pushes the click to the shared project event stream, and the wait also accepts existing exact ID and full-ref events. This change covers shared targets within one host lifetime.

Add a two-run CLI regression on one Windows Chrome session. H finds Go, A waits on that ID, H clicks, and A acts using H's ID. Check that both finds return the same ID and that unknown IDs fail clearly. Keep the earlier warning assertions for the legacy registry API and update the CLI assertion because a known ID now works across run IDs without a warning. Use actual registered refs in the synthetic wait tests.
