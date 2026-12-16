package io.cucumber.core.runner;

import io.cucumber.core.gherkin.Pickle;
import io.cucumber.core.stepexpression.StepExpressionFactory;
import io.cucumber.datatable.DataTable;
import io.cucumber.datatable.DataTableTypeRegistryTableConverter;
import io.cucumber.docstring.DocStringTypeRegistryDocStringConverter;
import io.cucumber.plugin.event.Result;
import io.cucumber.plugin.event.Status;
import org.openqa.selenium.WebDriver;
import tools.dscode.common.annotations.Phase;
import tools.dscode.common.domoperations.SeleniumUtils;
import tools.dscode.common.mappings.MapConfigurations;
import tools.dscode.control.protocol.ControlProtocol;
import tools.dscode.common.mappings.NodeMap;
import tools.dscode.common.mappings.ScenarioMapping;
import tools.dscode.common.reporting.logging.BaseConverter;
import tools.dscode.common.reporting.logging.CleanupTrace;
import tools.dscode.common.reporting.logging.Entry;
import tools.dscode.common.reporting.logging.reportportal.ReportPortalBridgeConverter;
import tools.dscode.common.reporting.logging.simplehtml.SimpleHtmlReportConverter;
import tools.dscode.common.exceptions.SoftExceptionInterface;
import tools.dscode.common.exceptions.SoftRuntimeException;
import tools.dscode.common.treeparsing.parsedComponents.Phrase;
import tools.dscode.common.treeparsing.parsedComponents.PhraseData;
import tools.dscode.coredefinitions.ObjectRegistrationSteps;
import tools.dscode.coredefinitions.ReportingSteps;
import tools.dscode.parallelutilities.Stagger;
import tools.dscode.registry.GlobalRegistry;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static io.cucumber.core.gherkin.messages.MessageUtilities.getFeatureName;
import static io.cucumber.core.runner.GlobalState.getCurrentScenarioState;
import static io.cucumber.core.runner.GlobalState.lifecycle;
import static io.cucumber.core.runner.GlobalState.pickleballLog;
import static io.cucumber.core.runner.StepLogic.stepCloner;
import static org.junit.jupiter.api.Assertions.fail;
import static tools.dscode.common.GlobalConstants.ALWAYS_RUN;
import static tools.dscode.common.GlobalConstants.RUN_IF_SCENARIO_FAILED;
import static tools.dscode.common.GlobalConstants.RUN_IF_SCENARIO_HARD_FAILED;
import static tools.dscode.common.GlobalConstants.RUN_IF_SCENARIO_PASSING;
import static tools.dscode.common.GlobalConstants.RUN_IF_SCENARIO_SOFT_FAILED;
import static tools.dscode.common.annotations.DefinitionFlag.IGNORE_CHILDREN_IF_FALSE;
import static tools.dscode.common.annotations.DefinitionFlag.IGNORE_CHILDREN;
import static tools.dscode.common.assertions.AssertionChain.copyAssertionChainToNewPhrase;
import static tools.dscode.common.domoperations.SeleniumUtils.waitMilliseconds;
import static tools.dscode.common.mappings.ParsingMap.getRunningParsingMap;
import static tools.dscode.common.reporting.logging.LogForwarder.logSkip;
import static tools.dscode.common.reporting.logging.LogForwarder.setDefaultEntry;
import static tools.dscode.common.treeparsing.preparsing.ParsedLine.createParsedLine;
import static tools.dscode.common.util.GeneralUtils.toLongOrZero;
import static tools.dscode.common.util.Reflect.getProperty;
import static tools.dscode.common.util.StringUtilities.safeFileName;
import static tools.dscode.common.variables.PlatformSnapshot.getInitiatorSnapshot;
import static tools.dscode.common.variables.RunVars.resolveFromVars;
import static tools.dscode.common.variables.RunVars.resolveFromVarsOrDefault;
import static tools.dscode.registry.GlobalRegistry.LOCAL;
import static tools.dscode.testengine.PickleballRunner.getOptionsString;

public class CurrentScenarioState extends ScenarioMapping {
    public final List<BaseConverter> converters = new ArrayList<>();

    String featureName;
    public boolean endCurrentScenario;

    /**
     * True only while a block-until condition is being evaluated. Element
     * lookups on that condition skip page-ready sync and implicit wait; the
     * loop itself is the retry. The body does not see this flag.
     */
    public boolean evaluatingUntilCondition;

    public List<Throwable> stepFailures = new ArrayList<>();
    private final List<Throwable> deferredSoftFailures = new ArrayList<>();

    private final List<Object> cleanupRegistry = new ArrayList<>();
    private final Set<Object> cleanupRegistrySeen =
            Collections.newSetFromMap(new IdentityHashMap<>());

