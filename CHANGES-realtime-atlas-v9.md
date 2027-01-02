# Tarx Real-Time Streaming Engine + Pre-Seeded App & Website Semantic Atlas (v9 — Cumulative)

Drop-in overlay for `Tarx1.0.0-main`: extract at the repo root so all **19 `.kt` files** overwrite/add their matching paths (18 under `app/src/main/java/com/tarx/app/` + `FastPlayer.kt` under `app/src/personal/java/com/tarx/app/browser/`).

## What is new in v9 (Zero-AI-Round-Trip Real-Time Streaming for Apps & Websites)
1. **New `AppAtlas.kt` (`app/src/main/java/com/tarx/app/executor/AppAtlas.kt`)**:
   - Pre-seeded semantic concept -> label-synonym map for top apps (Instagram, WhatsApp, YouTube, Chrome, Brave, Amazon, Flipkart, Spotify, X) and top websites (`web:amazon.in`, `web:flipkart.com`, `web:github.com`, `web:youtube.com`, etc.) plus universal concepts (`profile`, `comment`, `post`, `share`, `copy link`, `add to cart`, `buy now`, `convert`, `download`, `close`, `accept`, etc.).
   - **Zero hardcoded coordinates**: survives app/website UI updates by matching live semantic synonyms against `HotCache` and tracking `versionCode`.
   - **Virtual `web:<host>` context keying**: reads the browser URL bar node in RAM so websites get their own context separate from `com.android.chrome` / `com.brave.browser`.
2. **Real-Time Multi-Clause Streaming & Macros (`InstantStream.kt`, `InstantControls.kt`)**:
   - Added `InstantStep.Macro` (`comment <text>`, `comment <text> on next reel`, direct `open_url` website jumps like `"go to github"` / `"open amazon"`).
   - Added `Lexicon.onPredicted(pkgOrWeb)`: the millisecond `"open Instagram"` is heard, `AppAtlas.predict("com.instagram.android")` activates so the very next phrase in the same breath (`"open my profile"`, `"click my second reel"`, `"scroll"`, `"comment nice"`) validates and queues immediately without waiting for Instagram to finish launching or calling Gemini.
   - Strips possessives (`my`, `this`, `that`, `mera`, `apna`) in `tapAt` and `open`, and resolves `"open my profile"` / `"open second reel"` directly via `screenTarget` + `AppAtlas`.
3. **Reactive `ScreenIndex.version` Execution & Ad-Redirect Shield (`InstantDriver.kt`, `LiveSession.kt`)**:
   - `awaitTap()` wakes up the exact millisecond `ScreenIndex.version` bumps and tries all `AppAtlas` synonyms for the active app or website.
   - `runMacro("comment")` executes `Tap(Comment)` -> reactive wait -> `type_text` -> `Tap(Post/Send)` entirely on-device.
   - Automatic **Ad-Redirect Shield**: if tapping inside a converter/download website (`ytmp3`, `savefrom`, etc.) hijacks the browser to a different domain, Tarx automatically presses Back.

## Also Includes All Cumulative v1–v8 Fixes
- **v8**: Browser self-correction (`Chrome ... Brave, Chrome mein mat karna`), `web_search` fix, 15s social `DupGuard`, clean Latin captions, prompt batching rules.
- **v7**: `FastPlayer.kt` InnerTube `ANDROID_VR` + NewPipe race, pooled HTTP/2 `OkHttpClient`, connection/ExoPlayer pre-warming.
- **v6**: `Captioner.kt` (`gemini-transcribe-live-1`, 80 ms batching, stall watchdog), `SongPlay.kt` Saavn cache & 750 ms race, `TarxPlayer.kt` `Q` prebuffering.
- **v5**: Zero-impact steady 1.0 FPS `ScreenStream` in Instant mode.
- **v1–v4**: Zero-IPC-storm background `HotCache`, reactive `ScreenIndex.version`, zero-walk `Guards.IndexGuard` + `act()` fast path.
