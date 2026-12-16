package tools.dscode.common.treeparsing.parsedComponents.phraseoperations;
import io.cucumber.core.runner.CurrentScenarioState;
import io.cucumber.core.runner.StepData;
import io.cucumber.core.runner.StepExtension;
import org.openqa.selenium.NoAlertPresentException;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.remote.RemoteWebDriver;
import tools.dscode.internal.ValuesSupport;
import tools.dscode.common.assertions.ValueWrapper;
import tools.dscode.common.browseroperations.WindowSwitch;
import tools.dscode.common.seleniumextensions.ElementWrapper;
import tools.dscode.common.treeparsing.parsedComponents.ElementMatch;
import tools.dscode.common.treeparsing.parsedComponents.ElementType;
import tools.dscode.common.treeparsing.parsedComponents.PhraseData;
import tools.dscode.common.util.FileUploadUtil;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import static io.cucumber.core.runner.GlobalState.getCurrentScenarioState;
import static io.cucumber.core.runner.GlobalState.getRunningStep;
import static tools.dscode.common.browseroperations.BrowserAlerts.accept;
import static tools.dscode.common.browseroperations.BrowserAlerts.dismiss;
import static tools.dscode.common.domoperations.HumanInteractions.clear;
import static tools.dscode.common.domoperations.HumanInteractions.click;
import static tools.dscode.common.domoperations.HumanInteractions.contextClick;
import static tools.dscode.common.domoperations.HumanInteractions.doubleClick;
import static tools.dscode.common.domoperations.HumanInteractions.dragAndDrop;
import static tools.dscode.common.domoperations.HumanInteractions.hover;
import static tools.dscode.common.domoperations.HumanInteractions.selectDropdownByIndex;
import static tools.dscode.common.domoperations.HumanInteractions.selectDropdownByVisibleText;
import static tools.dscode.common.domoperations.HumanInteractions.typeText;
import static tools.dscode.common.domoperations.HumanInteractions.wheelScrollBy;
import static tools.dscode.common.domoperations.KeyParser.sendComplexKeys;
import static tools.dscode.common.domoperations.LeanWaits.safeWaitForPageReady;
import static tools.dscode.common.domoperations.SeleniumUtils.waitForDuration;
import static tools.dscode.common.domoperations.SeleniumUtils.waitMilliseconds;
import static tools.dscode.common.mappings.ParsingMap.configsRoot;
import static tools.dscode.common.mappings.ParsingMap.getFromRunningParsingMapCaseInsensitive;
import static tools.dscode.common.mappings.ParsingMap.getRunningParsingMap;
import static tools.dscode.common.mappings.custommappings.ValConverter.convertSpecialValues;
import static tools.dscode.common.reporting.logging.LogForwarder.logInfo;
import static tools.dscode.common.seleniumextensions.ElementWrapper.getWrappedElements;
import static tools.dscode.common.treeparsing.parsedComponents.ElementType.VALUE_TYPE;
import static tools.dscode.common.treeparsing.parsedComponents.phraseoperations.ElementMatching.processElementMatches;
import static tools.dscode.common.util.StringUtilities.limitText;
import static tools.dscode.common.util.datetime.TemporalValue.delta;
import static tools.dscode.common.treeparsing.preparsing.ParsedLine.gherkinArgumentForBranch;
import static tools.dscode.coredefinitions.BrowserSteps.getCurrentDriver;

