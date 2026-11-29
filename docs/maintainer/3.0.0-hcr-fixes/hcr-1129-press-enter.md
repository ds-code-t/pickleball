# Enter in page fields

The November 29 consumer retest of build `a5ea386` reported that `act --kind=press --value=Enter` returned `not applied` in page and question-card fields. The panel composer already worked. Bug 10 added question-card submission and a live regression.

Confirm that the target took focus, then send native Enter through CDP. Include the carriage return on keydown so Chrome can perform implicit form submission. Count successful delivery as applied even when the handler leaves the visible page unchanged. Existing disabled and blocking-overlay checks still apply. With CDP input disabled, Enter is refused because the JavaScript click fallback cannot send a native key. Other keys and Gherkin are outside this change.

The live regression uses the human CLI on a normal input whose keydown handler only increments a JavaScript counter. Before the fix, Chrome fired the trusted handler and the CLI still replied `not applied`. The test also checks implicit form submission and the equivalent W3C input action. Run the existing live question-card and composer tests alongside it.
