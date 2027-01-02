package com.tarx.app.assistant

import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/**
 * Gemini Live Duplex 1 speaks the Live Interactions protocol, not BidiGenerateContent.
 * This looks like a BidiGenerateContent socket to [LiveSession] and translates both ways.
 *
 * Limits of the model itself: no text turns after the session starts, so app notes wait and ride on the next
 * tool result; it sends no turnComplete or interrupted, so turn ends are worked out from quiet time.
 */
class DuplexSocket(
    private val http: OkHttpClient,
    private val key: String,
    private val listener: WebSocketListener,
    private val deep: Boolean = false,
    private val onNotice: (String) -> Unit = {},
) : WebSocket {
    companion object {
        const val MODEL = "gemini-live-duplex-1"
        /** Close code: the server never accepted the session, so another model should be tried. */
        const val REFUSED = 4001
        private const val COMPLETED = 4000
        private const val BASE = "https://generativelanguage.googleapis.com/v1beta/interactions"
        private const val LIVE = "wss://generativelanguage.googleapis.com/v1beta/interactions/live"
        private const val AFTER_REPLY_MS = 380L
        private const val NO_REPLY_MS = 2_000L
        const val ACTION_FIRST = "ACTION FIRST: when the user asks to tap, click, scroll, type, open, play or change anything, " +
            "call the tool immediately, before saying anything (tools in the MORE TOOLS list run through use_tool). " +
            "Words alone do nothing on the phone. Never say you are doing or have done something without a tool call. " +
            "After each result, make the next call until the task is finished, then confirm in a few words."
        /** 100 ms of 16 kHz 16-bit mono silence, base64. */
        private val SILENCE: String = java.util.Base64.getEncoder().encodeToString(ByteArray(3200))
    }

    private val req = Request.Builder().url(BASE).build()
    private val timer = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var socket: WebSocket? = null
    @Volatile private var closed = false
    @Volatile private var confirmed = false
    @Volatile private var interaction = ""
    @Volatile private var lastAudioSent = 0L
    private var turnEnd: ScheduledFuture<*>? = null
    // Tarx's words are released at the pace of its voice (all touched on the timer thread only).
    private val held = StringBuilder()
    private var heldAt = 0L
    private var playFrom = 0L
    private var audioMs = 0L
    private var shown = 0
    private var drip: ScheduledFuture<*>? = null
    private val sources = HashMap<String, String>()
    private val calls = HashSet<String>()
    private val notes = ArrayList<String>()
    private var reconnects = 0
    private val videoLock = Any()
    private var lastVideoSentAt = 0L
    private var pendingVideo: JsonObject? = null
    private var videoFlush: ScheduledFuture<*>? = null
    private val VIDEO_MIN_GAP_MS = 1_050L

    init {
        timer.execute {
            if (!closed) listener.onOpen(this, Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(101).message("").build())
        }
    }

    override fun request(): Request = req
    override fun queueSize(): Long = socket?.queueSize() ?: 0L

    override fun send(text: String): Boolean {
        if (closed) return false
        // Audio is the hot path (50 a second): pass it through without parsing.
        if (text.startsWith("{\"realtimeInput\":{\"audio\"")) {
            val data = text.substringAfter("\"data\":\"").substringBefore('"')
            lastAudioSent = System.currentTimeMillis()
            return socket?.send("{\"event_type\":\"input.audio.append\",\"data\":\"$data\"}") ?: false
        }
        val o = runCatching { Json.parseToJsonElement(text) as JsonObject }.getOrNull() ?: return false
        (o["setup"] as? JsonObject)?.let { setup -> timer.execute { create(setup, true) }; return true }
        (o["realtimeInput"] as? JsonObject)?.let { input ->
            (input["video"] as? JsonObject)?.let { v ->
                val payload = buildJsonObject {
                    put("event_type", "input.video.append")
                    put("data", v.str("data")); put("mime_type", v.str("mimeType"))
                }
                return enqueueVideo(payload)
            }
            val note = input.str("text")
            if (note.isNotEmpty()) synchronized(notes) { notes.add(note.take(2000)); while (notes.size > 3) notes.removeAt(0) }
            return true
        }
        ((o["toolResponse"] as? JsonObject)?.get("functionResponses") as? JsonArray)?.forEachIndexed { i, r ->
            val f = r as? JsonObject ?: return@forEachIndexed
            val response = f["response"] as? JsonObject ?: JsonObject(emptyMap())
            val waiting = if (i != 0) "" else synchronized(notes) { notes.joinToString("\n").also { notes.clear() } }
            event(buildJsonObject {
                put("event_type", "function_result")
                put("call_id", f.str("id")); put("name", f.str("name"))
                put("is_error", (response["ok"] as? JsonPrimitive)?.booleanOrNull == false)
                put("result", if (waiting.isEmpty()) response else JsonObject(response + ("app_notes" to JsonPrimitive(waiting))))
            })
        }
        return true
    }

    override fun send(bytes: ByteString): Boolean = send(bytes.utf8())

    override fun close(code: Int, reason: String?): Boolean {
        if (closed) return false
        closed = true
        synchronized(videoLock) { videoFlush?.cancel(false); pendingVideo = null }
        socket?.let { s ->
            s.send("{\"event_type\":\"interaction.complete\"}")
            s.close(code, reason)
        }
        timer.shutdown()
        return true
    }

    override fun cancel() { closed = true; synchronized(videoLock) { videoFlush?.cancel(false); pendingVideo = null }; socket?.cancel(); timer.shutdown() }

    private fun event(o: JsonObject): Boolean = socket?.send(o.toString()) ?: false

    private fun enqueueVideo(payload: JsonObject): Boolean {
        synchronized(videoLock) {
            val now = System.currentTimeMillis()
            val wait = VIDEO_MIN_GAP_MS - (now - lastVideoSentAt)
            if (wait <= 0L) {
                videoFlush?.cancel(false)
                pendingVideo = null
                lastVideoSentAt = now
                return event(payload)
            }
            // Coalesce: keep only the newest frame and send it the instant the 1 FPS window opens.
            pendingVideo = payload
            if (videoFlush?.isDone != false && !closed) {
                videoFlush = timer.schedule({
                    val toSend = synchronized(videoLock) {
                        val p = pendingVideo
                        if (p != null) {
                            pendingVideo = null
                            lastVideoSentAt = System.currentTimeMillis()
                        }
                        p
                    }
                    if (toSend != null && !closed) event(toSend)
                }, wait, TimeUnit.MILLISECONDS)
            }
            return true
        }
    }

    private fun JsonObject.str(name: String): String = (this[name] as? JsonPrimitive)?.contentOrNull.orEmpty()

    // ---------- session ----------

    private fun create(setup: JsonObject, withVoice: Boolean, withSearch: Boolean = true) {
        if (closed) return
        try {
            val system = (((setup["systemInstruction"] as? JsonObject)?.get("parts") as? JsonArray)?.firstOrNull() as? JsonObject)?.str("text").orEmpty()
            val voice = (((setup["generationConfig"] as? JsonObject)?.get("speechConfig") as? JsonObject)
                ?.get("voiceConfig") as? JsonObject)?.get("prebuiltVoiceConfig")?.let { (it as? JsonObject)?.str("voiceName") }.orEmpty()
            val declarations = ((setup["tools"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("functionDeclarations") as? JsonArray
            val body = buildJsonObject {
                put("model", MODEL)
                put("store", false)
                put("system_instruction", "$system\n\nModel backchannel frequency: LOW.\n\nModel interruption frequency: LOW.")
                putJsonArray("tools") {
                    if (withSearch) addJsonObject { put("type", "google_search") }   // answers facts without opening a browser
                    declarations?.forEach { d ->
                        val f = d as? JsonObject ?: return@forEach
                        addJsonObject {
                            put("type", "function"); put("name", f.str("name")); put("description", f.str("description"))
                            f["parameters"]?.let { put("parameters", lowerTypes(it)) }
                        }
                    }
                }
                putJsonObject("generation_config") {
                    put("thinking_level", if (deep) "high" else "low")   // low is the lowest this model accepts
                    if (withVoice && voice.isNotEmpty()) putJsonObject("speech_config") { put("voice", voice) }
                    putJsonObject("audio_config") { put("input_stream", "audio/pcm;rate=16000") }
                }
            }
            val request = Request.Builder().url(BASE).header("x-goog-api-key", key)
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            val (code, reply) = http.newCall(request).execute().use { it.code to it.body?.string().orEmpty() }
            if (code !in 200..299) {
                if (code == 400 && withSearch && reply.contains("search", ignoreCase = true)) create(setup, withVoice, false)
                else if (code == 400 && withVoice && reply.contains("voice", ignoreCase = true)) {
                    onNotice("Duplex 1 refused the voice $voice, so its default voice is used. ${reply.take(120)}")
                    create(setup, false, withSearch)
                }
                else fail(REFUSED, "HTTP $code ${reply.take(160)}")
                return
            }
            interaction = (Json.parseToJsonElement(reply) as JsonObject).str("id")
            if (interaction.isEmpty()) fail(REFUSED, "no interaction id") else open(true)
        } catch (e: Exception) {
            fail(REFUSED, e.javaClass.simpleName + " " + e.message.orEmpty())
        }
    }

    private fun open(first: Boolean) {
        if (closed) return
        val request = Request.Builder().url(LIVE).header("x-goog-api-key", key).build()
        http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (closed) { webSocket.close(1000, null); return }
                webSocket.send(buildJsonObject { put("event_type", "interaction.connect"); put("id", interaction) }.toString())
                socket = webSocket
                lastAudioSent = System.currentTimeMillis()
                if (first) { emit("{\"setupComplete\":{}}"); keepAlive() }   // no wait for a reply: speech starts flowing at once
            }
            override fun onMessage(webSocket: WebSocket, text: String) { if (!closed) timer.execute { receive(text) } }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) { if (!closed) timer.execute { receive(bytes.utf8()) } }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (webSocket === socket) fail(if (confirmed) code else REFUSED, reason)
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (webSocket === socket || socket == null) fail(if (confirmed) COMPLETED else REFUSED, t.message.orEmpty())
            }
        })
    }

    /** The model stalls if input stops, so silence fills every gap (mic held, gated or off). */
    private fun keepAlive() {
        if (closed) return
        timer.scheduleAtFixedRate({
            if (System.currentTimeMillis() - lastAudioSent >= 200L) socket?.send("{\"event_type\":\"input.audio.append\",\"data\":\"$SILENCE\"}")
        }, 100L, 100L, TimeUnit.MILLISECONDS)
    }

    private fun fail(code: Int, reason: String) {
        if (closed) return
        closed = true
        socket?.cancel()
        listener.onClosed(this, code, reason)
        timer.shutdown()
    }

    private fun emit(message: String) { if (!closed) listener.onMessage(this, message) }

    // ---------- server events ----------

    private fun receive(raw: String) {
        if (closed) return
        val o = runCatching { Json.parseToJsonElement(raw) as JsonObject }.getOrNull() ?: return
        (o["events"] as? JsonArray)?.let { list -> list.forEach { (it as? JsonObject)?.let(::handle) }; return }
        handle(o)
    }

    private fun handle(o: JsonObject) {
        when (o.str("event_type")) {
            "interaction.connected", "interaction.created" -> confirmed = true
            "output.audio.append" -> {
                confirmed = true
                val now = System.currentTimeMillis()
                if (now > playFrom + audioMs) { playFrom = now + 120L; audioMs = 0L; shown = 0 }
                audioMs += o.str("data").length * 3L / 4L / 48L   // 24 kHz 16-bit mono
                content { putJsonObject("modelTurn") { putJsonArray("parts") { addJsonObject { putJsonObject("inlineData") { put("data", o.str("data")) } } } } }
                endTurnIn(AFTER_REPLY_MS)
            }
            "output.transcript.start" -> {
                confirmed = true
                sources[o.str("transcript_id")] = o.str("source")
                if (o.str("source") == "user" && turnEnd?.isDone == false) endTurnNow()   // the next turn has begun
            }
            "output.transcript.delta" -> {
                if (o.str("transcription_type") == "interim") return
                val text = o.str("text")
                if (text.isEmpty()) return
                val user = sources[o.str("transcript_id")] == "user"
                if (user) content { putJsonObject("inputTranscription") { put("text", text) } }
                else hold(text)
                endTurnIn(if (user) NO_REPLY_MS else AFTER_REPLY_MS)
            }
            "output.transcript.stop" -> sources.remove(o.str("transcript_id"))
            "output.interrupted" -> { held.setLength(0); audioMs = 0L; content { put("interrupted", true) } }
            "function_call" -> {
                confirmed = true
                val id = o.str("call_id")
                if (!calls.add(id)) return
                turnEnd?.cancel(false)
                release(held.length)
                emit(buildJsonObject {
                    putJsonObject("toolCall") {
                        putJsonArray("functionCalls") {
                            addJsonObject { put("id", id); put("name", o.str("name")); put("args", o["arguments"] as? JsonObject ?: JsonObject(emptyMap())) }
                        }
                    }
                }.toString())
            }
            "interaction.requires_reconnection" -> {
                if (++reconnects > 5) { fail(COMPLETED, "too many reconnects"); return }
                val old = socket; socket = null; old?.close(1000, null)
                open(false)
            }
            "interaction.completed" -> fail(COMPLETED, "completed by server")
            "error" -> {
                val e = o["error"] as? JsonObject
                val why = (e?.str("code").orEmpty() + " " + e?.str("message").orEmpty()).trim()
                android.util.Log.w("Tarx", "duplex error: " + why.take(200))
                if (!confirmed) fail(REFUSED, why.take(160))
                else onNotice("Duplex 1 error: " + why.take(160))
            }
        }
    }

    private inline fun content(crossinline body: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) =
        emit(buildJsonObject { putJsonObject("serverContent") { body() } }.toString())

    private fun endTurnIn(ms: Long) {
        turnEnd?.cancel(false)
        val speaking = playFrom + audioMs - System.currentTimeMillis()   // the turn is not over while the voice still plays
        if (!closed) turnEnd = timer.schedule({ release(held.length); content { put("turnComplete", true) } }, maxOf(ms, speaking + 200L), TimeUnit.MILLISECONDS)
    }

    private fun endTurnNow() {
        turnEnd?.cancel(false)
        release(held.length)
        content { put("turnComplete", true) }
    }

    private fun hold(text: String) {
        if (held.isEmpty()) heldAt = System.currentTimeMillis()
        held.append(text)
        if (!closed && drip?.isDone != false) drip = timer.scheduleAtFixedRate({ pace() }, 0L, 80L, TimeUnit.MILLISECONDS)
    }

    private fun pace() {
        if (held.isEmpty()) { drip?.cancel(false); return }
        val now = System.currentTimeMillis()
        val end = playFrom + audioMs
        if (audioMs == 0L || end <= heldAt) {   // the voice for these words has not arrived yet
            if (now - heldAt > 1_500L) release(held.length)
        } else if (now >= end) release(held.length)
        else {
            val due = ((now - playFrom) / 65L).toInt() - shown   // about 15 characters a second
            if (due > 0) release(held.lastIndexOf(" ", minOf(due, held.length) - 1) + 1)
        }
    }

    private fun release(n: Int) {
        if (n <= 0 || held.isEmpty()) return
        val part = held.substring(0, n)
        held.delete(0, n); shown += n
        content { putJsonObject("outputTranscription") { put("text", part) } }
    }

    /** Gemini declarations say "OBJECT"/"STRING"; this API wants plain JSON Schema. */
    private fun lowerTypes(e: JsonElement): JsonElement = when (e) {
        is JsonObject -> JsonObject(e.mapValues { (k, v) ->
            if (k == "type" && v is JsonPrimitive && v.isString) JsonPrimitive(v.content.lowercase()) else lowerTypes(v)
        })
        is JsonArray -> JsonArray(e.map { lowerTypes(it) })
        else -> e
    }
}
