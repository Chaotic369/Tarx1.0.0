# Front browser and Tarx browser touch

- "search X" said inside Chrome / Brave / Firefox now searches in that browser (web_search and web_fetch).
- Web links stay in the browser that is in front instead of opening inside Tarx.
- In Tarx's own browser, voice scroll (up / down / to text) and tap-by-name now act on the page.
  Before, screen gestures skipped Tarx's windows, so they failed.

Not covered: left/right swipe, double tap and coordinate taps in Tarx's browser.
APK not built, not run on a phone.

## Default apps

- "search X" shows a fetch card. "search X on chrome / browser", or said inside a browser, searches in that browser.
- Links and "open browser" use the phone's default browser (the browser in front, if one is).
- "Open file manager" opens the phone's file manager. Tarx's sheet no longer pops up by itself.
- Tarx's own: say "Tarx browser" / "Tarx file manager", or make it stick with "set Tarx browser as default" /
  "set Tarx file manager as default". Back: "use system browser by default" / "use system file manager by default".
- Another manager: "set <app name> as default file manager".
- Answer cards for questions are unchanged.
- In the phone's file manager, voice file commands still change files, but its view is not driven by them.
