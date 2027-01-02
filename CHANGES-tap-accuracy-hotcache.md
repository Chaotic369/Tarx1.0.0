# Tap accuracy and hot cache

## Taps
- Element positions are cut to the part not covered by the navigation bar (bottom, or side in landscape).
- Tap, double tap and long press aimed at the navigation bar are refused.
- An element's click no longer climbs to a whole scrolling list.

## Hot cache (Live and local listening)
- A screenshot + OCR pass is queued as soon as a change arrives, without waiting for the tree read.
- No delay before the tree re-read while listening (16 ms rest between reads).
- Scrolled areas are patched into the cache like content changes.
- Android still limits screenshot frequency; more battery use while listening.

Not built or run on a device.
