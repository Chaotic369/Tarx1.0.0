# Next song, fade, playback state, lyrics

## Next song and fade
- Fixed: lining up the following song cut the fade off at once.
- Fixed: after the first fade, later songs were never pre-loaded.
- The old song stays up until the new one is audible, then fades (1.2 s on skip, 5 s at song end).

## Auto change
- Empty mix: falls back to more songs from the same channel, then retries; old songs repeat rather than stop.
- A song that will not start is retried after 4 s and skipped after 15 s.

## "Playing" but silent
- Loading or blocked songs no longer show as playing; a failed start shows paused.
- "Play" confirms the song started before saying so.

## Lyrics
- Order: lrclib, then YouTube Music, then a looser lrclib match (same name and length).
- Hindi and other scripts are romanized (Android 10+).
- If nothing is found, tap the message to search the web.

Not built or tested on a phone. The lyrics services were not reachable from the build workspace.
