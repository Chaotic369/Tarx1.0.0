package com.tarx.app.dev

import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import com.tarx.app.git.GitHubToken

/** Headless voice/chat Dev controller: captures keys from chat, guesses repo by name, and runs DevService. */
object DevVoice {
    private var tts: TextToSpeech? = null
    @Volatile private var pendingTask: String? = null

    private val GEMINI_KEY = Regex("\\bAIza[0-9A-Za-z_-]{30,}\\b")

    /** Writes the prompt from the request plus what was said, so the AI never gets a bare one-liner. */
    fun prompt(c: Context, request: String, appName: String, talk: List<String>): String {
        if (request.isBlank() && talk.isEmpty()) return "Nothing to send yet. Ask what the prompt is about."
        val repo = DevLoop.cfg(c).getString("repo", "chaotic369/tarx1.0.0").orEmpty().ifBlank { "chaotic369/tarx1.0.0" }
        var text = buildString {
            append("CONTEXT\nI am working on Tarx, my Android voice assistant and automation app (Kotlin, with a WebView UI).")
            if (repo.isNotBlank()) append(" Repository: $repo.")
            append(" This prompt was sent by Tarx from my voice conversation with it.\n\n")
            append("REQUEST\n${request.ifBlank { "Work out the request from the conversation below." }}\n\n")
            if (talk.isNotEmpty()) append("CONVERSATION (oldest first; speech recognition can mishear)\n${talk.joinToString("\n").takeLast(6000)}\n\n")
            append("If you need code, name the files you need. Say what you could not verify.")
        }
        while (true) { val t = com.tarx.app.data.GitToken.find(text) ?: break; text = text.replace(t, "[token]") }
        val site = listOf("Claude", "ChatGPT", "Gemini").firstOrNull { appName.contains(it, true) } ?: DevLoop.site(c)
        return runCatching { com.tarx.app.browser.BrowserRelay.ask(site, text, false) }
            .fold({ "VERIFIED: $site replied in the Tarx browser." }, { "NOT SENT: ${it.message}" })
    }

    const val FIX_BUILD = "Fix the failing build"

    private val EXPLICIT_DEV = Regex(
        "(?:^\\s*(?:self[- ]?)?patch\\b|self[- ]?patch|patch (?:tarx|the app|this app|my app|app|code|loop|repo|project)|dev mode[: ]+|(?:change|fix|update|edit|modify|upgrade|improve|redesign|refactor|rewrite|rebuild) (?:tarx|this app|the app|my app|app code|the code|source code|codebase))",
        RegexOption.IGNORE_CASE
    )
    private val EDIT_VERB = Regex(
        "\\b(?:change|fix|add|reduce|increase|update|remove|delete|edit|modify|patch|upgrade|improve|refactor|redesign|rewrite|rebuild|implement|create|make|hide|move|resize|recolor|replace|optimize|speed up|banao|bana|badal|hata|theek|thik|karo|kar do)\\b",
        RegexOption.IGNORE_CASE
    )
    private val HOT_ON = Regex(
        "^(?:turn on|enable|start|switch on) hot ?(?:push|sync)(?: kar do| karo)?$",
        RegexOption.IGNORE_CASE
    )
    private val HOT_OFF = Regex(
        "^(?:turn off|disable|stop|switch off) hot ?(?:push|sync)(?: kar do| karo)?$",
        RegexOption.IGNORE_CASE
    )
    private val HOT_NOW = Regex(
        "^(?:(?:run|do|do a|sync|pull|trigger|apply|reload|check|force) )?hot ?(?:push|sync)(?: (?:now|ui|the ui|browser|kar do|karo))?$",
        RegexOption.IGNORE_CASE
    )
    private val APP_TARGET = Regex(
        "(?:\\btarx\\b|\\b(?:this|the|my) app\\b|\\bapp code\\b|\\bsource code\\b|\\bcodebase\\b|\\brepo\\b|\\bapk\\b|\\bpatching loop\\b|\\bdev loop\\b|\\bhot ?cache\\b|\\bram cache\\b|\\bauto ?scroll\\b|\\bauto ?fetch\\b|\\bfloating bar\\b|\\burl bar\\b|\\baddress bar\\b|\\bside rail\\b|\\bsplitter\\b|\\borb\\b|\\bwebview\\b|\\bbrowser pane\\b|\\bai pane\\b|\\bblackout\\b|\\bdom agent\\b|\\btoolbar\\b|\\bhome screen\\b|\\bshader\\b|\\bui\\b|\\blayout\\b|\\btheme\\b|\\bbutton\\b|\\bicon\\b|\\bprompt\\b|\\bprompts\\b|\\bcrash\\b|\\bbug\\b|\\b\\S+\\.(?:kt|kts|html|css|js|json|xml|gradle|md)\\b)",
        RegexOption.IGNORE_CASE
    )
    private val DEVICE_GUARD = Regex(
        "\\b(?:brightness|volume|wifi|wi-fi|bluetooth|flashlight|torch|hotspot|dnd|ringer|alarm|alarms|timer|timers|stopwatch|reminder|calendar|contact|contacts|whatsapp|sms|email|song|music|playlist|wallpaper|ringtone|mobile data|airplane|battery saver|dark mode|hot ?push|hot ?sync)\\b",
        RegexOption.IGNORE_CASE
    )
    private val HARD_CODE_WORD = Regex(
        "(?:self[- ]?patch|\\bpatch\\b|\\btarx\\b|\\bapp code\\b|\\bcode\\b|\\brepo\\b|\\borb\\b|\\bui\\b|\\bhome screen\\b|\\blayout\\b|\\btheme\\b|\\b\\S+\\.(?:kt|kts|html|css|js|json|xml)\\b)",
        RegexOption.IGNORE_CASE
    )