public enum ActionOperations implements OperationsInterface {
    CREATE_AND_ATTACH {
        @Override
        public void execute(PhraseData phraseData) {
            logInfo(phraseData + " : Executing Action " + this.name());
            int repetition = phraseData.getRepetition();
            phraseData.resultElements = processElementMatches(phraseData, phraseData.getElementMatchesFollowingOperation(),
                    new ElementMatcher()
                            .mustMatchAll(ElementType.HTML_ELEMENT),
                    new ElementMatcher()
                            .mustMatchAll(ElementType.RETURNS_VALUE)
            );
            ElementMatch fileInputElement = phraseData.resultElements.getFirst();

            ElementMatch filePathElement = phraseData.resultElements.get(1);
            phraseData.result = Attempt.run(repetition, 500, () -> {
                WebElement inputElement = fileInputElement.getElementWrappers().getFirst();
                FileUploadUtil.createTempAndUpload(getCurrentDriver(), inputElement, filePathElement.getValue().toString());
                return true;
            });
        }
    },
    ATTACH {
        @Override
        public void execute(PhraseData phraseData) {
            logInfo(phraseData + " : Executing Action " + this.name());
            int repetition = phraseData.getRepetition();
            phraseData.resultElements = processElementMatches(phraseData, phraseData.getElementMatchesFollowingOperation(),
                    new ElementMatcher()
                            .mustMatchAll(ElementType.HTML_ELEMENT),
                    new ElementMatcher()
                            .mustMatchAll(ElementType.RETURNS_VALUE)
            );
            ElementMatch fileInputElement = phraseData.resultElements.getFirst();

            ElementMatch filePathElement = phraseData.resultElements.get(1);
            phraseData.result = Attempt.run(repetition, 500, () -> {
                ElementWrapper inputElement = fileInputElement.getElementWrappers().getFirst();
                FileUploadUtil.upload(getCurrentDriver(), inputElement, filePathElement.getValue().toString());
                return true;
            });
        }
    },
    SAVE {
        @Override
        public void execute(PhraseData phraseData) {
            logInfo(phraseData + " : Executing Action " + this.name());
            int repetition = phraseData.getRepetition();
            ElementMatch regexMatchElement = phraseData.getElementMatches().stream().filter(e -> e.elementTypes.contains(ElementType.REGEX_MATCH)).findFirst().orElse(null);
            List<ElementMatch> valueElements = phraseData.getElementMatches().stream().filter(e -> e.elementTypes.contains(ElementType.RETURNS_VALUE) && !e.elementTypes.contains(ElementType.KEY_VALUE)).toList();
            ElementMatch firstValueElement = valueElements.isEmpty() ? null : valueElements.getFirst();
            ElementMatch keyElement = phraseData.getElementMatches().stream().filter(e -> e.elementTypes.contains(ElementType.KEY_VALUE)).findFirst().orElse(null);
            if (keyElement == null && regexMatchElement == null && valueElements.size() == 2) {
                firstValueElement = valueElements.get(1);
                keyElement = valueElements.get(0);
            }

            final ElementMatch valueElement = firstValueElement;
            if (valueElement == null) PhraseSyntax.missing("value");
            boolean regexMatchSave = regexMatchElement != null;
            boolean regexMatchWithReference = regexMatchSave && regexMatchElement.defaultText.type != ValueWrapper.ValueTypes.BACK_TICKED;
            String regexReference = regexMatchWithReference ? regexMatchElement.defaultText.toString() : "";
            Pattern tempPattern = null;
            if (regexMatchSave) {
                String regexString = regexMatchWithReference ? String.valueOf(getFromRunningParsingMapCaseInsensitive(configsRoot + ".REGEX." + regexReference)) : regexMatchElement.defaultText.toString();
                tempPattern = Pattern.compile(regexString);
                if (regexMatchElement.defaultText.type == ValueWrapper.ValueTypes.SINGLE_QUOTED)
                    tempPattern = Pattern.compile(
                            tempPattern.pattern(),
                            tempPattern.flags() | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
                    );
            }
            final Pattern pattern = tempPattern;
            String keyName = keyElement == null ? (regexMatchWithReference ? regexReference : "saved") : keyElement.getValue().toString();
            phraseData.result = Attempt.run(repetition, 500, () -> {
                for (ValueWrapper valueWrapper : valueElement.getValues()) {
                    Object value = valueWrapper.getValue();
                    if (value instanceof Duration duration) {
                        value = duration.toString();
                    }
                    if (pattern != null) {
                        List<String> matches = pattern.matcher(String.valueOf(value))
                                .results()
                                .map(MatchResult::group)
                                .toList();
                        if (matches.isEmpty() && !regexMatchElement.selectionType.equalsIgnoreCase("any"))
                            throw new RuntimeException("No matches found for regex: " + pattern + " in value: " + value);
                        if (regexMatchElement.elementPosition.equalsIgnoreCase("first"))
                            value = matches.getFirst();
                        else if (regexMatchElement.elementPosition.equalsIgnoreCase("last"))
                            value = matches.getLast();
                        else {
                            int matchIndex = regexMatchElement.elementPosition.isBlank() ? matches.size() - 1 : Integer.parseInt(regexMatchElement.elementPosition) - 1;
                            int repeatCount = matchIndex + 1;
                            if (regexMatchElement.selectionType.isBlank()) {
                                value = matches.get(matchIndex);
                            } else {
                                if (regexMatchElement.elementPosition.isBlank())
                                    value = String.join("", matches);
                                else {
                                    List<String> result = new ArrayList<>();
                                    for (int i = matchIndex; i < matches.size(); i += repeatCount) {
                                        result.add(matches.get(i));
                                    }
                                    value = String.join("", result);
                                }
                            }
                        }
                    }
                    value = convertSpecialValues(value);
                    String destinationKey = keyName;
                    if (ValuesSupport.isMaskKey(keyName)) {
                        Object[] holder = {value};
                        destinationKey = ValuesSupport.storageKey(keyName, holder);
                        value = holder[0];
                    }
                    logInfo("Saving '" + limitText(value, 10000) + "' to key: '" + destinationKey + "'");
                    getRunningParsingMap().put(destinationKey, value);
                }
                return true;
            });
        }
    },


