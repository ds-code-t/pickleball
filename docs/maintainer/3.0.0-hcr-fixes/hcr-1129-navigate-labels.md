# HCR-43 navigate restores labels and pins

The 2026-11-29 headed Chrome retest of build a5ea386 found that the live navigate command dropped labels and pins while the panel, dock and chat survived.

Build on the HCR-22 page snapshot and reuse its placement replay after explicit navigation within the same origin. Keep the label's target locator and retry when its destination anchor is missing. Preserve expiration and the existing navigation flags and reply fields. Other placements and guides continue to follow their existing page state scope. Normal links, browser history and cross-origin navigation continue to use their existing scope rules. An id removed on the document (`removePending`) is left out of the origin carry bag and the fixed-label set, so a removed label is not re-placed from the previous snapshot when the next state sync restores.

The new `HcrLiveFixesTest` case exercised the live CLI on two same-origin pages. Before the fix, both the anchored label and the pin disappeared after navigation while the panel, dock and rendered chat survived. The passing case also checked that a coordinate label kept its position. All 56 targeted tests passed across `HcrLiveFixesTest`, `OverlayRuntimeLiveTest`, `UiStateTest` and `GuidanceCommandGoldenTest`. Dan's headed check is HCR-43.
