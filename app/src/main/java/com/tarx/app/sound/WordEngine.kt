package com.tarx.app.sound

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.tarx.app.TarxApp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** Word triggers: sherpa-onnx keyword spotting on the same Oboe mic as the sound triggers. */
object WordEngine {
    private class Word(val phrase: String, var action: String)

    @Volatile private var app: TarxApp? = null
    private val words = ArrayList<Word>()
    @Volatile var enabled = false; private set
    private var sensitivity = 0.5f
    private var basic = true
    private var mine = true
    private var actions = true
    @Volatile private var imported = 0
    private val BASIC = listOf("play music" to "play", "pause music" to "pause", "stop music" to "pause", "next song" to "next", "previous song" to "prev",
        "volume up" to "volup", "volume down" to "voldown", "torch on" to "torchon", "torch off" to "torchoff", "go home" to "home", "go back" to "back",
        "scroll up" to "scrollup", "scroll down" to "scrolldown", "recent apps" to "recents", "show notifications" to "notifications",
        "take screenshot" to "screenshot", "lock phone" to "lock")
    @Volatile private var note = ""
    @Volatile private var last = ""
    @Volatile var ignoreNow = false
    private var thread: Thread? = null
    @Volatile private var generation = 0
    private val tokens: WordTokens by lazy {
        val pieces = app!!.assets.open("kws/pieces.tsv").bufferedReader().readLines()
            .associate { it.substringBefore('\t') to it.substringAfter('\t').toFloat() }
        WordTokens(pieces)
    }

    val wanted get() = enabled && synchronized(this) { words.isNotEmpty() || basic || mine || actions }

    @Synchronized fun init(a: TarxApp) {
        if (app != null) return
        app = a
        runCatching {
            val o = JSONObject(File(a.filesDir, "word_triggers.json").readText())
            basic = o.optBoolean("basic", true); mine = o.optBoolean("mine", true); actions = o.optBoolean("actions", true)
            enabled = o.optBoolean("on"); sensitivity = o.optDouble("sensitivity", 0.5).toFloat()
            val list = o.optJSONArray("words") ?: JSONArray()
            for (i in 0 until list.length()) list.getJSONObject(i).let { words.add(Word(it.getString("phrase"), it.optString("action"))) }
        }
    }

    private fun json() = JSONObject().put("on", enabled).put("basic", basic).put("mine", mine).put("actions", actions).put("sensitivity", sensitivity.toDouble())
        .put("words", JSONArray().also { l -> words.forEach { l.put(JSONObject().put("phrase", it.phrase).put("action", it.action)) } })

    @Synchronized fun status(): JSONObject = json().put("imported", imported).put("note", note).put("last", last)

    @Synchronized fun command(q: Map<String, String>) {
        val a = app ?: return
        note = ""
        when (q["op"]) {
            "wordsOn" -> enabled = q["value"] == "true"
            "wordBasic" -> basic = q["value"] == "true"
            "wordMine" -> mine = q["value"] == "true"
            "wordActions" -> actions = q["value"] == "true"
            "wordSens" -> sensitivity = q["value"]?.toFloatOrNull()?.coerceIn(0f, 1f) ?: sensitivity
            "wordDel" -> words.removeAll { it.phrase == q["name"] }
            "map" -> words.firstOrNull { it.phrase == q["name"] }?.action = q["value"].orEmpty()
            "wordAdd" -> {
                val p = q["name"].orEmpty().trim().lowercase().replace(Regex("\\s+"), " ").take(40)
                when {
                    p.length < 2 || tokens.of(p) == null -> note = "Use English letters only."
                    words.none { it.phrase == p } -> {
                        words.add(Word(p, ""))
                        if (!p.contains(' ')) note = "One word can fire by mistake. Two or more words work better."
                    }
                }
            }
            else -> return
        }
        File(a.filesDir, "word_triggers.json").writeText(json().toString())
        stop()   // the next tick starts it again with the new words
    }

