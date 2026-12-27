package com.tarx.app.assistant

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.util.Log
import com.tarx.app.TarxApp
import java.io.File
import java.net.URL
import java.util.zip.ZipInputStream
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer

/**
 * While a Tarx song plays in local voice mode, the normal recognizer is closed and an offline (Vosk) spotter
 * listens for "play", "stop" and "pause" only. Any of them pauses the song and gives the mic back to Tarx.
 */
object SongWords {
    private const val RATE = 16_000
    private const val URL_MODEL = "https://alphacephei.com/vosk/models/vosk-model-small-en-in-0.4.zip"
    // other words soak up lyrics, so they are not forced into one of the three commands
    private const val GRAMMAR = """["play","stop","pause","top","shop","pop","stay","say","day","way","the","you","me","yeah","oh","[unk]"]"""
    private val WORDS = setOf("play", "stop", "pause")

    @Volatile private var turn = 0
    @Volatile private var running = false
    @Volatile private var downloading = false
    private var model: Model? = null

    private fun prefs(c: Context) = c.getSharedPreferences("tarx_speech", Context.MODE_PRIVATE)
    fun on(c: Context) = prefs(c).getBoolean("songwords", false)
    fun set(c: Context, v: Boolean) {
        prefs(c).edit().putBoolean("songwords", v).apply()
        if (v) download(c.applicationContext) else update(c, false)
    }

    private fun dir(c: Context) = File(c.filesDir, "vosk-en-in")

    private fun download(c: Context) {
        if (downloading || dir(c).exists()) return
        downloading = true
        Thread {
            val tmp = File(c.filesDir, "vosk-en-in.tmp")
            runCatching {
                tmp.deleteRecursively()
                val conn = URL(URL_MODEL).openConnection().apply { connectTimeout = 10_000; readTimeout = 30_000 }
                ZipInputStream(conn.getInputStream()).use { zip ->
                    while (true) {
                        val e = zip.nextEntry ?: break
                        val out = File(tmp, e.name.substringAfter('/'))
                        if (e.isDirectory || !out.canonicalPath.startsWith(tmp.canonicalPath + File.separator)) continue
                        out.parentFile?.mkdirs()
                        out.outputStream().use { zip.copyTo(it) }
                    }
                }
                check(File(tmp, "am").isDirectory && tmp.renameTo(dir(c))) { "model incomplete" }
            }.onFailure { Log.w("Tarx", "song words model", it); tmp.deleteRecursively() }
            downloading = false
        }.start()
    }

    private fun load(c: Context) = synchronized(this) { model ?: Model(dir(c).absolutePath).also { model = it } }

    /** The model, shared with Vosk command mode. Null while it is still being downloaded. */
    fun model(c: Context): Model? {
        if (!dir(c).exists()) { download(c); return null }
        return load(c)
    }

    /** Loads the model before it is needed, so listening starts without that delay. */
    fun preload(c: Context) {
        val app = c.applicationContext
        if (!on(app) || model != null || !dir(app).exists()) return
        Thread { runCatching { load(app) }.onFailure { Log.w("Tarx", "song words model", it) } }.start()
    }

    /** Called with the player's state. Main thread. */
    fun update(ctx: Context, playing: Boolean) {
        val app = ctx.applicationContext as TarxApp
        val local = app.live.local
        if (!playing) {
            if (running) { cancel(); local.startMic() }
            return
        }
        if (running || !on(app) || !local.active || !local.wantMic) return
        if (!dir(app).exists()) { download(app); return }
        running = true
        val mine = ++turn
        local.holdMic()
        Thread {
            val word = runCatching { listen(app, mine) }.onFailure { Log.w("Tarx", "song words", it) }.getOrNull()
            android.os.Handler(app.mainLooper).post {
                if (mine != turn) return@post
                running = false
                if (word != null) com.tarx.app.browser.TarxPlayer.control("pause")
                local.startMic()
            }
        }.start()
    }

    /** The mic is wanted or closed by someone else: stop spotting. */
    fun cancel() { turn++; running = false }

    @SuppressLint("MissingPermission")
    private fun listen(c: Context, mine: Int): String? {
        val m = load(c)
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE))
        val aec = runCatching { AcousticEchoCanceler.create(mic.audioSessionId)?.apply { enabled = true } }.getOrNull()
        val ns = runCatching { NoiseSuppressor.create(mic.audioSessionId)?.apply { enabled = true } }.getOrNull()
        try {
            Recognizer(m, RATE.toFloat(), GRAMMAR).use { rec ->
                mic.startRecording()
                val buf = ShortArray(RATE / 20)
                var last = ""
                var streak = 0
                while (mine == turn) {
                    val n = mic.read(buf, 0, buf.size)
                    if (n <= 0) return null
                    val done = rec.acceptWaveForm(buf, n)
                    val text = JSONObject(if (done) rec.result else rec.partialResult).optString(if (done) "text" else "partial")
                    val word = text.trim().takeIf { it in WORDS }.orEmpty()
                    streak = if (word.isNotEmpty() && word == last) streak + 1 else 1
                    last = word
                    // the first match acts at once
                    if (word.isNotEmpty() && streak >= 1) return word
                }
            }
        } finally {
            runCatching { mic.stop() }
            mic.release(); aec?.release(); ns?.release()
        }
        return null
    }
}
