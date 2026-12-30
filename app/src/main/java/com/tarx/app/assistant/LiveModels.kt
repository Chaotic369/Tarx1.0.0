package com.tarx.app.assistant

/** Which model to try when the server refuses one. Pure Kotlin. */
object LiveModels {
    const val LIVE_1 = "gemini-live-1"

    fun fallback(model: String): String? = when (model) {
        "gemini-live-duplex-1" -> LIVE_1
        LIVE_1 -> "gemini-4-live"
        else -> null
    }
}
