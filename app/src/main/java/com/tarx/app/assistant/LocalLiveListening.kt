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

internal fun LocalLive.buildSttIntent(tier: Int): Intent {
    val (lang, preferOffline) = when (tier) {
        0 -> "en-IN" to true
        1 -> "en-US" to true
        2 -> Locale.getDefault().toLanguageTag().ifBlank { "en-US" } to true
        else -> "en-IN" to false
    }
    // Base request: one phrase from the mic. On Android 13+ ContinuousMic turns it into one open session.
    return Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
        if (preferOffline) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        run {   // end of speech as soon as the recogniser allows (many ignore it, none is slowed down by it)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 150L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 150L)
        }
    }
}

internal fun LocalLive.startEar(): Boolean {
    val p0 = app.latestPrefs
    if (p0.liveEngine == "cloud" && p0.instantModel == "transcribe") {
        val c = cloudEar ?: CloudEar(live.scope, { app.settings.geminiKey() },
            { t -> WordTimer.heard(t); mainHandler.post { earPartial(t) } }, { t -> WordTimer.segmentEnd(); mainHandler.post { earEnd(t) } },
            { mainHandler.post { app.overlay.updateLive("Transcribe model could not start.") } },
            { micBlocked() }).also { cloudEar = it }
        WordTimer.sink = { line -> mainHandler.post { live.addEntry("info", line) } }
        c.start()
        return true
    }
    return false   // the on-device streaming ear was removed: fall back to Android's recogniser
}

internal fun LocalLive.earPartial(text: String) {
    if (!active || !ready || !wantMic || live.standby) return
    val cleaned = earClean(text) ?: return
    com.tarx.app.executor.SystemControl.torchHeard(app, "local", text)
    val inBlackout = com.tarx.app.executor.BlackoutOverlay.black
    val isStop = LocalLive.STOP.matches(cleaned)
    val gatePassed = inBlackout || !app.latestPrefs.tarxFirst || TarxGate.strip(cleaned) != null || live.windowOpen()
    if (isSpeaking && (isStop || TarxGate.strip(cleaned) != null)) {
        mainHandler.removeCallbacks(ttsWatchdog)
        lastSpokenText = currentSpeakingText; lastSpokenEndMs = System.currentTimeMillis()
        runCatching { tts?.stop() }
        isSpeaking = false; currentSpeakingText = ""
    }
    if (isStop) {
        stopSong(cleaned)
        cancelTurn(); live.instant.engine.reset()
        live.speechReplace("you", cleaned); app.overlay.updateLive("Stopped."); app.overlay.setLiveMode(OverlayManager.ORB_LISTENING)
        return
    }
    if (turnJob?.isActive != true) live.speechReplace("you", cleaned)
    if (!gatePassed) return
    val effective = if (app.latestPrefs.tarxFirst && !inBlackout) { TarxGate.strip(cleaned)?.ifBlank { return } ?: cleaned } else { TarxGate.strip(cleaned)?.ifBlank { cleaned } ?: cleaned }
    live.instant.partial(effective)
}

internal fun LocalLive.earEnd(text: String) {
    if (!active || !ready) return
    val cleaned = earClean(text) ?: run { TorchReflex.end("local"); live.instant.engine.reset(); return }
    if (STOP_ALL.matches(cleaned.lowercase().trim().trimEnd('.', '!'))) RunQueue.clear()
    if (!live.standby) com.tarx.app.executor.SystemControl.torchHeard(app, "local", text)
    TorchReflex.end("local")
    if (live.standby && Standby.wakeRest(cleaned) == null && Standby.command(cleaned) != Standby.Cmd.END) { live.instant.engine.reset(); return }
    val inBlackout = com.tarx.app.executor.BlackoutOverlay.black
    val gatePassed = inBlackout || !app.latestPrefs.tarxFirst || TarxGate.strip(cleaned) != null || live.windowOpen()
    val r = if (gatePassed) live.instant.engine.end(TarxGate.strip(cleaned)?.takeIf { it.isNotBlank() } ?: cleaned) else { live.instant.engine.reset(); Ended(0, "") }
    val toHandle = if (r.fired == 0) cleaned else r.rest
    live.speechReplace("you", cleaned); live.flushSpeech()
    if (toHandle.isBlank()) { app.overlay.setLiveMode(OverlayManager.ORB_LISTENING); return }
    if (turnJob?.isActive == true && trySideMultitask(toHandle)) {
        app.overlay.setLiveMode(OverlayManager.ORB_LISTENING)
        return
    }
    val mySeq = ++turnSeq
    turnJob?.cancel()
    turnJob = live.scope.launch {
        try { handleVoiceUtterance(toHandle, mySeq, typed = false) }
        catch (e: CancellationException) { throw e }
        catch (t: Throwable) { Log.e(LocalLive.TAG, "handleVoiceUtterance failed (ear): ${t.message}", t) }
    }
}

