package com.tarx.app.assistant

/**
 * How the Live model treats a tool call. Pure Kotlin, so it is unit tested.
 *
 * On gemini-4-live and gemini-3.8-live a call is NON_BLOCKING unless its declaration says otherwise: the model
 * keeps talking while the phone is still acting. Tarx's screen steps depend on each other, so they are declared
 * BLOCKING. Slow jobs stay non-blocking so the user can keep talking meanwhile.
 */
object ToolBehavior {
    /** Opt in by name: Extended Thinking refuses "BLOCKING", and 2.5 native audio already blocks by default. */
    private val MODELS = setOf("gemini-live-1", "gemini-4-live", "gemini-3.8-live")

    /** Jobs that can take minutes, or wait for someone else's move. */
    private val SLOW = setOf("git_manage", "chess_play")

    fun blocking(model: String, tool: String): Boolean =
        model.removePrefix("models/") in MODELS && tool !in SLOW
}
