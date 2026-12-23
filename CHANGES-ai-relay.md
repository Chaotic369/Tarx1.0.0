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
