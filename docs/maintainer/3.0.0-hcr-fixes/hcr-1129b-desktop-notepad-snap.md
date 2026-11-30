# HCR-72 desktop snap of Windows 11 Notepad

## Consumer symptom

Bug 7 in `reports/pkb-hcr-2026-11-29-r2.md`. `desktop type` names the control "Text editor" and `desktop close` exits Notepad, but `snap --target=desktop:app=Notepad` lists neither the edit control nor the typed text.

## Root cause

`snap` published only roles in the interactive set (button, textbox, link, and the rest). Windows 11 Notepad is an AppX RichEdit. UI Automation reports it as ControlType.Document named "Text editor", and `mapRole` keeps that role as `document`. Type already accepts a document. Snap dropped it.

The capture walk also never read the text. `Emit` wrote the accessible name and not ValuePattern or TextPattern, and `DesktopAnnotations` ignored `VALUE` lines, so `nodeValue` stayed empty. A later snap is a new session (`desk-Notepad`), so the text stored in memory by `desktop type` is not the text snap reads.

## Fix

The desktop snap walk keeps interactive controls and a document, edit, or text target. Windows capture, for those roles, reads ValuePattern and otherwise TextPattern (capped at 200 characters) and writes a `VALUE` line. A password control also writes `ATTR password=true`. Snap prints that text as `value=`. A password attribute, a password role, or a secret name (the same name rule as aria-snap) prints `value=redacted`. The tree still holds the raw text. Browser snaps are unchanged.

## Compatibility

Gherkin, step annotations, and browser snap rows are unchanged. A fixture document that was omitted is now listed. A desktop diff includes that control and shows a secret value as the word `redacted`. `desktop:app=` and `desktop:app~` stay the same target.

## Tests

`CompactSnapshotTest.desktopSnapListsTheDocumentAndItsText` failed before the filter change: the fixture snap listed only the Close button. `LiveDesktopTest.atspiRepliesAndLineTreesMapOntoTheSharedNode` failed before `VALUE` was applied: `nodeValue` was empty. `NotepadSnapLiveTest.snapListsTheNotepadDocumentAndTypedText` opens Notepad, types `pkb-snap-marker`, snaps `desktop:app=Notepad`, and closes it.

## Headed check for Dan

Close any Notepad window. Then:

```
pkb domengine desktop launch --exe=notepad.exe --name=Notepad
pkb domengine desktop type --id=<id> --role=document --name="Text editor" --text=desktop-typed
pkb snap --target=desktop:app=Notepad
pkb domengine desktop close --id=<id>
```

The snap lines include a document named "Text editor" with `value=desktop-typed`. A control named Password shows `value=redacted` and not the typed secret.
