# HCR 22 unanchored cards

The consumer saw cards cover page controls and drift across them as other cards changed. The magnifier finding has its own fix.

Use the measured card box and visible control boxes to pick a free viewport position. Prefer the existing right-side starting point for pin, toast, checklist and status, and the existing centered starting point for a question. Keep a chosen position while it fits. Reconsider it when the page or card geometry makes it unsafe. Existing cards reserve their positions and a manually dragged card keeps its user-set coordinates. A pin, toast, checklist or status card weighs a sideways move four times a downward move, so a clear spot in the same column (stacked under earlier cards) wins over sliding left next to them; question cards keep equal weights.

When there is no clear position, retain a visible, reachable card at a viewport-clamped position. A dense page can require manual placement. Frame boxes are reserved as a whole. The rule covers live in-page cards. Explicit coordinates, anchored placements, offline HTML, popup behavior, command flags and reply fields retain their contracts. The existing surface event and placement reporting paths suffice.

A Chrome fixture puts controls in the preferred parking areas. Check the actual rectangles after placement and after removing a preceding card and adding another. Insert a new page control over a parked card and verify that the card moves clear once and keeps its new position after the control is removed. Exercise the existing live overlay tests and surface asset tests.
