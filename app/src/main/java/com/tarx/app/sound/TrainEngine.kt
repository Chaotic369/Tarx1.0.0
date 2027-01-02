package com.tarx.app.sound

import com.tarx.app.TarxApp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.*

/** Words trained from the user's own voice: recordings are matched with DTW, fully offline. */
object TrainEngine {
    private const val SAMPLES = 7
    private const val MAX = Int.MAX_VALUE   // no cap on recordings
    @Volatile private var fired = false
    private class Word(val name: String, var action: String, val takes: List<Array<FloatArray>>, val limit: Float)

    private var app: TarxApp? = null
    private val words = mutableListOf<Word>()
    private val takes = mutableListOf<Array<FloatArray>>()
    @Volatile private var training: String? = null
    @Volatile private var testing = false
    @Volatile private var sensitivity = 0.5f
    @Volatile private var note = ""
    @Volatile var ignoreNow = false
    private var thread: Thread? = null
    @Volatile private var generation = 0

    val wanted get() = training != null || words.isNotEmpty()

    @Synchronized fun init(a: TarxApp) {
        if (app != null) return
        app = a
        runCatching {
            val o = JSONObject(File(a.filesDir, "train_words.json").readText())
            sensitivity = o.optDouble("sens", 0.5).toFloat()
            val l = o.getJSONArray("words")
            for (i in 0 until l.length()) l.getJSONObject(i).let { w ->
                val t = w.getJSONArray("takes")
                words.add(Word(w.getString("name"), w.optString("action"), List(t.length()) { n ->
                    val f = t.getJSONArray(n)
                    Array(f.length()) { r -> f.getJSONArray(r).let { row -> FloatArray(row.length()) { row.getDouble(it).toFloat() } } }
                }, w.getDouble("limit").toFloat()))
            }
        }
    }

    private fun save() {
        val a = app ?: return
        val l = JSONArray(words.map { w -> JSONObject().put("name", w.name).put("action", w.action).put("limit", w.limit.toDouble())
            .put("takes", JSONArray(w.takes.map { t -> JSONArray(t.map { row -> JSONArray(row.map { it.toDouble() }) }) })) })
        File(a.filesDir, "train_words.json").writeText(JSONObject().put("sens", sensitivity.toDouble()).put("words", l).toString())
    }

    @Synchronized fun status(): JSONObject = JSONObject().put("training", training ?: "").put("count", takes.size).put("need", SAMPLES).put("max", MAX)
        .put("testing", testing).put("note", note).put("sensitivity", sensitivity.toDouble())
        .put("words", JSONArray(words.map { JSONObject().put("name", it.name).put("action", it.action) }))

    @Synchronized fun command(q: Map<String, String>) {
        val name = q["name"].orEmpty().trim().lowercase().take(30)
        when (q["op"]) {
            "trainStart" -> if (name.isNotEmpty()) { takes.clear(); training = name; note = "" }
            "trainMore" -> words.firstOrNull { it.name == name }?.let { takes.clear(); takes.addAll(it.takes.take(MAX - 1)); training = name; note = "" }
            "trainDone" -> training?.let { if (takes.size >= SAMPLES) finish(it) }
            "trainCancel" -> { training = null; takes.clear() }
            "trainDel" -> words.removeAll { it.name == name }
            "trainTest" -> { testing = !testing; note = if (testing) "Test: bolein, action nahi chalega." else "" }
            "trainSens" -> sensitivity = q["value"]?.toFloatOrNull()?.coerceIn(0f, 1f) ?: sensitivity
            "trainRun" -> words.firstOrNull { it.name == name }?.let { w -> app?.let { a -> note = result(w, runCatching { SoundActions.compile(a, w.action, "train")?.invoke() == true }.getOrDefault(false)) } }
            "map" -> words.firstOrNull { it.name == name }?.action = q["value"].orEmpty()
        }
        save()
        stop()   // restarts on the next tick with fresh words
    }

    private fun result(w: Word, ok: Boolean) = "${w.name}: " + if (ok) "action chala" else "action nahi chala"

    @Synchronized fun run(micOpen: Boolean) {
        if (!micOpen || !wanted) { stop(); return }
        if (thread?.isAlive == true) return
        val mine = ++generation
        thread = Thread({ listen(mine) }, "tarx-train").apply { start() }
    }

    @Synchronized fun stop() { generation++; thread = null }