    /**
     * Records a scenario object so that any {@code cleanup} steps declared in its
     * registered configuration are executed automatically at scenario teardown.
     * Objects are tracked by identity and de-duplicated; insertion order is preserved
     * so teardown can run in reverse (dependents before dependencies).
     */
    public synchronized void registerCleanupCandidate(Object object) {
        if (object == null) {
            return;
        }
        if (cleanupRegistrySeen.add(object)) {
            cleanupRegistry.add(object);
        }
    }

    /**
     * Static convenience used by registration code outside this package. No-op when
     * there is no active scenario.
     */
    public static void registerScenarioCleanupCandidate(Object object) {
        CurrentScenarioState state = getCurrentScenarioState();
        if (state != null) {
            state.registerCleanupCandidate(object);
        }
    }

    public final UUID id = UUID.randomUUID();

    public final TestCase testCase;
    public final Pickle pickle;
    public CachingGlue cachingGlue;
    public Runner scenarioRunner;

    List<StepExtension> stepExtensions;
    StepExtension startStep;

    public StepExtension getCurrentStep() {
        return currentStep;
    }

    private volatile StepExtension currentStep;
    public Phrase currentPhrase;

    public static boolean logAllSteps = false;
    public static boolean globalDebugBrowser = false;
    public boolean debugBrowser = false;

    public static final ThreadLocal<CurrentScenarioState> currentScenarioState = new ThreadLocal<>();

    public final String scenarioName;
    public final String scenarioNameAndLine;

    public StepExtension runAndEndStep = null;


    public CurrentScenarioState(TestCase testCase) {
        LOCAL.set(new ConcurrentHashMap<>());
        GlobalRegistry.putLocal(testCase.getClass().getCanonicalName(), testCase);
        this.testCase = testCase;
        this.pickle = (Pickle) getProperty(testCase, "pickle");
        scenarioName = pickle.getName();
        scenarioNameAndLine = scenarioName + " , Line " + pickle.getLocation().getLine();
        if (globalDebugBrowser)
            debugBrowser = true;
        featureName = getFeatureName(pickle);
    }


    public static CachingGlue getGlue() {
        if (getCurrentScenarioState() == null) return null;
        return getCurrentScenarioState().cachingGlue;
    }

    public static StepExpressionFactory getStepExpressionFactory() {
        return (StepExpressionFactory) getProperty(getCurrentScenarioState().cachingGlue, "stepExpressionFactory");
    }

    public static DocStringTypeRegistryDocStringConverter getDocStringTypeRegistryDocStringConverter() {
        return (DocStringTypeRegistryDocStringConverter) getProperty(getStepExpressionFactory(), "docStringConverter");
    }

    public static DataTableTypeRegistryTableConverter getDataTableTypeRegistryTableConverter() {
        return (DataTableTypeRegistryTableConverter) getProperty(getStepExpressionFactory(), "tableConverter");
    }

    public static Runner getRunner() {
        if (getCurrentScenarioState() == null)
            return null;
        return getCurrentScenarioState().scenarioRunner;
    }


    public Entry scenarioLog;

    public static Entry getScenarioLogRoot() {
        return getCurrentScenarioState().scenarioLog;
    }

    public static Entry logToScenario(String message) {
        return logToScenario(message, null);
    }

    public static Entry logToScenario(String message, DataTable dataTable) {
        Entry entry = getCurrentScenarioState().scenarioLog.info(message);
        if (dataTable == null) return entry.timestamp();
        List<List<String>> lists = dataTable.asLists();
        if (lists.isEmpty()) return entry.timestamp();
        if (lists.size() == 1) {
            lists.getFirst().forEach(entry::tag);
            return entry.timestamp();
        }
        entry.fields.putAll(dataTable.asMap());
        return entry.timestamp();
    }


