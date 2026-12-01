package tools.dscode.store.dashboard;

import java.util.List;
import java.util.Map;

/**
 * One passive page of store history. Secret values are not carried:
 * {@code valueRef} is a reference or {@code ~MASK;}.
 */
public record DashboardSnapshot(
        String generatedAt,
        List<RunView> runs,
        List<Marker> markers,
        List<Count> entities,
        List<Count> cases,
        List<Count> errors,
        List<Count> caseTypes,
        Map<String, RunEvidence> evidence,
        List<ExecutionView> executions
) {
    public DashboardSnapshot(String generatedAt, List<RunView> runs, List<Marker> markers,
            List<Count> entities, List<Count> cases, List<Count> errors, List<Count> caseTypes) {
        this(generatedAt, runs, markers, entities, cases, errors, caseTypes, Map.of());
    }

    public DashboardSnapshot(String generatedAt, List<RunView> runs, List<Marker> markers,
            List<Count> entities, List<Count> cases, List<Count> errors, List<Count> caseTypes,
            Map<String, RunEvidence> evidence) {
        this(generatedAt, runs, markers, entities, cases, errors, caseTypes, evidence, List.of());
    }

    public DashboardSnapshot {
        runs = runs == null ? List.of() : List.copyOf(runs);
        markers = markers == null ? List.of() : List.copyOf(markers);
        entities = entities == null ? List.of() : List.copyOf(entities);
        cases = cases == null ? List.of() : List.copyOf(cases);
        errors = errors == null ? List.of() : List.copyOf(errors);
        caseTypes = caseTypes == null ? List.of() : List.copyOf(caseTypes);
        generatedAt = generatedAt == null ? "" : generatedAt;
        evidence = evidence == null ? Map.of() : Map.copyOf(evidence);
        executions = executions == null ? List.of() : List.copyOf(executions);
    }

    public record RunView(
            String id,
            String startedAt,
            String finishedAt,
            String status,
            String scenario,
            int passed,
            int failed,
            String note,
            String gitCommit,
            String featurePath,
            String commitUrl,
            List<String> features,
            List<String> dataFiles,
            List<String> artifacts,
            List<String> scenarios
    ) {
        public RunView {
            features = features == null ? List.of() : List.copyOf(features);
            dataFiles = dataFiles == null ? List.of() : List.copyOf(dataFiles);
            artifacts = artifacts == null ? List.of() : List.copyOf(artifacts);
            scenarios = scenarios == null ? List.of() : List.copyOf(scenarios);
        }
    }

    public record ExecutionView(String id, String runId, String launchId, String launchName,
            String status, String startedAt, String finishedAt) {}

    public record Marker(String at, String kind, String id, String label, String runId, String stepId) {
        public Marker(String at, String kind, String id, String label, String runId) {
            this(at, kind, id, label, runId, "");
        }
    }

    public record RunEvidence(List<StepView> steps, List<LogView> logs, Map<String, String> exception,
            List<ArtifactView> artifacts) {
        public RunEvidence(List<StepView> steps, List<LogView> logs, Map<String, String> exception) {
            this(steps, logs, exception, List.of());
        }
    }

    public record ArtifactView(String path, String at, String stepId) {}

    public record StepView(String id, String scenarioId, String scenario, String text, String status, String startedAt,
            String finishedAt, List<String> entities, List<String> artifacts, List<NestedView> nested) {
    }

    /** One run-history row nested under a step, such as a Playwright test or test.step. */
    public record NestedView(int depth, String kind, String title, String status, String error,
            List<String> artifacts) {
    }

    public record LogView(String message, String at, List<String> entities, String status) {
        public LogView(String message, String at, List<String> entities) {
            this(message, at, entities, "");
        }
    }

    public record Count(String key, int count) {
    }
}
