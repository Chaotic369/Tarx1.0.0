package com.tarx.app.assistant

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.tarx.app.executor.LabelMatch
import com.tarx.app.executor.NameKey
import com.tarx.app.executor.ScreenIndex
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Recognizer

/**
 * Vosk command mode (local voice). Vosk hears the same audio as Android's recogniser, limited to Tarx's
 * controls, saved actions, app names, AND live visible ElementIndex screen labels ("tap search", "tap settings"),
 * firing them in 20-40 ms before silence ends while suppressing duplicates.
 */
object VoskFire {
    private val WORD_OK = Regex("[a-z]+(?:[ '][a-z]+)*")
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

        /** Extracts safe, unambiguous visible ElementIndex labels for instant partial-ASR "tap <label>" firing. */
        private fun liveScreenLabels(basePhrases: Set<String>): Map<String, String> {
            val snap = ScreenIndex.snapshot
            if (snap.nodes.isEmpty()) return emptyMap()
            val out = LinkedHashMap<String, String>(32)
            for (n in snap.nodes) {
                if (!n.clickable && !n.editable) continue
                val raw = n.label.trim()
                if (raw.length !in 2..28 || LabelMatch.risky(raw)) continue
                val key = NameKey.of(raw)
                if (key.length < 2 || !WORD_OK.matches(key) || key.count { it == ' ' } > 2) continue
                if (snap.names.find(raw, sameNameOnly = true) < 0) continue
                // Always require explicit "tap"/"click" prefix for live screen labels so casual words never trigger accidental taps.
                out.putIfAbsent("tap $key", raw)
                out.putIfAbsent("click $key", raw)
                if (out.size >= 48) break
            }
            return out
        }

        private fun buildPrefixes(all: Set<String>): HashSet<String> {
            val prefixes = HashSet<String>(all.size)
            for (p in all) {
                var cut = p.indexOf(' ')
                while (cut > 0) { prefixes.add(p.substring(0, cut)); cut = p.indexOf(' ', cut + 1) }
            }
            return prefixes
        }

        private fun listen() {
            val app = local.app
            val model = SongWords.model(app) ?: return   // still downloading
            val basePhrases = InstantControls.spoken(app, app.repo.appsNow(), app.repo.actionsNow()).toHashSet()
            var screenMap = liveScreenLabels(basePhrases)
            var phrases = (basePhrases + screenMap.keys).toHashSet()
            var prefixes = buildPrefixes(phrases)
            var screenVer = ScreenIndex.version.value
            var lastRebuildAt = SystemClock.uptimeMillis()
            var rec = Recognizer(model, 16000f, JSONArray(phrases.toList() + "[unk]").toString())
            try {
                var last = ""
                var streak = 0
                while (running) {
                    val frame = audio.poll(180L, TimeUnit.MILLISECONDS) ?: continue
                    val curVer = ScreenIndex.version.value
                    val nowUp = SystemClock.uptimeMillis()
                    if (curVer != screenVer && nowUp - lastRebuildAt >= 300L && last.isEmpty()) {
                        screenVer = curVer
                        lastRebuildAt = nowUp
                        val nextMap = liveScreenLabels(basePhrases)
                        if (nextMap.keys != screenMap.keys) {
                            screenMap = nextMap
                            phrases = (basePhrases + screenMap.keys).toHashSet()
                            prefixes = buildPrefixes(phrases)
                            rec.close()
                            rec = Recognizer(model, 16000f, JSONArray(phrases.toList() + "[unk]").toString())
                        }
                    }
                    val done = rec.acceptWaveForm(frame, frame.size)
                    val text = JSONObject(if (done) rec.result else rec.partialResult).optString(if (done) "text" else "partial").trim()
                    streak = if (text == last) streak + 1 else 1
                    last = text
                    // Growing phrases wait 120 ms; explicit screen taps require 3 steady frames (~60 ms) to avoid false hits; fixed controls 2 frames.
                    val isScreenTap = text !in basePhrases && text in screenMap
                    val need = if (text in prefixes) 6 else if (isScreenTap) 3 else 2
                    if (text in phrases && (done || streak == need)) {
                        val tapLabel = if (text in basePhrases) null else screenMap[text]
                        local.mainHandler.post { fire(text, tapLabel) }
                        rec.reset()
                        last = ""
                        streak = 0
                    }
                }
            } finally {
                runCatching { rec.close() }
            }
        }

        private fun fire(said: String, screenTapLabel: String?) {
            if (!local.active || !local.wantMic || local.live.standby || local.app.latestPrefs.tarxFirst) return
            if (said == "stop") {
                local.stopSong(said)
                local.cancelTurn()
                local.live.instant.engine.reset()
                return
            }
            if (!local.isSpeaking) {
                if (screenTapLabel != null) local.live.instant.voskFireTap(screenTapLabel, said)
                else local.live.instant.voskFire(said)
            }
        }
    }
}
