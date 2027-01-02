# Tap check
- tap_node takes `label`; if element #index does not carry that text, nothing is tapped.
- TapPlan.hitTest: a textless, row-sized clickable box around the target no longer blocks the tap.
- zip_import clones the repo first; importing into tarx1.0.0 asks for a yes and skips workflow/signing files.
- Screens with 2 or more text fields now tell the model to fill them with one run_steps call.
- Taps wait up to 600 ms for Tarx overlays to become non-touchable, and last at least 60 ms.
- A bare "play" waits for the rest of the sentence; "play <song>" is no longer saved or fired as a learned shortcut.
- A "done" reply with no tool run gets one honesty note.
- Lyrics: English meaning lines are removed from Hindi / Urdu / Punjabi songs.
