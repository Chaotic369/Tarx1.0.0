# Fix 2: browser commands fire on the phone in Gemini Live

While Tarx's browser is open and on screen, its phrases run from the transcript without waiting for the AI.

- Wait after the last word: 0.25 s for fixed commands, 0.45 s for click / download / type, 0.9 s for send.
- The AI's repeat of the same action is answered without running it again.
- "click X" or "type X" with no match in the page is tried as a phone tap or typing, then handed to the AI.
- Two-step sentences ("click download and then go back") are left to the AI.
- Unchanged: "scroll up/down" and "go back" stay on the phone's own path; read page, read reply and which account stay with the AI.
- Off in Accuracy mode and with "AI first" on.
- Also fixed: "split screen" no longer searches the web for "screen" when Tarx is in front.

New file: browser/BrowserPhrases.kt (the phrase rules, moved out of BrowserVoice.kt).
Phrase rules: 25 cases pass on a JVM. LiveSession.kt not compiled, APK not built, not run on a phone.