    public void startScenarioRun() {
        Phase4Timing.mark("scenario-start");
        Stagger.run(() -> SeleniumUtils.waitMilliseconds(toLongOrZero(resolveFromVarsOrDefault("pkb", 1100))));
        String scenarioName = pickle.getName() + " , Line " + pickle.getLocation().getLine();
        pickleballLog.info("Starting scenario: '" + scenarioName + "'");

        converters.add(featureName == null ? new ReportPortalBridgeConverter() : new ReportPortalBridgeConverter(featureName));
        converters.add(new SimpleHtmlReportConverter(Path.of("reports/tests", safeFileName(scenarioName + ".html"))));

        scenarioLog =
                Entry.of(scenarioName)
                        .tag("Scenario")
                        .tag("RP_SUITE:Root")
                        .on(converters);

        setDefaultEntry(scenarioLog);
        scenarioLog.start();
        scenarioLog.info(getInitiatorSnapshot().toString());
        scenarioLog.info(getOptionsString());
        lifecycle.fire(Phase.BEFORE_SCENARIO_RUN);

        ReportingSteps.setRow(null, null, List.of(
                List.of("Scenario Name", "Line", "STATUS", "INFO"),
                List.of(pickle.getName(), String.valueOf(pickle.getLocation().getLine()), "", "Started")));

        this.stepExtensions = (List<StepExtension>) getProperty(testCase, "stepExtensions");
        StepExtension rootScenarioStep = testCase.getRootScenarioStep();

//        StepExtension rootScenarioStep =
//                retry(4, 1_000, testCase::getRootScenarioStep);


        rootScenarioStep.setStepParsingMap(getParsingMap());
        if (startStep == null)
            startStep = stepExtensions.stream().filter(s -> s.debugStartStep).findFirst().orElse(null);
        if (startStep != null) {
            rootScenarioStep.childSteps.clear();
            StepExtension currentStep = startStep;
            while (currentStep != null) {
                rootScenarioStep.childSteps.add(currentStep);
                currentStep = (StepExtension) currentStep.nextSibling;
            }
            debugBrowser = true;
        }
        rootScenarioStep.runMethodDirectly = true;
        Pickle gherkinMessagesPickle = (Pickle) getProperty(testCase, "pickle");
        io.cucumber.messages.types.Pickle pickle = (io.cucumber.messages.types.Pickle) getProperty(gherkinMessagesPickle, "pickle");
//
        if (pickle.getValueRow() != null && !pickle.getValueRow().isEmpty()) {
            NodeMap examples = new NodeMap(MapConfigurations.MapType.EXAMPLE_MAP);
            examples.merge(pickle.getHeaderRow(), pickle.getValueRow());
            rootScenarioStep.getStepParsingMap().addMaps(examples);
        }

//        rootScenarioStep.addDefinitionFlag(DefinitionFlag.NO_LOGGING);

        Throwable throwable = null;

        try {
            runStep(rootScenarioStep);

            if (isScenarioFailed())
                lifecycle.fire(Phase.AFTER_SCENARIO_FAIL);
            else
                lifecycle.fire(Phase.AFTER_SCENARIO_PASS);

        } catch (Throwable t) {
            lifecycle.fire(Phase.AFTER_SCENARIO_FAIL);
            throwable = t;

            // Make unexpected runner-level exceptions visible to all logging converters.
            if (!isScenarioHardFail) {
                isScenarioHardFail = true;
                isScenarioSoftFail = false;
                isScenarioComplete = true;
            }
            stepFailures.add(t);

            try {
                scenarioLog.fail("SCENARIO FAILED: " + Objects.toString(t.getMessage(), t.getClass().getSimpleName()));
            } catch (Throwable ignored) {
                // Do not let logging failure prevent scenario cleanup.
            }
        }

        String infoMessage = stepFailures.isEmpty() ? "COMPLETED" : stepFailures.stream()
                .flatMap(t -> Stream.iterate(t, Objects::nonNull, Throwable::getCause))
                .map(Throwable::getMessage)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.joining(", "));

        // Update final scenario row before stopping/closing logging so converters can render final status/info.
        try {
            ReportingSteps.setRow(null, null, List.of(
                    List.of("STATUS", "INFO"),
                    List.of((isScenarioFailed() ? "FAILED" : "PASSED"), infoMessage)));
        } catch (Throwable t) {
            throwable = rememberFailure(throwable, t);
        }

        try {
            completeScenarioLogging();
        } catch (Throwable t) {
            throwable = rememberFailure(throwable, t);
        }

        try {
            lifecycle.fire(Phase.AFTER_SCENARIO_RUN);
        } catch (Throwable t) {
            throwable = rememberFailure(throwable, t);
        }

        try {
            scenarioRunCleanUp();
        } catch (Throwable t) {
            throwable = rememberFailure(throwable, t);
        }

        try {
            lifecycle.fire(Phase.AFTER_SCENARIO_CLEANUP);
        } catch (Throwable t) {
            throwable = rememberFailure(throwable, t);
        }

