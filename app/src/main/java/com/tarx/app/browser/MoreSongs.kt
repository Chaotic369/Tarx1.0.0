package com.tarx.app.browser

import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

/** Backup for "what plays next" when YouTube's mix comes back empty: more songs by the same channel. Blocking. */
internal object MoreSongs {
    fun like(artist: String): List<String> = runCatching {
        val who = artist.removeSuffix(" - Topic").takeIf { it.isNotBlank() && it != "YouTube" } ?: "top hindi english"
        val c = URL("https://www.youtube.com/youtubei/v1/search?prettyPrint=false").openConnection() as HttpURLConnection
        c.connectTimeout = 4000; c.readTimeout = 4000; c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        val client = JSONObject().put("clientName", "WEB").put("clientVersion", "2.20261201.00.00").put("hl", "en").put("gl", "IN")
        val body = JSONObject().put("context", JSONObject().put("client", client)).put("query", "$who songs").put("params", "EgIQAQ==")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val text = try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
        Regex("\"videoRenderer\":\\{\"videoId\":\"([\\w-]{11})\"").findAll(text).map { it.groupValues[1] }.distinct().take(10).toList()
    }.getOrDefault(emptyList())
}
