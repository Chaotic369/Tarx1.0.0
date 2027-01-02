# Typing waits longer for the text box

- `type_text` now waits up to 8 s for the text box (before: 4 s) and continues as soon as it appears.
- Instant mode's 0.6 s limit no longer lists typing. It had no effect there: typing already waited at least 4 s.
- A text box that never appears now takes 4 s longer to be handed back to the AI.

Not compiled or run on a device.