    WAIT {
        @Override
        public void execute(PhraseData phraseData) {
            logInfo(phraseData + " : Executing Action " + this.name());
            int repetition = phraseData.getRepetition();
            PhraseData softPartner = softOrPartner(phraseData);
            if (softPartner != null) {
                softPartner.noExecution = true;
            }
            phraseData.resultElements = processElementMatches(phraseData, phraseData.getElementMatchesFollowingOperation(),
                    new ElementMatcher().mustMatchAtLeastOne(ElementType.TIME_VALUE, ElementType.HTML_ELEMENT)
            );
            ElementMatch primary = phraseData.resultElements.getFirst();
            ElementMatch partnerElement = softPartner == null ? null : softPartner.getFirstElement();
            ElementMatch html = htmlWait(primary, partnerElement);
            ElementMatch time = timeWait(primary, partnerElement);
            RemoteWebDriver driver = tools.dscode.coredefinitions.BrowserSteps.getCurrentDriverForNonUse();
            boolean waitOnPageLoad = driver != null && !phraseData.skipPageSync();
            phraseData.result = Attempt.run(repetition, 500, () -> {
                Instant started = stepStart();
                if (html != null) {
                    if (waitOnPageLoad)
                        safeWaitForPageReady(getCurrentDriver(), Duration.ofSeconds(60), 300);
                    boolean waitingOnLoading = html.elementTypes.contains(ElementType.HTML_LOADING);
                    Duration soft = time == null ? null : softDuration(time);
                    while (true) {
                        CurrentScenarioState active = getCurrentScenarioState();
                        if (active != null && active.isScenarioComplete()) return true;
                        List<ElementWrapper> wrappers = getWrappedElements(html);
                        if (wrappers.isEmpty()) {
                            if (waitingOnLoading)
                                return true;
                        } else if (!waitingOnLoading) {
                            return true;
                        }
                        if (pastStepMaxTime(started)) {
                            failStepMaxTime(html);
                        }
                        if (soft != null && !Duration.between(started, Instant.now()).minus(soft).isNegative()) {
                            return true;
                        }
                        long sleep = elementWaitSleepMillis(started, soft);
                        System.out.println("Waiting on " + (waitingOnLoading ? "LOADING" : html));
                        waitMilliseconds(sleep);
                    }
                } else {
                    Duration requested = softDuration(primary);
                    Duration hardLeft = stepMaxTimeLeft(started);
                    if (hardLeft != null && requested.compareTo(hardLeft) > 0) {
                        if (hardLeft.toMillis() > 0) {
                            waitMilliseconds(hardLeft.toMillis());
                        }
                        failStepMaxTime(primary);
                    }
                    waitForDuration(requested, driver);
                }
                return true;
            });
        }
    },
    SELECT {
        @Override
        public void execute(PhraseData phraseData) {
            logInfo(phraseData + " : Executing Action " + this.name());
            int repetition = phraseData.getRepetition();
            phraseData.resultElements = processElementMatches(phraseData, phraseData.getElementMatchesFollowingOperation(),
                    new ElementMatcher()
                            .mustMatchAtLeastOne(ElementType.RETURNS_VALUE).mustNotMatchAny(ElementType.HTML_DROPDOWN),
                    new ElementMatcher()
                            .mustMatchAll(ElementType.HTML_ELEMENT, ElementType.HTML_DROPDOWN)
            );
            ElementMatch selection = phraseData.resultElements.getFirst();
            ElementMatch dropDowns = phraseData.resultElements.get(1);

            boolean waitOnPageLoad = !phraseData.nextSemicolon();
            phraseData.result = Attempt.run(repetition, 500, () -> {
                int count = 0;
                for (ElementWrapper dropDownWrapper : dropDowns.getElementThrowErrorIfEmptyWithNoModifier()) {
                    if (waitOnPageLoad && count > 0) {
                        safeWaitForPageReady(getCurrentDriver(), Duration.ofSeconds(60), 300);
                    }

                    if (selection.elementTypes.contains(ElementType.HTML_TYPE)) {

                        ElementWrapper optionElement = selection.getElementWrappers().getFirst();
                        if (optionElement.getTagName().equalsIgnoreCase("option")) {
                            selectDropdownByIndex(getCurrentDriver(), dropDownWrapper, optionElement.getSameTagIndex());
                        } else {
                            click(getCurrentDriver(), optionElement);
                        }
                    } else {
                        selectDropdownByVisibleText(getCurrentDriver(), dropDownWrapper, selection.getValue());
                    }
                    count++;
                }
                return true;
            });
        }
    },

