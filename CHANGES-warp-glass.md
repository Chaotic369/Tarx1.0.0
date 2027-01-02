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
