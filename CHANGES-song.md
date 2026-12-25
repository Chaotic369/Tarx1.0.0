# Song playback

- A newer song or stop cancels an older load (two loads could keep replacing each other; stop could be undone).
- A web view process crash no longer takes the app down.
- Videos that refuse embedding are remembered and open on the watch page directly.
- An id that failed to play is dropped from the cache.
- The backup search joins after 0.5 s (was 1.2 s).

Not compiled or run on a device.
- While "play X" is being said, the song is buffered muted and paused, then only resumed. Uses extra data.
- "Stop" no longer reloads the player.

## Native player (personal build)
- Songs stream through ExoPlayer, no web view. A second player buffers the next song while it is being said.
- Stream addresses: NewPipeExtractor v0.27.1 (unofficial; against YouTube's terms; GPL-3.0). Not in the Play build.
- Falls back to the web player on any failure.