    MOVE {
        @Override
        public void execute(PhraseData phraseData) {
            logInfo(phraseData + " : Executing Action " + this.name());
            int repetition = phraseData.getRepetition();
            phraseData.resultElements = processElementMatches(phraseData, phraseData.getElementMatchesFollowingOperation(),
                    new ElementMatcher()
                            .mustMatchAll(ElementType.HTML_ELEMENT)
            );
            ElementMatch element = phraseData.resultElements.getFirst();
            boolean waitOnPageLoad = !phraseData.nextSemicolon();
            phraseData.result = Attempt.run(repetition, 500, () -> {
                int count = 0;
                for (ElementWrapper elementWrapper : element.getElementThrowErrorIfEmptyWithNoModifier()) {
                    if (waitOnPageLoad && count > 0) {
                        safeWaitForPageReady(getCurrentDriver(), Duration.ofSeconds(60), 300);
                    }
                    hover(getCurrentDriver(), elementWrapper);
                    count++;
                }
                return true;
            });
        }
    },

    DRAG_AND_DROP {
        @Override
        public void execute(PhraseData phraseData) {
            logInfo(phraseData + " : Executing Action " + this.name());
            int repetition = phraseData.getRepetition();
            phraseData.resultElements = processElementMatches(phraseData, phraseData.getElementMatchesFollowingOperation(),
                    new ElementMatcher()
                            .mustMatchAll(ElementType.HTML_ELEMENT),
                    new ElementMatcher()
                            .mustMatchAll(ElementType.HTML_ELEMENT)
            );
            ElementMatch source = phraseData.resultElements.getFirst();
            ElementMatch target = phraseData.resultElements.get(1);
            boolean waitOnPageLoad = !phraseData.nextSemicolon();
            phraseData.result = Attempt.run(repetition, 500, () -> {
                ElementWrapper sourceElement = source.getElementThrowErrorIfEmptyWithNoModifier().getFirst();
                ElementWrapper targetElement = target.getElementThrowErrorIfEmptyWithNoModifier().getFirst();
                if (waitOnPageLoad) {
                    safeWaitForPageReady(getCurrentDriver(), Duration.ofSeconds(60), 300);
                }
                dragAndDrop(getCurrentDriver(), sourceElement, targetElement);
                return true;
            });
        }
    },

