package com.tarx.app.assistant

/** When Gemini Live may decide that the user has finished speaking. Pure Kotlin, so it is unit tested. */
object TurnTiming {
    data class Vad(val silenceMs: Int, val endSensitivity: String, val prefixMs: Int)

    fun of(instant: Boolean, silenceSec: Float): Vad =
        if (instant) Vad(60, "END_SENSITIVITY_HIGH", 80)
        // A short silence ends the turn fast. 0.8 s (the old default) is capped at 0.5 s; only a deliberately slow setting (over 1.2 s) is kept.
        else {
            val ms = (silenceSec * 1000).toInt()
            Vad(maxOf(350, if (ms <= 1200) minOf(ms, 500) else ms), "END_SENSITIVITY_HIGH", 120)
        }
}
