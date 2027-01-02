# Half-screen lyrics panel

- The lyrics button on the small music card now opens the panel (the old in-card words and double tap are gone).
- Card: cover colour, blurred cover, dark overlay, title and artist, scrolling lyrics, seek bar, previous / play / next.
- Hindi button only for Hindi and Bhojpuri songs. English is the default for every song.
- Hindi text: the source's own Devanagari if it has one, else Google Input Tools (unofficial; sends the lyric lines to Google).
- Play now resumes Spotify and other apps too (panel and small card), and stays on the app you paused.
- No lyrics: shows "No lyrics found"; tap it to search the web (no longer opens by itself).

Files: browser/LyricsPanel.kt (rewritten), browser/LyricsScript.kt (new), browser/Lyrics.kt, browser/MusicCard.kt, browser/FloatingBrowser.kt, browser/NowPlaying.kt

Not built or tested on a phone.
