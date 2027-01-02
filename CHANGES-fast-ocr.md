# Faster OCR

- While screen stream is on, OCR reads its frames (no screenshot rate limit) and only the changed rows. Stream off: screenshots as before.
- Hindi text is read in a second pass, after English is already usable (new ML Kit Devanagari dependency; app gets bigger).
- The name index is reused when a read returns the same elements. The element tree is still read in full.

Not compiled or run on a device.
