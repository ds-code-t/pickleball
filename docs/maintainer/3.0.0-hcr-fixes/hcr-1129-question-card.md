# HCR-16 text question cards

In the November 29 consumer retest, the Your-code prompt supplied the field's accessible name, both Send buttons matched the same query, and Enter returned `not applied`.

Expose `pkb-answer` as the field's accessible name and keep the visible prompt as its accessible description. Retain `--purpose=card-input` and give the card's Send button `--purpose=card-send`. Route Enter in the card field through the same form submission as Send. Keep blank-answer rejection and sensitive-answer redaction. Generic page-field Enter remains in hcr-c-input.

Exercise the live CLI with the Chat panel open. Check the field query, click Send with the card purpose while the Chat composer has a draft, and press Enter on a separate text card. Check the answers through `ui-poll` and verify that the Chat draft was never sent. Before the fix, the field and Send queries failed with `not found`, and the Enter case failed with `not applied`.
