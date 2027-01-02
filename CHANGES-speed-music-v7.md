# Tarx Instant Speed + 1 FPS + Instant Music Overlay (v7 — Cumulative)

Drop-in overlay for `Tarx1.0.0-main`: extract at the repo root so all **17 `.kt` files** overwrite their matching paths (16 under `app/src/main/java/com/tarx/app/` + `FastPlayer.kt` under `app/src/personal/java/com/tarx/app/browser/`).

> **Flavor note:** `FastPlayer.kt` is placed in `app/src/personal/java/com/tarx/app/browser/FastPlayer.kt` so it never conflicts with the Play-flavor stub (`app/src/play/...`). If your non-Play flavor folder uses a different name under `app/src/`, move `FastPlayer.kt` into that flavor's `java/com/tarx/app/browser/` folder instead (never into `main` or `play`).

## What is included (Cumulative v1 through v7)
1. **v7 — Instant Native Playback (`FastPlayer.kt`)**:
   - Races direct InnerTube `ANDROID_VR` (`~200–350 ms`) against `NewPipeExtractor` fallback for YouTube audio streams, warming NewPipe off-thread.
   - Replaces `DefaultHttpDataSource` in `SongSource` with a connection-pooled HTTP/2 `OkHttpClient` (`streamHttp`) and pre-warms `youtube.com`, `jiosaavn.com`, and `aac.saavncdn.com` + an idle `ExoPlayer` in `warm()`.
   - Clamps JioSaavn bitrate to `160` up front when `more_info.320kbps != "true"` to skip wasted 404/403 round trips.
   - Defers `shelve(left)` by `700 ms` after starting the new song, caps `KEPT = 3` to prevent `MediaCodec` contention, and logs `song.stream` + `song.audible`.
2. **v6 — Fast Caption & Search Pipeline (`Captioner.kt`, `SongPlay.kt`, `TarxPlayer.kt`, `LiveSession.kt`, `InstantDriver.kt`)**:
   - Upgrades `Captioner` to `models/gemini-transcribe-live-1` (fallback `3.5`), 80 ms PCM batching, and 4.5 s silent-stall watchdog.
   - Caches JioSaavn IDs (`sv:<songKey>`), reuses in-flight Saavn prefetch, and tightens Saavn-vs-YouTube race to `750 ms`.
   - Keeps `0 ms` prefetch while eliminating mid-sentence ExoPlayer thrashing (`0 ms` on final/cached, `260 ms` / `220 ms` interim settle).
   - Prebuffers WebView `SHELL` into player `Q` even while `P` is playing and shortens `startedLate()`.
3. **v5 — Zero-Impact Stable 1.0 FPS Video Stream (`ScreenStream.kt`, `LiveSession.kt`, `TarxAccessibilityService.kt`)**:
   - Runs steady `1.0 FPS` (`576p`, `Q68`) in Instant mode with 0% CPU reuse on static screens, `250 ms` VirtualDisplay throttle, WebSocket queue backpressure yield, and decoupled background ML Kit OCR.
4. **v1–v4 — Zero-IPC-Storm Background HotCache & Fast Multi-Step Execution (`LiveSession.kt`, `Guards.kt`, `HotCache.kt`, `HotFrame.kt`, `ScreenReader.kt`, `TarxAccessibilityService.kt`, `InstantControls.kt`, `InstantDriver.kt`, `ScreenMapper.kt`, `ToolDiet.kt`, `LiveSessionPrompt.kt`, `PlanValidator.kt`)**:
   - Eliminates background `isPinScreen`/`payGuard` full-tree Binder storms, adds reactive `ScreenIndex.version` wake-ups and zero-walk direct `HotCache.findLive()` taps, and aligns `ToolDiet` + `LiveSessionPrompt`.

## All 17 files in this ZIP
1. `app/src/main/java/com/tarx/app/assistant/Captioner.kt`
2. `app/src/main/java/com/tarx/app/assistant/InstantControls.kt`
3. `app/src/main/java/com/tarx/app/assistant/InstantDriver.kt`
4. `app/src/main/java/com/tarx/app/assistant/LiveSession.kt`
5. `app/src/main/java/com/tarx/app/assistant/LiveSessionPrompt.kt`
6. `app/src/main/java/com/tarx/app/assistant/ScreenMapper.kt`
7. `app/src/main/java/com/tarx/app/assistant/ScreenStream.kt`
8. `app/src/main/java/com/tarx/app/assistant/SongPlay.kt`
9. `app/src/main/java/com/tarx/app/assistant/ToolDiet.kt`
10. `app/src/main/java/com/tarx/app/browser/TarxPlayer.kt`
11. `app/src/main/java/com/tarx/app/executor/Guards.kt`
12. `app/src/main/java/com/tarx/app/executor/HotCache.kt`
13. `app/src/main/java/com/tarx/app/executor/HotFrame.kt`
14. `app/src/main/java/com/tarx/app/executor/ScreenReader.kt`
15. `app/src/main/java/com/tarx/app/executor/TarxAccessibilityService.kt`
16. `app/src/main/java/com/tarx/app/gemini/PlanValidator.kt`
17. `app/src/personal/java/com/tarx/app/browser/FastPlayer.kt`
