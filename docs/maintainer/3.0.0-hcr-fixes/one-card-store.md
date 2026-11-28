# HCR-9 one card store

The consumer could see a page question that the stored-card answer command could not find. The bridge made that case work while keeping a process-local page index, a browser trail, and the persisted card list. Typed questions could still be missing from the trail, and waits and polls could disagree.

Use the persisted question records for identity, validation, answers, and the recent list. Record the asking run and presentation state on the same record. The page renders questions and emits input. Keep both ask forms, the existing page and typed reply shapes, cross-run answers, and the answer event stream. Read existing stored records in place. Keep sensitive page answers redacted. Other overlays and card-like UI controls are outside this change.

Exercise both ask forms through public commands, including headless typed cards and live Chrome rendering, then check answer waits, polls, and chat-read recent cards. Retain the original cross-run and invalid-choice assertions.

Recent listings preserve the existing `ask-<id>`, title, state, timestamps, and choice fields and the eight-card limit. A same-session re-ask replaces the old record and clears its answer. A per-question token keeps delayed browser events from answering a replacement card. The overlay event stream remains available to event consumers and retained runs can still recover a legacy answer from their event logs when there is no question record.

The headed check is catalog HCR-16 and HCR-18. Send a typed confirm via the page and answer an `ask --say` question from an unlocked controller. Compare the answers and states in `answer-wait`, `ui-poll --id`, `chat-read`, and browser `snap`. `ask-answer` remains a control-tier verb. The old live test turned on Human Mode for its answering helper, so its setup now explicitly switches that helper to control mode before exercising the same assertions.
