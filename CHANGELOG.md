# Changelog

## CHANGES-shot-1050

- Screenshots are at least 1050 ms apart on every path (ShotGate). While a session is on, the hot cache takes one each 1050 ms when the live stream is not supplying frames.

Not compiled, not run on a phone.

## CHANGES-continuous-read

- While a session is on, every screen change is read into the hot cache from both the element tree and the picture (before: picture reading paused while the live stream ran).
- The screen is re-checked even when Android reports no change, in every mode. Nothing extra runs with no session or the screen off.

Not compiled, not run on a phone.

## CHANGES-ai-first-careful

Only while AI first is on:
- Live models reason at HIGH (falls back to normal if the setup is refused). Spoken progress lines no longer count as the end of a task.
- Screen steps sent before the previous result are skipped.
- Full tool set, checklist for multi-part requests, and no next screen action until an unproven one is checked.
- The phone no longer taps, scrolls or replays screen steps ahead of the AI.

Not compiled, not run on a phone or against the API.

## CHANGES-no-extra-actions

- A tap is pressed once: removed the automatic second tap (cached path, direct path, 75 ms nudge). Web views use the real-touch route.
- Removed the search scrolls after a missed element and the repeat scroll when nothing moved. A cached scroll is never followed by a swipe.
- A #number only follows its element to a new place when the plan itself scrolled.
- "Follow" no longer matches "Following"; share/post/download/convert/back no longer press differently named buttons.

Not compiled, not run on a phone.

## CHANGES-hot-actions

- run_steps takes #numbers from the screen list (tap, double, hold, type, scroll): each is pinned to its element and run from the hot cache, with the usual guards. Look-alike elements run only while the screen has not moved.
- tap_node skips the extra tree walk when the cached element is unchanged and uniquely named.
- Plain scrolls use the cached list's own scroll action, falling back to the finger swipe.
- run_steps is always sent to the model.

APK not built, not compiled, not run on a phone.

## CHANGES-split-send-header

- Split screen: a working split is no longer reported as failed and the second app is not launched again (panes with side margins were read as floating windows). Asking for a split already on screen does nothing.
- Messages are sent only with the Send button. Enter is used for search / address boxes and password unlock only (phone and in-app browser).
- Browser head stays below the status bar (full screen hides only the navigation bar; floating card cannot be dragged over the status bar).

Search-box test run on a JVM. APK not built, not run on a phone.

## CHANGES-hot-links

- Deep links fire from the hot path: taught links, YouTube / Instagram / X / Gmail pages, WhatsApp and Telegram chats by contact name.
- "<app> <shortcut>" fires without "open"; new app shortcuts are picked up as they appear.
- Teach: "save link <url> as <name>", "teach <name> = <url>", "when I say <name> open <url>", "forget link <name>" ({q} = search words). Voice model has save_link / forget_link and is told to take the fastest route.
- Nav icon colour changes on the tap. Home orb jumps and ripples harder with music. App text 10% smaller (textZoom).

Link rules run on a JVM; nav checked in desktop Chromium. APK not built, not run on a phone.

## CHANGES-quiet-ui

- Hold wheel (Home / Actions / Chat / Settings pop-up) removed, with its "Wheel hold" setting.
- All shadows removed (app screens, overlay pages, native cards). Selected and focused states use outlines.

Previewed in desktop Chromium with sample data. APK not built.

## CHANGES-live-duplex

- Default voice model: Gemini Live 1 (minimal thinking, takes app notes and typed text). Refused: Gemini 4 Live.
- Duplex 1 is selectable in Settings (`DuplexSocket.kt`); if refused it falls back to Live 1.
- Typed messages during a Duplex session switch it to Live 1.
- Duplex takes no mid-session text: app notes ride on the next tool result; with no tool call they are not delivered.
- Instant mode: media words, link opening and reply playback no longer wait; speech padding left at 200 ms so first words are not clipped.
- Barge-in after 80 ms of voice with echo canceller or headphones (160 ms without).

Protocol taken from google-genai 3.12.0. DuplexSocket type-checked against stubs only. APK not built, not run on a phone, not tried against the API.

## UI polish

UI polish (style block `polish` in assets/ui/index.html).

- Settings section names in sentence case; Mode is one segmented control.
- Actions tabs use a tinted highlight; chat suggestions sit in one scrolling row in one accent.
- Press and focus states. Cancel in the gesture editor no longer takes a light background.

Previewed in a desktop browser with sample data, dark theme only. APK not built.

## CHANGES-memory-rules

Memory and rules.

- Similar rules naming different things (Papa / Mama) no longer replace each other.
- Forgetting a rule also removes the sentence its runnable copy came from.
- Rule picking matches word forms (call / calling); duplicate runnable copies stay out of the prompt; later rule wins.
- Conversation recall ranks rare words higher and returns the reply with each hit.
- The notebook no longer saves the same note twice.

Type-checked (no new errors; libraries absent). Rule and recall logic spot-tested off-device. APK not built.

## CHANGES-accuracy-screen-reading

Accuracy mode, second pass: screen reading.

