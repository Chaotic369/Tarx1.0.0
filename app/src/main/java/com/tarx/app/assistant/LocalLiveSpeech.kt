package com.tarx.app.assistant

import com.tarx.app.executor.updateLive
import com.tarx.app.executor.setLiveMode
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.tarx.app.TarxApp
import com.tarx.app.executor.FileManagerOverlay
import com.tarx.app.executor.FileTools
import com.tarx.app.executor.OverlayManager
import com.tarx.app.executor.TarxAccessibilityService
import com.tarx.app.gemini.FnCall
import com.tarx.app.gemini.GeminiException
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.json.JSONObject
import java.io.File
import java.text.DecimalFormat
import java.util.Locale
import kotlin.math.abs

// Split out of LocalLive.kt.

internal fun LocalLive.confirmQuietly(text: String, rearm: Boolean = true) {
    val t = text.trim()
    if (RuleGuard.quietFor(app.settings.userRulesCache, heard)) { app.overlay.setLiveMode(OverlayManager.ORB_LISTENING); if (rearm) scheduleListen(120L); return }
    if (t.isNotEmpty()) {
        live.addEntry("tarx", t, true)
        app.overlay.updateLive(t.take(110))
    }
    app.overlay.setLiveMode(OverlayManager.ORB_LISTENING)
    Beep.ack(live.scope)
    if (rearm) scheduleListen(120L)
}

/** True when [t] says again what was just said: identical within a few seconds, or nearly the same words in the same request. */
internal fun LocalLive.repeatOfLastSay(t: String): Boolean {
    val n = t.lowercase().replace(Regex("[^a-z0-9 ]+"), " ").replace(Regex("\\s+"), " ").trim()
    val now = System.currentTimeMillis()
    val words = n.split(' ').filter { it.isNotEmpty() }
    val prev = lastSayNorm.split(' ').filter { it.isNotEmpty() }.toSet()
    val recent = lastSayNorm.isNotEmpty() && now - lastSayAt < 25_000L
    val sameTurn = lastSaySeq == turnSeq
    val dup = recent && ((n == lastSayNorm && (sameTurn || now - lastSayAt < 8_000L)) ||
        (sameTurn && words.size >= 6 && words.count { it in prev } * 100 >= words.size * 80))
    if (!dup) { lastSayNorm = n; lastSayAt = now; lastSaySeq = turnSeq }
    return dup
}

internal fun LocalLive.say(text: String, ok: Boolean = true) {
    val t = text.trim()
    if (t.isEmpty()) {
        scheduleListen(120L)
        return
    }
    if (ok && !t.endsWith("?") && RuleGuard.quietFor(app.settings.userRulesCache, heard)) { scheduleListen(120L); return }
    if (ok && repeatOfLastSay(t)) { Log.i(LocalLive.TAG, "Dropped a repeated reply"); live.addEntry("info", "Dropped a repeated reply", true); scheduleListen(120L); return }
    if (t.endsWith("?")) live.askedAt = System.currentTimeMillis()
    live.addEntry("tarx", t, ok)
    app.overlay.setLiveMode(OverlayManager.ORB_SPEAKING)
    app.overlay.updateLive("Tarx: " + t.takeLast(110))
    speak(t)
}

// ---------------------------------------------------------------- Google TTS + 120ms full-duplex barge-in
internal fun LocalLive.initTts(voiceOut: String) {
    if (tts != null) return
    ttsReady = false
    var engine: TextToSpeech? = null
    engine = TextToSpeech(app) { status ->
        val e = engine
        if (status == TextToSpeech.SUCCESS && e != null) {
            runCatching {
                e.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(if (voiceOut == "earpiece") AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                val loc = listOf(Locale("en", "IN"), Locale.US, Locale.ENGLISH)
                    .firstOrNull { e.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE }
                if (loc != null) e.setLanguage(loc)
            }
            ttsReady = true
        } else {
            live.scope.launch { live.addEntry("info", "Text-to-speech is not available; replies are shown as text only.", false) }
        }
    }
    tts = engine
}

internal fun LocalLive.cleanForSpeech(t: String) = t
    .replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1").replace(Regex("https?://\\S+"), "")
    .replace(Regex("[*_`#>~|]+"), " ").replace(Regex("\\s+"), " ").trim()

internal fun LocalLive.speak(text: String) {
    if (live.held) return
    val clean = cleanForSpeech(text)
    speakOn = app.latestPrefs.localSpeak
    if (!speakOn || !ttsReady || clean.isEmpty()) {
        if (speakOn && tts == null) initTts(app.latestPrefs.voiceOutput)
        app.overlay.setLiveMode(OverlayManager.ORB_LISTENING)
        scheduleListen(30L)
        return
    }
    val e = tts ?: run { scheduleListen(30L); return }
    val uttId = "tarx_${System.currentTimeMillis()}"
    isSpeaking = true
    currentSpeakingText = clean
    e.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
        override fun onStart(id: String?) {}
        override fun onDone(id: String?) {
            if (id != uttId) return
            mainHandler.removeCallbacks(ttsWatchdog)
            lastSpokenText = currentSpeakingText
            lastSpokenEndMs = System.currentTimeMillis()
            isSpeaking = false
            currentSpeakingText = ""
            mainHandler.post { if (active) app.overlay.setLiveMode(OverlayManager.ORB_LISTENING) }
            mainHandler.postDelayed({
                if (active && ready && wantMic && !isListening) {
                    partialHandled = false
                    startListening()
                }
            }, echoTailMs + 50L)
        }

        @Deprecated("Deprecated in Java")
        override fun onError(id: String?) {
            if (id != uttId) return
            mainHandler.removeCallbacks(ttsWatchdog)
            lastSpokenText = currentSpeakingText
            lastSpokenEndMs = System.currentTimeMillis()
            isSpeaking = false
            currentSpeakingText = ""
            mainHandler.post { if (active) app.overlay.setLiveMode(OverlayManager.ORB_LISTENING) }
            mainHandler.postDelayed({
                if (active && ready && wantMic && !isListening) {
                    partialHandled = false
                    startListening()
                }
            }, echoTailMs + 50L)
        }
    })
    Log.i(LocalLive.TAG, "TTS speak: $clean")
    chime.restore()   // a reply must never start on a muted stream
    val rc = runCatching { e.speak(Pronounce.forSpeech(clean.take(3000)), TextToSpeech.QUEUE_FLUSH, null, uttId) }.getOrDefault(TextToSpeech.ERROR)
    if (rc != TextToSpeech.SUCCESS) {
        mainHandler.removeCallbacks(ttsWatchdog)
        isSpeaking = false
        currentSpeakingText = ""
        app.overlay.setLiveMode(OverlayManager.ORB_LISTENING)
        scheduleListen(30L)
        return
    }
    mainHandler.removeCallbacks(ttsWatchdog)
    mainHandler.postDelayed(ttsWatchdog, maxOf(6000L, clean.length * 110L).coerceAtMost(25_000L))
    // Speaker: close the recogniser so it cannot hear this reply. Headphones: keep voice barge-in.
    if (micBlocked()) {
        if (cloudEar == null) {
            mainHandler.post {
                mainHandler.removeCallbacks(sttWatchdog)
                runCatching { recognizer?.cancel() }
                isListening = false
                live.micOn.value = false
            }
        }
    } else mainHandler.postDelayed({
        if (active && ready && wantMic && isSpeaking && !isListening) {
            partialHandled = false
            startListening()
        }
    }, 120L)
}
