# Fast memory layer

New package `com.tarx.app.memory` (no Android code):
- CachedFile: skills, repeat counts and the notebook are parsed only when their file changes.
- HistoryIndex: conversation recall uses a word index; only new lines are read.
- FileIndexStore: the file-name index is saved, so it is ready right after a restart.
- PromptRules: the prompt gets at most 4000 characters of rules (blocking first, then matching, then newest).

Other: the 500-rule cap is removed, the file index guard is 1,000,000 entries (was 200,000),
RuleGuard reuses one regex instead of building it on every match.

Not built on Android here (no Android SDK). Push to GitHub and check the Build APK run.
Not done: splitting LiveSession.kt and LocalLive.kt; semantic recall still reads the whole history.