internal fun LocalLive.startListening() {
    if (isListening || !active || !ready || !wantMic) return
    if (micBlocked() && cloudEar == null) return   // onDone / the watchdog re-open it
    if (instantOn() && startEar()) { isListening = true; live.micOn.value = true; app.overlay.setLiveMode(OverlayManager.ORB_LISTENING); return }
    isListening = true
    mainHandler.post {
        if (!active || !ready || !wantMic || micBlocked()) {
            isListening = false
            return@post
        }
        if (recognizer == null) {
            recognizer = makeRecognizer().apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        SongPlay.warm(app)
                        mainHandler.removeCallbacks(sttWatchdog)
                        live.micOn.value = true
                        if (!isSpeaking) {
                            app.overlay.setLiveMode(OverlayManager.ORB_LISTENING)
                        }
                    }

                    override fun onBeginningOfSpeech() {
                        mainHandler.removeCallbacks(sttWatchdog)
                    }

                    override fun onRmsChanged(rmsdB: Float) {
                        val lvl = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                        app.overlay.pushLiveLevel(lvl)
                    }

                    override fun onBufferReceived(buffer: ByteArray?) {}

                    override fun onEndOfSpeech() {
                        if (piped) { if (instantOn()) live.instant.engine.flush(); return }
                        chime.hush()
                        if (instantOn()) live.instant.engine.flush()   // open steps (a search whose words ended) run now, not after the final result
                        live.micOn.value = false
                        mainHandler.removeCallbacks(sttWatchdog)
                        mainHandler.postDelayed(sttWatchdog, 6000L)
                    }

                    override fun onError(error: Int) {
                        TorchReflex.end("local")
                        val wasPiped = piped
                        piped = false
                        closeContinuous()
                        // anything but "nothing was said" means this recogniser will not take our audio
                        if (wasPiped && !pipeProven && error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT &&
                            error != SpeechRecognizer.ERROR_RECOGNIZER_BUSY && ++pipeFails >= 3) {
                            noContinuous = true; pipeFails = 0
                            mainHandler.postDelayed({ noContinuous = false }, 60_000L)
                        }
                        if (!wasPiped) chime.hush()
                        if (instantOn()) { live.instant.finalText(""); live.instant.engine.end() }
                        mainHandler.removeCallbacks(sttWatchdog)
                        isListening = false
                        live.micOn.value = false

                        val noLanguage = error == LocalLive.ERR_LANG_UNSUPPORTED || error == LocalLive.ERR_LANG_UNAVAILABLE
                        val ordinary = error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                            error == SpeechRecognizer.ERROR_CLIENT || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                            error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS
                        if (onDevice && !ordinary && (!wasPiped || noLanguage)) {
                            noOnDevice = true
                            runCatching { recognizer?.destroy() }
                            recognizer = null
                            if (active && wantMic) scheduleListen(0L)
                            return
                        }

                        if (noLanguage && sttTier < 3) {
                            if (!downloadTriggered && Build.VERSION.SDK_INT >= 33) {
                                downloadTriggered = true
                                runCatching {
                                    val dl = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-IN")
                                    }
                                    recognizer?.triggerModelDownload(dl)
                                    Log.i(LocalLive.TAG, "Triggered background Soda en-IN pack download")
                                }
                            }
                            sttTier++
                            Log.w(LocalLive.TAG, "SpeechRecognizer error=$error -> falling back to sttTier=$sttTier")
                            runCatching { recognizer?.destroy() }
                            recognizer = null
                            if (active && wantMic) scheduleListen(80L)
                            return
                        }

                        if (error == SpeechRecognizer.ERROR_CLIENT || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_AUDIO) {
                            runCatching { recognizer?.destroy() }
                            recognizer = null
                        }
                        if (partialHandled) return
                        Log.w(LocalLive.TAG, "SpeechRecognizer error=$error (tier=$sttTier)")
                        val delayMs = if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) 0L else 250L
                        if (active && wantMic) scheduleListen(delayMs)
                    }

                    /** One finished phrase of the open session: handled like a result, but the mic stays on. */
                    override fun onSegmentResults(segmentResults: Bundle) {
                        if (Build.VERSION.SDK_INT >= 33) continuous?.heard()
                        pipeProven = true; pipeFails = 0
                        segment = true
                        try { onResults(segmentResults) } finally { segment = false; partialHandled = false }
                    }

                    override fun onEndOfSegmentedSession() {
                        closeContinuous()
                        mainHandler.removeCallbacks(sttWatchdog)
                        isListening = false
                        live.micOn.value = false
                        if (active && wantMic) scheduleListen(0L)
                    }

                    override fun onResults(results: Bundle?) {
                        val heardNow = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                        if (active && ready && !live.standby && !micBlocked() && !isSelfEcho(heardNow, isFinal = true))
                            com.tarx.app.executor.SystemControl.torchHeard(app, "local", heardNow)
                        TorchReflex.end("local")
                        mainHandler.removeCallbacks(sttWatchdog)
                        if (!segment) {
                            closeContinuous()
                            isListening = false
                            live.micOn.value = false
                        }
                        if (partialHandled) return
                        val alts = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            .orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
                        val text = bestAlt(alts)
                        val rawNorm = normalizeCmd(text)
                        if (text.isEmpty() || micBlocked() || isSelfEcho(text, isFinal = true)) {
                            if (text.isNotEmpty()) Log.i(LocalLive.TAG, com.tarx.app.data.Redact.text("Echo ignored (final): '$text'"))
                            if (active && wantMic) scheduleListen(40L)
                            return
                        }
                        val stripped = rescueFastCommand(normalizeCmd(stripEchoPrefix(text, isFinal = true)))
                        if (stripped.isEmpty() || echoNormalize(stripped).matches(Regex("^[0-9\\s]+(?:am|pm)?$"))) {
                            Log.i(LocalLive.TAG, com.tarx.app.data.Redact.text("Noise ignored (final): '$text'"))
                            if (active && wantMic) scheduleListen(40L)
                            return
                        }
                        if (live.standby && Standby.wakeRest(stripped) == null && Standby.command(stripped) != Standby.Cmd.END) {
                            live.instant.engine.reset()
                            if (active && wantMic) scheduleListen(40L)
                            return
                        }
                        Log.i(LocalLive.TAG, com.tarx.app.data.Redact.text(if (stripped != rawNorm) "STT heard: $stripped (from '$text')" else "STT heard: $text"))
                        // Instant mode: whatever the stream already ran is done; only the words it did not take go on to the normal path.
                        val toHandle = if (instantOn()) {
                            live.instant.finalText(stripped)
                            val r = live.instant.engine.end(stripped)
                            if (r.fired == 0) stripped else r.rest
                        } else stripped
                        if (toHandle.isBlank()) {
                            live.speechReplace("you", stripped); live.flushSpeech()
                            app.overlay.setLiveMode(OverlayManager.ORB_LISTENING)
                            if (active && wantMic) scheduleListen(0L)
                            return
                        }
                        if (turnJob?.isActive == true && trySideMultitask(toHandle)) {
                            live.speechReplace("you", stripped); live.flushSpeech()
                            if (active && wantMic) scheduleListen(30L)
                            return
                        }
                        val mySeq = ++turnSeq
                        turnJob?.cancel()
                        if (instantOn() && active && wantMic) scheduleListen(0L)   // keep hearing while the command runs
                        turnJob = live.scope.launch {
                            try {
                                live.speechReplace("you", stripped)
                                live.flushSpeech()
                                handleVoiceUtterance(toHandle, mySeq, typed = false)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (t: Throwable) {
                                Log.e(LocalLive.TAG, "handleVoiceUtterance failed (final): ${t.message}", t)
                                app.overlay.updateLive("ERR: ${t.message?.take(80) ?: t.javaClass.simpleName}")
                                app.overlay.setLiveMode(OverlayManager.ORB_LISTENING)
                            } finally {
                                if (active && wantMic && !isListening && mySeq == turnSeq) scheduleListen(30L)
                            }
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        if (!active || !ready || partialHandled || live.standby) return
                        val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim().orEmpty()
                        if (text.isEmpty()) return
                        if (Build.VERSION.SDK_INT >= 33) continuous?.heard()
                        if (piped) { pipeProven = true; pipeFails = 0 }

                        if (micBlocked() || isSelfEcho(text, isFinal = false)) return
                        com.tarx.app.executor.SystemControl.torchHeard(app, "local", text)

                        val cleaned = rescueFastCommand(normalizeCmd(stripEchoPrefix(text, isFinal = false)))
                        if (cleaned.isEmpty()) return

                        if (!isSpeaking && (!app.latestPrefs.tarxFirst || TarxGate.strip(cleaned) != null)) {
                            SongPlay.prefetch(app, TarxGate.strip(cleaned) ?: cleaned)
                        }

                        val inBlackout = com.tarx.app.executor.BlackoutOverlay.black
                        val isStop = LocalLive.STOP.matches(cleaned)
                        val gatePassed = inBlackout || !app.latestPrefs.tarxFirst ||
                            TarxGate.strip(cleaned) != null ||
                            live.windowOpen()

                        if (isSpeaking && (isStop || TarxGate.strip(cleaned) != null)) {
                            Log.i(LocalLive.TAG, com.tarx.app.data.Redact.text("Barge-in cut: '$cleaned'"))
                            live.addEntry("info", com.tarx.app.data.Redact.text("Speech cut by: '$cleaned'"))   // so a reply that stops mid-sentence shows what cut it
                            mainHandler.removeCallbacks(ttsWatchdog)
                            lastSpokenText = currentSpeakingText
                            lastSpokenEndMs = System.currentTimeMillis()
                            runCatching { tts?.stop() }
                            isSpeaking = false
                            currentSpeakingText = ""
                        }

                        if (isStop) {
                            stopSong(cleaned)
                            partialHandled = true
                            turnSeq++
                            turnJob?.cancel()
                            live.speechReplace("you", cleaned)
                            app.overlay.updateLive("Stopped.")
                            app.overlay.setLiveMode(OverlayManager.ORB_LISTENING)
                            closeContinuous()
                            runCatching { recognizer?.cancel() }
                            isListening = false
                            scheduleListen(0L)
                            return
                        }

                        if (turnJob?.isActive != true) {
                            live.speechReplace("you", cleaned)
                        }

                        if (!gatePassed) return

                        val effective = if (app.latestPrefs.tarxFirst && !inBlackout) {
                            TarxGate.strip(cleaned)?.ifBlank { return } ?: cleaned
                        } else {
                            TarxGate.strip(cleaned)?.ifBlank { cleaned } ?: cleaned
                        }

                        // Instant mode: the stream runs every command the moment it is complete and the recogniser keeps listening.
                        if (instantOn()) { live.instant.partial(effective); return }

                        if (effective.endsWith(" and") || effective.endsWith(" then") || effective.contains(" and ") || effective.contains(" then ")) {
                            return
                        }

                        if (isPartialFastHit(effective) || TypeCommand.parse(effective)?.submit == true) {
                            partialHandled = true
                            val mySeq = ++turnSeq
                            turnJob?.cancel()
                            Log.i(LocalLive.TAG, com.tarx.app.data.Redact.text("Partial fast-path hit: $effective"))
                            runCatching { recognizer?.cancel() }
                            isListening = false
                            turnJob = live.scope.launch {
                                try {
                                    live.speechReplace("you", effective)
                                    live.flushSpeech()
                                    handleVoiceUtterance(effective, mySeq, typed = false)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (t: Throwable) {
                                    Log.e(LocalLive.TAG, "handleVoiceUtterance failed (partial): ${t.message}", t)
                                    app.overlay.updateLive("ERR: ${t.message?.take(80) ?: t.javaClass.simpleName}")
                                    app.overlay.setLiveMode(OverlayManager.ORB_LISTENING)
                                } finally {
                                    if (active && wantMic && !isListening && mySeq == turnSeq) scheduleListen(30L)
                                }
                            }
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
        }
        val intent = buildSttIntent(sttTier)
        piped = Build.VERSION.SDK_INT >= 33 && !noContinuous && continuous?.attach(intent) == true
        partialHandled = false
        mainHandler.removeCallbacks(sttWatchdog)
        mainHandler.postDelayed(sttWatchdog, 5500L)
        Log.i(LocalLive.TAG, "STT listening (tier=$sttTier)...")
        if (!piped) chime.hush()
        runCatching { recognizer?.startListening(intent) }.onFailure {
            mainHandler.removeCallbacks(sttWatchdog)
            isListening = false
            Log.w(LocalLive.TAG, "startListening failed: ${it.message}")
            scheduleListen(200L)
        }
    }
}

internal fun LocalLive.bestAlt(alts: List<String>): String {
    if (alts.size < 2) return alts.firstOrNull().orEmpty()
    val m = app.repo.matcherNow()
    val known = app.repo.appsNow()
    val acts = app.repo.actionsNow()
    fun isKnown(s: String): Boolean {
        val c = rescueFastCommand(normalizeCmd(s))
        if (c.isBlank()) return false
        return runCatching {
            InstantControls.find(app, c, known, actions = acts) != null ||
                (m != null && m.match(c) !is LocalIntent.None)
        }.getOrDefault(false)
    }
    return alts.firstOrNull { isKnown(it) } ?: alts.first()
}

internal fun LocalLive.isPartialFastHit(cleaned: String): Boolean {
    if (isFastClose(cleaned)) return true
    val apps = app.repo.appsNow()
    val acts = app.repo.actionsNow()
    val ins = runCatching { InstantControls.find(app, cleaned, apps, actions = acts) }.getOrNull()
    if (ins != null && (ins.waitMs == 0L || InstantControls.noWait(app))) {
        return when (ins) {
            is InstantControls.Hit.Open -> true
            is InstantControls.Hit.Action -> !ins.action.risky
            is InstantControls.Hit.Ctl -> {
                val words = cleaned.split(' ').size
                (words >= 2 || cleaned in LocalLive.SINGLE_WORD_FAST) &&
                    LocalControls.earlyDelayMs(cleaned, ins.control) != null
            }
        }
    }
    val m = app.repo.matcherNow()?.match(cleaned)
    if (m is LocalIntent.Control) {
        val words = cleaned.split(' ').size
        return (words >= 2 || cleaned in LocalLive.SINGLE_WORD_FAST) &&
            LocalControls.earlyDelayMs(cleaned, m) != null
    }
    return false
}

/** "stop" also stops the song, not only Tarx's own task and voice. */
internal fun LocalLive.stopSong(said: String) {
    if (said.lowercase().trim().trimEnd('.', '!') !in setOf("stop", "ruko", "band karo")) return
    SongPlay.halt()
    live.scope.launch { live.runLocalTool("system_action", kotlinx.serialization.json.buildJsonObject {
        put("key", kotlinx.serialization.json.JsonPrimitive("media")); put("value", kotlinx.serialization.json.JsonPrimitive("pause")) }) }
}
