# Speed, frame-freeze, icon accuracy, and zero-extra-round multi-step fixes (v3 — Cumulative)

Drop-in overlay for `Tarx1.0.0-main`: extract at the repo root so all 10 `.kt` files overwrite their matching paths under `app/src/main/java/com/tarx/app/`. Includes **all v1 + v2 + v3 changes**.

## What is new in v3 (Instant Multi-Step Execution, Minimal AI Rounds)
- **No forced `task_plan` round in Instant/Normal mode (`InstantControls.kt`, `LiveSession.kt`)**: `TaskGuard.planGate`, `planHint`, and the "set task_plan first" prompt rule now apply only in Accuracy mode, so Gemini fires `run_steps` or the first action on Round 1 immediately.
- **Reactive screen-update chaining inside `run_steps` (`LiveSession.kt`)**: Added `waitForChainUpdate()` + `inStepChain` so after `open|App`, `tap|Label`, `hold|Label`, `key`, or `scroll`, Tarx watches for the live UI event/package change every `25 ms`, refreshes once when dirty, and fires the next step the instant the target button appears — without hitting the `600 ms` single-tap timeout clamp. Also added `back`, `home`, and `hold|Label` step verbs.
- **No wasted end-of-task `read_screen` round (`LiveSession.kt`)**: When `runCalls()` attaches a fresh screen to the tool response outside Accuracy mode, `ReplyGuard.sawScreen()` is marked automatically and `run_steps` tells the model the updated screen is already attached.

## Included from v2 (Accurate + Fast Icon & Button Clicking)
- **Direct Accessibility node clicks first (`LiveSession.kt`)**: `tap_node` and `tap_element` run `ACTION_CLICK` directly on the verified `UiNode` handle first, falling back to pixel gestures only when needed.
- **Zero pixel jitter on fallback taps (`TarxAccessibilityService.kt`)**: `tapAt()` lands on the exact `(x, y)` center.
- **3-decimal coordinates everywhere (`ScreenReader.kt`, `LiveSession.kt`)**: Removes 15-24 px toolbar rounding drift.
- **On-demand Icon Key (`LiveSession.kt`) & crisper stream (`ScreenStream.kt`)**: Sends enlarged ICON KEY on `look_screen` or retry (`unchangedStreak >= 1`) with `1280 px` annotated shots and `QUALITY = 72` live frames.

## Included from v1 (Core Speed & Frame Unfreeze)
- **Background AI Screen Mapper off by default & idle-skip (`ScreenMapper.kt`)**.
- **Lighter tree walk & single pass (`ScreenReader.kt`)**: `MAX_VISIT=1800`, `MAX_CACHE=300`, `MAX_OUT=180`, `CACHE_FRESH_MS=600L`, `Fingerprint` only in Accuracy mode.
- **Fast `HotFrame.kt`**: Single `getPixels()` pass, OCR cap `200`, `150 ms` stream grace window, no automatic background Devanagari pass per frame.
- **Dynamic label prefix matching (`HotCache.kt`)** when `viewId` matches on dirty screens.
- **Unblocked `ScreenStream.kt`**: Cached app labels, encoding outside `frameLock`, deduplicated `180 ms` retries.
- **Debounced `TarxAccessibilityService.kt`**: `45 ms` active / `250-300 ms` idle refresh, no idle capture/mapping, off-main-thread `onStreamFrame`, `30 ms` pass-through delay.
- **No stale-coordinate taps (`InstantDriver.kt`)**: Immediate refresh on miss/stale + `900 ms` `awaitTap()`.
- **Tighter waits (`LiveSession.kt`, `PlanValidator.kt`)**: `DUP_BTN`-guarded `dupCheck()` reusing `root0`, `48 px` `nodeKey`, `850 ms` `awaitTappable()`, non-screenshot `posTarget()`, tighter `tap_element`/`type_text`/`screenAfter`/`sendShot` and `PlanValidator` timeouts.

## All 10 files in this overlay ZIP
1. `app/src/main/java/com/tarx/app/assistant/InstantControls.kt`
2. `app/src/main/java/com/tarx/app/assistant/InstantDriver.kt`
3. `app/src/main/java/com/tarx/app/assistant/LiveSession.kt`
4. `app/src/main/java/com/tarx/app/assistant/ScreenMapper.kt`
5. `app/src/main/java/com/tarx/app/assistant/ScreenStream.kt`
6. `app/src/main/java/com/tarx/app/executor/HotCache.kt`
7. `app/src/main/java/com/tarx/app/executor/HotFrame.kt`
8. `app/src/main/java/com/tarx/app/executor/ScreenReader.kt`
9. `app/src/main/java/com/tarx/app/executor/TarxAccessibilityService.kt`
10. `app/src/main/java/com/tarx/app/gemini/PlanValidator.kt`
