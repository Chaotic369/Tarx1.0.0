# Gestures, JioSaavn next, compact home

- A spoken gesture runs once (4 s window). Old gestures and recorded touches are cleared once on first start.
- Save refuses names and shapes that clash. AI tool `tarx_gesture` lists, plays, teaches and deletes.
- Teach panel no longer covers the keyboard.
- JioSaavn: next song has a fallback and fetches on demand.
- Smaller to-do, status bar and music card.

Not built or tested on a phone.

## Round 2
- Gesture panel: themed, keeps unsaved draft, has an explanation field, voice save; never saved as an action.
- Smaller centred pill that sticks to corners. Search and music cards use the overlay fill, no outline. File manager toolbar padded.

## Accuracy mode
- Only in Accuracy mode: no early firing from partial words (no-wait, Vosk, shortcuts, instant, live song), plus strict check-before-act rules for the AI. Other modes unchanged.
- Accuracy mode screen reading: longer settle, fresh screenshot, tree + OCR merged, hot cache and remembered positions not used to tap, tap numbers re-checked.

## Hands-free tasks
- Silent while working, more retry routes, longer watchdog, screen kept on, one password per app.