    CLICK {
        @Override
        public void execute(PhraseData phraseData) {
            logInfo(phraseData + " : Executing Action " + this.name());
            int repetition = phraseData.getRepetition();
            phraseData.resultElements = processElementMatches(phraseData, phraseData.getElementMatchesFollowingOperation(),
                    new ElementMatcher()
                            .mustMatchAll(ElementType.HTML_ELEMENT)
            );
            ElementMatch element = phraseData.resultElements.getFirst();
            boolean waitOnPageLoad = !phraseData.nextSemicolon();
            phraseData.result = Attempt.run(repetition, 500, () -> {
                int count = 0;
                for (ElementWrapper elementWrapper : element.getElementThrowErrorIfEmptyWithNoModifier()) {
                    if (waitOnPageLoad && count > 0) {
                        safeWaitForPageReady(getCurrentDriver(), Duration.ofSeconds(60), 300);
                    }
                    click(getCurrentDriver(), elementWrapper);
                    count++;
                }
                return true;
            });
        }
    },

    DOUBLE_CLICK {
        @Override
        public void execute(PhraseData phraseData) {
            logInfo(phraseData + " : Executing Action " + this.name());
            int repetition = phraseData.getRepetition();

            phraseData.resultElements = processElementMatches(phraseData, phraseData.getElementMatchesFollowingOperation(),
                    new ElementMatcher()
                            .mustMatchAll(ElementType.HTML_ELEMENT)
            );
            ElementMatch element = phraseData.resultElements.getFirst();

            boolean waitOnPageLoad = !phraseData.nextSemicolon();
            phraseData.result = Attempt.run(repetition, 500, () -> {
                int count = 0;
                for (ElementWrapper elementWrapper : element.getElementThrowErrorIfEmptyWithNoModifier()) {
                    if (waitOnPageLoad && count > 0) {
                        safeWaitForPageReady(getCurrentDriver(), Duration.ofSeconds(60), 300);
                    }
                    doubleClick(getCurrentDriver(), elementWrapper);
                    count++;
                }
                return true;
            });
        }
    },
    RIGHT_CLICK {
        @Override
        public void execute(PhraseData phraseData) {
            logInfo(phraseData + " : Executing Action " + this.name());
            int repetition = phraseData.getRepetition();
            phraseData.resultElements = processElementMatches(phraseData, phraseData.getElementMatchesFollowingOperation(),
                    new ElementMatcher()
                            .mustMatchAll(ElementType.HTML_ELEMENT)
            );
            ElementMatch element = phraseData.resultElements.getFirst();
            boolean waitOnPageLoad = !phraseData.nextSemicolon();
            phraseData.result = Attempt.run(repetition, 500, () -> {
                int count = 0;
                for (ElementWrapper elementWrapper : element.getElementThrowErrorIfEmptyWithNoModifier()) {
                    if (waitOnPageLoad && count > 0) {
                        safeWaitForPageReady(getCurrentDriver(), Duration.ofSeconds(60), 300);
                    }
                    contextClick(getCurrentDriver(), elementWrapper);
                    count++;
                }
                return true;
            });
        }
    },
    PRESS {
        @Override
        public void execute(PhraseData phraseData) {
            logInfo(phraseData + " : Executing Action " + this.name());
            textOperation(phraseData, false, true, true);
        }
    },
    ENTER {
        @Override
        public void execute(PhraseData phraseData) {
            logInfo(phraseData + " : Executing Action " + this.name());
            textOperation(phraseData, false, true);
        }
    },
    CLEAR {
        @Override
        public void execute(PhraseData phraseData) {
            logInfo(phraseData + " : Executing Action " + this.name());
            textOperation(phraseData, true, false);
        }
    },
    OVERWRITE {
        @Override
        public void execute(PhraseData phraseData) {
            logInfo(phraseData + " : Executing Action " + this.name());
            textOperation(phraseData, true, true);
        }
    },
    SCROLL {
        @Override
        public void execute(PhraseData phraseData) {
            logInfo(phraseData + " : Executing Action " + this.name());
            int repetition = phraseData.getRepetition();
            phraseData.resultElements = processElementMatches(phraseData, phraseData.getElementMatchesFollowingOperation(),
                    new ElementMatcher()
                            .mustMatchAll(ElementType.HTML_ELEMENT)
            );
            ElementMatch element = phraseData.resultElements.getFirst();
            boolean waitOnPageLoad = !phraseData.nextSemicolon();
            phraseData.result = Attempt.run(repetition, 500, () -> {
                int count = 0;
                for (ElementWrapper elementWrapper : element.getElementThrowErrorIfEmptyWithNoModifier()) {
                    if (waitOnPageLoad && count > 0) {
                        safeWaitForPageReady(getCurrentDriver(), Duration.ofSeconds(60), 300);
                    }
                    wheelScrollBy(getCurrentDriver(), elementWrapper);
                    count++;
                }
                return true;
            });
        }
    },
    SWITCH {
        @Override
        public void execute(PhraseData phraseData) {
            logInfo(phraseData + " : Executing Action " + this.name());
            int repetition = phraseData.getRepetition();
            phraseData.resultElements = processElementMatches(phraseData, phraseData.getElementMatchesFollowingOperation(),
                    new ElementMatcher()
                            .mustMatchAll(ElementType.BROWSER_WINDOW)
            );

            ElementMatch element = phraseData.resultElements.getFirst();
            phraseData.result = Attempt.run(repetition, 500, () -> {
                List<ValueWrapper> handleWrappers = element.getValues();

                if (handleWrappers.isEmpty() && !element.selectionType.equals("any")) {
                    throw new RuntimeException("No matching Windows or Tabs found for " + element);
                }
                String windowHandle = element.category.toLowerCase().contains("new") || element.category.toLowerCase().contains("previous") ?
                        handleWrappers.getLast().getValue().toString() : handleWrappers.getFirst().getValue().toString();
                WindowSwitch.switchToHandleOrThrow(phraseData.getDriver(), windowHandle);
                return true;
            });
        }
    },
    CLOSE {
        @Override
        public void execute(PhraseData phraseData) {
            logInfo(phraseData + " : Executing Action " + this.name());
            int repetition = phraseData.getRepetition();
            phraseData.resultElements = processElementMatches(phraseData, phraseData.getElementMatchesFollowingOperation(),
                    new ElementMatcher()
                            .mustMatchAll(ElementType.HTML_ELEMENT)
            );

            ElementMatch element = phraseData.resultElements.getFirst();
            boolean waitOnPageLoad = !phraseData.nextSemicolon();
            phraseData.result = Attempt.run(repetition, 500, () -> {
                int count = 0;
                for (ElementWrapper elementWrapper : element.getElementThrowErrorIfEmptyWithNoModifier()) {
                    if (waitOnPageLoad && count > 0) {
                        safeWaitForPageReady(getCurrentDriver(), Duration.ofSeconds(60), 300);
                    }
                    elementWrapper.close();
                    count++;
                }
                return true;
            });
        }
    },
    ACCEPT {
        @Override
        public void execute(PhraseData phraseData) {
            waitMilliseconds(2000);
            logInfo(phraseData + " : Executing Action " + this.name());
            int repetition = phraseData.getRepetition();
            phraseData.result = Attempt.runVoid(repetition, 500, () -> {
                try {
                    if (!phraseData.getFirstElement().category.startsWith("Alert"))
                        throw new RuntimeException("Accept only works on Alerts");
                    accept(getCurrentDriver());
                } catch (NoAlertPresentException e) {
                    if (!phraseData.getFirstElement().selectionType.equals("any"))
                        throw e;
                }
            });
        }
    },
    DISMISS {
        @Override
        public void execute(PhraseData phraseData) {
            logInfo(phraseData + " : Executing Action " + this.name());
            int repetition = phraseData.getRepetition();
            phraseData.result = Attempt.runVoid(repetition, 500, () ->
                    dismiss(getCurrentDriver())
            );
        }
    },
    RUN_STEP {
        @Override
        public void execute(PhraseData phraseData) {
            logInfo(phraseData + " : Executing Action " + this.name());
            int repetition = phraseData.getRepetition();
            phraseData.result = Attempt.runVoid(repetition, 500, () -> {
                ElementMatch firstElement = phraseData.getElementMatchAfterOperation(VALUE_TYPE);
                StepExtension runningStep = getRunningStep();
                String stepText = firstElement.getValue().toString();
                String inherited = runningStep.inheritedGherkinArgument();
                StepExtension newStepExtension = runningStep.createNewStepExtension(
                        stepText,
                        gherkinArgumentForBranch(stepText, inherited));
                newStepExtension.runAndGetReturnValue();
            });
        }
    };

