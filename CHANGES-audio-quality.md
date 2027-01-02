# Audio quality shown and spoken

- Quality is not shown on the music card or notification; Tarx tells it only when asked (Exo Instant).
- Ask "what audio quality is playing" / "gaana quality" / "kitne kbps": Tarx answers (local and AI, via system_action media=quality).
- Tarx direct, YouTube app and Spotify do not report quality; Tarx says so.
- YouTube bitrates are the nominal figure for the stream format, hence "about".

Not compiled or run on a device.

## Measured bitrate
- Exo Instant now shows the real average bitrate (file size / duration) as "N kbps measured"; falls back to "about N kbps" when the size is unknown.
