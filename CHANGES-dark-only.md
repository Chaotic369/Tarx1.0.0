# Dark only

- White/Black theme switches removed from Settings.
- App, overlay, blackout, file manager, status bar and Android theme are always dark, whatever the phone is set to.
- Old saved light settings are read as dark (`Settings.kt`).
- "Light/white theme" voice commands answer that Tarx is dark only.
- `res/values-night` merged into `res/values`.

Not built or tested on a phone.

## Update: light mode is back
Dark, Light and Auto are available in Settings and by voice ("light theme", "dark theme"). The blackout screen stays dark. This replaces the notes above.