    /** Called by the service tick: listen only while the mic is ours. */
    @Synchronized fun run(micOpen: Boolean) {
        if (!micOpen || !wanted) { stop(); return }
        if (thread?.isAlive == true) return
        val a = app ?: return
        val id = ++generation
        thread = Thread({ listen(a, id) }, "tarx-words").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    @Synchronized fun stop() {
        generation++
        thread = null
    }

    private fun copy(a: TarxApp, name: String): String {
        val out = File(a.filesDir, "kws/$name")
        val size = a.assets.openFd("kws/$name").use { it.length }   // .onnx is stored uncompressed
        if (out.length() != size) a.assets.open("kws/$name").use { i -> out.outputStream().use { i.copyTo(it) } }
        return out.path
    }

    /** The user's own phrases first, then control words, saved actions and the basic controls. */
    private fun entries(a: TarxApp): List<Pair<String, String>> {
        val own: List<Pair<String, String>>
        val useBasic: Boolean; val useMine: Boolean; val useActions: Boolean
        synchronized(this) { own = words.map { it.phrase to it.action }; useBasic = basic; useMine = mine; useActions = actions }
        val found = ArrayList<Pair<String, String>>()
        val saved = runCatching { a.repo.actionsNow() }.getOrDefault(emptyList())
        if (useMine) Controls.mine(a).forEach { found.add(it.first to "say:${it.second}") }
        if (useActions) saved.filter { it.isDefined }.forEach { x -> (listOf(x.name) + x.phrases).forEach { found.add(it to "action:${x.name}") } }
        // a single short word fires far too easily, so imports need two words or six letters
        val extra = found.map { clean(it.first) to it.second }.filter { it.first.contains(' ') || it.first.length >= 6 }
        val all = (own + extra + (if (useBasic) BASIC else emptyList())).distinctBy { it.first }.filter { tokens.of(it.first) != null }.take(200)
        imported = (all.size - own.size).coerceAtLeast(0)
        return all
    }

    private fun clean(p: String) = p.trim().lowercase().replace(Regex("[^a-z' ]"), " ").trim().replace(Regex("\\s+"), " ")

    private fun listen(a: TarxApp, id: Int) {
        try {
            val dir = File(a.filesDir, "kws").apply { mkdirs() }
            val tok = File(dir, "tokens.txt")
            a.assets.open("kws/tokens.txt").use { i -> tok.outputStream().use { i.copyTo(it) } }
            while (id == generation) {
                val list = entries(a)
                if (list.isEmpty()) { Thread.sleep(1000); continue }
                spot(a, id, list, tok)
            }
        } catch (e: Throwable) {
            note = "Word engine failed: ${e.message}"
            enabled = false
        }
    }

    /** Listens with one word list until it is stopped or the list changes. */
    private fun spot(a: TarxApp, id: Int, list: List<Pair<String, String>>, tok: File) {
        val threshold = 0.45f - 0.4f * sensitivity
        val keys = File(File(a.filesDir, "kws"), "keywords.txt")
        keys.writeText(list.mapIndexed { i, w -> "${tokens.of(w.first)} :1.5 #$threshold @k$i" }.joinToString("\n", postfix = "\n"))
        val runs = list.map { SoundActions.compile(a, it.second, "sherpa") }
        val spotter = KeywordSpotter(
            config = KeywordSpotterConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(copy(a, "encoder.onnx"), copy(a, "decoder.onnx"), copy(a, "joiner.onnx")),
                    tokens = tok.path, numThreads = 1,
                ),
                keywordsFile = keys.path,
                numTrailingBlanks = 1,
            )
        )
        var stream = spotter.createStream()
        val queue = AudioFeed.open()
        try {
            var rate = 0
            var checked = System.currentTimeMillis()
            while (id == generation) {
                if (System.currentTimeMillis() - checked > 3_000L) {
                    checked = System.currentTimeMillis()
                    if (entries(a) != list) return   // words or actions were edited
                }
                val c = queue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                if (c.rate != rate) {   // another mic was plugged in
                    if (rate != 0) { stream.release(); stream = spotter.createStream() }
                    rate = c.rate
                }
                stream.acceptWaveform(c.data, rate)
                while (id == generation && spotter.isReady(stream)) {
                    spotter.decode(stream)
                    val hit = spotter.getResult(stream).keyword
                    if (hit.isEmpty()) continue
                    spotter.reset(stream)
                    if (ignoreNow) continue
                    val i = hit.removePrefix("k").toIntOrNull() ?: continue
                    val run = runs.getOrNull(i)
                    val name = list[i].first
                    last = if (run == null) "Heard “$name”: nothing mapped" else "Heard “$name”: " + if (runCatching { run() }.getOrDefault(false)) "done" else "failed"
                }
            }
        } finally { AudioFeed.close(queue); stream.release(); spotter.release() }
    }
}
