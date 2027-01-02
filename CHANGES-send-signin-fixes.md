# Send, sign-out and CAPTCHA fixes
Not built into an APK or tested on a phone. Only syntax was checked, plus a small test of close-name matching.

- WhatsApp/Telegram: after a message request, Send is tapped only if that person's chat is open and the box holds exactly that text.
- Spoken "sent / done" is held and dropped when the result is not proven.
- Close names (Saurabh / Sourabh): asked about once before messaging.
- "Yes" confirmations and sign-out: the checklist's original request counts; a button is re-found by name if numbers move.
- Chat-list search bar is no longer treated as an open chat.
- CAPTCHA: not filled. Tarx does not tap it, tells you, and continues after you solve it.
- Account switching and checkpoint wording: prompt guidance only, not enforced in code.

Files: assistant/LiveSession.kt, LiveSessionPrompt.kt, ContactMatch.kt, executor/ChatVerifier.kt
