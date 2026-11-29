# Dashboard launch grouping

The dashboard previously showed history per run ID. Warm Store runs, the native engine API, and the JUnit suite assign run IDs on different lifetimes, so those IDs could also obscure separate invocations of the same scripts. The HCR report has no separate dashboard failure row.

The native engine, Cucumber adapter, and JUnit suite scope one launch over each selection. Store RUN requests carry the invoking launch through the warm worker protocol. Workbench passes the same launch to its direct or wrapper execution, including retries, and isolate workers inherit the caller's ID when supplied. The repository Gradle test tasks and the example Maven test lifecycle pass one build launch ID to each test fork. JVM properties and their environment counterparts can supply the grouping ID and display label. Otherwise the label comes from the tag or name filter when available. Secret-shaped or unsafe labels are masked before persistence.

Store adds nullable launch ID and name fields and preserves run IDs and existing dashboard query fields. Launch-scoped execution keys keep scenario histories distinct when a caller reuses a run ID. Older rows appear under Ungrouped and can be exported without migrating the database. Both views share the launch filter and aggregate calculation. The timeline's launch lanes use the same time scale as its existing marks. The status colors come from the existing run and log palette.

The failing-first engine fixture reused a run ID for two two-scenario selections and failed on the missing launch column. Store tests verify the two launches remain distinct, both scenarios from a tag-filtered warm run share one launch, and simultaneous child JVMs can record different run IDs under one inherited launch. Dashboard and JavaScript tests cover masking, legacy rows, read-only export, launch aggregation, grouping, and the palette.

The Maven consumer recorded two executions per launch for the same outline in native and parallel Cucumber mode. Windows headless Chrome verified the exported launch lane and List group, the pass count and palette, and the shared filter.

The two-finger zoom from `c474135f1` and the recorded log palette from `60f1a7f0c` remain in place. Physical touch verification in Windows Chrome is tracked with timeline verification.
