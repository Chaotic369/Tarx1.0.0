# v28: silent always-on listening, lighter orb

## Listening (music pausing, beeps, slowness)
- Cause: music counted as speech the recogniser failed to hear, so after about 4 s Tarx dropped its open mic
  and restarted Android's recogniser after every phrase (beep + pause each time).
- Music no longer counts towards that check, and a session that has returned words is never dropped.
- The open silent mic is now used on Android 13+ in every speed mode, not only instant mode.
- If it does fall back, it tries the silent way again after 60 s.
- Phone echo cancelling and noise suppression are attached to the open mic.
- Tap-to-talk mutes the recogniser's chime (not while music is playing).

## Speed
- Home orb: 30 fps at rest, 60 when active, capped at 420 px, paused when hidden.
- Floating orb: 30 fps at rest, no forced high refresh rate.
- Orb colour filter is only rewritten when it changes and is visible.

## Limits
- Android 12 and older cannot feed the recogniser from the app's own mic, so beeps and pauses can remain there.
- Not built or tested on a phone.

## Hot cache (v29)
- While listening, a changed part of the screen (up to 60 elements) is indexed at once and can be tapped before the full re-read ends.
- The tap still re-reads that element and checks its name; risky and duplicated names are refused.
- Accessibility events arrive with no batching delay (was 10 ms).
- Not built or tested on a phone.

## Instant actions (v30)
- "click X" with X on screen now runs as the words arrive (a generic rule had been holding it to the end of speech).
- "hold X", "long press X", "press and hold X" run as the words arrive and long-press the element directly.
- A button name alone ("downloads") runs 0.28 s after the words stop changing.
- A tap on a name not yet readable waits for it, so "search bar" is no longer read as a web search.
- New: "drag X to Y" (runs at end of speech), "zoom in on this", "pinch out".
- In Gemini Live, scroll, swipe, pinch, back/home and safe holds no longer wait for the model.
- Command grammar checked on a computer with a stand-in screen. Not built as an app or run on a phone.

## Icon naming and Live end (v31)
- AI screen naming asks only for the unnamed icons, repeats every 0.35 s (was 0.8 s), and fires a waiting command when the name arrives. Uses more API quota.
- Names of icons with an id or description are remembered per app, so a changed screen does not need the AI again.
- Live end: Tarx is no longer hidden from Recents while Live is on (likely cause of it closing; not confirmed).
- Live, wake-word services no longer crash the app if Android refuses or stops them early.
- Not built or tested on a phone.

## AI naming on every screen update (v33)
- Naming runs on new screens even when Tarx is not listening; with Live off, at most once a second (was 5 s).
- With Live off, a changed screen is screenshotted about once a second (was 3 s).
- Uses more battery and API quota. Not built or tested on a phone.

## Screenshot right after a change (v34)
- The screenshot starts 15 ms after a change; a new screen is sent for naming at once (0.35 s apart at most).
- Android allows one screenshot per 0.33 s (1 s on Android 13 and older), so back-to-back changes wait for that.
- With Live off and a screen that never stops changing, shots stay 1 s apart.
- Much heavier on battery, CPU and API quota. Not built or tested on a phone.

## No screenshot while nothing changes (v35)
- The once-a-second screenshot while listening is removed: a shot is taken only after a screen change, when Live starts,
  or when a command cannot find its target.
- The last shot and its text stay usable as long as the screen does not change.
- Screens that change without telling Android (some games, canvas) are only re-shot when a command needs it.
- Not built or tested on a phone.
