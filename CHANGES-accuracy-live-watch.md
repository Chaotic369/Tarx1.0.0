# Accuracy mode: keeps watching the screen

- Asks for the live screen stream when Accuracy is chosen, and once per app start.
- Resends the newest frame every second on a still screen; changes still go out at once.
- Asks Gemini to keep video frames sent during silence.
- Hot cache re-reads continuously while the screen is on.
- Stream pause after a numbered screenshot: 2.5 s -> 1 s.
- Prompt: describe only what is in the newest picture or read.

Cost: more battery, data and API tokens. Not compiled or device tested.
