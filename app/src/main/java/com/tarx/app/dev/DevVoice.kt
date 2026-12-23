package com.tarx.app.dev

import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech

/** Voice side of Dev mode: start a change, ask how it is going, and hear the milestones. */
object DevVoice {
    private var tts: TextToSpeech? = null

    /** Writes the prompt from the request plus what was said, so the AI never gets a bare one-liner. */
    fun prompt(c: Context, request: String, appName: String, talk: List<String>): String {
        if (request.isBlank() && talk.isEmpty()) return "Nothing to send yet. Ask what the prompt is about."
        val repo = DevLoop.cfg(c).getString("repo", "").orEmpty()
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

    /** Direct voice commands for self patch, matched on the phone without any AI. */
    fun handle(c: Context, phrase: String, reply: (String) -> Unit): Boolean {
        val t = phrase.trim().trimEnd('.', '!', '?')
        fun has(r: String) = Regex(r, RegexOption.IGNORE_CASE).matches(t)
        val task = when {
            has("fix (?:the )?build(?: error)?") -> FIX_BUILD
            has("(?:self patch|patch tarx|change tarx|fix tarx|update tarx code)[,: ]+.+") -> t
            has("(?:change|fix|add|update|remove|edit)\\b.+\\b(?:in|to|from) (?:tarx|(?:the )?(?:app )?code|(?:the )?file \\S+|\\S+\\.(?:kt|kts|html|js|json|xml))") -> t
            else -> return false
        }
        reply(run(c, "start", task))
        return true
    }

    fun run(c: Context, op: String, change: String): String {
        if (op.equals("status", true)) return DevService.text().lines().takeLast(3).joinToString(" ").ifBlank { "Nothing is running." }
        if (DevService.running()) return "A change is already running."
        if (change.isBlank()) return "Ask what to change."
        val p = DevLoop.cfg(c)
        if (p.getString("repo", "").isNullOrBlank()) return "Dev mode is not set up. Open Tarx Dev once and add the repository and token."
        // The screen watch needs Android's consent dialog, which only a screen can show.
        if (p.getBoolean("watch", false) && !com.tarx.app.assistant.ScreenStream.active)
            runCatching { c.startActivity(Intent(c, DevActivity::class.java).putExtra("watch", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        // Open Claude (or the chosen site) in half screen right away.
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            com.tarx.app.browser.BrowserVoice.space?.takeIf { it.isOnScreen() }?.let { s ->
                if (s.mode == "hidden" || s.mode == "full") s.set("half")
                s.paneFor(DevLoop.site(c)).show(DevLoop.site(c))
            }
        }
        return runCatching { c.startForegroundService(Intent(c, DevService::class.java).putExtra("task", change)) }
            .fold({ "Started. I will say when it is ready." }, { "Could not start Dev mode: ${it.message}" })
    }

    @Synchronized
    fun say(c: Context, text: String) {
        val ready = tts
        if (ready != null) { ready.speak(text, TextToSpeech.QUEUE_ADD, null, text); return }
        tts = TextToSpeech(c.applicationContext) { if (it == TextToSpeech.SUCCESS) tts?.speak(text, TextToSpeech.QUEUE_ADD, null, text) }
    }
}
