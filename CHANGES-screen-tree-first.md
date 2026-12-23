# Accessibility tree first when the screen "cannot be read"

- A screenshot counts as blocked only if it is flat AND black (or Android reports a secure window).
- "PIN code" on an address form no longer counts as a secret PIN screen. Password fields and UPI/MPIN screens still do.
- Blocked or failed screenshot messages now tell the model to use tap_node / type_text, then scroll and re-read, before handing over.
- If the model says "I can't" after only a failed screenshot, it is pushed back to the screen list (cloud Live mode only).

No server side in this project. Not built or run on a device here.

## Changed lines only (cloud Live mode)

- After a step, only changed element lines are sent when the list keeps the same numbering and under 30% changed.
- The full list is sent on read_screen, look_screen, a failed step, an app change, a new request or connection, and at least every 4th time.
- Several tool results in one batch now carry the screen once.
