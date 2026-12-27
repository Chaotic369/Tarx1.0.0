package com.tarx.app.browser

import android.content.Context

/** The page reader files bundled in the app. */
object HotPushManager {
    fun read(c: Context, name: String): String = c.assets.open("browser/$name").bufferedReader().use { it.readText() }
}
