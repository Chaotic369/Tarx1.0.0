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
        val p = DevLoop.cfg(c)
        val app = AiApps.ALL.firstOrNull { appName.isNotBlank() && appName.contains(it.name, true) }
            ?: AiApps.ALL.firstOrNull { it.pkg == p.getString("ai_pkg", "") } ?: AiApps.ALL[0]
        val repo = p.getString("repo", "").orEmpty()
        var text = buildString {
            append("CONTEXT\nI am working on Tarx, my Android voice assistant and automation app (Kotlin, with a WebView UI).")
            if (repo.isNotBlank()) append(" Repository: $repo.")
            append(" This prompt was sent by Tarx from my voice conversation with it.\n\n")
            append("REQUEST\n${request.ifBlank { "Work out the request from the conversation below." }}\n\n")
            if (talk.isNotEmpty()) append("CONVERSATION (oldest first; speech recognition can mishear)\n${talk.joinToString("\n").takeLast(6000)}\n\n")
            append("If you need code, name the files you need. Say what you could not verify.")
        }
        while (true) { val t = com.tarx.app.data.GitToken.find(text) ?: break; text = text.replace(t, "[token]") }
        val clip = c.getSystemService(android.content.ClipboardManager::class.java)
        val failed = if (!AutoRelay.ready(c)) "auto mode is off or accessibility is not connected"
            else AutoRelay.sendOnly(c, app, text).exceptionOrNull()?.let { it.message ?: "it could not be sent" }
        if (failed == null) return "VERIFIED: the prompt was sent in ${app.name}."
        runCatching { clip.setPrimaryClip(android.content.ClipData.newPlainText("Tarx Dev", text)) }
        return "NOT SENT: $failed. The prompt is on the clipboard; tell the user to paste it into ${app.name}."
    }

    fun run(c: Context, op: String, change: String): String {
        if (op.equals("status", true)) return DevService.text().lines().takeLast(3).joinToString(" ").ifBlank { "Nothing is running." }
        if (DevService.running()) return "A change is already running."
        if (change.isBlank()) return "Ask what to change."
        val p = DevLoop.cfg(c)
        if (p.getString("repo", "").isNullOrBlank()) return "Dev mode is not set up. Open Tarx Dev once and add the repository and token."
        // By voice: drive the chosen AI app if Tarx can, else use the API, without changing the saved choice.
        val api = !AutoRelay.ready(c)
        // The screen watch needs Android's consent dialog, which only a screen can show.
        if (p.getBoolean("watch", false) && !com.tarx.app.assistant.ScreenStream.active)
            runCatching { c.startActivity(Intent(c, DevActivity::class.java).putExtra("watch", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        return runCatching { c.startForegroundService(Intent(c, DevService::class.java).putExtra("task", change).putExtra("api", api)) }
            .fold({ "Started. I will say when it is ready." }, { "Could not start Dev mode: ${it.message}" })
    }

    @Synchronized
    fun say(c: Context, text: String) {
        val ready = tts
        if (ready != null) { ready.speak(text, TextToSpeech.QUEUE_ADD, null, text); return }
        tts = TextToSpeech(c.applicationContext) { if (it == TextToSpeech.SUCCESS) tts?.speak(text, TextToSpeech.QUEUE_ADD, null, text) }
    }
}
