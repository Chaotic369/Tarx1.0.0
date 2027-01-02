# Fast captions, continuous recogniser, no sounds

- Gemini Live mode: a plain "tap X" runs from the fast captions; the main transcript and the model do not repeat it.
- System recogniser (instant on): it restarts before the command runs, not after, and at once after silence.
- The recogniser's start / stop sound is muted (not while music plays). Tarx's own confirm beep is removed.
- A new spoken request now replaces a running AI-handled one in this mode.

Not built on Android or run on a phone.

## Open session (Android 13+, instant on)
- ContinuousMic records the mic and streams it to the system recogniser: no restart between phrases, no start / stop sound.
- Falls back to restart-per-phrase if the recogniser rejects it, or returns nothing after 4 s of clear speech.
