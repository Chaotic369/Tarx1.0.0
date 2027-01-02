package com.tarx.app.sound

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.tarx.app.TarxApp
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** Fires fixed commands straight from the live mic's audio, without waiting for a transcript. */
object LiveSpotter {
    private class Run(val queue: ArrayBlockingQueue<FloatArray> = ArrayBlockingQueue(100)) { @Volatile var on = true }
    @Volatile private var current: Run? = null
    /** Phrases for what is on screen now. Swapped into the listening stream between words; the model is not reloaded. */
    @Volatile private var screen: List<String> = emptyList()
    fun onScreen(phrases: List<String>) { screen = phrases }

    /** 16 kHz mono PCM16, little endian. Called on the mic thread: copies and returns, never blocks. */
    fun feed(pcm: ByteArray, n: Int) {
        val r = current ?: return
        if (n < 2) return
        r.queue.offer(FloatArray(n / 2) { i -> ((pcm[2 * i + 1].toInt() shl 8) or (pcm[2 * i].toInt() and 0xff)) / 32768f })
    }

    @Synchronized fun start(app: TarxApp, phrases: () -> List<String>, onHit: (String, Int) -> Unit) {
        stop()
        val r = Run()
        current = r
        Thread({
            runCatching { listen(app, r, phrases, onHit) }.onFailure { android.util.Log.w("LiveSpotter", "stopped", it) }
        }, "tarx-live-words").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    @Synchronized fun stop() { current?.on = false; current = null }

    private fun listen(app: TarxApp, r: Run, phrases: () -> List<String>, onHit: (String, Int) -> Unit) {
        val dir = File(app.filesDir, "kws-live").apply { mkdirs() }
        fun copy(name: String): String {
            val out = File(dir, name)
            val bytes = app.assets.open("kws/$name").use { it.readBytes() }
            if (out.length() != bytes.size.toLong()) out.writeBytes(bytes)
            return out.path
        }
        val pieces = app.assets.open("kws/pieces.tsv").bufferedReader().readLines()
            .associate { it.substringBefore('\t') to it.substringAfter('\t').toFloat() }
        val tokens = WordTokens(pieces)
        val list = phrases().distinct().mapNotNull { p -> tokens.of(p)?.let { p to it } }
        if (list.isEmpty()) return
        val keys = File(dir, "keywords.txt")
        keys.writeText(list.mapIndexed { i, w -> "${w.second} :1.5 #0.25 @k$i" }.joinToString("\n", postfix = "\n"))
        val spotter = KeywordSpotter(
            config = KeywordSpotterConfig(
                featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(copy("encoder.onnx"), copy("decoder.onnx"), copy("joiner.onnx")),
                    tokens = copy("tokens.txt"), numThreads = 1,
                ),
                keywordsFile = keys.path,
                numTrailingBlanks = 1,
            )
        )
        var stream = spotter.createStream()
        val base = list.map { it.first }.toHashSet()
        var shown: List<String> = emptyList()
        var extra: List<Pair<String, String>> = emptyList()
        var spoken = 0   // ms of speech since the last pause
        var quiet = 0
        try {
            while (r.on) {
                val c = r.queue.poll(100, TimeUnit.MILLISECONDS) ?: continue
                val next = screen
                if (next != shown && c.all { kotlin.math.abs(it) < 0.02f }) {   // swap in a pause, never mid-word
                    shown = next
                    extra = next.distinct().filter { it !in base }.mapNotNull { p -> tokens.of(p)?.let { p to it } }
                    stream.release()
                    stream = spotter.createStream(extra.mapIndexed { i, w -> "${w.second} :1.5 #0.25 @s$i" }.joinToString("/"))
                }
                val ms = c.size / 16
                if (c.all { kotlin.math.abs(it) < 0.02f }) { quiet += ms; if (quiet >= 300) spoken = 0 else if (spoken > 0) spoken += ms }
                else { quiet = 0; spoken += ms }
                stream.acceptWaveform(c, 16000)
                while (r.on && spotter.isReady(stream)) {
                    spotter.decode(stream)
                    val hit = spotter.getResult(stream).keyword
                    if (hit.isEmpty()) continue
                    spotter.reset(stream)
                    val from = if (hit.startsWith("s")) extra else list
                    hit.drop(1).toIntOrNull()?.let { from.getOrNull(it) }?.let { onHit(it.first, spoken) }
                }
            }
        } finally { stream.release(); spotter.release() }
    }
}
