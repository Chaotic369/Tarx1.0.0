# Instant song replay, faster and more accurate element mapping

## Play song (personal build, "display over other apps" allowed)
- The 3 most recent other songs stay loaded and paused, so starting one is only "go".
- Streamed audio is saved on the phone (up to 256 MB) and replays without looking up the stream again.
- Song names match however they are spaced or scripted.
- Live: a song looked up before no longer waits 100 ms for more words.
- New songs still need the network; 10-20 ms is not possible for them.
- Speed log: `song.sound` (accepted) and `song.audible` (sound started).

## Element mapping
- Names are indexed once per screen read.
- A button and the icon inside it with the same name count as one target.
- "back" finds "Navigate up", "settings" finds "Preferences", "wifi" finds "Wi-Fi".
- Hindi vowel marks are kept, so different words no longer collide.
- On-screen text that is exactly the word beats a button that only contains its letters.
- While the screen is unchanged, a tap uses the cache first.
- No wait on: a whole button name said alone runs after 100 ms (was 280 ms).

Compile-checked against Android 35 and Media3 1.8.0 source. Not built as an APK or run on a phone.
