# Hot cache changes

- Instant taps are refused after a window switch or scroll until the screen is re-read, and look the element up again at run time.
- Background refresh can no longer be postponed forever by a screen that keeps changing.
- A change that lands during a tree walk leaves the snapshot marked dirty.
- Idle content changes refresh the RAM cache about once a second (not written to the element catalogue). Costs some battery.
- Static app shortcuts are indexed: "open <shortcut name>". Ambiguous and payment names are skipped.
- Fuzzy app lookup and window commands use the cached app list, rebuilt on package changes.
- Manifest now declares the launcher <queries> entry.

Not covered: dynamic and pinned shortcuts, arbitrary exported activities.
Not yet built or run on a device.

## Second round
- A tree read of an unchanged screen no longer expires after 2.5 s.
- While listening: screenshot + on-device OCR are kept in RAM (at most one per 1.2 s, not on password or secure screens). Sent to the model only when it looks at the screen.
- "tap X" falls back to OCR text when the accessibility tree has no X.
- Instant mode: saying only a button's full name taps it, except risky ones (pay, send, delete, ...), which need "tap".
- The front app's named exported screens are indexed for "open <screen>".

## Third round: AI screen mapping
- While listening, each changed screen goes to gemini-flash-latest (element list, plus screenshot when the screen is still). Its names for elements are cached per screen.
- At most one request per 3 s; a screen already mapped is not sent again; 60 s back-off on errors.
- Not sent: password/PIN screens, banking and payment apps, system UI, protected screens, offline-only mode.
- On by default. Say "screen mapping off" to stop it.

## Fourth round: speed (replaces the AI timing above)
- Tree refresh wait: 30 ms after a window switch, 50 ms after other changes while listening.
- Screenshot, OCR and AI no longer block the tree refresh. Screenshot gap 0.5 s on Android 14+, 1.1 s older.
- AI only for screens with unnamed tappable elements, on gemini-3.5-flash-lite with a 640 px image; 0.8 s minimum gap, 2 in flight.

## Fifth round: no wait, music
- "No wait" is now on by default: no hold for longer app or button names, no added delay on screen refresh or AI requests.
- Still waited for: end of speech, search/play queries, unfinished numbers, calls (450 ms), app loading inside tasks, Android's screenshot limit.
- Default player is "Tarx direct" (plays inside Tarx). Existing choice is replaced once.

## Sixth round: screen memory
- Only the current and previous screen are kept in RAM (not password, banking or payment screens), including AI names.
- Right after switching back to an app, a remembered name is tried immediately against the live screen. Old positions are never replayed.
- A tap missing from the cache tries a one-element lookup before a full read or screenshot.
- read_screen also gives the model a short note of the previous screen.

## Seventh round: stay in the background
- Closing the orb or ending Live keeps the process running through the standby service (also started with the accessibility service).
- The on-device model stays loaded between sessions; freed only when Android is critically short of memory.
- The cloud voice connection is warmed again after a session ends.
- Android or the phone maker can still stop the app (force stop, aggressive battery savers).
- Spoken words match labels loosely (filler words, spacing, a few synonyms, one letter off), only when exactly one fits and never for risky buttons.
