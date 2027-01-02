package com.tarx.app.sound

import com.tarx.app.TarxApp
import org.json.JSONArray
import org.json.JSONObject
import org.tensorflow.lite.Interpreter
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/** TensorFlow Lite ten-word model: 1 s of 16 kHz audio, checked every 100 ms. */
object TfEngine {
    private val LABELS = listOf("_silence_", "_unknown_", "yes", "no", "up", "down", "left", "right", "on", "off", "stop", "go")
    private val DEFAULTS = mapOf("up" to "scrollup", "down" to "scrolldown", "left" to "back", "right" to "recents",
        "on" to "torchon", "off" to "torchoff", "stop" to "pause")   // "go" does nothing until the user picks an action

    @Volatile private var app: TarxApp? = null
    private val map = LinkedHashMap<String, String>()
    @Volatile var enabled = false; private set
    private var alone = true
    private var sensitivity = 0.6f
    @Volatile var ignoreNow = false
    @Volatile private var note = ""
    @Volatile private var last = ""
    private var thread: Thread? = null
    @Volatile private var generation = 0

    @Synchronized fun init(a: TarxApp) {
        if (app != null) return
        app = a
        LABELS.drop(2).forEach { map[it] = DEFAULTS[it].orEmpty() }
        runCatching {
            val o = JSONObject(File(a.filesDir, "tf_triggers.json").readText())
            enabled = o.optBoolean("on"); alone = o.optBoolean("alone", true); sensitivity = o.optDouble("sensitivity", 0.6).toFloat()
            val m = o.getJSONObject("map")
            map.keys.toList().forEach { map[it] = m.optString(it) }
            if (!o.optBoolean("goCleared") && map["go"] == "play") map["go"] = ""   // drop the old default once
        }
    }

    private fun save() {
        val a = app ?: return
        val m = JSONObject(); map.forEach { (k, v) -> m.put(k, v) }
        File(a.filesDir, "tf_triggers.json").writeText(JSONObject().put("on", enabled).put("alone", alone).put("sensitivity", sensitivity.toDouble()).put("goCleared", true).put("map", m).toString())
    }

    @Synchronized fun status(): JSONObject = JSONObject().put("on", enabled).put("alone", alone).put("sensitivity", sensitivity.toDouble())
        .put("note", note).put("last", last)
        .put("words", JSONArray().also { l -> map.forEach { (k, v) -> l.put(JSONObject().put("phrase", k).put("action", v)) } })

    @Synchronized fun command(q: Map<String, String>) {
        note = ""
        when (q["op"]) {
            "tfOn" -> enabled = q["value"] == "true"
            "tfAlone" -> alone = q["value"] == "true"
            "tfSens" -> sensitivity = q["value"]?.toFloatOrNull()?.coerceIn(0f, 1f) ?: sensitivity
            "map" -> q["name"]?.takeIf { it in map }?.let { map[it] = q["value"].orEmpty() }
            else -> return
        }
        save(); stop()
    }

    @Synchronized fun run(micOpen: Boolean) {
        if (!micOpen || !enabled) { stop(); return }
        if (thread?.isAlive == true) return
        val a = app ?: return
        val mine = ++generation
        val specs = HashMap(map); val onlyAlone = alone
        val threshold = 0.9f - 0.5f * sensitivity
        thread = Thread({ listen(a, mine, specs, onlyAlone, threshold) }, "tarx-tflite").apply { start() }
    }

    @Synchronized fun stop() { generation++; thread = null }

    private fun model(a: TarxApp): ByteBuffer {
        val bytes = a.assets.open("tfw/words.tflite").use { it.readBytes() }
        return ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).apply { put(bytes); rewind() }
    }

    private fun listen(a: TarxApp, mine: Int, specs: Map<String, String>, onlyAlone: Boolean, threshold: Float) {
        try {
            val runs = specs.mapValues { SoundActions.compile(a, it.value, "tflite") }
            Interpreter(model(a), Interpreter.Options().setNumThreads(2)).use { net ->
                val queue = AudioFeed.open()
                try {
                    val ring = FloatArray(16000)
                    val input = ByteBuffer.allocateDirect(16000 * 4).order(ByteOrder.nativeOrder())
                    val rateIn = intArrayOf(16000)
                    val out = Array(1) { FloatArray(LABELS.size) }
                    var prev: FloatArray? = null
                    var resampler: Resampler? = null
                    var rate = 0
                    // positions are counted in 16 kHz samples
                    var total = 0L; var since = 0; var blockedUntil = 0L
                    var quiet = 16000L; var onset = 0L
                    var frameSum = 0f; var frameN = 0
                    var pending: String? = null; var pendingOnset = 0L

                    fun fire(word: String) {
                        val run = runs[word] ?: return
                        if (ignoreNow) return
                        blockedUntil = total + 16000   // one word, one action
                        last = "Heard “$word”: " + if (runCatching { run() }.getOrDefault(false)) "done" else "failed"
                    }

                    while (mine == generation) {
                        val c = queue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                        if (c.rate != rate) { rate = c.rate; resampler = Resampler(rate) }
                        for (v in resampler!!.add(c.data)) {
                            ring[(total % 16000).toInt()] = v
                            total++; since++
                            frameSum += v * v
                            if (++frameN == 320) {   // 20 ms: is someone speaking?
                                if (sqrt(frameSum / 320) > 0.02f) { if (quiet >= 4000) onset = total - 320; quiet = 0 } else quiet += 320
                                frameSum = 0f; frameN = 0
                                val w = pending
                                if (w != null && quiet >= 4000) {   // a pause followed: was it a short utterance?
                                    if (total - quiet - pendingOnset <= 16000) fire(w)
                                    pending = null
                                }
                            }
                            if (since < 1600 || total < 16000) continue
                            since = 0
                            var peak = 0f
                            for (s in ring) if (s > peak) peak = s
                            if (peak < 0.02f) { prev = null; continue }
                            input.rewind()
                            val start = (total % 16000).toInt()
                            for (i in 0 until 16000) input.putFloat(ring[(start + i) % 16000])
                            input.rewind()
                            net.runForMultipleInputsOutputs(arrayOf<Any>(input, rateIn), mapOf<Int, Any>(0 to out))
                            val p = out[0].copyOf()
                            val before = prev; prev = p
                            var best = 2
                            var score = 0f
                            for (k in 2 until p.size) { val s = if (before == null) p[k] else (p[k] + before[k]) / 2; if (s > score) { score = s; best = k } }
                            if (score <= threshold || p[best] <= threshold || total < blockedUntil) continue
                            if (onlyAlone) { pending = LABELS[best]; pendingOnset = onset }
                            else fire(LABELS[best])
                        }
                    }
                } finally { AudioFeed.close(queue) }
            }
        } catch (e: Throwable) {
            note = "TensorFlow Lite failed: ${e.message}"
            enabled = false
        }
    }
}
