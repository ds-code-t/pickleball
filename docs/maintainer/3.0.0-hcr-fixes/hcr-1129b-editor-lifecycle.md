# HCR-1129b editor lifecycle

Symptom. After `record --stop`, the step editor stayed on the page. `record --popin --panel=editor` put it back, and it covered page controls (`Load data` was refused as `covered`) until someone closed it by hand. HCR-38 and HCR-39.

Root cause. `editorWanted` treated any saved script or step list as a reason to open the editor, including `status=stopped`. `record --stop` still arms the page with that script, so `editorSync` called `editorOpen`. `popIn` and `popOut` of the editor did the same when the panel map said `page` or `window`.

Fix. A stopped arm closes the editor and its popped-out window and does not open it again. The editor opens only while status is `recording` or `paused`. `record --stop` replies `editor=closed`. `record --popin --panel=editor` and `record --popout --panel=editor` while stopped are a no-op that replies `no active recording` and do not change the panel map. Chat pop-in and pop-out are unchanged. A paused recording is still active.

Compatibility. Pop-out and pop-in of the editor during `recording` or `paused` still return `where=window` / `where=page`. Editor edits, save, load, and export are unchanged. The page runtime edits stay inside `record`, `editorWanted`, `popIn`, and `popOut`.

Tests. `StepEditorTest.stopClosesTheEditorAndALaterPopInDoesNotReopenIt` follows pause, pop-in, stop, pop-in, pop-out, and chat pop-in. Before the fix, stop's reply had no `editor=closed`.

Headed check for Dan. HCR-38. Start a recording, pop the editor out and back in, then `record --stop`. The editor leaves the page. `record --popin --panel=editor` says `no active recording` and Load data stays clickable. Pause, pop the editor in, and it is still on the page.
