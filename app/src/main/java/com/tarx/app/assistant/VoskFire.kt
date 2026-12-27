package com.tarx.app.assistant

import android.content.Context
import android.util.Log
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Recognizer

/**
 * Vosk command mode (local voice). Vosk hears the same audio as Android's recogniser, limited to the phrases of
 * Tarx's controls, saved actions and app names, and fires them at once. Everything else is left to Android.
 */
object VoskFire {
    private fun prefs(c: Context) = c.getSharedPreferences("tarx_speech", Context.MODE_PRIVATE)
    fun on(c: Context) = !com.tarx.app.data.SpeedMode.accurate(c) && prefs(c).getBoolean("voskfire", false)
    fun set(c: Context, v: Boolean) {
        prefs(c).edit().putBoolean("voskfire", v).apply()
        if (v) Thread { runCatching { SongWords.model(c.applicationContext) } }.start()
    }

    /** A listener for one mic session; null when the mode is off. */
    internal fun open(local: LocalLive): Ear? = if (on(local.app)) Ear(local) else null

    internal class Ear(private val local: LocalLive) {
        private val audio = LinkedBlockingQueue<ByteArray>(100)
        @Volatile private var running = true

        init { Thread({ runCatching { listen() }.onFailure { Log.w("Tarx", "vosk commands", it) }; running = false }, "tarx-vosk").start() }

        /** Called on the mic thread: never blocks it. */
        fun feed(frame: ByteArray, n: Int) { if (running && n > 0) audio.offer(frame.copyOf(n)) }

        fun close() { running = false }

        private fun listen() {
            val app = local.app
            val model = SongWords.model(app) ?: return   // still downloading
            // the hot list: built once per mic session, then only looked up
            val phrases = InstantControls.spoken(app, app.repo.appsNow(), app.repo.actionsNow()).toHashSet()
            val prefixes = HashSet<String>()
            for (p in phrases) {
                var cut = p.indexOf(' ')
                while (cut > 0) { prefixes.add(p.substring(0, cut)); cut = p.indexOf(' ', cut + 1) }
            }
            val grammar = JSONArray(phrases.toList() + "[unk]").toString()
            Recognizer(model, 16000f, grammar).use { rec ->
                var last = ""
                var streak = 0
                while (running) {
                    val frame = audio.poll(200L, TimeUnit.MILLISECONDS) ?: continue
                    val done = rec.acceptWaveForm(frame, frame.size)
                    val text = JSONObject(if (done) rec.result else rec.partialResult).optString(if (done) "text" else "partial").trim()
                    streak = if (text == last) streak + 1 else 1
                    last = text
                    // a phrase that could still grow ("volume" before "volume up") is given 300 ms; others 2 frames
                    val need = if (text in prefixes) 15 else 2
                    if (text in phrases && (done || streak == need)) {
                        local.mainHandler.post { fire(text) }
                        rec.reset()
                        last = ""
                    }
                }
            }
        }

        private fun fire(said: String) {
            if (!local.active || !local.wantMic || local.live.standby || local.app.latestPrefs.tarxFirst) return
            if (said == "stop") {
                local.stopSong(said)
                local.cancelTurn()
                local.live.instant.engine.reset()
                return
            }
            if (!local.isSpeaking) local.live.instant.voskFire(said)
        }
    }
}
