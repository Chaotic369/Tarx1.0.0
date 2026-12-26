package com.tarx.app.sound

import android.media.AudioManager
import android.os.Handler
import android.os.HandlerThread
import com.tarx.app.TarxApp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Sound triggers: settings, teaching, and the hot table that a heard sound fires from. */
object SoundEngine {
    private const val SAMPLES = 5
    private const val DOUBLE_MS = 450L
    private const val REFIRE_MS = 140L

    private class Entry(val template: SoundMatch.Template, val once: (() -> Boolean)?, val twice: (() -> Boolean)?)
    private class Saved(val name: String, var single: String, var double: String, val samples: List<FloatArray>)

    @Volatile private var app: TarxApp? = null
    @Volatile private var hot: Map<String, Entry> = emptyMap()
    @Volatile private var templates: Array<SoundMatch.Template> = emptyArray()
    private val sounds = ArrayList<Saved>()
    @Volatile var enabled = false; private set
    private var sensitivity = 0.5f
    private var loose = 0.5f
    private var ignoreMedia = false

    @Volatile var running = false; private set
    /** True while the foreground service is up: only then is the mic opened. */
    @Volatile var serviceUp = false
    @Volatile private var mediaPlaying = false
    @Volatile private var teaching: String? = null
    private val taught = ArrayList<FloatArray>()
    @Volatile private var note = ""
    @Volatile private var last = ""

    private val timer: Handler by lazy { Handler(HandlerThread("tarx-sound").apply { start() }.looper) }
    private var waiting: String? = null
    private var waitingRun: Runnable? = null
    private var lastFire = 0L

    fun init(a: TarxApp) {
        if (app != null) return
        synchronized(this) {
            if (app != null) return
            app = a
            SoundActions.prepare(a)
            WordEngine.init(a)
            TfEngine.init(a)
            TrainEngine.init(a)
            runCatching { load(JSONObject(file(a).readText())) }
            rebuild()
        }
    }

    private fun file(a: TarxApp) = File(a.filesDir, "sound_triggers.json")

    private fun load(o: JSONObject) {
        enabled = o.optBoolean("on"); ignoreMedia = o.optBoolean("ignoreMedia")
        sensitivity = o.optDouble("sensitivity", 0.5).toFloat(); loose = o.optDouble("loose", 0.5).toFloat()
        val list = o.optJSONArray("sounds") ?: return
        sounds.clear()
        for (i in 0 until list.length()) {
            val s = list.getJSONObject(i)
            val rows = s.getJSONArray("samples")
            val samples = (0 until rows.length()).map { r -> val row = rows.getJSONArray(r); FloatArray(row.length()) { row.getDouble(it).toFloat() } }
            sounds.add(Saved(s.getString("name"), s.optString("single"), s.optString("double"), samples))
        }
    }

    private fun save() {
        val a = app ?: return
        val o = JSONObject().put("on", enabled).put("ignoreMedia", ignoreMedia).put("sensitivity", sensitivity.toDouble()).put("loose", loose.toDouble())
        val list = JSONArray()
        sounds.forEach { s ->
            val rows = JSONArray()
            s.samples.forEach { row -> rows.put(JSONArray().also { j -> row.forEach { j.put(it.toDouble()) } }) }
            list.put(JSONObject().put("name", s.name).put("single", s.single).put("double", s.double).put("samples", rows))
        }
        o.put("sounds", list)
        val tmp = File(a.filesDir, "sound_triggers.tmp")
        tmp.writeText(o.toString()); tmp.renameTo(file(a))
    }

    /** Everything a heard sound needs, built ahead of time. */
    private fun rebuild() {
        val a = app ?: return
        hot = sounds.associate { s ->
            s.name to Entry(SoundMatch.Template(s.name, s.samples, SoundMatch.limit(s.samples, loose)),
                SoundActions.compile(a, s.single), SoundActions.compile(a, s.double))
        }
        templates = hot.values.map { it.template }.toTypedArray()
    }

    // ---- microphone ----
    // Negative tells the detector to re-arm faster (about 16 hits a second) for flash actions.
    private fun ratio() = (9f - 6f * sensitivity) * if (sounds.any { it.single.startsWith("torch") }) -1f else 1f

    /** Opens or closes the mic to match what is wanted right now. Called by the service every 200 ms. */
    @Synchronized fun sync() {
        val a = app ?: return
        val wanted = serviceUp && (enabled || teaching != null || WordEngine.wanted || TfEngine.enabled || TrainEngine.wanted) && !a.live.active.value && !a.controller.state.value.listening
        mediaPlaying = a.getSystemService(AudioManager::class.java).isMusicActive
        if (wanted && !running) {
            running = SoundNative.loaded && SoundNative.start(ratio())
            if (!running) note = "Could not open the microphone."
        } else if (!wanted && running) release()
        WordEngine.ignoreNow = ignoreMedia && mediaPlaying
        WordEngine.run(running)
        TfEngine.ignoreNow = WordEngine.ignoreNow
        TfEngine.run(running)
        TrainEngine.ignoreNow = WordEngine.ignoreNow
        TrainEngine.run(running)
    }

    @Synchronized fun release() {
        WordEngine.stop()
        TfEngine.stop()
        TrainEngine.stop()
        if (running) { SoundNative.stop(); running = false }
    }

