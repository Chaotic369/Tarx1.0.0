package com.tarx.app.browser

import android.content.Context
import com.tarx.app.data.ThemeMode

/** Browser chrome colours for the current theme. */
internal class Skin(c: Context) {
    private val dark = ThemeMode.isDark(c)
    val bg = if (dark) "#000000" else "#F3F4F9"
    val panel = if (dark) "#000000" else "#FFFFFF"
    val pill = if (dark) "#0E0E0E" else "#E7E9F2"
    val ink = if (dark) "#F4F6FB" else "#121624"
    val mute = if (dark) "#8C94A8" else "#5A6278"
    val accent = if (dark) "#6FA8FF" else "#1F62D0"
    val line = if (dark) "#00000000" else "#1F121624"
    val grip = if (dark) 0x42FFFFFF else 0x42121624
}
