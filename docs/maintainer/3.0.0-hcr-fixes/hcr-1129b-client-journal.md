# Client journal lock and standalone lag

HCR-17 / bug 10. A standalone client printed a SQLite `AccessDeniedException` stack from `PickleballWorkbenchLauncher.finish` → `CrossStore.writeJournal` while other clients ran, and took 15.8 s of wall time for a 12 ms reply (29.5 s for a 9.6 s wait).

## Consumer symptom

The reply itself was fast. The process wall time was not. Stderr showed a Java stack whose frames ran through `finish` and `writeJournal`. The verb's exit code was the verb's own code.

## Root cause

`CrossStore` opened `cross.db` in `journal_mode=DELETE` with `busy_timeout=5000`, and that timeout was applied on the statements after connect. A second client that held the file (a batch client writing the same journal, or a Windows delete of the rollback journal) made the standalone client's finish path wait out that cap and then print `error:` / `fix:` on every failure. On this PC a child that only called `CrossStore.journal` while another connection held `BEGIN EXCLUSIVE` took **8034 ms** and still printed those two lines (`quiet-journal-ms=8034` in `CrossStoreTest`, before the fix). The same child without the lock is the existing DLL-cleanup client, about **0.6 s**.

The stack is the SQLite JDBC loader's `Failed to delete old native lib` log. Cleanup scans `org.sqlite.tmpdir` (otherwise the process temp directory) and `Files.delete` throws `AccessDeniedException` for a DLL another JVM has loaded. The log line includes the caller's frames, so it names `writeJournal`. Logback and JUL were already filtered; a different SLF4J binding still prints the stack to stderr.

## Fix

The journal write retries three times with a 200 ms busy cap and a 40 ms pause, then drops the row. The skip does not change the exit code. `pkb_journal_log=on` (or `PKB_JOURNAL_LOG`) prints one `journal: not written` line. With the toggle off, the skip is silent. During the attempt, stderr drops an `AccessDeniedException` or `org.sqlite` loader stack and passes other lines through. Explicit `cross` commands still return `error:` when the file cannot be opened; their busy cap is 1 s.

The cross-store file uses WAL. When `org.sqlite.tmpdir` is unset, the native library goes into a new empty directory so one client does not try to delete another's DLL. An explicit `-Dorg.sqlite.tmpdir` is left as the caller set it.

## Compatibility

`pkb_journal=off` still writes nothing and does not create the file. Notes, links, and journal list/retain keep their `error:` / `fix:` results. Journal rows still store the verb and the args hash, not the raw arguments. A secret-shaped note is still rejected.

## Tests

`CrossStoreTest.journalFileUsesWalMode` checks `PRAGMA journal_mode=wal` and that the journal busy cap is at most 500 ms. `CrossStoreTest.lockedJournalDropsTheRowWithoutStderrOrAnExitChange` holds `BEGIN EXCLUSIVE` and runs a child the way `finish` journals: exit 0, no stack, no `error:` line, and one `journal: not written` line when the toggle is on. `journalNativeCleanupOmitsAccessDeniedStack` still requires a successful row and no DLL stack when the temp directory is set explicitly.

## Headed check for Dan

Run two clients against one project. Leave a `batch` client looping a short verb, and run a standalone verb whose reply is a few milliseconds. The standalone process should return without an `AccessDeniedException` stack. `pkb_journal_log=on` may print `journal: not written` if the file was busy. The verb's exit code stays the verb's code.

## Measurement on this PC

Windows, Java 21, `CrossStore.journal` child while another connection holds `BEGIN EXCLUSIVE` on that `cross.db`.

| | Wall time | Stderr |
| --- | ---: | --- |
| Before | 8034 ms | `error: session journal was not written` and a `fix:` line |
| After, toggle off | 1574 ms | no stack and no `error:` line; exit 0; the locked write is dropped |
| After, `pkb_journal_log=on` | 1589 ms | one `journal: not written` line and no stack |

The remaining time is the child JVM. The 5 s busy wait is gone. An unlocked journal child (`journalNativeCleanupOmitsAccessDeniedStack`) stayed at 643 ms.
