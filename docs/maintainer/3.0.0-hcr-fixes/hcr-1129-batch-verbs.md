# Batch verb coverage

The 2026-11-29 consumer retest found that batch rejected help, ARIA snapshots, page history, emulation, and drop. The batch help page gave no command list.

Keep the controller path from [batch-client.md](batch-client.md) and run finite browser protocol commands through the standalone CLI dispatcher in the same batch client. Those commands keep their session and human-lock checks and use the same protocol host as standalone calls. Help runs locally. Publish the same eligibility rules in help and the verb inventory. Add a batch column to the tabular catalog and a batch field to its JSON rows.

Each line runs independently and returns one flushed envelope. Protocol JSON stays structured inside the envelope. The batch continues after errors and returns the first nonzero exit code. Browser changes take effect in order with no rollback. Streaming rows need their own output stream, recursive batches need their own input and output, and lifecycle commands can tear down the controller used by later rows. Store, engine, and other standalone command families are outside the controller and browser protocol scope. Standalone invocation, the controller wire protocol, and Gherkin retain their existing contracts.

Test help, rejection, session checks, and continued processing through the CLI. In a Chrome fixture, batch ARIA, page history, emulation, and drop and verify the browser results. Rerun the existing batch and catalog tests on Windows. In headed Chrome, repeat HCR-07, HCR-42, HCR-56, and HCR-59 with the corresponding finite browser calls sent through batch.
