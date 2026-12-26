package com.tarx.app.browser

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject

/** Plain lyrics for one exact song, fetched only when the person asks. Data: lrclib.net. */
object Lyrics {
    private val STAMP = Regex("\\[\\d+:\\d+(\\.\\d+)?\\]")

    /** Throws when the service cannot be reached, so that is not reported as "no lyrics". */
    private fun search(query: String): JSONArray {
        val link = URL("https://lrclib.net/api/search?$query").openConnection() as HttpURLConnection
        link.connectTimeout = 4000; link.readTimeout = 6000
        link.setRequestProperty("User-Agent", "Tarx/1.0 (Android)")
        return try { JSONArray(link.inputStream.bufferedReader().use { it.readText() }) } finally { link.disconnect() }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun words(o: JSONObject): String {
        val plain = if (o.isNull("plainLyrics")) "" else o.optString("plainLyrics")
        val timed = if (o.isNull("syncedLyrics")) "" else o.optString("syncedLyrics")
        return plain.ifBlank { timed.replace(STAMP, "") }.lines().joinToString("\n") { it.trim() }.trim()
    }

    /** The lyrics, or null when no entry is surely this song in English letters. Blocking. */
    fun find(title: String, artist: String, seconds: Long): String? {
        val singer = artist.removeSuffix(" - Topic").takeIf { it != "YouTube" }.orEmpty()
        val queries = LyricsMatch.names(title).take(3).flatMap { name ->
            listOfNotNull(if (singer.isNotBlank()) "track_name=" + enc(name) + "&artist_name=" + enc(singer) else null, "q=" + enc(name))
        }
        var best: String? = null
        var top = -1e9
        var failed: Throwable? = null
        var answered = false
        for (q in queries) {
            val found = runCatching { search(q) }.onFailure { failed = it }.getOrNull() ?: continue
            answered = true
            for (i in 0 until found.length()) {
                val o = found.getJSONObject(i)
                val score = LyricsMatch.score(title, singer, seconds,
                    LyricsMatch.Candidate(o.optString("trackName"), o.optString("artistName"), o.optDouble("duration", 0.0).toLong())) ?: continue
                if (score <= top) continue
                val text = words(o)
                if (LyricsMatch.latin(text)) { best = text; top = score }
            }
            // an artist matched and the length is close: no need to ask again
            if (top >= 95) break
        }
        if (best == null && !answered) failed?.let { throw it }
        return best
    }
}
