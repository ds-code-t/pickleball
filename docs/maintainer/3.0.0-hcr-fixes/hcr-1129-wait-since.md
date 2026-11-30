# HCR-11 chat wait cursor

On the 2026-11-29 headed consumer retest of build a5ea386, A sent the question before H started waiting. H timed out because the wait used the latest stored message at startup as its baseline.

Accept an exclusive chat message ID in `wait --condition=new-message --since=<cursor>`. Capture the ID before A sends, using `chat-read` on the same session and channel. A cursor of zero covers an empty history. The first check searches retained messages, then the existing wait lane uses the chat push signal. The wait keeps the source filter, reply fields, and read state. Omitting the flag still starts from the chat head at wait startup.

The cursor applies to new-message waits. Chat delivery, chat polling, other wait conditions, and Gherkin are outside this change. A separate helper client will read a baseline, let A post, and then verify the explicit cursor finds the message while the default wait times out. Run the existing chat push and cursor tests and repeat the sequence in headed Chrome.