    /** Direct voice/chat commands for keys, hot-push & headless self-patching. */
    fun handle(c: Context, phrase: String, reply: (String) -> Unit): Boolean {
        val t = phrase.trim().trimEnd('.', '!', '?')
        if (t.isBlank()) return false

        // 1. Intercept GitHub token pasted in chat (never leak to LLM)
        val ghTok = com.tarx.app.data.GitToken.find(t)
        if (ghTok != null) {
            GitHubToken(c).token = ghTok.trim()
            val queued = pendingTask
            pendingTask = null
            if (!queued.isNullOrBlank()) {
                reply("GitHub token saved. ${run(c, "start", queued)}")
            } else {
                reply("GitHub token saved. Tell me which repo or feature to patch.")
            }
            return true
        }

        // 2. Intercept Gemini API key pasted in chat (never leak to LLM)
        val gemKey = GEMINI_KEY.find(t)?.value
        if (gemKey != null) {
            DevLoop.cfg(c).edit().putString("gemini_key", gemKey).putString("ai_pkg", "api").apply()
            val queued = pendingTask
            pendingTask = null
            if (!queued.isNullOrBlank()) {
                reply("Gemini API key saved. ${run(c, "start", queued)}")
            } else {
                reply("Gemini API key saved for fast headless patching.")
            }
            return true
        }

        fun has(r: String) = Regex(r, RegexOption.IGNORE_CASE).matches(t)
        when {
            HOT_ON.matches(t) -> {
                HotSync.setHot(c, true)
                reply("Hot push enabled.")
                return true
            }
            HOT_OFF.matches(t) -> {
                HotSync.setHot(c, false)
                HotSync.triggerReload(true, true)
                reply("Hot push disabled.")
                return true
            }
            HOT_NOW.matches(t) -> {
                reply("Checking GitHub for hot push.")
                kotlin.concurrent.thread {
                    val msg = runCatching { HotSync.syncNow(c) }.getOrElse { "Hot push failed: ${it.message}" }
                    say(c, msg)
                }
                return true
            }
            has("(?:open|show|launch) (?:tarx )?dev(?: mode| screen| settings)?") ||
            has("(?:dev|patch|self[- ]?patch) status") -> {
                val repo = DevLoop.cfg(c).getString("repo", "chaotic369/tarx1.0.0").orEmpty()
                val hasTok = GitHubToken(c).token.isNotBlank()
                val status = run(c, "status", "")
                reply("Repo: $repo | GitHub token: ${if (hasTok) "saved" else "missing (paste ghp_... in chat)"} | $status")
                return true
            }
        }
        if (has("(?:self[- ]?patch|patch(?: tarx| the app| this app| my app)?|dev mode)")) {
            reply("Say what you want to patch, for example: patch Tarx UI change background to green.")
            return true
        }
        val task = when {
            has("fix (?:the )?build(?: error| failure)?") -> FIX_BUILD
            EXPLICIT_DEV.containsMatchIn(t) -> t
            EDIT_VERB.containsMatchIn(t) && APP_TARGET.containsMatchIn(t) &&
                (!DEVICE_GUARD.containsMatchIn(t) || HARD_CODE_WORD.containsMatchIn(t)) -> t
            else -> return false
        }
        reply(run(c, "start", task))
        return true
    }

    fun run(c: Context, op: String, change: String): String {
        if (op.equals("status", true)) return DevService.text().lines().takeLast(3).joinToString(" ").ifBlank { "Idle." }
        if (DevService.running()) return "A patch is already running."
        if (change.isBlank()) return "Say what you want to change."
        if (GitHubToken(c).token.isBlank()) {
            pendingTask = change
            return "Paste your GitHub token (ghp_... or github_pat_...) in chat once. I'll save it and start this patch automatically."
        }
        val p = DevLoop.cfg(c)
        if (p.getString("repo", "").isNullOrBlank()) p.edit().putString("repo", "chaotic369/tarx1.0.0").apply()
        val useApi = p.getString("ai_pkg", null) == "api"
        if (!useApi) {
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                com.tarx.app.browser.BrowserVoice.space?.takeIf { it.isOnScreen() }?.let { s ->
                    if (s.mode == "hidden" || s.mode == "full") s.set("half")
                    s.paneFor(DevLoop.site(c)).show(DevLoop.site(c))
                }
            }
        }
        return runCatching {
            c.startForegroundService(
                Intent(c, DevService::class.java)
                    .putExtra("task", change)
                    .putExtra("api", useApi)
            )
        }.fold({ "Resolving repo, fetching latest, and starting patch." }, { "Could not start patch: ${it.message}" })
    }

    @Synchronized
    fun say(c: Context, text: String) {
        val ready = tts
        if (ready != null) { ready.speak(text, TextToSpeech.QUEUE_ADD, null, text); return }
        tts = TextToSpeech(c.applicationContext) { if (it == TextToSpeech.SUCCESS) tts?.speak(text, TextToSpeech.QUEUE_ADD, null, text) }
    }
}
