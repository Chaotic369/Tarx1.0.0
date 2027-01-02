package com.tarx.app.assistant

/** Dynamic command-vs-dictation endpointing: 220 ms for complete short commands, 550 ms for open dictation. Pure Kotlin. */
object DynamicEndpoint {
    const val COMMAND_QUIET_MS = 300
    const val LIVE_FLOOR_MS = 500
    const val DICTATION_QUIET_MS = 560

    private val DICTATION_PREFIX = Regex("^(?:message|msg|text|reply|send|write|type|dictate|compose|email|mail|whatsapp|search for|search|find|ask|remind me|note|save note|bhej|likh|batao)\\b")
    private val TRAILING_OPEN = Regex("(?:^|\\s)(?:to|for|that|saying|with|and|or|in|on|at|from|then|aur|phir|fir|ke|ka|ki|ko|mein|me|pe)$")
    private val SHORT_COMPLETE = Regex("^(?:back|go back|home|go home|recents|pause|play|stop|resume|mute|unmute|next|previous|next reel|previous reel|next song|previous song|scroll up|scroll down|scroll left|scroll right|volume up|volume down|brightness up|brightness down|screenshot|lock screen|zoom in|zoom out|dark mode on|dark mode off|wifi on|wifi off|bluetooth on|bluetooth off|torch on|torch off|flashlight on|flashlight off|open [a-z0-9 ]{2,22}|tap [a-z0-9 ]{2,24}|click [a-z0-9 ]{2,24})$")

    fun isShortComplete(partialText: String): Boolean {
        val t = partialText.lowercase().trim().trimEnd('.', ',', '!', '?')
        return t.isNotEmpty() && SHORT_COMPLETE.matches(t) && !TRAILING_OPEN.containsMatchIn(t)
    }

    fun quietMs(partialText: String): Int {
        val t = partialText.lowercase().trim().trimEnd('.', ',', '!', '?')
        if (t.isEmpty()) return LIVE_FLOOR_MS
        if (isShortComplete(t)) return COMMAND_QUIET_MS
        if (DICTATION_PREFIX.containsMatchIn(t) || TRAILING_OPEN.containsMatchIn(t) || t.count { it == ' ' } >= 4) {
            return DICTATION_QUIET_MS
        }
        return LIVE_FLOOR_MS
    }

    /** Hybrid VAD window for Gemini Live WebSocket: 500 ms floor to prevent mid-sentence clipping; 300 ms only for confirmed short commands. */
    fun liveQuietMs(partialText: String): Int =
        if (isShortComplete(partialText)) COMMAND_QUIET_MS
        else maxOf(LIVE_FLOOR_MS, quietMs(partialText))
}

/** Says when the speaker has just stopped, from the loudness of 16 kHz mono 16-bit frames. Pure Kotlin. */
class SilenceEnd(private val quietMs: Int = DynamicEndpoint.COMMAND_QUIET_MS) {
    private var floor = 200.0
    private var voice = 0
    private var quiet = 0
    @Volatile private var activeQuietMs = quietMs

    fun setQuietMs(ms: Int) {
        activeQuietMs = ms.coerceIn(140, 1200)
    }

    /** True once per stretch of speech, [activeQuietMs] after it went quiet. */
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
        // the room's own noise: follows a drop at once, a rise slowly (clamped against loud spikes)
        floor = (if (rms < floor) rms else floor * 0.98 + rms * 0.02).coerceIn(80.0, 1200.0)
        if (voice < 120) { voice = 0; return false }   // ignore clicks, breaths and stray syllables
        quiet += ms
        if (quiet < activeQuietMs) return false
        voice = 0; quiet = 0
        return true
    }
}
