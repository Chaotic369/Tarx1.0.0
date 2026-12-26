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
        if (!am.isMusicActive) { detail = 0f; release(); return v }
        return maxOf(v, music(now))
    }

    /** How bright the music is right now (hi-hats, strings, voices), 0..1: drives the fine ripple on the orb's lines. */
    @Volatile var detail = 0f
        private set
    private var bassAvg = 0f
    /** The strength of the drum hit in the latest capture, 0..1: the overlay orb punches on it. */
    @Volatile var kick = 0f
        private set
    private var peak = 0.05f
    private var soundAt = 0L
    /** True only while real sound is coming out of the player: the orb changes colour only then. */
    fun audible(): Boolean = SystemClock.elapsedRealtime() - soundAt < 600
    private var heardAt = 0L

    private fun music(now: Long): Float {
        if (viz == null && now >= retryAt) {
            retryAt = now + 5000
            viz = runCatching {
                Visualizer(0).apply {
                    // About 23 ms of sound: long enough to hold a bass wave, so the level does not jitter.
                    val range = Visualizer.getCaptureSizeRange()
                    setCaptureSize(1024.coerceIn(range[0], range[1]))
                    // The default stretches every capture to full scale, which makes quiet music look loud.
                    setScalingMode(Visualizer.SCALING_MODE_AS_PLAYED)
                    setEnabled(true)
                }
            }.getOrNull()
            viz?.let { wave = ByteArray(it.captureSize); heardAt = now; bassAvg = 0f; main.postDelayed(idle, 2000) }
        }
        val z = viz
        if (z != null && runCatching { z.getWaveForm(wave) == Visualizer.SUCCESS }.getOrDefault(false)) {
            var sum = 0.0; var low = 0.0; var high = 0.0
            var lp = (wave[0].toInt() and 0xff) - 128.0
            var prev = lp
            for (b in wave) {
                val s = (b.toInt() and 0xff) - 128.0
                lp += (s - lp) * 0.03          // keeps the bass (below about 200 Hz)
                sum += s * s; low += lp * lp; high += (s - prev) * (s - prev)
                prev = s
            }
            val rms = (Math.sqrt(sum / wave.size) / 128.0).toFloat()
            val bass = (Math.sqrt(low / wave.size) / 128.0).toFloat()
            val edge = (Math.sqrt(high / wave.size) / 128.0).toFloat()
            // Loudness in decibels: nothing below -38 dB, full at -8 dB.
            val loud = ((20f * Math.log10(rms + 1e-6).toFloat() + 38f) / 30f).coerceIn(0f, 1f)
            val beat = ((bass - bassAvg) / (bassAvg + 0.03f)).coerceIn(0f, 1f)
            bassAvg += (bass - bassAvg) * 0.12f
            kick = if (rms > 0.01f) (beat * 1.6f).coerceAtMost(1f) else 0f
            detail = (edge / (rms + 0.001f) * 1.5f).coerceIn(0f, 1f) * loud
            if (rms > 0.01f) { heardAt = now; soundAt = now }
            // Follow each song's own level, so quiet and loud tracks both move the orb the same amount.
            peak = maxOf(rms, peak * 0.995f, 0.05f)
            val level = if (rms > 0.01f) (rms / peak).coerceAtMost(1f) else 0f
            if (now - heardAt < 3000) return forPage((0.18f * level * level + 0.42f * beat * level).coerceAtMost(0.55f))
        }
        // No real sound (paused, silent, or the phone refuses the listener): stay still, never fake movement.
        detail = 0f
        kick = 0f
        return 0f
    }

    /** The page lifts quiet levels (square root, then 1.35) to suit voices; undo that so music moves as measured here. */
    private fun forPage(y: Float): Float = (y / 1.35f) * (y / 1.35f)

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
