package com.tarx.app.dev

import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech

/** Voice side of Dev mode: start a change, ask how it is going, and hear the milestones. */
object DevVoice {
    private var tts: TextToSpeech? = null

    fun run(c: Context, op: String, change: String): String {
        if (op.equals("status", true)) return DevService.text().lines().takeLast(3).joinToString(" ").ifBlank { "Nothing is running." }
        if (DevService.running()) return "A change is already running."
        if (change.isBlank()) return "Ask what to change."
        val p = DevLoop.cfg(c)
        if (p.getString("repo", "").isNullOrBlank()) return "Dev mode is not set up. Open Tarx Dev once and add the repository and token."
        // By voice: drive the chosen AI app if Tarx can, else use the API, without changing the saved choice.
        val api = !AutoRelay.ready(c)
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
