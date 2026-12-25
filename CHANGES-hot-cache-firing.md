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
- OCR splits a row of tabs into separate tap points, and keeps text that Tarx's card now covers.
- A tap heard before its button is cached fires when it appears (within 2 s), unless the model has already started acting.
- After a change while listening, the screenshot is retaken at Android's pace (0.5 s on Android 14+) instead of every 1.1 s. Timing logs show how long the tree and OCR reads take.
- Screenshot gap on Android 14+ is 0.36 s (Android's limit is 0.333 s). With one full-screen app window and no keyboard, only that window is captured, so Tarx's card hides nothing.
- Accessibility events arrive after at most 10 ms (was 50 ms).
- "play X" searches while the name is being said. A 4-word name plays at once; 1 to 3 words play 0.2 s after they stop changing (can cut a slowly said name short; a longer one then replaces it in Gemini Live), or sooner on the final text.
- Gemini transcriber (Live captions and local transcribe): after 0.2 s of silence the app sends audioStreamEnd, so the final text comes without the server's own wait.
- Local mode (Android recogniser and Gemini transcribe): songs start on the first partial words with no wait and are replaced as the name grows.
