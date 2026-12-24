# Speed and accuracy

## Screen steps now wait for the phone
`gemini-4-live` (the default) and `gemini-3.8-live` do not wait for a tool call unless its declaration says `BLOCKING`. Tarx never set this, so the model could talk, or act again, before a step had finished.

- 90 of 93 tools are now `BLOCKING`. `chess_play`, `tarx_dev` and `git_manage` stay non-blocking because they can take minutes.
- Other models are left as they were (Extended Thinking refuses `BLOCKING`, 2.5 already blocks).
- If the server refuses the setup, the existing retry drops the field.

Watch for: speech or a loud noise during a step can now cancel that call on the server. The app already carries on after a noise, and a cancelled send or tap repeated exactly within 15 seconds is not run twice.

## Less repeated text per step
`user_request`, `plan` and `user_rules` were attached to every tool result. Now they go once per batch, and the rules once per request or when they change. The rules are still in the system instruction.

## Local mode learns repeated tasks
`learnRepeat` was only reachable from a path Local mode never takes. Now a multi-step request that succeeds twice is saved and replays with no model call (never money, sending or deleting).

## Checked
- `tools/ToolBehaviorTest.kt`: 9 checks pass (Kotlin 2.0.21).
- The tool marking, run on the real tool schema: 90 marked, 3 not.
- The rules reminder logic: 6 checks pass.
- Not checked: the APK was not built here and nothing was run against Gemini or a phone.

## Try on the phone
1. A harmless multi-step task ("open Settings and turn on dark theme"): it should not say done early.
2. Talk over a long step: the task should continue without repeating itself.
3. Compare the Speed report before and after.

## Next
93 tools is far above Google's advice of 10 to 20. A small core set, with the rest loaded when needed, is the next step.
