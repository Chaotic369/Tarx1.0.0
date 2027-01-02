# Self-patch fixes

- **API instead of the Gemini page:** a saved Gemini key sent every patch to the API. The API is now used only if you ask for it; "use Gemini" is remembered.
- **Code shown, nothing applied:** the instructions sent "use Gemini" to `op prompt`, which never applies anything. A change now goes to `op start` with the AI named.
- **Half a reply taken:** a pause of under a second could be read as "finished". A patch without `@@END_OF_REPLY` now has to hold still for 8 s.
- **Silent or late:** the page route waits until Tarx is on screen. Tarx now comes to the front, and each stage is written in chat.
- **Auto scroll:** also scrolls the last reply into view (not tried on the live Gemini page).
- **Home orb:** moved down (top margin 8px to 36px).
- **Moving the orb or bottom bar:** an AI's CSS edit was easily overridden by stronger rules. Both are now two numbers, `--orb-down` and `--nav-up`, and the patch instructions point to them.

Checked: `tools/DevRouteTest.kt` (12 checks), and both position numbers in desktop Chromium. The APK was not built and nothing was run on a phone.
