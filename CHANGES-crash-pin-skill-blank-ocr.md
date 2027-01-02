# Fixes (not compiled or device-tested yet)
1. OrbView: RuntimeShader crash on software canvas -> falls back to frame animation.
2. LiveSession: PIN step is kept in the learned skill when the result screen cannot be read.
3. HotFrame: black (secure) stream frames are not OCR'd and old OCR text is dropped.

Still open: slow PIN keypad detection (20 s), chess board reading on blocked frames,
spoken digits appearing in chat history.