        if (throwable == null) {
            Throwable hard = recordedHardFailure();
            if (hard != null) {
                throwable = hard;
            }
        }
        if (throwable == null) {
            Throwable deferred = deferredScenarioFailure();
            if (deferred != null) {
                throwable = deferred;
            }
        }
        if (throwable != null) {
            throw new RuntimeException(throwable);
        }
    }

    /**
     * Completes scenario-level logging in the intended order:
     * 1. stop the scenario root entry,
     * 2. close all converters attached to the scenario root,
     * 3. wait for each converter's scenario cleanup/completion hook.
     * <p>
     * The final wait preserves the converter lifecycle contract before later scenario
     * resource cleanup runs. Synchronous converters complete this step immediately.
     */
    private void completeScenarioLogging() {
        Entry root = getScenarioLogRoot();
        if (root == null) {
            return;
        }

        root.stop().close();
        root.cleanupScenarioConverters().join();
    }

    public void scenarioRunCleanUp() {
        runConfiguredObjectCleanups();
        quitUnmanagedWebDrivers();
    }

    /**
     * Backup teardown: quit any registered WebDriver that did NOT declare a cleanup
     * configuration (drivers that declared one are already handled by
     * {@link #runConfiguredObjectCleanups()}). Skipped when {@code debugBrowser} is true.
     */
    private void quitUnmanagedWebDrivers() {
        if (debugBrowser) {
            return;
        }

        List<Object> candidates;
        synchronized (this) {
            candidates = new ArrayList<>(cleanupRegistry);
        }

        for (Object candidate : candidates) {
            if (candidate instanceof WebDriver driver
                    && !ObjectRegistrationSteps.hasCleanupConfigured(candidate)) {
                try {
                    driver.quit();
                    CleanupTrace.print(
                            "[scenarioRunCleanUp] Backup quit for undeclared WebDriver: "
                                    + candidate.getClass().getName()
                    );
                } catch (Exception ignored) {
                }
            }
        }
    }

    /**
     * Runs the {@code cleanup} steps declared in each registered scenario object's
     * configuration, in reverse registration order. Objects without a cleanup
     * configuration are no-ops. Each object's cleanup is isolated so a single
     * failure does not prevent the remaining objects from being cleaned up.
     */
    private void runConfiguredObjectCleanups() {
        if (debugBrowser) {
            CleanupTrace.print(
                    "[scenarioRunCleanUp] Skipping configured cleanups (debugBrowser=true)"
            );
            return;
        }

        List<Object> candidates;
        synchronized (this) {
            candidates = new ArrayList<>(cleanupRegistry);
        }
        Collections.reverse(candidates);

        for (Object candidate : candidates) {
            try {
                ObjectRegistrationSteps.cleanup(candidate);
            } catch (Throwable t) {
                CleanupTrace.printThrowable(
                        "[scenarioRunCleanUp] Cleanup failed for object of type "
                                + (candidate == null ? "null" : candidate.getClass().getName()),
                        t
                );
            }
        }
    }

    private Throwable rememberFailure(Throwable primary, Throwable next) {
        if (next == null) {
            return primary;
        }
        if (primary == null) {
            return next;
        }
        if (primary != next) {
            primary.addSuppressed(next);
        }
        return primary;
    }

    public void runStep(StepExtension stepExtension) {
        if (runAndEndStep != null) {
            runAndEndStep.stepFlags.add(ALWAYS_RUN);
            runningStep(runAndEndStep);
            return;
        }

        if (endCurrentScenario)
            return;
        if (isUnselectedBlockChild(stepExtension)) {
            stepExtension.skipped = true;
            logSkip("Skipping Step: " + stepExtension.pickleStepTestStep.getStepText());
            runNextSibling(stepExtension);
            return;
        }
        currentStep = stepExtension;
        if (currentStep.startTime == null)
            currentStep.startTime = Instant.now();
        currentStep.runCount++;
        int lineConditionalMode = stepExtension.lineData == null ? 1 : stepExtension.lineData.lineConditionalMode;
        try (UntilPassTiming.Scope ignoredParse = UntilPassTiming.open("line-parse")) {
            stepExtension.lineData = createParsedLine(stepExtension);
        }
        stepExtension.lineData.lineConditionalMode = lineConditionalMode;
        stepExtension.lineData.setInheritance(stepExtension);
        currentPhrase = (Phrase) stepExtension.lineData.inheritedPhrase;

        runningStep(stepExtension);

        if (stepExtension instanceof ScenarioStep)
            endCurrentScenario = false;
    }


    public void runningStep(StepExtension stepExtension) {
        if (logAllSteps) {
            stepExtension.setToLogAll();
        }

        if (!shouldRun(stepExtension)) {
            stepExtension.skipped = true;
            runNextSibling(stepExtension);
            logSkip("Skipping Step: " + stepExtension.pickleStepTestStep.getStepText());
            return;
        }


        Instant startTime = Instant.now();
        StepTimeout timeout = StepTimeout.start(this, stepExtension);
        try {
            if (stepExtension.runMethodDirectly) {
                stepExtension.runPickleStepDefinitionMatch();
                stepExtension.result = new Result(Status.PASSED, Duration.between(startTime, Instant.now()), null);
            } else {
                try {
                    stepExtension.run();
                } catch (Throwable e) {
                    if (stepExtension.result == null) {
                        stepExtension.result = new Result(Status.FAILED, Duration.between(startTime, Instant.now()), e);
                    } else if (stepExtension.result.getError() == null) {
                        stepExtension.result = new Result(stepExtension.result.getStatus(), stepExtension.result.getDuration(), e);
                    }
                }
            }
        } finally {
            timeout.close();
        }
        timeout.failIfFired(stepExtension, startTime);
        setDefaultEntry(scenarioLog);
        if (!stepExtension.lineData.inheritancePhrases.isEmpty())
            stepExtension.inheritancePhrase = stepExtension.lineData.inheritancePhrases.getFirst();

        Status status = stepExtension.result.getStatus();
        Throwable throwable = stepExtension.result.getError();

        if (!stepExtension.result.getStatus().equals(Status.PASSED) && !stepExtension.result.getStatus().equals(Status.SKIPPED) && throwable == null) {

            if (status.equals(Status.UNDEFINED))
                throwable = new RuntimeException("'" + stepExtension.pickleStepTestStep.getStep().getText() + "' step is undefined");
            else
                throwable = new RuntimeException("Step failed with status: " + status);
        }

        if (throwable != null) {
            if (SoftExceptionInterface.class.isAssignableFrom(throwable.getClass())) {
                isScenarioSoftFail = true;
                stepFailures.add(throwable);
            } else {
                recordHardFailure(throwable);
                isScenarioSoftFail = false;
            }
            scenarioLog.fail("SCENARIO FAILED: " + throwable.getMessage());
        }


//        if (isScenarioComplete())
//            return;
        if (!stepExtension.replacementSteps.isEmpty()) {
            StepBase last = null;
            int insertionCount = stepExtension.parentStep.childSteps.indexOf(stepExtension);
            for (StepBase replacementStep : stepExtension.replacementSteps) {
                insertionCount++;
                stepExtension.parentStep.childSteps.add(insertionCount, replacementStep);
                if (last == null) {
                    replacementStep.previousSibling = stepExtension.previousSibling;
                } else {
                    last.nextSibling = replacementStep;
                    replacementStep.previousSibling = last;
                }
                last = replacementStep;
            }
            last.nextSibling = stepExtension.nextSibling;
            stepExtension.nextSibling = stepExtension.replacementSteps.getFirst();
            last.childSteps.addAll(stepExtension.childSteps);
            stepExtension.childSteps.clear();
            stepExtension.parentStep.childSteps.remove(stepExtension);
        }


        for (StepBase attachedStep : stepExtension.attachedSteps) {
            runStep((StepExtension) attachedStep);
        }

        if (stepExtension.lineData.lineConditionalMode < 1 && stepExtension.definitionFlags.contains(IGNORE_CHILDREN_IF_FALSE)) {
            runNextSibling(stepExtension);
            return;
        }

        if (stepExtension.lineData.stepExtension.overridePhrase != null && stepExtension.lineData.stepExtension.overridePhrase.result != null && (boolean) stepExtension.lineData.stepExtension.overridePhrase.result.value()) {
            runFinalizerSteps(stepExtension);
            return;
        }

        RuntimeException exhaustedUntil = null;

        if (!stepExtension.definitionFlags.contains(IGNORE_CHILDREN)) {
            if (stepExtension.lineData.inheritancePhrases.isEmpty())
                stepExtension.lineData.inheritancePhrases.add(null);
            untilLimit:
            for (PhraseData inheritancePhrase : new ArrayList<>(stepExtension.lineData.inheritancePhrases)) {
                if (inheritancePhrase != null && inheritancePhrase.untilPhrase) {
                    int cloneRunCount = 0;
                    Instant cloneStartTime = null;
                    boolean timingThisLoop = UntilPassTiming.requested() && !UntilPassTiming.active();
                    if (timingThisLoop) UntilPassTiming.start();
                    try {
                        while (true) {
                            boolean overTime = untilCapReached(cloneStartTime);
                            boolean overCount = !overTime && StepData.repetitionLimitReached(
                                    cloneRunCount,
                                    StepData.effectiveMaxIterations()
                            );
                            if (overTime || overCount) {
                                StepExtension failedStep = cloneUntilPass(inheritancePhrase, stepExtension);
                                failedStep.runCount = cloneRunCount;
                                failedStep.startTime = cloneStartTime;
                                failedStep.checkGlobalMax();
                                String limit = overTime
                                        ? StepData.stepMaxTimeExceededMessage()
                                        : "Until loop exhausted pkb_stepRepeatMaxCount "
                                                + StepData.effectiveMaxIterations();
                                exhaustedUntil = new RuntimeException(
                                        limit
                                                + " for step '"
                                                + failedStep.pickleStepTestStep.getStepText()
                                                + "'"
                                );
                                recordHardFailure(exhaustedUntil);
                                break untilLimit;
                            }
                            try (UntilPassTiming.Scope ignoredPass = UntilPassTiming.open("until-pass")) {
                                StepExtension clonedStep;
                                try (UntilPassTiming.Scope ignoredClone = UntilPassTiming.open("clone")) {
                                    clonedStep = cloneUntilPass(inheritancePhrase, stepExtension);
                                }
                                clonedStep.runCount = cloneRunCount;
                                clonedStep.startTime = cloneStartTime;
                                clonedStep.overridePhrase = inheritancePhrase.clonePhrase(
                                        inheritancePhrase.getPreviousPhrase()
                                );
                                copyAssertionChainToNewPhrase(
                                        inheritancePhrase,
                                        clonedStep.overridePhrase
                                );
                                clonedStep.nextSibling = null;
                                try (UntilPassTiming.Scope ignoredSubstitute = UntilPassTiming.open("substitute-step")) {
                                    clonedStep.pickleStepTestStep.substituteStep = clonedStep
                                            .createNewStepExtension(
                                                    ", ---" + clonedStep.overridePhrase.assertionChain
                                            )
                                            .pickleStepTestStep;
                                }
                                long pause = StepData.untilPauseMillis(
                                        clonedStep.startTime,
                                        StepData.effectiveTimeout()
                                );
                                try (UntilPassTiming.Scope ignoredPause = UntilPassTiming.open("pause")) {
                                    if (pause > 0) {
                                        waitMilliseconds(pause);
                                    }
                                }
                                overTime = clonedStep.reachedGlobalMaxDuration();
                                overCount = !overTime && clonedStep.reachedGlobalMaxRepetition();
                                if (overTime || overCount) {
                                    clonedStep.checkGlobalMax();
                                    String limit = overTime
                                            ? StepData.stepMaxTimeExceededMessage()
                                            : "Until loop exhausted pkb_stepRepeatMaxCount "
                                                    + StepData.effectiveMaxIterations();
                                    exhaustedUntil = new RuntimeException(
                                            limit
                                                    + " for step '"
                                                    + clonedStep.pickleStepTestStep.getStepText()
                                                    + "'"
                                    );
                                    recordHardFailure(exhaustedUntil);
                                    break untilLimit;
                                }
                                try (UntilPassTiming.Scope ignoredRun = UntilPassTiming.open("run-step")) {
                                    runStep(clonedStep);
                                }
                                cloneStartTime = clonedStep.startTime;
                                cloneRunCount = clonedStep.runCount;
                                if (clonedStep.overridePhrase.phraseConditionalMode > 0)
                                    break;
                            }
                        }
                    } finally {
                        if (timingThisLoop) {
                            UntilPassTiming.publish();
                            UntilPassTiming.stop();
                        }
                    }

                } else {
                    List<StepExtension> clonedSteps = stepCloner(inheritancePhrase, stepExtension);
                    for (StepExtension repeatStep : clonedSteps) {
                        StepExtension firstChild = (StepExtension) repeatStep.initializeChildSteps();
                        if (firstChild != null) {
                            runStep(firstChild);
                        }
                    }
                }
            }
        }


        runNextSibling(stepExtension);
        if (exhaustedUntil != null) {
            throw exhaustedUntil;
        }
    }

    /**
     * Same cap as {@link StepData#reachedGlobalMaxDuration()} without cloning
     * a pass that is already over the limit.
     */
    private static boolean untilCapReached(Instant startTime) {
        Duration cap = StepData.effectiveTimeout();
        if (cap == null || cap.isNegative() || startTime == null) return false;
        return Duration.between(startTime, Instant.now()).compareTo(cap) > 0;
    }

    /**
     * The pass does not run the steps that follow the until. Cloning them and
     * then dropping the sibling pointer was pure waste.
     */
    private static StepExtension cloneUntilPass(PhraseData inheritancePhrase, StepExtension stepExtension) {
        StepBase savedNext = stepExtension.nextSibling;
        stepExtension.nextSibling = null;
        try {
            return stepCloner(
                    inheritancePhrase,
                    stepExtension,
                    IGNORE_CHILDREN_IF_FALSE
            ).getFirst();
        } finally {
            stepExtension.nextSibling = savedNext;
        }
    }

    /**
     * A child of a block conditional whose branch was not taken must not be
     * parsed. IGNORE_CHILDREN_IF_FALSE already skips running it; parsing would
     * still resolve mappings, expressions, and $ functions.
     */
    private boolean isUnselectedBlockChild(StepExtension stepExtension) {
        StepBase parent = stepExtension.parentStep;
        while (parent != null) {
            if (parent.definitionFlags.contains(IGNORE_CHILDREN_IF_FALSE)
                    && parent.lineData != null
                    && parent.lineData.lineConditionalMode < 1) {
                return true;
            }
            parent = parent.parentStep;
        }
        return false;
    }

    /**
     * Finalizers belong to the completed step but are not part of its ordinary
     * child/sibling chain. They run after attached/child work finishes and before
     * the next sibling starts. Scenario END boundaries are cleared first so a
     * component ScenarioStep can finalize normally.
     */
    private void runFinalizerSteps(StepExtension completedStep) {
        if (completedStep instanceof ScenarioStep) {
            endCurrentScenario = false;
        }
        if (completedStep.skipped || completedStep.finalizerSteps.isEmpty()) {
            return;
        }

        for (StepExtension finalizer : new ArrayList<>(completedStep.finalizerSteps)) {
            finalizer.parentStep = completedStep;
            finalizer.previousSibling = null;
            finalizer.nextSibling = null;
            finalizer.setNestingLevel(completedStep.getNestingLevel() + 1);
            finalizer.setStepParsingMap(completedStep.getStepParsingMap());
            finalizer.addStepFlags(ALWAYS_RUN);
            runStep(finalizer);
        }
    }

    private void runNextSibling(StepExtension completedStep) {
        runFinalizerSteps(completedStep);

        if (completedStep.nextSibling != null) {
            runStep((StepExtension) completedStep.nextSibling);
        }
    }


    private boolean isScenarioHardFail = false;
    private boolean isScenarioSoftFail = false;
    private boolean isScenarioComplete = false;

    public static void endTest() {
        getCurrentScenarioState().isScenarioComplete = true;
    }

    public static void failScenario(String failMessage) {
        if (failMessage == null || failMessage.isBlank())
            failMessage = "Manually Hard Failed Scenario";
        fail(failMessage.trim());

//        throw new AssertionFailedError(failMessage.trim());
    }

    public static void softFailScenario(String failMessage) {
        if (failMessage == null || failMessage.isBlank())
            failMessage = "Manually Soft Failed Scenario";
        throw new SoftRuntimeException(failMessage.trim());
    }

    /**
     * Marks the scenario hard-failed and keeps the failure for the final status.
     * Callers that still need later {@code ALWAYS RUN} siblings must not throw
     * until those siblings have been offered a turn.
     */
    public void recordHardFailure(Throwable failure) {
        isScenarioHardFail = true;
        isScenarioComplete = true;
        if (failure != null) {
            stepFailures.add(failure);
        }
    }

    /**
     * Records a soft failure without failing the calling step.
     * The scenario stays soft-failed so later conditional steps can see it,
     * and Cucumber fails the scenario after the remaining steps finish.
     */
    public void recordDeferredSoftFailure(String message) {
        String text = message == null || message.isBlank()
                ? "Soft failure"
                : message.trim();
        SoftRuntimeException failure = new SoftRuntimeException(text);
        isScenarioSoftFail = true;
        deferredSoftFailures.add(failure);
        stepFailures.add(failure);
    }

    public Throwable latestDeferredSoftFailure() {
        if (deferredSoftFailures.isEmpty()) {
            return null;
        }
        return deferredSoftFailures.get(deferredSoftFailures.size() - 1);
    }

    /**
     * Hard failure to raise after cleanup when the failing step was caught so
     * later {@code ALWAYS RUN} siblings could run. Empty when the scenario
     * did not hard-fail. The workbook status and the Cucumber result both
     * stay failed. There is no API to absorb that failure.
     */
    private Throwable recordedHardFailure() {
        if (!isScenarioHardFail) {
            return null;
        }
        for (int index = stepFailures.size() - 1; index >= 0; index--) {
            Throwable failure = stepFailures.get(index);
            if (failure != null && !(failure instanceof SoftExceptionInterface)) {
                return failure;
            }
        }
        return new RuntimeException("Scenario hard-failed");
    }

    /**
     * Failure to raise after the scenario body when a deferred soft failure
     * was recorded and the scenario did not already fail hard.
     */
    public Throwable deferredScenarioFailure() {
        if (isScenarioHardFail || deferredSoftFailures.isEmpty()) {
            return null;
        }
        String joined = deferredSoftFailures.stream()
                .map(Throwable::getMessage)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.joining(", "));
        return new SoftRuntimeException(joined.isBlank() ? "Soft failure" : joined);
    }

    public boolean isScenarioFailed() {
        return isScenarioHardFail || isScenarioSoftFail;
    }

    public boolean isScenarioComplete() {
        return isScenarioHardFail || isScenarioComplete;
    }

    public boolean shouldRun(StepExtension stepExtension) {

        if (stepExtension.parentStep == null)
            return true;

        if (stepExtension.stepFlags.contains(ALWAYS_RUN))
            return true;

        if (stepExtension.stepFlags.contains(RUN_IF_SCENARIO_FAILED))
            return isScenarioFailed();

        if (stepExtension.stepFlags.contains(RUN_IF_SCENARIO_SOFT_FAILED))
            return isScenarioSoftFail;

        if (stepExtension.stepFlags.contains(RUN_IF_SCENARIO_HARD_FAILED))
            return isScenarioHardFail;

        if (stepExtension.stepFlags.contains(RUN_IF_SCENARIO_PASSING))
            return !isScenarioFailed();

//        return !stepExtension.skipped;
        return !isScenarioComplete();
    }


    //Singleton registration of object in both step nodes, and local register.
    public static void registerScenarioObject(String key, Object value) {
        key = normalizeRegistryKey(key);
        getRunningParsingMap().getPrimaryRunMap().put(key, value);
    }


    public static Object getScenarioObject(String key) {
        key = normalizeRegistryKey(key);
        return getRunningParsingMap().getPrimaryRunMap().get(key);
    }

    public static Object removeScenarioObjectByKey(String key) {
        key = normalizeRegistryKey(key);
        return getRunningParsingMap().getPrimaryRunMap().getRoot().remove(key);
    }


    public static final String normalizationPrefix = "_obj_";

    public static String normalizeRegistryKey(String s) {
        if (s == null) return null;
        if (s.startsWith("_"))
            return s;
        String returnString = s.strip()                       // remove leading/trailing whitespace
                .replaceAll("\\s+", " ")       // collapse consecutive whitespace
                .toLowerCase()                 // lowercase
                .replaceAll("[^a-z0-9._ ]", ""); // remove non-allowed chars
        return returnString.startsWith(normalizationPrefix) ? returnString : normalizationPrefix + returnString;
    }

    private static final ScheduledThreadPoolExecutor STEP_TIMERS = new ScheduledThreadPoolExecutor(1, runnable -> {
        Thread thread = new Thread(runnable, "pkb-step-timeout");
        thread.setDaemon(true);
        return thread;
    });

    static {
        // A cancelled timer must not keep its step and scenario alive until its delay passes.
        STEP_TIMERS.setRemoveOnCancelPolicy(true);
    }

    private static volatile Duration stepTimeout;

    /**
     * Blank is 5 minutes, or off in a Workbench window's worker, which can pause
     * at a breakpoint. Any other value parses like {@code pkb_stepMaxTime} and
     * wins everywhere. Zero or negative is no timer.
     */
    static Duration parseStepTimeout(Object raw, boolean workbenchSession) {
        if (raw == null || String.valueOf(raw).isBlank()) {
            return workbenchSession ? Duration.ZERO : Duration.ofMinutes(5);
        }
        return StepData.parseStepMaxTime(raw, null);
    }

    /** {@code pkb_stepTimeout}, read once per run like {@code pkb_stepMaxTime}. */
    private static Duration stepTimeout() {
        Duration limit = stepTimeout;
        if (limit == null) {
            String session = System.getenv(ControlProtocol.SESSION_DIRECTORY_ENV);
            limit = parseStepTimeout(resolveFromVars("stepTimeout"), session != null && !session.isBlank());
            stepTimeout = limit;
        }
        return limit;
    }

    private static final ThreadLocal<StepTimeout> activeStepTimeout = new ThreadLocal<>();

    /**
     * The {@code pkb_stepTimeout} failure once this thread's running step has
     * timed out, else null. A framework sleep that is interrupted throws it, so
     * the step fails with the timeout message instead of "sleep interrupted".
     */
    public static RuntimeException stepTimeoutFailure() {
        StepTimeout active = activeStepTimeout.get();
        return active == null ? null : active.failure();
    }

    /**
     * One-shot {@code pkb_stepTimeout} timer for a step's own run. When it fires
     * it interrupts the scenario thread, and the step then fails the normal way.
     */
    private static final class StepTimeout {
        private final CurrentScenarioState state;
        private final StepExtension step;
        private final StepTimeout outer = activeStepTimeout.get();
        private final Thread thread = Thread.currentThread();
        private final Duration limit = stepTimeout();
        private ScheduledFuture<?> timer;
        private boolean ended;
        private boolean fired;
        private RuntimeException failure;

        private StepTimeout(CurrentScenarioState state, StepExtension step) {
            this.state = state;
            this.step = step;
        }

        static StepTimeout start(CurrentScenarioState state, StepExtension step) {
            StepTimeout timeout = new StepTimeout(state, step);
            if (timeout.limit.isPositive()) {
                timeout.timer = STEP_TIMERS.schedule(timeout::fire, timeout.limit.toMillis(), TimeUnit.MILLISECONDS);
            }
            activeStepTimeout.set(timeout);
            return timeout;
        }

        private synchronized void fire() {
            // A step that runs other steps in its body (a component scenario) is
            // not timed while they run: each of them has its own timer.
            if (ended || state.currentStep != step) return;
            fired = true;
            thread.interrupt();
        }

        synchronized RuntimeException failure() {
            if (fired && failure == null) {
                failure = new RuntimeException(
                        "Step exceeded pkb_stepTimeout (" + StepData.formatStepMaxTime(limit) + ")");
            }
            return failure;
        }

        synchronized void close() {
            ended = true;
            if (timer != null) timer.cancel(false);
            if (fired) Thread.interrupted();
            if (outer == null) activeStepTimeout.remove();
            else activeStepTimeout.set(outer);
        }

        void failIfFired(StepExtension ranStep, Instant started) {
            RuntimeException timedOut = failure();
            if (timedOut == null) return;
            Throwable original = ranStep.result == null ? null : ranStep.result.getError();
            if (original != null && !causedBy(original, timedOut)) timedOut.addSuppressed(original);
            ranStep.result = new Result(Status.FAILED, Duration.between(started, Instant.now()), timedOut);
        }

        private static boolean causedBy(Throwable error, Throwable cause) {
            for (Throwable current = error; current != null; current = current.getCause()) {
                if (current == cause) return true;
            }
            return false;
        }
    }

}
