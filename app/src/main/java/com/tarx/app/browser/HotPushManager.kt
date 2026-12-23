package com.tarx.app.browser

import android.content.Context
import org.json.JSONObject
import java.io.File

/** Files in filesDir/hot override the bundled assets/browser copies. A bad file is ignored. */
object HotPushManager {
    fun read(c: Context, name: String): String {
        val hot = File(c.filesDir, "hot/$name")
        if (hot.isFile) {
            val text = runCatching { hot.readText().also { if (name.endsWith(".json")) JSONObject(it) else require(it.isNotBlank()) } }
            text.getOrNull()?.let { return it }
        }
        return c.assets.open("browser/$name").bufferedReader().use { it.readText() }
    }
}