    public static ActionOperations fromString(String input) {
        if (input != null) {
            String trimmed = input.trim();
            if (trimmed.equalsIgnoreCase("hover")) {
                return MOVE;
            }
            if (trimmed.equalsIgnoreCase("dragAndDrop")
                    || trimmed.equalsIgnoreCase("drag and drop")) {
                return DRAG_AND_DROP;
            }
        }
        return OperationsInterface.requireOperationEnum(ActionOperations.class, input);
    }

    /**
     * An element wait uses {@code pkb_stepMaxTime} only. The repeat-count cap
     * does not apply. A longer Gherkin {@code , or} time cannot extend it.
     */
    private static void failStepMaxTime(ElementMatch waited) {
        StringBuilder message = new StringBuilder(StepData.stepMaxTimeExceededMessage());
        if (waited != null) {
            message.append(" for ").append(waited);
        }
        RuntimeException exhausted = new RuntimeException(message.toString());
        CurrentScenarioState state = getCurrentScenarioState();
        if (state != null) {
            state.recordHardFailure(exhausted);
        }
        throw exhausted;
    }

    private static PhraseData softOrPartner(PhraseData phrase) {
        PhraseData next = phrase.getNextPhraseWithinBoundary();
        if (next == null || next.conjunction == null || !next.conjunction.trim().equalsIgnoreCase("or")) {
            return null;
        }
        return next;
    }

