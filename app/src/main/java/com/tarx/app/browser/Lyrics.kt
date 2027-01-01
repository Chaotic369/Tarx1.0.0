package com.tarx.app.browser

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject

/** Lyrics for one song, fetched ahead while a song plays: lrclib.net first, then YouTube Music. Always in Latin letters. */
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

    /** [latin] is what English mode shows. [hindi] is set only for Hindi or Bhojpuri songs whose source already had Devanagari. */
    class Found(val latin: String, val isHindi: Boolean, val hindi: String?)

    private val cache = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.FutureTask<Found?>>()

    /** The lyrics, or null when no source has this song. [video] is its YouTube id, if known. Blocking.
     *  A song is fetched once: a tap during the prefetch joins it, a later tap answers from memory. */
    fun find(title: String, artist: String, seconds: Long, video: String = ""): Found? {
        val key = "$title\n$artist"
        val mine = java.util.concurrent.FutureTask<Found?> { fetch(title, artist, seconds, video) }
        if (cache.size > 40) cache.clear()
        val task = cache.putIfAbsent(key, mine) ?: mine.also { it.run() }
        // a miss is not remembered, so the next tap searches again
        return try { task.get().also { if (it == null) cache.remove(key, task) } } catch (e: java.util.concurrent.ExecutionException) { cache.remove(key, task); throw e.cause ?: e }
    }

    private fun fetch(title: String, artist: String, seconds: Long, video: String = ""): Found? {
        val singer = artist.removeSuffix(" - Topic").takeIf { it != "YouTube" }.orEmpty()
        val names = LyricsMatch.names(title).take(3)
        val queries = names.flatMap { name ->
            listOfNotNull(if (singer.isNotBlank()) "track_name=" + enc(name) + "&artist_name=" + enc(singer) else null, "q=" + enc(name), if (singer.isNotBlank()) "q=" + enc("$name $singer") else null)
        }
        var best: String? = null      // already in Latin letters in the source
        var other: String? = null     // another script, to be romanized
        var looser: String? = null    // song name and length agree, artist unknown
        var top = -1e9
        var otherTop = -1e9
        var looseTop = -1e9
        var devanagari: String? = null   // a trusted entry written in Devanagari
        var devaTop = -1e9
        var last: String? = null      // nearest song name, used only when everything else fails
        var lastTop = -1e9
        var failed: Throwable? = null
        var answered = false
        for (q in queries) {
            val found = runCatching { search(q) }.onFailure { failed = it }.getOrNull() ?: continue
            answered = true
            for (i in 0 until found.length()) {
                val o = found.getJSONObject(i)
                val c = LyricsMatch.Candidate(o.optString("trackName"), o.optString("artistName"), o.optDouble("duration", 0.0).toLong())
                val text = words(o)
                if (text.isBlank()) continue
                val score = LyricsMatch.score(title, singer, seconds, c)
                if (score == null) {
                    LyricsMatch.fallback(title, singer, seconds, c)?.let { if (it > lastTop) { last = text; lastTop = it } }
                    val l = LyricsMatch.loose(title, seconds, c) ?: continue
                    if (l > looseTop) { looser = text; looseTop = l }
                    continue
                }
                if (score > devaTop && LyricsScript.hindiScript(text)) { devanagari = text; devaTop = score }
                if (LyricsMatch.latin(text)) {
                    if (score > top) { best = text; top = score }
                } else if (score > otherTop) { other = text; otherTop = score }
            }
            // an artist matched and the length is close: no need to ask again
            if (top >= 95) break
        }
        best?.let { return found(it, it, devanagari) }
        other?.let { text -> roman(text)?.let { return found(it, text, devanagari) } }
        val fromMusic = runCatching { youtubeMusic(video, names, singer) }.onFailure { failed = it }
        if (fromMusic.isSuccess) answered = true
        fromMusic.getOrNull()?.let { text -> roman(text)?.let { return found(it, text, devanagari) } }
        looser?.let { text -> roman(text)?.let { return found(it, text, devanagari) } }
        last?.let { text -> roman(text)?.let { return found(it, text, devanagari) } }
        if (!answered) failed?.let { throw it }
        return null
    }

    private fun found(latin: String, source: String, devanagari: String?): Found {
        val shown = LyricsClean.paragraphs(LyricsClean.strip(latin))
        // another script (Gurmukhi, Tamil, Urdu...) is never offered in Hindi
        val isHindi = devanagari != null || LyricsScript.hindiScript(source) ||
            (LyricsMatch.latin(source) && LyricsScript.hindiLatin(shown))
        val own = devanagari ?: source.takeIf { LyricsScript.hindiScript(it) }
        return Found(shown, isHindi, own?.let { LyricsClean.paragraphs(LyricsClean.strip(it)) })
    }

    // ---------- Latin letters to Devanagari ----------

    private fun devaLine(line: String): String {
        if (line.isBlank()) return ""
        val link = URL("https://inputtools.google.com/request?itc=hi-t-i0-und&num=1&ie=utf-8&oe=utf-8&text=" + enc(line))
            .openConnection() as HttpURLConnection
        link.connectTimeout = 4000; link.readTimeout = 6000
        return try {
            val reply = link.inputStream.bufferedReader().use { it.readText() }
            LyricsScript.firstAnswer(reply) ?: error("no transliteration")
        } finally { link.disconnect() }
    }

    /** Hinglish to Hindi script, line by line. Null when the service cannot be reached. Blocking. */
    fun toHindi(latin: String): String? {
        val pool = java.util.concurrent.Executors.newFixedThreadPool(6)
        return try {
            val lines = latin.lines()
            val done = HashMap<String, java.util.concurrent.Future<String>>()   // a chorus is asked for once
            lines.forEach { l -> done.getOrPut(l) { pool.submit(java.util.concurrent.Callable { devaLine(l) }) } }
            lines.joinToString("\n") { done.getValue(it).get(20, java.util.concurrent.TimeUnit.SECONDS) }
        } catch (e: Exception) { null } finally { pool.shutdownNow() }
    }

    // ---------- YouTube Music: exact for the playing video, else for the matching song ----------

    private fun music(path: String, body: JSONObject): JSONObject {
        val c = URL("https://music.youtube.com/youtubei/v1/$path?prettyPrint=false").openConnection() as HttpURLConnection
        c.connectTimeout = 4000; c.readTimeout = 6000; c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.setRequestProperty("Origin", "https://music.youtube.com")
        val client = JSONObject().put("clientName", "WEB_REMIX").put("clientVersion", "1.20261201.01.00").put("hl", "en").put("gl", "IN")
        body.put("context", JSONObject().put("client", client))
        return try {
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        } finally { c.disconnect() }
    }

    /** Every object stored under [key], anywhere in the answer. */
    private fun all(node: Any?, key: String, out: MutableList<Any> = mutableListOf()): List<Any> {
        if (node is JSONObject) node.keys().forEach { k -> val v = node.opt(k); if (k == key && v != null) out.add(v); all(v, key, out) }
        else if (node is JSONArray) for (i in 0 until node.length()) all(node.opt(i), key, out)
        return out
    }

    private fun ofVideo(id: String): String? {
        val page = all(music("next", JSONObject().put("videoId", id)), "browseId").map { it.toString() }.firstOrNull { it.startsWith("MPLY") } ?: return null
        val shelf = all(music("browse", JSONObject().put("browseId", page)), "musicDescriptionShelfRenderer").firstOrNull() as? JSONObject ?: return null
        val runs = shelf.optJSONObject("description")?.optJSONArray("runs") ?: return null
        return (0 until runs.length()).joinToString("") { runs.getJSONObject(it).optString("text") }.trim().ifBlank { null }
    }

    private fun youtubeMusic(video: String, names: List<String>, singer: String): String? {
        if (video.isNotEmpty()) ofVideo(video)?.let { return it }
        val name = names.firstOrNull() ?: return null
        val found = music("search", JSONObject().put("query", "$name $singer".trim()).put("params", "EgWKAQIIAWoKEAkQBRAKEAMQBA%3D%3D"))
        var tried = 0
        for (item in all(found, "musicResponsiveListItemRenderer")) {
            val o = item as? JSONObject ?: continue
            val track = all(o.optJSONArray("flexColumns")?.optJSONObject(0), "text").filterIsInstance<String>().firstOrNull() ?: continue
            if (names.none { LyricsMatch.sameName(it, track) }) continue
            val id = o.optJSONObject("playlistItemData")?.optString("videoId").orEmpty()
            if (id.isEmpty() || id == video) continue
            ofVideo(id)?.let { return it }
            if (++tried == 3) break
        }
        return null
    }

    // ---------- any script to Latin letters ----------

    private val DEVA_WORD = Regex("[\\u0900-\\u0963\\u0971-\\u097F]+")

    /** Null when the text cannot be shown in Latin letters (phones older than Android 10). */
    private fun roman(text: String): String? {
        if (LyricsMatch.latin(text)) return text
        if (android.os.Build.VERSION.SDK_INT < 29) return null
        val deva = android.icu.text.Transliterator.getInstance("Devanagari-Latin; Latin-ASCII")
        // Hindi drops the last "a" of a word that ends in a consonant: "tuma" is written "tum".
        val hindi = DEVA_WORD.replace(text) { m ->
            val w = m.value
            val out = deva.transliterate(w.replace("\u0902", "n"))
            if (w.length > 1 && (w.last() in '\u0915'..'\u0939' || w.last() == '\u093C') && out.length > 2 && out.endsWith("a")) out.dropLast(1) else out
        }
        val latin = android.icu.text.Transliterator.getInstance("Any-Latin; Latin-ASCII").transliterate(hindi)
        return latin.takeIf { LyricsMatch.latin(it) }
    }
}
