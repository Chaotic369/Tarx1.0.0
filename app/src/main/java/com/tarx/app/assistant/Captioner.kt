package com.tarx.app.assistant

import android.util.Base64
import okhttp3.*
import okio.ByteString
import org.json.JSONObject

/** A second, text-only Live session that shows the user's words while they are still speaking. Commands stay with the main session. */
class Captioner(private val http: OkHttpClient, private val key: String, private val done: (String) -> Unit = {}, private val show: (String) -> Unit) {
    private val models = listOf("models/gemini-transcribe-live-1", "models/gemini-3.5-transcribe-live")
    @Volatile private var modelIdx = 0
    @Volatile private var ws: WebSocket? = null
    @Volatile private var ready = false
    @Volatile private var retryAt = 0L
    private val early = java.util.concurrent.ConcurrentLinkedQueue<String>()
    @Volatile var lastTextMs = 0L
        private set

    /** True while captions are really arriving; otherwise the main session's transcript is shown. */
    fun live() = System.currentTimeMillis() - lastTextMs < 3000L

    private val silence = SilenceEnd()
    /** Called the moment the speaker goes quiet, with the words heard so far (the server's final text comes later). */
    var onQuiet: ((String) -> Unit)? = null
    @Volatile private var heard = ""

    // Coalesce 20 ms mic frames into 80 ms chunks (4 frames) so the transcribe socket never hits the ~100-chunk stall.
    private val batchLock = Any()
    private val pcmBuf = java.io.ByteArrayOutputStream(2560)
    private var pcmFrames = 0
    @Volatile private var waitingSince = 0L
    @Volatile private var chunksSent = 0

    /** Every mic frame, sent or not: when the speaker stops, flush buffered audio and finish the text now instead of waiting. */
    fun hear(pcm: ByteArray, n: Int) {
        if (!silence.frame(pcm, n)) return
        flushPending()
        if (ready) ws?.send("""{"realtimeInput":{"audioStreamEnd":true}}""")
        val words = heard
        if (words.isNotEmpty() && System.currentTimeMillis() - lastTextMs < 1_500L) onQuiet?.invoke(words)
    }

    /** Sends one mic frame (coalesced to 80 ms chunks); reconnects automatically on disconnect or silent transcript stall. */
    fun send(b64: String) {
        val now = System.currentTimeMillis()
        // Detect silent stall: socket stays open after ~100 chunks or audioStreamEnd, but stops returning transcripts.
        if (ready && waitingSince > 0L && now - waitingSince > 4_500L && now - lastTextMs > 4_500L) {
            val stale = ws
            if (stale != null) {
                ws = null; ready = false; waitingSince = 0L; chunksSent = 0; retryAt = 0L
                runCatching { stale.close(1000, "stall") }
            }
        }
        val raw = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull()
        val toQueue: String? = if (raw != null && raw.isNotEmpty()) {
            synchronized(batchLock) {
                pcmBuf.write(raw)
                pcmFrames++
                if (pcmFrames >= 4) {
                    val out = Base64.encodeToString(pcmBuf.toByteArray(), Base64.NO_WRAP)
                    pcmBuf.reset(); pcmFrames = 0
                    out
                } else null
            }
        } else b64
        if (toQueue != null) {
            // Keep up to ~5 s of speech (64 x 80 ms chunks) while connecting, so the first words are not lost.
            early.add(toQueue); while (early.size > 64) early.poll()
        }
        if (ws == null) { if (now >= retryAt) open(); return }
        if (ready) drain()
    }

    private fun flushPending() {
        val tail = synchronized(batchLock) {
            if (pcmFrames == 0) null else {
                val out = Base64.encodeToString(pcmBuf.toByteArray(), Base64.NO_WRAP)
                pcmBuf.reset(); pcmFrames = 0
                out
            }
        }
        if (tail != null) {
            early.add(tail); while (early.size > 64) early.poll()
        }
        if (ready) drain()
    }

    private fun drain() {
        while (true) {
            val f = early.poll() ?: break
            frame(f)
        }
    }

    private fun frame(b64: String) {
        if (waitingSince == 0L) waitingSince = System.currentTimeMillis()
        chunksSent++
        ws?.send("""{"realtimeInput":{"audio":{"data":"$b64","mimeType":"audio/pcm;rate=16000"}}}""")
    }

    private fun open() {
        val chosen = models[modelIdx.coerceIn(0, models.lastIndex)]
        val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$key"
        ws = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send("""{"setup":{"model":"$chosen","generationConfig":{"responseModalities":["TEXT"]},"inputAudioTranscription":{}}}""")
            }
            override fun onMessage(webSocket: WebSocket, text: String) = handle(webSocket, text)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handle(webSocket, bytes.utf8())
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); drop(webSocket, failedBeforeReady = !ready) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = drop(webSocket, failedBeforeReady = !ready)
        })
    }

    private fun handle(from: WebSocket, raw: String) {
        if (from !== ws) return
        val o = runCatching { JSONObject(raw) }.getOrNull() ?: return
        if (o.has("setupComplete")) { ready = true; waitingSince = 0L; chunksSent = 0; drain(); return }
        val sc = o.optJSONObject("serverContent") ?: return
        for (field in listOf("interimInputTranscription", "inputTranscription")) {
            val t = sc.optJSONObject(field)?.optString("text").orEmpty().trim()
            if (t.isEmpty()) continue
            lastTextMs = System.currentTimeMillis(); waitingSince = 0L; show(t)
            if (field == "inputTranscription") { heard = ""; silence.setQuietMs(DynamicEndpoint.COMMAND_QUIET_MS); done(t) } else { heard = t; silence.setQuietMs(DynamicEndpoint.quietMs(t)) }
        }
    }

    private fun drop(from: WebSocket, failedBeforeReady: Boolean) {
        if (from !== ws) return
        if (failedBeforeReady && modelIdx + 1 < models.size) {
            modelIdx++
            retryAt = 0L   // immediately retry with fallback model
        } else {
            retryAt = System.currentTimeMillis() + 1500L
        }
        ws = null; ready = false; waitingSince = 0L; chunksSent = 0
    }

    fun close() {
        synchronized(batchLock) { pcmBuf.reset(); pcmFrames = 0 }
        early.clear()
        val s = ws; ws = null; ready = false; waitingSince = 0L; chunksSent = 0
        s?.close(1000, null)
    }
}
