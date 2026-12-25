# Hot cache not firing

- Live captions: a missing final no longer leaves the previous command's position in place, which swallowed the next command.
- Tarx's own card appearing or resizing no longer marks the cached screen positions as moved.
- When the cache is behind, the app is asked for that one name, so the tap can still run at once.
- Taps click the element directly; the press-and-lift gesture is the fallback.
- A button whose icon and caption share a name counts as one target.

- Local mode (Android recogniser and Gemini transcribe) has the same missing-final fix.

The caption logic was run on a JVM. Not built as an Android app or run on a phone.

## Element mapping

- Hint and tooltip text name otherwise blank fields and icons. Ids such as newTabButton read as "new tab"; search fields answer to "search bar".
- Children of a container marked invisible are still read.
- OCR text survives small screen changes (2 s); plain text mentioning a word no longer hides the OCR match.
- AI screen naming gets a picture on animated screens, waits 0.8 s between requests, and retries after 10 s (rate limit: what the server says, else 30 s).
- Timing logs show "hotcache" (element counts) and "screen.map" (names or the error).
- Screen naming still gets the picture while Tarx's card is open (it covered more than the old 8% limit). Icons under the card are not named.
