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
