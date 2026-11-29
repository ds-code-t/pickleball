# Dashboard timeline

The existing rewind list makes sparse periods and concurrent runs hard to read. The historical dashboard item adds an interactive time axis over the retained snapshot. The HCR consumer report has no dedicated dashboard failure row.

Use one shared time range for Timeline and List, with a separate viewport for pointer navigation. Default to a live one-hour range. Offer a recent-run logarithmic mode and maintain the recorded start-time contract for CLI query and export. Keep each run's evidence and local links in the existing detail panel.

Verify the exported controls, interval projection and existing read-only query fixtures with DashboardTest. Exercise the scale math and interaction wiring with headless checks where available.
