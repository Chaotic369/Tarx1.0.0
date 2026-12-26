# Settings fix + nav bounce

- Settings was blank: `renderSettings()` used `fl` before it was declared, which threw and also stopped the startup steps after it. It now calls `flashOn()`.
- Nav bar buttons and the mic button bounce when tapped (off if the phone asks for reduced motion).

File changed: `app/src/main/assets/ui/index.html`. Checked in a desktop browser preview, not on a phone.

- Stop button (live mode) uses the "soft tint" style: a light wash of the accent colour, no glow or pulse.