- Unnamed buttons take the words OCR reads inside them (ocr="..."), and can be tapped by those words.
- Same-named buttons show the text beside them (near="..."), so "Add" for the right item can be picked.
- The AI got the first 80 OCR rows at most; now up to 250 separate items, each with its own point.
- OCR and screenshot encoding run side by side.
- Drags go as one stroke; a cut-off gesture now reports failure.

Type-checked against Android 34 stubs (no new errors; libraries absent). Labelling tested on a fake screen. APK not built, not run on a phone.

## CHANGES-accuracy-speed

Accuracy mode: faster and more exact taps.

- Hot cache taps again while the screen is unchanged; no forced re-read before every tap.
- Tree walked only when something changed (tap check and background watch).
- Missed a name: re-read with a full-size screenshot; look-alike OCR letters are matched.
- Part matches must be whole words.
- Long swipes and pinches go as one stroke, with no pause midway.

Partly type-checked off-device. App not built or tested on a phone.

## CHANGES-song-player

- Say "change music to YouTube" or "use Tarx direct" to switch and save the player, in every mode.
- Songs now follow that choice (they always used Tarx's own player before).
- A request to play something never opens a fetch card; the song is played instead.

Phrase rules tested off-device. App not built or tested on a phone.

## CHANGES-icon-buttons

- Unnamed icon buttons are numbered first, the number sits beside the icon, and an enlarged ICON KEY is sent with them.
- A numbered tap is refused if the element's name, id, place or icon picture changed since it was shown.
- Gemini asks when an icon is unclear.

App not built or tested on a phone.

## CHANGES-known-screen

- Every stream picture carries the app in front; private screens send a PAUSED picture.
- When the screen settles, Gemini gets the numbered elements before anything is said.
- Accuracy mode taps from the warm cache and re-reads only if the screen changed. A number that now means another element is refused.

App not built or tested on a phone.

## CHANGES-live-screen

- Screen sharing is offered at app start in every mode (off stays off).
- Each new page goes to Gemini Live, and the newest one again when you start speaking. Held-back pages are retried.
- Screen questions are answered from the picture, without a read_screen call first.

App not built or tested on a phone.

## CHANGES-gesture-exact

- Gestures replay at the recorded position: the full screen size is stored (old recordings are corrected on play).
- Names resolve with command words around them; unclear names are asked about, never guessed.
- The AI gets each gesture's name, app, explanation and drawn shape, and the fresh list after every change.
- Same path with different timing (tap and hold) can be saved as two gestures.
- Accuracy mode waits through mid-sentence pauses and has a rule for corrections and references.

Matcher and turn timing tested off-device. App not built or tested on a phone.

## CHANGES-accent-glow

# Accent glow background

- Teal curve removed. Default is black with a glow rising from the bottom (`#acglow`).
- Glow is blue, and turns with a coloured accent the same way the orb does.
- Settings > Look > Wallpaper: "Accent glow" replaces "Teal curve"; other wallpapers and your photos still work.

App screens only. Not built or tested on a phone.

## CHANGES-ai-relay

# Dev mode: AI app relay (DeepSeek, Claude, ChatGPT, Gemini)

## Flow
1. Tarx fetches main and opens a new chat with a briefing: who it is, the task, TARX.md/README.md notes, the last 8 changes, the file list.
2. The AI asks for code: @@GREP, @@READ, @@TREE. It asks you: @@ASK.
3. It returns one code block: @@BEGIN, edits, @@DONE, @@END_OF_REPLY <turn>.
4. Tarx commits, waits for the build, sends errors back (3 tries), then offers the APK.

## Auto mode (Tarx accessibility on, box ticked)
Open app -> paste -> check it landed -> send -> wait until the screen is still and no Stop button -> Copy -> read in Tarx Dev.

## Fallbacks
| Problem | What happens |
|---|---|
| Send or Copy has no label | send: right-most button by the box; copy: screen text (OCR) |
| Server busy | Retry, up to 3 times with longer waits |
| "Continue" button | tapped |
| Reply cut off or not copyable | asks once for a shorter resend, then hands over to you |
| Chat full | you finish this turn; the next turn opens a new chat with a recap |
| Signed out, app missing, phone locked, another app in front | stops typing, notifies you, message stays copied |
| Old or own message copied | ignored (turn number, @@BEGIN) |
| Build failed, then anything else fails | main is restored |
| GitHub network drop | reads are retried |

## Test on the phone (not yet compiled or run)
- Add TARX.md at the repo root to tell the AI about your app and rules.
- First run: a tiny task ("change one label") with DeepSeek, and watch each step.
- Your code goes to whichever AI app you pick.

## CHANGES-basic-controls

# Basic controls

Hinglish phrases for scroll, back, home, recents, notifications, volume, mute and zoom.

Not compiled or run on a device.

## CHANGES-clear-glass

# Clear liquid glass

- Kept the liquid glass look (lit edges, inner lensing, shadow) with a clear middle.
- No backdrop blur. Highlights slightly softer than before. Dark and light themes.
- Floating overlay (`GlassDrawable`): same rim, fainter top sheen.

Not built or tested on a phone.

## CHANGES-close-standby

# Close keeps listening (local mode)

Closing the card now puts local mode in standby; say "Tarx" to bring it back. Gemini mode still ends.
Not compiled or run on a device.

## CHANGES-continuous

# Fast captions, continuous recogniser, no sounds

- Gemini Live mode: a plain "tap X" runs from the fast captions; the main transcript and the model do not repeat it.
- System recogniser (instant on): it restarts before the command runs, not after, and at once after silence.
- The recogniser's start / stop sound is muted (not while music plays). Tarx's own confirm beep is removed.
- A new spoken request now replaces a running AI-handled one in this mode.

Not built on Android or run on a phone.

## Open session (Android 13+, instant on)
- ContinuousMic records the mic and streams it to the system recogniser: no restart between phrases, no start / stop sound.
- Falls back to restart-per-phrase if the recogniser rejects it, or returns nothing after 4 s of clear speech.

## CHANGES-crash-pin-skill-blank-ocr

# Fixes (not compiled or device-tested yet)
1. OrbView: RuntimeShader crash on software canvas -> falls back to frame animation.
2. LiveSession: PIN step is kept in the learned skill when the result screen cannot be read.
3. HotFrame: black (secure) stream frames are not OCR'd and old OCR text is dropped.

Still open: slow PIN keypad detection (20 s), chess board reading on blocked frames,
spoken digits appearing in chat history.

## CHANGES-dark-only

# Dark only

- White/Black theme switches removed from Settings.
- App, overlay, blackout, file manager, status bar and Android theme are always dark, whatever the phone is set to.
- Old saved light settings are read as dark (`Settings.kt`).
- "Light/white theme" voice commands answer that Tarx is dark only.
- `res/values-night` merged into `res/values`.

Not built or tested on a phone.

## Update: light mode is back
Dark, Light and Auto are available in Settings and by voice ("light theme", "dark theme"). The blackout screen stays dark. This replaces the notes above.

## CHANGES-direct-play-standby

# Direct song play + "stay quiet until I call you"
- A "play X" request that the model tries to run as a YouTube/web search is now played directly.
- Backup video lookup uses a desktop page (the mobile page has a different format the parser could not read).
- More "don't say anything until I call you" phrasings put Tarx on standby.
- The "Tarx" at the end of that sentence no longer wakes it again.
- Turning Tarx-first on by voice now enters standby at once.

## CHANGES-fast-memory

# Fast memory layer

New package `com.tarx.app.memory` (no Android code):
- CachedFile: skills, repeat counts and the notebook are parsed only when their file changes.
- HistoryIndex: conversation recall uses a word index; only new lines are read.
- FileIndexStore: the file-name index is saved, so it is ready right after a restart.
- PromptRules: the prompt gets at most 4000 characters of rules (blocking first, then matching, then newest).

Other: the 500-rule cap is removed, the file index guard is 1,000,000 entries (was 200,000),
RuleGuard reuses one regex instead of building it on every match.

Not built on Android here (no Android SDK). Push to GitHub and check the Build APK run.
Not done: splitting LiveSession.kt and LocalLive.kt; semantic recall still reads the whole history.

## CHANGES-fast-ocr

# Faster OCR

- While screen stream is on, OCR reads its frames (no screenshot rate limit) and only the changed rows. Stream off: screenshots as before.
- Hindi text is read in a second pass, after English is already usable (new ML Kit Devanagari dependency; app gets bigger).
- The name index is reused when a read returns the same elements. The element tree is still read in full.

Not compiled or run on a device.

## CHANGES-file-manager

# File manager redesign (same calm style as the app)
- New look: large title, search always visible, grouped list, solid icons, black + button, labelled selection bar.
- Fixed: the three-dot menu was cut off in the half-height sheet. Menus are now bottom sheets over the whole screen.
- Tap a folder to open it (the small arrows are gone). Folders still expand in place when a voice task changes something inside.
- Every row has its own options menu. Press and hold still selects.
- Home shortcuts: Downloads, Images, Videos, Audio, Docs, Recent, Large, APKs, Archives. Grid view; Images and Videos open as a grid.
- Photo and video thumbnails (Android 10+).
- Phone Back button steps back one level instead of closing the sheet.
- Drag the header up or down to resize; the size is remembered.
Files: assets/overlay/files.html, executor/FileManagerOverlay.kt.
Not compiled or tested.

## CHANGES-glass-aurora

# Glass and aurora look

- Accent-coloured light behind the app (top left, right, bottom), dark and light.
- Cards, inputs and chips are frosted liquid glass with a lit top edge.
- Nav bar: icons only, the open tab widens to show its name; mic is a separate round button.
- All in the "patch" style block of `ui/index.html`; delete that CSS to undo.
- The extra blur may scroll slower on a weak phone.

Checked in desktop Chrome with sample data. APK not built, not tested on a phone.

## CHANGES-glass-blur

# Frosted glass

- Clear glass with a soft blur (default 6), almost no tint, thin lit edges.
- New "Glass blur" slider (0 to 24) under Settings > Look.
- Default background: flowing accent-colour waves (`assets/ui/waves.svg`) so the blur is visible. The earlier soft glow is under Settings > Look > Wallpaper.
- Soft fade on scrolling lists removed (it blocked the blur).

Floating overlay and blackout screen unchanged. Not built or tested on a phone.

## CHANGES-hot-cache-firing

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

## CHANGES-hot-cache-handles

# Hot cache: live handles, idle warm-up, stay alive

- Each cached element keeps its handle. If the cache is behind (scroll, toast, popup), the element is re-read, its name checked, and clicked. Risky and ambiguous names are refused on this path.
- An older screen read can no longer overwrite a newer one.
- The screen is read as Live starts, and while idle a changed or 5 s old read is redone (costs some battery).
- Restart after swipe-away, reboot and update; battery exemption asked once.

Not compiled or run on a device.

## CHANGES-hot-cache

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

## CHANGES-instant-play-mapping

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

## CHANGES-instant-tap

# Instant tap

- With AI first on, a plain "tap X" now runs from the hot cache while the words arrive (not for risky or rule-blocked buttons).
- The model's repeat of that tap is filtered (by name or element number).
- Saved shortcuts fire 250 ms after speech with No wait on (was 700 ms).
- Timing log "instant.tap": says whether the button came from the hot cache and how long it took.

Not built on Android or run on a phone. Test that one "tap X" taps only once.

## CHANGES-local-hotcache

# Local mode and hot cache

- Taught taps use the cached element when it is current, unique and exactly as learned.
- "it" / "next one" also work through tap_element.

Not compiled or run on a device.

## CHANGES-media-player

# Player
- Android media session: thumbnail, video title, channel, seek bar, headset and lock screen controls.

## CHANGES-minimal-home

# Minimal home screen
- System bar spacing is applied by a frame around the WebView, so the page no longer sits under the status or navigation bar.
- Home order: orb, greeting, music card, to-do, device stats.
- Removed the dark pills under Battery, Storage and RAM and lined up the four values.
- Replaced the glass effect with flat dark cards; plain black is the default wallpaper.

## CHANGES-more-elements

# More elements

Hot cache: up to 1000 elements (was 220), tree walk 6000 (was 3000), changed-part patch 200 (was 60), OCR 600 items (was 250).
The AI's screen text stays at 220 lines. Only elements on screen are cached. Not compiled or run on a device.

## CHANGES-more-references

# More references

- More words for it / next / previous, and "hold it", "hold next one".
- Taught hold steps also use the cached element.

Not compiled or run on a device.

## CHANGES-multistep-queue

# Multistep and queue

- A second saved action waits its turn (60 s), unless its name or steps pay, send or delete. "stop" clears the queue.
- A chained instant tap waits up to 3 s for its button to appear (checked every 20 ms).

Not compiled or run on a device.

## CHANGES-orb-pill-collapse

# Floating orb and reply pill
- While you speak, the floating card is just a big orb.
- When Tarx replies, it opens into the pill with the words.
- Shortly after Tarx stops speaking, it closes back to the big orb.
- The tray and timer keep the card open while they are shown.

## CHANGES-orb-states

# Orb states

Built only from the orb's own animation frames (`assets/orb`). No rings or arcs.

| State | Look |
|---|---|
| Idle | slow flow, gentle breathing |
| Connecting | smaller, faded, slow turn |
| Listening | swells larger |
| Working / thinking | fast swirl with a second inner layer |
| Speaking | fast flow, layered, pulses like a voice |

Home screen (`index.html`), floating overlay and pill (`OrbView.kt`) and blackout screen (`blackout.html`). Only Home has a separate connecting state.

Not built or tested on a phone.

## CHANGES-renderer-followup

# Fixes (not compiled or device-tested)
- A dead WebView renderer is handled on the main screen, floating browser, files card, blackout overlay and login views, so it no longer kills the app.
- Home orb: falls back to the placeholder if its WebGL context is lost.
- Learning: an answer to Tarx's question, or "then / next / phir ..." within a flow, stays in the same recorded task.

## CHANGES-screen-tree-first

# Accessibility tree first when the screen "cannot be read"

- A screenshot counts as blocked only if it is flat AND black (or Android reports a secure window).
- "PIN code" on an address form no longer counts as a secret PIN screen. Password fields and UPI/MPIN screens still do.
- Blocked or failed screenshot messages now tell the model to use tap_node / type_text, then scroll and re-read, before handing over.
- If the model says "I can't" after only a failed screenshot, it is pushed back to the screen list (cloud Live mode only).

No server side in this project. Not built or run on a device here.

## Changed lines only (cloud Live mode)

- After a step, only changed element lines are sent when the list keeps the same numbering and under 30% changed.
- The full list is sent on read_screen, look_screen, a failed step, an app change, a new request or connection, and at least every 4th time.
- Several tool results in one batch now carry the screen once.

## CHANGES-selfpatch

# Self-patch fixes

- **API instead of the Gemini page:** a saved Gemini key sent every patch to the API. The API is now used only if you ask for it; "use Gemini" is remembered.
- **Code shown, nothing applied:** the instructions sent "use Gemini" to `op prompt`, which never applies anything. A change now goes to `op start` with the AI named.
- **Half a reply taken:** a pause of under a second could be read as "finished". A patch without `@@END_OF_REPLY` now has to hold still for 8 s.
- **Silent or late:** the page route waits until Tarx is on screen. Tarx now comes to the front, and each stage is written in chat.
- **Auto scroll:** also scrolls the last reply into view (not tried on the live Gemini page).
- **Home orb:** moved down (top margin 8px to 36px).
- **Moving the orb or bottom bar:** an AI's CSS edit was easily overridden by stronger rules. Both are now two numbers, `--orb-down` and `--nav-up`, and the patch instructions point to them.

Checked: `tools/DevRouteTest.kt` (12 checks), and both position numbers in desktop Chromium. The APK was not built and nothing was run on a phone.

## CHANGES-smooth-orb-flat-overlays

# Smoother orb, flat overlays
- The home and floating orbs draw on every display frame (the 30 fps resting cap is gone) and ask for the screen's high refresh rate.
- Status pill: smaller, solid dark, small red Stop button.
- Live overlay: glass sheen and rim removed.
- Tray: smaller buttons, main controls separated from quick asks.

## CHANGES-song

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

## CHANGES-speed-accuracy

# Speed and accuracy

## Screen steps now wait for the phone
`gemini-4-live` (the default) and `gemini-3.8-live` do not wait for a tool call unless its declaration says `BLOCKING`. Tarx never set this, so the model could talk, or act again, before a step had finished.

- 90 of 93 tools are now `BLOCKING`. `chess_play`, `tarx_dev` and `git_manage` stay non-blocking because they can take minutes.
- Other models are left as they were (Extended Thinking refuses `BLOCKING`, 2.5 already blocks).
- If the server refuses the setup, the existing retry drops the field.

Watch for: speech or a loud noise during a step can now cancel that call on the server. The app already carries on after a noise, and a cancelled send or tap repeated exactly within 15 seconds is not run twice.

## Less repeated text per step
`user_request`, `plan` and `user_rules` were attached to every tool result. Now they go once per batch, and the rules once per request or when they change. The rules are still in the system instruction.

## Local mode learns repeated tasks
`learnRepeat` was only reachable from a path Local mode never takes. Now a multi-step request that succeeds twice is saved and replays with no model call (never money, sending or deleting).

## Checked
- `tools/ToolBehaviorTest.kt`: 9 checks pass (Kotlin 2.0.21).
- The tool marking, run on the real tool schema: 90 marked, 3 not.
- The rules reminder logic: 6 checks pass.
- Not checked: the APK was not built here and nothing was run against Gemini or a phone.

## Try on the phone
1. A harmless multi-step task ("open Settings and turn on dark theme"): it should not say done early.
2. Talk over a long step: the task should continue without repeating itself.
3. Compare the Speed report before and after.

## Next
93 tools is far above Google's advice of 10 to 20. A small core set, with the rest loaded when needed, is the next step.

## CHANGES-tap-accuracy-hotcache

# Tap accuracy and hot cache

## Taps
- Element positions are cut to the part not covered by the navigation bar (bottom, or side in landscape).
- Tap, double tap and long press aimed at the navigation bar are refused.
- An element's click no longer climbs to a whole scrolling list.

## Hot cache (Live and local listening)
- A screenshot + OCR pass is queued as soon as a change arrives, without waiting for the tree read.
- No delay before the tree re-read while listening (16 ms rest between reads).
- Scrolled areas are patched into the cache like content changes.
- Android still limits screenshot frequency; more battery use while listening.

Not built or run on a device.

## CHANGES-tap-recall

# "it", "next one", "previous one"

After a voice tap, for 60 s in the same app: "tap it" / "tap wahi" hits the same button, "tap next one" / "tap agla wala" the matching one below,
"tap pichla wala" the one above. Pay, send and delete buttons are never remembered. Local instant taps only.

Not compiled or run on a device.

## CHANGES-teaching

# Teaching by voice or chat

- "No, wrong", "not that", "undo that", "galat" drop the steps done since your previous sentence; the Back used to undo them is not saved.
- "Save this" no longer picks up an unsaved task older than 10 minutes.
- After saving, the steps are listed so a wrong one can be noticed.

Not built or run on a device.

## Save by name
- "Is kaam ko save kar lo <naam>" no longer ends the task before saving it.
- A task spoken in several sentences is saved as one (splits after 90 s or when another app is opened).
- Naming an auto-saved draft renames it.

## Teaching mode (Live)
- "I am gonna teach you", "I want you to learn this", "main sikhata hu", "ye seekho" start it.
- One step per instruction, asks if unclear; instant taps, shortcuts and rules are off.
- Saved exactly as done (no tidying). Ends on save, "stop teaching" / "sikhana band", or session end.
- Local (offline) mode is not covered.

## CHANGES-unique-names

# Unique names for every button

- Buttons that share a name get numbers in reading order: "like 1", "like 2". Unnamed ones become "button 1", "field 1".
- Say "like 2", "second like", "dusra like" or "last like". Plain "like" with several on screen is still refused.
- The AI sees the same names in the screen text (name="...").
- Numbered names work only while the screen is unchanged since the read, so an old number cannot tap the wrong item.

Not compiled or run on a device.

## CHANGES-v14

# v14 - timing logs in chat + live screen stream

New: Perf.kt (timing logger), ScreenStream.kt (MediaProjection stream + ScreenStreamService).
Patched: LiveSession, WebBridge, MainActivity, TarxApp, SpeedLog, TurnTimeline, Automation (ScreenOcr),
OverlayManager, TarxAccessibilityService, AndroidManifest, assets/ui/index.html.
Settings > Voice: "Timing logs in chat" (on by default) and "Live screen stream" (asks Android permission each time).
Not compiled in the authoring environment (no Android SDK): build once through your GitHub Actions and send me the log if anything fails.

GitHub token: pasting a token (ghp_, gho_, ghu_, ghs_, ghr_, github_pat_) in the chat or home box saves it
encrypted on the phone. It is not sent to Gemini and not shown in the chat.

## CHANGES-v16

# v16 - fixes from the chat logs
- Songs: phone is woken/unlocked before playing; a failed play is reported, not claimed.
- Split screen: falls back to the recents-card menu when Android rejects the toggle; "split screen A and B" works from the transcript.
- New global_action clear_recents; new scroll mode=auto (stops on stop / ruko / bas).
- "Do nothing until I call you Tarx" closes the 40 s follow-up window; "taurus/towers" count as Tarx.
- Live setup: en-IN/hi-IN transcription hints, custom vocabulary (dropped automatically if the server refuses).
- files op=read returns the whole PDF / Office file (parts of 40000 characters), not the first 8000.
- Decision engine (assistant/Decide.kt): after each step it picks continue / check / retry / switch method / ask / stop from the learned success rate per app; never repeats a send, payment or delete blindly.
- Prompt rules: one "back" = one back, timer size, export last, read whole PDF, fresh facts.
Not compiled with the Android SDK here: build with GitHub Actions.

## CHANGES-v18_2

# Command-start taps, Hinglish controls, instant torch

- tap / click / turn / play / stop act only when the command starts with them (or follows "and / then"). "don't ..." and "... mat ..." do nothing.
- "X dabao", "X on karo", "X jalao", "X band karo", "X butao", "X badhao", "X ghatao".
- "play", "stop", "gana play karo", "gana roko", "gana change karo" are media keys, only while media is there.
- These skip the model even with AI first on.
- Torch: fires on the word "torch" / "flash" itself, no wake word; a following on / off corrects it. Not in standby or while Tarx is talking.
- "instant torch off" stops the bare word from toggling; "instant torch on" brings it back. "torch on / off" always work. Saved on the phone.

Grammar, media words and torch parser checked on a JVM. Android app not built or run on a phone.

## CHANGES-v23

# Instant play, stays open, less lag

- "play X" starts when your voice stops (no wait for the final transcript).
- Recent 8 songs keep their stream addresses (also on disk); connections are re-warmed every 4 min while the screen is on.
- Ending Live no longer leaves Tarx hidden from Recents.
- After an unexpected close, Tarx shows the reason once.
- The hidden fallback orb is no longer drawn every frame.

Not compiled or run on a device.

- "play X" now starts from the first words, with no silence wait; a longer or corrected name replaces it.

- System recogniser (live mode) uses on-device recognition when the phone has it, else the usual one.

- Hot push: applies differences on the first check, says when it is not set up, wallpaper path fixed for hot-pushed UI.

- "AI first" is now off by default (turned off once): commands the phone understands run at once.

## CHANGES-v28-silent-mic-speed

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

## CHANGES-v3

# Tarx v3 changes

## Chess (new tool `chess_play`)
- chess/ChessEngine.java: legal move generation (perft-verified on 4 standard positions), alpha-beta + quiescence, time-limited.
- executor/ChessTap.kt: reads the board from the app's square labels ("white pawn on f2", "g1, empty"), fits the exact centre of all 64 squares
  (works with the board flipped), picks the move, taps both squares, picks the promotion piece, verifies by re-reading the board.
  Called again it waits for the opponent's reply. Apps without labelled squares: model passes placement + board corners.

## Taps
- tap_coordinates is now exact: never snapped onto a nearby button, and no second "accessibility click" 850 ms later (that second click
  deselected the chess piece you had just selected).
- Finger lands within 1.5 px (was 4) and touches for ~50 ms (was ~85).
- Taps on drawn surfaces wait 350 ms (was up to 1.5 s) before reporting; the "did not work" wording no longer sends the model into a retry spiral.

## Voice
- Mic level needed to barge in lowered (0.25 -> 0.13, 0.12 -> 0.08); speaker "still playing" window 1.4 s -> 0.8 s.
- Local barge-in: 80 ms of steady voice silences Tarx immediately and drops its in-flight audio for 0.9 s.
- Turn end: silence 0.5 s max (was 0.8 s), END and START sensitivity HIGH, 120 ms prefix so first words are not clipped. Instant mode 60 ms.
- Player start delay 60 -> 20 ms, action-chain wait 500 -> 150 ms.

## Search
- SearchGate: without a trigger word, about half of the query words matching what was heard is enough (model says "fare", you said "bhada").

## Buddy mode (Settings > Gemini voice > "Buddy")
- Persona: friend, casual Hinglish/English, short replies, jokes, honest (not a yes-man), never pretends to be human.
- Memory: Buddy always logs the conversation and loads the notebook + last conversation at session start (before this it needed Alfred's Coach mode);
  saves things worth remembering with tarx_alfred op=add kind=note.
- Speaks first: after ~6 quiet minutes in a running session it sends one "(Buddy nudge)" and says one short friendly line (max 4 per session,
  never while a tool runs or Tarx is talking). Needs a running Live session.
- Games: chess via chess_play; spoken games (20 questions, riddles, trivia, word chain, antakshari gist, would-you-rather) run by the model itself.

## One voice only (v5)
- Alfred and all Gemini voices (Puck, Charon, Kore, Fenrir, Aoede, Leda, Orus, Zephyr) removed. Tarx has one voice: the Buddy persona on the Puck voice.
- Settings no longer show a voice picker; any saved voice choice is ignored. Buddy memory, games and nudges are always on.

## One Tarx: doer + buddy + coach at once (v6)
- Live persona rewritten as one mind with three weights (doer / buddy / coach) that adapts to the moment: silent fast doer during tasks, friend when chatting,
  coach when goals, promises, studies, money or pending to-dos come up; drops all pressure when the user sounds low.
- Coach (unlock check-ins, notebook, to-dos) is always on; the "Alfred mode" toggle is replaced by an info card. Check-in lines now sound like a friend, not a butler.
- Buddy nudge after a long quiet spell can also be a light nudge about an open goal or promise.

## v7
- Fixed Kotlin compile errors in ChessTap.kt (nullable board smart cast, promotion piece name out of scope).

## v8
- Removed the pop-up panel that appeared when Tarx toggled a system setting (or listed files), and its two preview rows in Settings > Overlays.
- Chat redesigned ("Signal Thread"): glowing thread down the left with pulsing nodes for Tarx, cut-glass shard messages (mirrored corners for you), waveform
  "thinking" indicator instead of dots, floating capsule composer with a breathing green ring while the mic is live, live dot in the header, scrolling chip row,
  new empty state. Light and dark themes both work; reduced-motion respected.

## v9: measure first, one source of truth for results
- TurnTimeline (assistant/TurnTimeline.kt): one line per turn with think / audio / play / tools times, saved to timeline.jsonl and shown in Settings > Speed report.
  Hooks: first server reply, first audio in, first sample played, each tool's run time, interruptions, turn complete.
- Outcome (executor/Outcome.kt): one place that decides VERIFIED / UNCONFIRMED / FAILED / NOT confirmed. LiveSession, Guards, Lanes, ReplyGuard and the tap/step
  notes now use Outcome and its constants instead of searching result text for phrases. Remaining text checks (SkillQuality, LocalBrain, FastPaths) still work
  because the wording did not change; move them to Outcome next.

## v10: completion audit ("done" must be seen)
- If Tarx finishes a task of 3 or more actions and says it is done, but the screen was not read after the last action, the app asks it once to call read_screen
  and name what it sees that proves the goal. Short tasks (1-2 actions) are not slowed. Works beside the existing check for FAILED/UNCONFIRMED results.

## v11: one audio state machine
- AudioGate.java replaces ~10 loose variables (playingUntil, lastLoudMicAt, lastVoiceMicAt, dropAudioUntil, loudFrames, ...) with one class that answers three questions:
  send this mic frame? is the user barging in? is a server "interrupted" real or Tarx's echo? Unit tested on a plain JVM (tools/AudioGateTest.java, 15 checks).
- Behaviour is the same as v3-v10 (barge-in after 80 ms of steady voice, 0.9 s drop of the cut reply) but now in one testable place.

## v12: safety net for hard-to-undo taps
- riskGuard: if Tarx is about to tap Delete / Remove / Uninstall / Erase / Reset / Clear data / Log out and your own words did not ask for it
  (no delete/hata/mita/reset/clear... in what you said), the tap waits: Tarx asks one short question and taps after a clear yes.
  If you said it ("delete this", "ye hata do") nothing is asked, so there is no slowdown. Setting: Confirm risky actions (on by default; "confirm risky off" by voice).
- Prompt exception added: only a NEEDS CONFIRMATION result makes Tarx ask; everything else still runs at once.

## CHANGES-v31

# v31 - UI/UX fixes
- Approvals, errors and Stop show at the top of Home; an approval switches to Home.
- Timing logs off by default. A saved "on" choice is kept: turn it off in Settings.
- "Android" voice engine now saves; correct descriptions.
- Deletes need a second tap.
- Follows the phone's dark mode until you pick a theme; dark splash; clearer dark buttons.
- Larger buttons and stats text, labels on stats and step fields, bigger floating Stop.
- Finish-setup card on Home, API key link, accessibility consent screen.
- Duplicate transcript, progress bar and raw error names fixed.
- Status bar visible; adaptive and themed launcher icon.
Not built with the Android SDK or tested on a phone.

## CHANGES-v32

# v32 - orb and overlay
- New orb: a seamless frame loop rendered from the inspiration video (assets/orb); speed and size react to listening, speaking, working and voice level.
- The same orb now shows on the Home screen and the blackout screen.
- Island pill: centred black capsule, fixed width, two-line captions in Inter, soft fades; mute from the tap menu (orb dims when muted).
- Tap the Live card for controls: Talk/Mute, Type, Stop task, quick asks, History (tap to copy), Copy, Text, End.
- Tap no longer hides the caption; use Text in the tray.
Not built with the Android SDK or tested on a phone.

## CHANGES-warp-glass

# Warp glass

- Clear glass that bends the background at its edges (SVG displacement filter, built per element size).
- "Glass blur" slider (Settings > Look) now starts at 1.
- A WebView that can't do this falls back to plain clear blur.

App screens only; floating overlay and blackout unchanged. Not built or tested on a phone; may scroll slower on a weak phone.

## Nav bar
- Removed the shadow around the nav bar.
- Home, Actions and Settings now scroll behind it, so there is no cut-off strip above it.
- Nav bar has a stronger blur and light tint so labels stay readable over scrolling content.
- Chat input is one glass pill (was a black box with a second pill inside).

## CHANGES-web-assistant

# Web assistant and floating data card

- New `web_fetch` voice tool: loads a search or page behind the UI, reads only the data, shows it in a small floating card and hands it to the voice to answer in its own words.
- Card: drag the title to move it, tap a result or "Open full" for the whole page, "Close" to dismiss.
- Opening a site, or clicking / typing / scrolling on a fetched page, opens the browser full screen. Sign-in and captcha pages do too.
- No split screen for these. Split stays for code jobs and for an explicit "split ..." / "open both".
- Translation may be spoken in the requested language.
- The voice now looks things up without needing the word "search".

Files: browser/DataCard.kt, browser/WebData.kt (new); BrowserWorkspace.kt, BrowserVoice.kt, dom_agent.js, LiveSession.kt, LocalLive.kt, InstantDriver.kt, MainActivity.kt, WebBridge.kt.
- YouTube ad blocker in the Tarx browser (dom_agent.js): removes ad data, hides promoted items, skips video ads.

## Background player
- "play X" plays in a hidden pane inside Tarx (browser/TarxPlayer.kt), with a media notification (browser/PlayerService.kt).
- "show video" / "show player" or tapping the notification shows it; back hides it and keeps playing.
- Pause, play, next, previous, stop by voice or notification.
- Apps are used only when named ("in the YouTube app", "in Chrome", "in Brave", "on Spotify") or a non-YouTube default was saved by voice.
- YouTube links open inside Tarx. Tarx no longer asks which music app to use.

## CHANGES-web-player

# Music in Tarx browser
- Songs play in the warm hidden web player, not the stream (ExoPlayer) path.
- Picks the most viewed of the matching top results.
- Web renderer kept at high priority.

## CHANGES-web-research

# Web research
- web_fetch questions are searched on DuckDuckGo, Bing, Wikipedia (and Google News for news), up to 8 pages are read and matching passages returned.
- The floating card shows each step, then page extracts; it stays 20 s.
- Addresses and failed searches still use the browser.
- Card pictures come from image search and the pages read; search-engine logos are removed.
- Research card: Glance (picture + quick facts), Sources, Photos tabs; Dig deeper, Latest, Compare, Copy, Share. Tap a block to expand, long press to open the page.

## TASK-FIX-1

# Fix 1: long commands no longer stop halfway (Gemini Live)

## Problems
1. The step checklist (task_plan) was only advice. If the model ended its turn with steps open, nothing happened.
2. Outside Instant mode, a noise during a step cancelled it on the server, the result was dropped and the task stalled.
3. A long command could run with no checklist at all.

## Changes
- `TaskGuard.kt` (new): if a turn ends with open steps, the app tells Tarx to continue after 2.5 s.
  It stays quiet if you spoke, said stop, or Tarx asked you a question. Limit: 2 pushes without progress, 8 per request.
- Noise recovery now works in every mode, not only Instant.
- A command of 10+ words with several parts gets one reminder to make a checklist first.

## Tested
TaskGuard logic on the JVM (14 checks pass). The full app was NOT built and nothing was run on a phone.

## Try on the phone
"Open calculator, then turn on the torch, then set a timer for one minute and open YouTube."
Repeat it with some background noise, and once say "stop" halfway.

## Not covered
Local live mode. No app can guarantee zero failures: the network, the model and other apps' screens can still break a step.

## TASK-FIX-2

# Fix 2: much longer tasks (includes Fix 1)

## Limits removed
| Before | Now |
|---|---|
| Checklist silently cut at 30 steps | 150 steps; more is refused out loud, not dropped |
| The command sent back to the model was cut at 600 characters | 6000 characters |
| 8 "carry on" pushes per task | Keeps pushing while steps get done (still stops after 2 with no progress) |
| Typed commands were not sent back to the model during the task | They are |

The model now sees the next 8 open steps plus the count of the rest, so long tasks stay light. All steps are saved on the phone.

## How to give a long command
TYPE it (or paste it). By voice, a pause ends your turn, and Instant mode ends it after a tiny pause.

## Tested
Checklist logic on the JVM. The full app was NOT built and nothing was run on a phone.
