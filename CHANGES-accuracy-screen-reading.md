# Accuracy screen reading

Accuracy mode, second pass: screen reading.

- Unnamed buttons take the words OCR reads inside them (ocr="..."), and can be tapped by those words.
- Same-named buttons show the text beside them (near="..."), so "Add" for the right item can be picked.
- The AI got the first 80 OCR rows at most; now up to 250 separate items, each with its own point.
- OCR and screenshot encoding run side by side.
- Drags go as one stroke; a cut-off gesture now reports failure.

Type-checked against Android 34 stubs (no new errors; libraries absent). Labelling tested on a fake screen. APK not built, not run on a phone.