    private static ElementMatch htmlWait(ElementMatch primary, ElementMatch partner) {
        if (isHtmlWait(primary)) {
            return primary;
        }
        if (isHtmlWait(partner)) {
            return partner;
        }
        return null;
    }

    private static ElementMatch timeWait(ElementMatch primary, ElementMatch partner) {
        if (isTimeWait(primary)) {
            return primary;
        }
        if (isTimeWait(partner)) {
            return partner;
        }
        return null;
    }

    private static boolean isHtmlWait(ElementMatch match) {
        return match != null && !match.isPlaceHolder() && match.elementTypes.contains(ElementType.HTML_ELEMENT);
    }

    private static boolean isTimeWait(ElementMatch match) {
        return match != null && !match.isPlaceHolder() && match.elementTypes.contains(ElementType.TIME_VALUE);
    }

    private static Duration softDuration(ElementMatch time) {
        return delta(time.getValue().asNormalizedText()).toDuration();
    }

    private static Instant stepStart() {
        StepExtension step = getRunningStep();
        if (step != null && step.startTime != null) {
            return step.startTime;
        }
        return Instant.now();
    }

    private static boolean pastStepMaxTime(Instant started) {
        Duration cap = StepData.effectiveTimeout();
        if (cap == null || cap.isNegative() || started == null) {
            return false;
        }
        return Duration.between(started, Instant.now()).compareTo(cap) > 0;
    }

    /** Null when the hard cap is absent or negative (unlimited). Zero means it is already due. */
    private static Duration stepMaxTimeLeft(Instant started) {
        Duration cap = StepData.effectiveTimeout();
        if (cap == null || cap.isNegative() || started == null) {
            return null;
        }
        Duration left = cap.minus(Duration.between(started, Instant.now()));
        if (left.isNegative() || pastStepMaxTime(started)) {
            return Duration.ZERO;
        }
        return left;
    }

    private static long elementWaitSleepMillis(Instant started, Duration soft) {
        long sleep = 3000;
        Duration hardLeft = stepMaxTimeLeft(started);
        if (hardLeft != null) {
            sleep = Math.min(sleep, Math.max(0, hardLeft.toMillis()));
        }
        if (soft != null) {
            Duration softLeft = soft.minus(Duration.between(started, Instant.now()));
            long softMs = softLeft.isNegative() ? 0 : softLeft.toMillis();
            sleep = Math.min(sleep, softMs);
        }
        return sleep <= 0 ? 1 : sleep;
    }


