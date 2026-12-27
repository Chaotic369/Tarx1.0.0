# Music switching, Next, restarts, music settings

## Voice commands
- "Change music to YouTube": songs open in the YouTube app.
- "Use Tarx direct" / "change music search to Tarx direct": plays inside Tarx.
- "Change music search to YouTube": Exo Instant, YouTube source.
- "Change music search to JioSaavn": Exo Instant, JioSaavn source.

## Next
- Exo Instant now buffers the next song in advance.
- Tarx direct fade on Next: 1.2 s -> 0.3 s.
- Nothing lined up: fetches the mix and moves on; page reload only if the mix is empty.
- Exo Instant: a song that fails is skipped (max 3).
- A second "next" within 0.7 s is ignored.

## Restarts
- Asking for the song that is already loaded resumes it instead of starting over.

## Settings
- Music card has 4 collapsible groups: player, source, quality, voice commands.

Not compiled or run on a device.
