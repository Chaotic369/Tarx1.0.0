# Sound triggers (part 1 of 3)
- New: Settings > Sound triggers. Record a sound 5 times, map it to an action (once / twice).
- Capture: Oboe (low latency, native rate). Detection runs in the audio callback; actions are prepared ahead.
- Pauses while Live mode or listening uses the mic. Off by default.
- New build needs: NDK + CMake (downloaded by Gradle), com.google.oboe:oboe:1.9.3.
- Part 2: word triggers (sherpa-onnx 1.13.4, GigaSpeech 3.3M keyword model in assets/kws).
- Part 3: TensorFlow Lite ten words (assets/tfw, Speech Commands model, copy taken from github.com/Caldarie/flutter_tflite_audio).
- Word triggers import basic controls, your control words and saved actions.
