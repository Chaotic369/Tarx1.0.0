# UI polish

- Chat: suggestions are one scrolling row (Stop while a task runs, your last commands, then Weather / Next song / WhatsApp / Save / Recent). Live feed shows who spoke, up to 3 lines, tap to expand; the loading bar only animates while Tarx is working.
- Settings: Appearance cards are smaller; group titles are black on light and white on dark; removed the starred quick-jump chips, the Text model dropdown, and the Status pill / Recorder bubble previews on the Overlay page.
- Navigation: the tab tap no longer does layout work in its first frame (status-bar sync and permission refresh are deferred, refresh skips re-render when nothing changed), one slide animation instead of two, Settings groups use content-visibility.
- Refresh rate: MainActivity already asks for the panel's highest mode (90 or 120 Hz), unchanged.

# Ad blocker and popup management (browser)

- AdBlock.kt: ad and tracker hosts are dropped before they load (LoginWebView.Client, so every Tarx browser tab and the mini page; also the hidden agent browser). Ad boxes are hidden. YouTube ad skipping is unchanged.
- assets/browser/adblock.js: window.open needs a real tap on a link or button, hidden-link pop-unders are ignored, alert/confirm/prompt spam is throttled. Redirects to ad hosts without a tap are cancelled.
- Settings > Ads and popups: two switches (stored in SharedPreferences tarx_browser). Network blocking follows the switch at once, page scripts apply to pages opened afterwards.
