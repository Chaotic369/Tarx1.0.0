# Command-start taps, Hinglish controls, instant torch

- tap / click / turn / play / stop act only when the command starts with them (or follows "and / then"). "don't ..." and "... mat ..." do nothing.
- "X dabao", "X on karo", "X jalao", "X band karo", "X butao", "X badhao", "X ghatao".
- "play", "stop", "gana play karo", "gana roko", "gana change karo" are media keys, only while media is there.
- These skip the model even with AI first on.
- Torch: fires on the word "torch" / "flash" itself, no wake word; a following on / off corrects it. Not in standby or while Tarx is talking.
- "instant torch off" stops the bare word from toggling; "instant torch on" brings it back. "torch on / off" always work. Saved on the phone.

Grammar, media words and torch parser checked on a JVM. Android app not built or run on a phone.
