# HCR run fixture pages

The r2 consumer retest could not use the generated site for HCR-59 or HCR-69. The helper only wrote the required M0 file list, which lacked both pages.

The catalog now supplies an index page for the new tab and a loading page with a same-origin mid frame containing Mid Only and an open shadow root containing Shadow Only. The loading page switches cases on hash changes. HcrCli requires and writes both pages. Existing generated files and source-repository consumer fixtures retain their behavior.

The launcher process test reads both pages from a fresh consumer run and checks the tab and frame/shadow markup. It first failed with a missing index page.

For the headed check, serve a fresh run's site and follow HCR-59 and HCR-69. Check the index tab, the Mid Only frame snap, and the shadow control after navigating from #frames to #shadow.
