@step-timeout-check
Feature: Step timeout check
  Opt-in check for pkb_stepTimeout. It is not part of @all or @regression.
  Run it only on its own, with a 15 second timeout (the first browser step also starts Chrome):
  mvnw test -Dpkb_runvars.pkb_tags=@step-timeout-check -Dpkb_runvars.pkb_stepTimeout=15s -Dpkb_runvars.pkb_browser=CHROME_HEADLESS
  Expected: the first scenario passes. The other two fail in about 15 seconds,
  each with "operation 'WAIT' failed" caused by "Step exceeded pkb_stepTimeout (15s)".
  Any other failure, such as "sleep interrupted", "Until loop exhausted", or a
  failed ALWAYS RUN ensure, is a regression.

  Scenario: A step under the step timeout passes
    * , wait 3 seconds

  Scenario: A hung step times out, skips the next step, and still runs ALWAYS RUN
    * , save "untouched" as "stepTimeoutPlain"
    * , wait 60 seconds
    * , save "ran" as "stepTimeoutPlain"
    * ALWAYS RUN:
      : * , ensure "<stepTimeoutPlain>" equals "untouched"

  Scenario: A timed-out until pass ends the until loop
    * , until "" equals "done":
      : * , wait 60 seconds
    * ALWAYS RUN:
      : * , ensure "ran" equals "ran"
