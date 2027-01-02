# v6: smaller overlay, list gap, repeat/stuck fixes

- Talk overlay: one line, newest words only, no "You"/"Tarx" title, same size as the minimised song pill. Timer keeps its old size. (OverlayManager.kt, OverlayManagerState.kt)
- Settings list: the shadow of the whole list no longer shows through the 2px gap (assets/ui/index.html). Gap stays real.
- Gestures: a tap that was cut off is no longer sent a second time (that was the double play tap). Only a gesture the system refused is retried. (TarxAccessibilityService.kt)
- Gestures: a callback that never arrives no longer freezes the task; gives up after the gesture time + 2.5 s. (TarxAccessibilityService.kt, LiveTouch.kt)
- Repeats: tool calls that waited behind a stuck step while you asked something newer are skipped instead of all running later. (LiveSession.kt)
- Stop: "Stop doing this, whatever you're doing" now counts as stop. Short "stop ..." sentences with media/timer words still go to those commands. (InstantSteps.kt)

Not built or tested on a phone (no Android SDK here).

## v7
- Overlay card grows on one side only (the left edge stays, or the right edge when parked at the right), so it no longer re-centres and jumps while you talk. (OverlayManager.kt)

## v8
- While a song plays, the overlay card takes the main colour of the song cover (toned so the text stays readable). No thumbnail is shown. Back to the Settings colour when nothing plays. (OverlayManager.kt, new ArtColor.kt)

## v9
- While a song plays (and nobody is talking), the song cover is shown as a still circle in place of the orb. The orb comes back when you talk or nothing plays. (OverlayManager.kt)