    // ---- a sound arrived (native worker thread) ----
    fun heard(f: FloatArray, level: Float, onsetNanos: Long) {
        val teach = teaching
        if (teach != null) { learn(teach, f); return }
        if (!enabled || (ignoreMedia && mediaPlaying)) return
        val hit = SoundMatch.best(f, templates) ?: run { last = "Heard a sound that matches nothing"; return }
        val e = hot[hit.name] ?: return
        synchronized(timer) {
            if (waiting == hit.name) {                       // the second of a pair
                waitingRun?.let { timer.removeCallbacks(it) }; waiting = null
                fire(hit.name + " ×2", e.twice, onsetNanos)
            } else if (e.twice != null) {                    // only a sound with a double mapping ever waits
                waiting = hit.name
                waitingRun = Runnable { synchronized(timer) { waiting = null }; fire(hit.name, e.once, onsetNanos) }
                    .also { timer.postDelayed(it, DOUBLE_MS) }
            } else fire(hit.name, e.once, onsetNanos)        // straight from this thread: no queue
        }
    }

    private fun fire(label: String, run: (() -> Boolean)?, onsetNanos: Long) {
        if (run == null) { last = "$label: nothing mapped"; return }
        val now = System.currentTimeMillis()
        if (now - lastFire < REFIRE_MS) return
        lastFire = now
        val ms = (System.nanoTime() - onsetNanos) / 1_000_000
        val ok = runCatching { run() }.getOrDefault(false)
        last = "$label: ${if (ok) "done" else "failed"}, sent $ms ms after the app got the sound"
    }

    // ---- teaching ----
    @Synchronized private fun learn(name: String, f: FloatArray) {
        if (teaching != name) return
        taught.add(f)
        if (taught.size < SAMPLES) return
        val new = taught.toList()
        val lim = SoundMatch.limit(new, loose)
        val clash = sounds.firstOrNull { o -> o.name != name && new.count { SoundMatch.score(it, o.samples) <= lim } >= 2 }
        val spread = new.count { SoundMatch.score(it, new) > lim }
        note = when {
            spread >= 2 -> "Those 5 sounded too different. Try again, the same way each time."
            clash != null -> "Too close to “${clash.name}”. Pick a more different sound."
            else -> {
                val old = sounds.firstOrNull { it.name == name }
                sounds.removeAll { it.name == name }
                sounds.add(Saved(name, old?.single ?: "", old?.double ?: "", new))
                save(); rebuild(); "Saved “$name”. Now choose what it does."
            }
        }
        teaching = null; taught.clear()
    }

    // ---- settings from the UI ----
    @Synchronized fun command(q: Map<String, String>) {
        when (q["op"]) {
            "enable" -> { enabled = q["value"] == "true"; note = "" }
            "sensitivity" -> { sensitivity = q["value"]?.toFloatOrNull()?.coerceIn(0f, 1f) ?: sensitivity; release() }
            "loose" -> loose = q["value"]?.toFloatOrNull()?.coerceIn(0f, 1f) ?: loose
            "ignoreMedia" -> ignoreMedia = q["value"] == "true"
            "trainStart", "trainMore", "trainDone", "trainCancel", "trainDel", "trainTest", "trainSens", "trainRun" -> { TrainEngine.command(q); return }
            "tfOn", "tfAlone", "tfSens" -> { TfEngine.command(q); return }
            "teach" -> q["name"]?.trim()?.take(24)?.takeIf { it.isNotEmpty() }?.let { taught.clear(); teaching = it; note = "" }
            "cancel" -> { teaching = null; taught.clear() }
            "delete" -> sounds.removeAll { it.name == q["name"] }
            "map" -> if (q["slot"] == "train") { TrainEngine.command(q); return } else if (q["slot"] == "word") { WordEngine.command(q); return } else if (q["slot"] == "tf") { TfEngine.command(q); return } else sounds.firstOrNull { it.name == q["name"] }?.let {
                if (q["slot"] == "double") it.double = q["value"].orEmpty() else it.single = q["value"].orEmpty()
            }
            "wordsOn", "wordSens", "wordAdd", "wordDel", "wordBasic", "wordMine", "wordActions" -> { WordEngine.command(q); return }
            else -> return
        }
        save(); rebuild()
        if (q["op"] == "map") release()   // reopen the mic so beat mode matches the new action
    }

    val needsService get() = enabled || teaching != null || WordEngine.wanted || TfEngine.enabled || TrainEngine.wanted

    @Synchronized fun status(): JSONObject {
        val list = JSONArray()
        sounds.forEach { list.put(JSONObject().put("name", it.name).put("single", it.single).put("double", it.double)) }
        return JSONObject().put("on", enabled).put("running", running).put("ignoreMedia", ignoreMedia)
            .put("sensitivity", sensitivity.toDouble()).put("loose", loose.toDouble())
            .put("teaching", teaching ?: "").put("count", taught.size).put("need", SAMPLES)
            .put("note", note).put("last", last).put("sounds", list).put("words", WordEngine.status()).put("tf", TfEngine.status()).put("train", TrainEngine.status())
            .put("controls", JSONArray().also { l -> app?.let { a -> Controls.mine(a).map { it.second }.distinct().forEach { l.put(it) } } })
    }
}