    private fun listen(mine: Int) {
        try {
            val queue = AudioFeed.open()
            try {
                var resampler: Resampler? = null; var rate = 0
                val frame = FloatArray(320); var n = 0
                val speech = ArrayList<FloatArray>(); val pre = ArrayDeque<FloatArray>(); var quiet = 0
                while (mine == generation) {
                    val c = queue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                    if (c.rate != rate) { rate = c.rate; resampler = Resampler(rate) }
                    for (v in resampler!!.add(c.data)) {
                        frame[n++] = v
                        if (n < 320) continue
                        n = 0
                        val loud = sqrt(frame.fold(0f) { s, x -> s + x * x } / 320) > 0.02f
                        if (speech.isEmpty()) {
                            pre.addLast(frame.copyOf()); if (pre.size > 5) pre.removeFirst()
                            if (loud) { speech.addAll(pre); pre.clear(); quiet = 0 }
                        } else {
                            speech.add(frame.copyOf()); quiet = if (loud) 0 else quiet + 1
                            val voiced = speech.size - quiet
                            // Like TFLite: look every 0.1 s while the word is still being said.
                            if (!fired && training == null && voiced in 15..75 && speech.size % 5 == 0) fired = heard(features(speech.subList(0, voiced)), true)
                            if (quiet >= 10 || speech.size > 100) {   // 0.2 s pause, or too long for a word
                                if (!fired && quiet >= 10 && voiced in 10..75) heard(features(speech.subList(0, voiced + 3)), false)
                                speech.clear(); fired = false
                            }
                        }
                    }
                }
            } finally { AudioFeed.close(queue) }
        } catch (e: Throwable) { note = "Listening failed: ${e.message}" }
    }

    /** 14 band energies per 20 ms, with loudness and mic colour removed. */
    private fun features(frames: List<FloatArray>): Array<FloatArray> {
        val out = Array(frames.size) { i ->
            val e = FloatArray(14) { b ->
                val f = 200.0 * 19.0.pow(b / 13.0)
                var energy = 0f
                for (k in -1..1) {   // three probes widen each band
                    val coef = (2 * cos(2 * PI * f * (1 + k * 0.06) / 16000)).toFloat()
                    var a = 0f; var p = 0f
                    for (j in 0 until 320) { val s = frames[i][j] * (0.54f - 0.46f * cos(2 * PI * j / 319).toFloat()) + coef * a - p; p = a; a = s }
                    energy += a * a + p * p - coef * a * p
                }
                ln(energy + 1e-6f)
            }
            val mean = e.average().toFloat()
            FloatArray(14) { e[it] - mean }
        }
        val avg = FloatArray(14) { b -> out.map { it[b] }.average().toFloat() }
        out.forEach { row -> for (b in 0 until 14) row[b] -= avg[b] }
        return out
    }

    private fun distance(a: Array<FloatArray>, b: Array<FloatArray>): Float {
        if (a.size > b.size * 1.6f || b.size > a.size * 1.6f) return Float.MAX_VALUE
        var prev = FloatArray(b.size + 1) { Float.MAX_VALUE }.also { it[0] = 0f }
        for (x in a) {
            val row = FloatArray(b.size + 1) { Float.MAX_VALUE }
            for (j in 1..b.size) {
                var d = 0f
                for (k in 0 until 14) { val t = x[k] - b[j - 1][k]; d += t * t }
                row[j] = sqrt(d) + minOf(prev[j], prev[j - 1], row[j - 1])
            }
            prev = row
        }
        return prev[b.size] / (a.size + b.size)
    }

    private fun finish(name: String) {
        // How far each take is from its closest others decides the pass mark.
        val own = takes.map { t -> takes.filter { it !== t }.map { distance(t, it) }.sorted().take(2).average().toFloat() }.sorted()
        val limit = own[(own.size - 1) * 85 / 100]
        training = null
        if (limit > 1e6f) note = "Recordings alag-alag thi. Dobara train karein."
        else {
            val action = words.firstOrNull { it.name == name }?.action.orEmpty()
            words.removeAll { it.name == name }
            words.add(Word(name, action, takes.toList(), limit)); save()
            note = "$name train ho gaya (${takes.size} baar)."
        }
        takes.clear()
    }

    /** True when a word matched. An early look (mid-word) has to match more closely. */
    @Synchronized private fun heard(x: Array<FloatArray>, early: Boolean): Boolean {
        val name = training
        if (name != null) {
            takes.add(x)
            if (takes.size >= MAX) finish(name)
            return false
        }
        if (ignoreNow) return false
        val best = words.map { w -> w to (w.takes.map { distance(x, it) }.sorted().take(2).average().toFloat() / w.limit) }.minByOrNull { it.second } ?: return false
        val pass = (0.9f + 0.4f * sensitivity) * if (early) 0.85f else 1f
        val score = "%.2f".format(best.second)
        if (best.second > pass) { if (testing && !early) note = "Match nahi (${best.first.name} $score)"; return false }
        if (testing) { note = "Suna: ${best.first.name} ($score)"; return true }
        val a = app ?: return false
        note = result(best.first, runCatching { SoundActions.compile(a, best.first.action, "train")?.invoke() == true }.getOrDefault(false))
        return true
    }
}
