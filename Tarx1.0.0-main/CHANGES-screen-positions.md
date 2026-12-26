# Screen positions, long-press options, scroll strength (Local and Live, offline)

## Say
- "4th video", "play the second video", "doosra wala video", "video number 3", "last video"
- "hold the 3rd video", "long press last chat", "double tap first photo", "swipe left on second chat"
- after a long press: "option 2", "third one", "last option" (names work as before)
- "thoda neeche scroll karo", "scroll down a lot 3 times", "swipe left twice"

## How
- ScreenItems (tree cards, then duration badges / "views" lines from tree or OCR), counted in reading order.
- Only items visible now are counted. If there are fewer, Tarx says how many it sees.
- Long press is 0.71-0.80 s. What it opens is read by tree + OCR and listed with numbers on the overlay.
- "play the 2nd video" no longer starts a song search.
- Scrolls now wait about 0.2 s for a strength word ("scroll down ... a little").
- A risky menu entry (delete, pay, send) is not opened by number: say "tap" and its name.

## Checked
- Position parsing, card counting and scroll words: JVM tests passed.
- Full Android build and on-phone behaviour: NOT done.
