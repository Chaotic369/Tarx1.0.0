# Local mode: typing and firing speed

- "type chandan press enter" now works on the phone (new `assistant/TypeCommand.kt`). Also "type X" and "X type karo". The text box must be focused.
- With Enter, it runs as soon as "enter" is heard.
- No added wait: commands, app names, scrolls, button names and songs fire as soon as they form (Instant mode on). Calls, messages, alarms, timers and saved actions still wait for the end of speech. Trade-off: a half-heard number or app name can fire ("volume 5" before "50", "Google" before "Google Maps").
- The transcript speed itself comes from Android's recogniser and is unchanged.

Only the text parsing was run on a computer. The app was not built or tested on a phone.
