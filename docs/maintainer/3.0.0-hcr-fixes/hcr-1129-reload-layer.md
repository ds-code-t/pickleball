# HCR-22 reload restores the Pickleball layer

On 2026-11-29, the myq-release-testing consumer on headed Chrome 157 reported that build `a5ea386` lost the panel, toolbar, pins and guide after `page-history --reload`. Both dock and panel were null in `panel-state`. The user had to run `panel-open`.

Reuse the page runtime and its existing UI snapshot and replay after document replacement. Preserve the flags, reply shape, page scope and expiry. This item covers normal and hard reload of the managed live page. Cross-page placement behavior during `navigate` belongs to HCR bug 6.

The browser preload remains the first restoration path. The live host keeps the latest synced snapshot for each managed page and uses it when the new document did not receive the preload state. Pins were parked outside the tracked placement list, so the snapshot now captures them and restores them through the same card layout code. Toasts remain transient.

Both CLI reload flags failed before the fix. The headless fixture recovered the panel and dock, while the full layer assertion still failed. The regression checks for a fresh document, the same panel and dock state, the pin, and the same active guide step. The overlay runtime test also removes the state preload to exercise host replay. Dan's headed check is HCR-22.
