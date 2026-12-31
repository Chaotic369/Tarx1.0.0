package com.tarx.app

import android.content.res.Resources

/** All app text is drawn at [SCALE] of the phone's font size. One number to change. */
internal object SmallText {
    const val SCALE = 0.85f
    private fun system() = Resources.getSystem().configuration.fontScale

    /** For native text. Set from the system's value each time, so calling it again never shrinks twice. */
    @Suppress("DEPRECATION")
    fun apply(r: Resources) {
        val config = android.content.res.Configuration(r.configuration).apply { fontScale = system() * SCALE }
        r.updateConfiguration(config, r.displayMetrics)
    }

    /** For WebView pages; [base] is 1 for full size before shrinking. */
    fun zoom(base: Float = 1f) = (100 * system() * SCALE * base).toInt()
}
