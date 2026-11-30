# HCR-56 · Offline on a service-worker-controlled page

The 2026-11-29 consumer retest of build `a5ea386` reported that the page fetch still succeeded after `emulate --network=offline`. The older regression pins CDP, which already applies conditions to worker targets as well as pages.

Exercise automatic transport selection in a Selenium Chrome session with both BiDi and CDP available. The active worker intercepts the data request and issues its own uncached fetch. Before the fix, the command reported `via:bidi` and the fetch still returned `worker:fresh`. Verify that the worker handles the online request, the application fetch rejects offline, and reset restores the worker's network access.

Use the Chromium backend that reaches both pages and workers for automatic offline emulation. Restore network conditions through the backend that set them. Explicit transport flags and the reply shape remain supported. The scope is network access. A worker can still serve a response from its own Cache Storage or synthesize a response. Gherkin and step definitions are outside the scope.
