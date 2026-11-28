# HCR-21 — Agent placements in helper views

The consumer could see agent paint in Chrome but helper snapshots omitted the six visual components and a pin. The CDP outline and the Guide tab's pending count were also missing from the helper view.

Publish each live placement root through the existing snap and find row pipeline. Expose its kind and placement ID, retain existing collaboration fields and flags, and honor normal scope, visibility, filtering and budget rules. Keep query precedence for page controls and keep magnifier clones inert. Surface the browser outline on its target while it is active. Report the Guide count when displayed. Native and popup surfaces remain outside the browser snapshot.

Use a two-run Windows Chrome fixture to place the six components and pin, find the pin, inspect the outline and Guide badge, and verify cleanup. Run adjacent collaboration, placement and snapshot checks. The headed HCR-21, HCR-24, HCR-25 and HCR-27 checks remain manual.


The failing-first run showed the Guide count already present with Chat selected. The test preserves that contract in snap and find. CDP outline metadata is tracked in the live host by page target and backend node. A subsequent outline on the same target replaces that entry, and successful hide or driver cleanup clears it. This keeps CDP paint observable without adding an attribute to the application DOM.
