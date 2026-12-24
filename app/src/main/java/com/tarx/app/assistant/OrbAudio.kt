package com.tarx.app.assistant

import android.content.Context
import android.media.AudioManager
import android.media.audiofx.Visualizer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** How loud things are right now, 0..1, for the home screen orb: voices (mic and Tarx) and the music the phone is playing. */
object OrbAudio {
    @Volatile private var voice = 0f
    @Volatile private var voiceAt = 0L
    private var viz: Visualizer? = null
    private var wave = ByteArray(0)
    private var readAt = 0L
    private var retryAt = 0L
    private val main = Handler(Looper.getMainLooper())

    fun voice(l: Float) { voice = l.coerceIn(0f, 1f); voiceAt = SystemClock.elapsedRealtime() }

    private val speechToken = Any()
    private var speechEnd = 0L

    /** Tarx's own speech (16-bit mono PCM): the level follows each 40 ms of it, not one average per chunk. */
    @Synchronized fun speech(b: ByteArray, rate: Int, sink: (Float) -> Unit) {
        val step = (rate / 25 * 2).coerceAtLeast(2)
        var at = maxOf(speechEnd, SystemClock.uptimeMillis())
        var from = 0
        while (from < b.size) {
            val to = minOf(from + step, b.size)
            var sum = 0.0; var i = from
            while (i + 1 < to) { val v = ((b[i + 1].toInt() shl 8) or (b[i].toInt() and 0xff)).toShort().toInt(); sum += v.toDouble() * v; i += 2 }
            val l = (Math.sqrt(sum / maxOf(1, (to - from) / 2)) / 32768.0 * 5.0).toFloat().coerceIn(0f, 1f)
            main.postAtTime({ sink(l) }, speechToken, at)
            at += (to - from) * 500L / rate
            from = to
        }
        speechEnd = at
    }

    /** Playback was cut off: drop the levels still waiting. */
    @Synchronized fun hush() { main.removeCallbacksAndMessages(speechToken); speechEnd = 0L }

    /** Polled by the page while the orb is on screen. The music listener is dropped 2 s after the polling stops. */
    @Synchronized fun read(c: Context): Float {
        val now = SystemClock.elapsedRealtime()
        readAt = now
        val v = if (now - voiceAt < 250) voice else 0f
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (!am.isMusicActive) { release(); return v }
        return maxOf(v, music(now))
    }

    /** True while the phone is playing media: the orb turns rainbow. */
    fun musicOn(c: Context): Boolean = (c.getSystemService(Context.AUDIO_SERVICE) as AudioManager).isMusicActive

    private fun music(now: Long): Float {
        if (viz == null && now >= retryAt) {
            retryAt = now + 5000
            viz = runCatching {
                Visualizer(0).apply { setCaptureSize(Visualizer.getCaptureSizeRange()[0]); setEnabled(true) }
            }.getOrNull()
            viz?.let { wave = ByteArray(it.captureSize); main.postDelayed(idle, 2000) }
        }
        val z = viz
        if (z != null && runCatching { z.getWaveForm(wave) == Visualizer.SUCCESS }.getOrDefault(false)) {
            var sum = 0.0
            for (b in wave) { val s = ((b.toInt() and 0xff) - 128) / 128.0; sum += s * s }
            val rms = Math.sqrt(sum / wave.size).toFloat()
            if (rms > 0.01f) return (rms * 2.5f).coerceAtMost(1f)
        }
        // Some phones refuse the output listener or hand back silence: pulse gently instead (not in time with the song).
        return 0.3f + 0.2f * Math.sin(now / 180.0).toFloat()
    }

    private val idle: Runnable = object : Runnable {
        override fun run() {
            synchronized(this@OrbAudio) {
                if (viz == null) return
                if (SystemClock.elapsedRealtime() - readAt > 2000) release() else main.postDelayed(this, 2000)
            }
        }
    }

    private fun release() {
        runCatching { viz?.setEnabled(false); viz?.release() }
        viz = null
        main.removeCallbacks(idle)
    }
}
