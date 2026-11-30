# HCR-43 / HCR-33 same-origin navigate keeps labels, pins, and the box

## Consumer symptom

Headed Chrome on build `6ac7644` (report `reports/pkb-hcr-2026-11-29-r2.md`, bugs 3 and 9).

`navigate` to another page of the same origin (`index.html`) dropped labels and pins. They did not come back on the way back. A navigate to the same URL still kept them. The same hop reset the panel and dock coordinates (panel x 540 to 1008, dock x 1332 to 964). The collapsed flag stayed.

## Decision

Labels and pins are **per origin** for `http` and `https`. A different path on that origin still shows them. An anchored label stays in the bag until its target is in the document, including after `navigate` back and after `page-history` back or forward. Coordinate labels keep their pixel position. Borders, arrows, magnifiers, spotlights, and guides stay page-scoped (origin + path + query).

The open panel's x, y, width, height, tab, and minimized flag, and the dock's x, y, and collapsed flag, survive that same-origin hop. A `file:` URL has origin `null` and does not share this bag; the dock still uses its per-origin `localStorage` entry.

## Root cause

`restoreNavigationPlacements` built a new page-scoped snapshot at the destination URL that held only the labels and pins already in `items`. That dropped the panel and dock, and it replaced the in-memory page URL, so a later snapshot of the destination became the saved page. An anchored label that could not be placed was omitted from the next snapshot when the saved URL was no longer in page scope, so the way back had nothing to restore.

`AgentControl.navigate` then called `panelOpen` with only the tab and the minimized flag. On the new document that builds the panel at `panelDefaults()` (the bottom corner). `dockPlace` slides the dock off that new panel, which is the 1332 to 964 move, while `localStorage` still has `collapsed`.

The earlier same-URL and `/before` to `/after` cases stayed green because those pages share a path or both contain the anchor, and the full page snapshot replays.

## Fix

The runtime snapshot carries an `origin` bag: label and pin ids unioned with anything still pending or still held from the previous page, plus the panel and dock box. Same-origin navigation (explicit `navigate`, preload, back/forward, and an SPA path change) applies that bag and withdraws only page-scoped placements. It does not replace the saved page URL with the destination.

`UiState.sync` folds a non-empty snapshot of another `http`/`https` path into that bag and keeps the saved page URL, so history back is still in page scope. `navigate` reopens the panel with the pre-navigate x, y, width, height, tab, minimized flag, and dock collapsed flag so the dock is not pushed aside.

## Compatibility

Same-URL navigate, reload, and `file:` dock position stay on the previous path. Cross-origin navigation still keeps the saved page and shows nothing from it. Page scope, origin scope, and run scope are unchanged for guides and the other placements.

## Tests

`HcrLiveFixesTest.navigateToIndexKeepsLabelsPinsDockAndPanel` follows the consumer order: panel and dock coordinates, anchored label, coordinate label, pin, `navigate` to `index.html` (no anchor), `navigate` back, then `page-history --back`. It failed before the fix on panel x 80 to 388 and dock x 36 to 114.

Closest, all green: `HcrLiveFixesTest` 5 passed (`navigateToIndexKeepsLabelsPinsDockAndPanel`, `navigateKeepsLabelsPinsAndCollaborationUi`, `panelOpenTabNamesUnminimizeAndNavigateKeepsPanelAndDock`, `pageHistoryReloadRestoresTheLayer`, `pageHistoryHardReloadRestoresTheLayer`), `CollabFixesLiveTest.covers_command_panel_state` 1 passed, `UiStateTest` 5 passed.

## Headed check for Dan

HCR-43 and HCR-33. Drag the panel and the dock, note `panel-state`, place a Go label and a pin, `navigate` to another path on `http://127.0.0.1:8765` (`index.html`), then back to `manual.html`, then `page-history --back`. Coordinates stay. The pin and the coordinate label stay on `index.html`. The Go label is back on `manual.html`.