    public void textOperation(PhraseData phraseData, boolean shouldClear, boolean shouldEnterText) {
        textOperation(phraseData, shouldClear, shouldEnterText, false);
    }
    public void textOperation(PhraseData phraseData,
                              boolean shouldClear,
                              boolean shouldEnterText,
                              boolean enterKeys) {
        int repetition = phraseData.getRepetition();
        boolean waitOnPageLoad = !phraseData.nextSemicolon();
        // Keep your original semantics:
        // - if browserElement != null -> act once with null element
        // - else -> use htmlElementMatches; if empty -> act once with null element
        List<ElementMatch> elementMatches =
                (phraseData.getBrowserElement() != null) ? List.of() : phraseData.getClosestWebElementMatches();
        // Precompute values once (so we don't re-walk value matches per input)
        List<ValueWrapper> valuesToEnter = phraseData.getValueTypeEntryElementMatches()
                .stream()
                .map(ElementMatch::getValue)
                .toList();

        phraseData.result = Attempt.run(repetition, 500, () -> {
            int count = 0;
            if (elementMatches == null || elementMatches.isEmpty()) {
                if (phraseData.getElementMatches().size() > 1 && phraseData.getElementMatches().get(1) instanceof PlaceHolderMatch placeHolderMatch) {
                    placeHolderMatch.elementMatcher = new ElementMatcher().mustMatchAll(ElementType.HTML_ELEMENT);
                    elementMatches.add(placeHolderMatch);
                } else {
                    // If no matches, do the operation once with null (no looping hacks).
                    applyTextOps(null, valuesToEnter, shouldClear, shouldEnterText, enterKeys);
                    if (waitOnPageLoad) {
                        safeWaitForPageReady(getCurrentDriver(), Duration.ofSeconds(60), 300);
                    }
                    return true;
                }
            }

            for (ElementMatch inputMatch : elementMatches) {
                // If match is null, do the operation once with null and continue.
                if (inputMatch == null) {
                    applyTextOps(null, valuesToEnter, shouldClear, shouldEnterText, enterKeys);
                    if (waitOnPageLoad) {
                        safeWaitForPageReady(getCurrentDriver(), Duration.ofSeconds(60), 300);
                    }
                    continue;
                }
                List<ElementWrapper> wrappers = inputMatch.getElementThrowErrorIfEmptyWithNoModifier();
                // If wrappers empty, do the operation once with null (matches your prior behavior).
                if (wrappers == null || wrappers.isEmpty()) {
                    applyTextOps(null, valuesToEnter, shouldClear, shouldEnterText, enterKeys);
                    if (waitOnPageLoad) {
                        safeWaitForPageReady(getCurrentDriver(), Duration.ofSeconds(60), 300);
                    }
                    continue;
                }
                for (ElementWrapper wrapper : wrappers) {
                    ElementWrapper webElement = (wrapper == null) ? null : wrapper;

                    if (waitOnPageLoad && count > 0) {
                        safeWaitForPageReady(getCurrentDriver(), Duration.ofSeconds(60), 300);
                    }

                    applyTextOps(webElement, valuesToEnter, shouldClear, shouldEnterText, enterKeys);
                    count++;
                }
            }
            return true;
        });
    }

    private void applyTextOps(ElementWrapper webElement,
                              List<ValueWrapper> valuesToEnter,
                              boolean shouldClear,
                              boolean shouldEnterText,
                              boolean enterKeys) {

        if (shouldClear) {
            clear(getCurrentDriver(), webElement);
        }

        if (!shouldEnterText) {
            return;
        }
        for (ValueWrapper value : valuesToEnter) {
            String text = value.toString();

            if (enterKeys || value.type == ValueWrapper.ValueTypes.BACK_TICKED) {
                sendComplexKeys(getCurrentDriver(), webElement, text);
            } else {
                typeText(getCurrentDriver(), webElement, text);
            }
            waitMilliseconds(300);
        }
    }


}
