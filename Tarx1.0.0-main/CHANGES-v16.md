# v16 - fixes from the chat logs
- Songs: phone is woken/unlocked before playing; a failed play is reported, not claimed.
- Split screen: falls back to the recents-card menu when Android rejects the toggle; "split screen A and B" works from the transcript.
- New global_action clear_recents; new scroll mode=auto (stops on stop / ruko / bas).
- "Do nothing until I call you Tarx" closes the 40 s follow-up window; "taurus/towers" count as Tarx.
- Live setup: en-IN/hi-IN transcription hints, custom vocabulary (dropped automatically if the server refuses).
- files op=read returns the whole PDF / Office file (parts of 40000 characters), not the first 8000.
- Decision engine (assistant/Decide.kt): after each step it picks continue / check / retry / switch method / ask / stop from the learned success rate per app; never repeats a send, payment or delete blindly.
- Prompt rules: one "back" = one back, timer size, export last, read whole PDF, fresh facts.
Not compiled with the Android SDK here: build with GitHub Actions.
