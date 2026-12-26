package com.tarx.app.data

import android.content.Context
import android.content.res.Configuration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Dark, light or follow the phone. Kept in SharedPreferences so views can read it synchronously. */
object ThemeMode {
    const val DARK = "dark"
    const val LIGHT = "light"
    const val SYSTEM = "system"
    private val version = MutableStateFlow(0)
    /** Goes up every time the setting changes. */
    val changes: StateFlow<Int> = version

    private fun store(c: Context) = c.applicationContext.getSharedPreferences("tarx_ui", Context.MODE_PRIVATE)
    fun get(c: Context): String = store(c).getString("theme", LIGHT) ?: LIGHT
    fun set(c: Context, v: String) {
        val m = if (v == LIGHT || v == SYSTEM) v else DARK
        store(c).edit().putString("theme", m).apply()
        version.value++
    }
    fun isDark(c: Context): Boolean = when (get(c)) {
        LIGHT -> false
        SYSTEM -> (c.applicationContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_NO
        else -> true
    }
    /** "auto" (and the old default) follow the theme; a colour the user picked is kept. */
    fun surface(c: Context, overlayBg: String): String =
        if (Regex("#[0-9A-Fa-f]{6}").matches(overlayBg) && !overlayBg.equals("#061A10", true)) overlayBg
        else if (isDark(c)) "#000000" else "#FFFFFF"
}
