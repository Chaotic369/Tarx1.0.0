# v14 - timing logs in chat + live screen stream

New: Perf.kt (timing logger), ScreenStream.kt (MediaProjection stream + ScreenStreamService).
Patched: LiveSession, WebBridge, MainActivity, TarxApp, SpeedLog, TurnTimeline, Automation (ScreenOcr),
OverlayManager, TarxAccessibilityService, AndroidManifest, assets/ui/index.html.
Settings > Voice: "Timing logs in chat" (on by default) and "Live screen stream" (asks Android permission each time).
Not compiled in the authoring environment (no Android SDK): build once through your GitHub Actions and send me the log if anything fails.

GitHub token: pasting a token (ghp_, gho_, ghu_, ghs_, ghr_, github_pat_) in the chat or home box saves it
encrypted on the phone. It is not sent to Gemini and not shown in the chat.
