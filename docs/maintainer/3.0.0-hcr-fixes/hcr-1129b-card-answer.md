# Answered question cards leave the query

## Consumer symptom

HCR-16 on the 2026-11-29 r2 retest. A text card that has just been answered still matches `act --query=pkb-answer` while it shows `Answer sent` for about 1.5 seconds. The next card's field is `ambiguous`. Both hits are text boxes named `pkb-answer` with purpose `card-input`. One card state is `answered` and the other is `open`.

## Root cause

`answer` in `pkb-runtime.js` appends the result line and sets `data-pkb-card-state=answered`, then leaves the field and Send button in the card until the close timer. The field keeps `aria-label=pkb-answer` and `data-pkb-purpose` `card-input`. `act --query` matches that accessible name, so the answered field ties with the new one.

## Fix

When the result line is added, the card's inputs and buttons drop `aria-label`, `name`, and `data-pkb-purpose`, are disabled, and are hidden. Choice labels are cleared the same way. The result line stays for `ANSWER_CONFIRM_MS` (1500), then the card closes. A following card is the only `pkb-answer` and `card-send` match.

## Compatibility

An open card still exposes `--query=pkb-answer`, `--purpose=card-input`, and `--query=Send --purpose=card-send`. Enter still submits a non-blank field. A blank field still does not submit. Sensitive answers still store `filled` and the result line is `Answer sent` without the value. The stored answer is unchanged. Chat Send is still `--purpose=message` or the composer, not `card-send`.

## Tests

`HcrLiveFixesTest.answeredCardLeavesTheNextPkbAnswerUnambiguous` follows the report: answer the first text card, keep it on the result line, open a second text card, and type into `pkb-answer`. Before the fix that act exited 1 with `ambiguous` and two `pkb-answer` candidates. The same class still covers the open-card field, card Send versus the Chat composer, and Enter submit.

## Headed check

With the Chat panel open, ask a text card and submit it with `act --kind=press --query=pkb-answer --value=Enter`. While `Answer sent` is still on screen, ask a second text card. `act --kind=type --query=pkb-answer` types into the second card only, and `find --query=Send --purpose=card-send` returns that card's Send button.
