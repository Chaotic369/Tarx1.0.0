package com.tarx.app.assistant

/** Says when the speaker has just stopped, from the loudness of 16 kHz mono 16-bit frames. Pure Kotlin. */
class SilenceEnd(private val quietMs: Int = 200) {
    private var floor = 200.0
    private var voice = 0
    private var quiet = 0

    /** True once per stretch of speech, [quietMs] after it went quiet. */
    fun frame(pcm: ByteArray, n: Int): Boolean {
        val samples = n / 2
        if (samples == 0) return false
        var sum = 0.0
        for (i in 0 until samples) {
            val v = ((pcm[2 * i + 1].toInt() shl 8) or (pcm[2 * i].toInt() and 0xff)).toDouble()
            sum += v * v
        }
        val rms = kotlin.math.sqrt(sum / samples)
        val ms = samples / 16
        if (rms > maxOf(floor * 3, 500.0)) { voice += ms; quiet = 0; return false }
        // the room's own noise: follows a drop at once, a rise slowly
        floor = if (rms < floor) rms else floor * 0.98 + rms * 0.02
        if (voice < 100) { voice = 0; return false }   // a click or a bump is not speech
        quiet += ms
        if (quiet < quietMs) return false
        voice = 0; quiet = 0
        return true
    }
}
