# Right song for short names

Cause: the app took the most-viewed video that merely contained your words (even inside another word), ignored YouTube's order, and cached the wrong pick.

Fix:
- New `assistant/SongPick.kt`: ranks by whole-word title match, name at the start of the title, YouTube's order, official/verified upload, then views. Skips shorts, hour-long mixes, covers and remixes unless asked.
- One or two word names are searched as "<name> song".
- Old saved picks are dropped (`song_ids_v5`).

The ranking passed 5 made-up test cases on a computer. Not tested against live YouTube or on a phone.
