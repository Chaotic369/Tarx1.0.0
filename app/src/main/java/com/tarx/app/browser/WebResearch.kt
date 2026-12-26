package com.tarx.app.browser

import android.net.Uri
import android.text.Html
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** Asks several search sources at once, opens the best pages and keeps the passages that answer the question. */
object WebResearch {
    private class Hit(val title: String, val url: String, val snippet: String, val from: String) { var score = 0.0 }
    class Found(val card: JSONObject, val evidence: String, val pages: Int)

    private val http = OkHttpClient.Builder().connectTimeout(1500, TimeUnit.MILLISECONDS).callTimeout(2500, TimeUnit.MILLISECONDS).build()
    private val quick = http.newBuilder().callTimeout(1500, TimeUnit.MILLISECONDS).build()
    private const val AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"
    private val NEWS = Regex("(?i)\\b(news|latest|today|yesterday|score|result|aaj|khabar)\\b|खबर|आज")

    private fun get(url: String, client: OkHttpClient = http, agent: String = AGENT): String = runCatching {
        client.newCall(Request.Builder().url(url).header("User-Agent", agent).header("Accept-Language", "en-IN,en;q=0.8,hi;q=0.6").build())
            .execute().use { r ->
                val type = r.header("Content-Type").orEmpty()
                if (!r.isSuccessful || !(type.isEmpty() || "text" in type || "xml" in type || "json" in type)) "" else r.peekBody(700_000).string()
            }
    }.getOrDefault("")

    private fun plain(s: String) = Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString().replace(Regex("\\s+"), " ").trim()

    private fun rss(xml: String, from: String): List<Hit> = Regex("(?s)<item>(.*?)</item>").findAll(xml).take(8).mapNotNull { m ->
        fun tag(t: String) = Regex("(?s)<$t[^>]*>(.*?)</$t>").find(m.groupValues[1])?.groupValues?.get(1)
            ?.removePrefix("<![CDATA[")?.removeSuffix("]]>").orEmpty()
        val url = plain(tag("link"))
        if (!url.startsWith("http")) null else Hit(plain(tag("title")), url, plain(plain(tag("description"))), from)
    }.toList()

    private fun duck(q: String): List<Hit> {
        val html = get("https://html.duckduckgo.com/html/?q=" + Uri.encode(q))
        val links = Regex("(?s)class=\"result__a\" href=\"([^\"]+)\"[^>]*>(.*?)</a>").findAll(html).take(8).toList()
        val snippets = Regex("(?s)class=\"result__snippet\"[^>]*>(.*?)</a>").findAll(html).map { plain(it.groupValues[1]) }.toList()
        return links.mapIndexedNotNull { i, m ->
            var url = m.groupValues[1].replace("&amp;", "&")
            if ("uddg=" in url) url = Uri.decode(url.substringAfter("uddg=").substringBefore("&"))
            if (!url.startsWith("http") || "duckduckgo.com/y.js" in url) null
            else Hit(plain(m.groupValues[2]), url, snippets.getOrElse(i) { "" }, "DuckDuckGo")
        }
    }

    private fun wiki(q: String): List<Hit> = runCatching {
        val found = JSONObject(get("https://en.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=2&srsearch=" + Uri.encode(q)))
            .getJSONObject("query").getJSONArray("search")
        (0 until found.length()).map { i ->
            val o = found.getJSONObject(i)
            Hit(o.getString("title"), "https://en.wikipedia.org/wiki/" + Uri.encode(o.getString("title").replace(' ', '_')), plain(o.optString("snippet")), "Wikipedia")
        }
    }.getOrDefault(emptyList())

    private val NOT_A_PICTURE = Regex("(?i)(?<![a-z])(?:logo|icon|sprite|avatar|favicon|placeholder)(?![a-z])|googlelogo|\\.svg|gstatic\\.com/images|google\\.com/images|googlelogo")

    fun usablePicture(url: String) = url.startsWith("https://") && !NOT_A_PICTURE.containsMatchIn(url)

    private val FILLER = setOf("the", "and", "for", "with", "what", "who", "how", "when", "where", "latest", "news", "today", "about", "show", "tell", "photo", "photos", "image", "images", "picture", "pictures", "pic", "pics", "of", "explained", "detail", "details", "kya", "hai")

    private const val DESKTOP = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
    private val pool = java.util.concurrent.Executors.newCachedThreadPool()

    private fun tokens(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+"))

    /** Image search thumbnails (quick to load), best title matches first. */
    private fun bing(words: List<String>, query: String): List<String> {
        val html = get("https://www.bing.com/images/async?first=0&count=35&q=" + Uri.encode(query), agent = DESKTOP)
        // each result carries its details as escaped JSON in an m="..." attribute, in no promised order
        val all = Regex("\\bm=\"(\\{[^\"]+\\})\"").findAll(html).mapNotNull { m ->
            runCatching { JSONObject(plainJson(m.groupValues[1])) }.getOrNull()
        }.map { Triple(it.optString("murl"), it.optString("turl"), it.optString("t")) }
            .filter { usablePicture(it.second) && !NOT_A_PICTURE.containsMatchIn(it.first) }.toList()
        val scored = all.map { (_, thumb, title) -> val t = tokens(title).toSet(); thumb to words.count { it in t } }
        // titles naming most of what was asked; only if there are none, half of it. No picture is better than a wrong one.
        val good = scored.filter { it.second > 0 && it.second * 3 >= words.size * 2 }
            .ifEmpty { scored.filter { it.second > 0 && it.second * 2 >= words.size } }
        return good.sortedByDescending { it.second }.map { it.first }.distinct()
    }

    private fun plainJson(s: String) = s.replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    /** Wikimedia Commons: a plain data service, so it still answers when the image search page changes or refuses. */
    private fun commons(query: String): List<String> = runCatching {
        val pages = JSONObject(get("https://commons.wikimedia.org/w/api.php?action=query&format=json&generator=search&gsrnamespace=6&gsrlimit=12" +
            "&prop=imageinfo&iiprop=url&iiurlwidth=480&gsrsearch=" + Uri.encode("$query filetype:bitmap"))).getJSONObject("query").getJSONObject("pages")
        pages.keys().asSequence().map { pages.getJSONObject(it) }.sortedBy { it.optInt("index") }
            .mapNotNull { it.optJSONArray("imageinfo")?.optJSONObject(0)?.optString("thumburl") }.filter { usablePicture(it) }.toList()
    }.getOrDefault(emptyList())

    /** Both sources are asked at once. */
    fun pictures(q: String, max: Int = 6): List<String> {
        val words = tokens(q).filter { it.length > 1 && it !in FILLER }.distinct()
        val query = words.joinToString(" ").ifBlank { q }
        val spare = pool.submit<List<String>> { commons(query) }
        val found = bing(words, query)
        if (found.size >= minOf(3, max)) return found.take(max)
        return (found + runCatching { spare.get() }.getOrDefault(emptyList())).distinct().take(max)
    }

    /** The passages of a page that mention the most asked words, in page order. */
    private fun passages(html: String, words: List<String>): String {
        val text = html.replace(Regex("(?is)<(script|style|noscript|svg|nav|header|footer|aside|form)\\b.*?</\\1>"), " ")
            .replace(Regex("(?i)</(p|li|h[1-6]|tr|div)>|<br[^>]*>"), "\u0001")
        val parts = text.split('\u0001').asSequence().take(1500)
            .map { plain(it) }.filter { it.length >= 50 }.distinct().toList()
        return parts.indices.map { it to words.count { w -> parts[it].contains(w, true) } }
            .filter { it.second > 0 }.sortedByDescending { it.second }.take(9).map { it.first }.sorted()
            .joinToString("\n") { parts[it].take(700) }.take(3600)
    }

    /** Null when nothing could be read, so the caller can use the real browser instead. */
    suspend fun run(q: String, early: (JSONObject) -> Unit, step: (String) -> Unit): Found? = coroutineScope {
        val shown = java.util.concurrent.atomic.AtomicBoolean(false)
        val words = q.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.length > 2 }.distinct()
        step("Searching: $q")
        val sources = mutableListOf<Pair<String, () -> List<Hit>>>(
            "DuckDuckGo" to { duck(q) },
            "Bing" to { rss(get("https://www.bing.com/search?format=rss&q=" + Uri.encode(q)), "Bing") },
            "Wikipedia" to { wiki(q) },
        )
        if (NEWS.containsMatchIn(q)) sources += "Google News" to {
            rss(get("https://news.google.com/rss/search?hl=en-IN&gl=IN&ceid=IN:en&q=" + Uri.encode(q)), "Google News")
        }
        val found = async(Dispatchers.IO) { pictures(q) }
        val lists = sources.map { (name, find) ->
            async(Dispatchers.IO) {
                find().also { hits ->
                    step("$name: ${hits.size} results")
                    // Show the first engine's summaries at once; the pages that are read replace them.
                    val useful = hits.filter { it.snippet.length >= 40 }.take(4)
                    if (useful.isNotEmpty() && shown.compareAndSet(false, true)) {
                        val list = JSONArray()
                        useful.forEach { list.put(JSONObject().put("title", it.title).put("url", it.url).put("snippet", it.snippet)) }
                        early(JSONObject().put("url", useful.first().url).put("results", list).put("query", q).put("research", true).put("text", ""))
                    }
                }
            }
        }.awaitAll()
        val merged = LinkedHashMap<String, Hit>()
        for (list in lists) list.forEachIndexed { rank, h ->
            val kept = merged.getOrPut(h.url.substringBefore('#').trimEnd('/')) { h }
            kept.score += 1.0 / (rank + 2)   // found high up, or by several engines
        }
        val best = merged.values.sortedByDescending { h -> h.score + 0.1 * words.count { h.title.contains(it, true) } }
        // Google News links are redirect pages with no text of their own.
        val open = best.filter { "news.google.com" !in it.url && "youtube.com" !in it.url }.take(7)
        if (open.isNotEmpty()) step("Opening ${open.size} pages")
        val covers = java.util.concurrent.ConcurrentHashMap<String, String>()   // each page's own preview picture
        val read = open.map { h ->
            async(Dispatchers.IO) {
                val html = get(h.url, quick)
                val body = passages(html, words)
                Regex("(?i)<meta[^>]+property=[\"']og:image[\"'][^>]+content=[\"'](https://[^\"']+)").find(html)
                    ?.let { covers[h.url] = it.groupValues[1].replace("&amp;", "&") }
                if (body.isNotEmpty()) step("Read " + Uri.parse(h.url).host.orEmpty().removePrefix("www."))
                h to body
            }
        }.awaitAll().filter { it.second.isNotEmpty() }.take(7)
        val news = best.filter { "news.google.com" in it.url }.take(5)
        if (read.isEmpty() && news.isEmpty()) return@coroutineScope null
        val results = JSONArray()
        val evidence = StringBuilder()
        read.forEachIndexed { i, (h, body) ->
            results.put(JSONObject().put("title", h.title).put("url", h.url).put("snippet", body.take(800)).put("image", covers[h.url].orEmpty()))
            evidence.append("\n[").append(i + 1).append("] ").append(h.title).append(" (").append(h.url).append(")\n").append(body).append('\n')
        }
        for (h in news) evidence.append("\nheadline: ").append(h.title).append(" - ").append(h.snippet.take(200))
        if (read.isEmpty()) for (h in news) results.put(JSONObject().put("title", h.title).put("url", h.url).put("snippet", h.snippet))
        step("Writing the answer")
        // Sentences with a number that mention the question: the things people usually came for.
        val facts = JSONArray()
        read.flatMap { (h, body) -> body.split(Regex("(?<=[.!?।])\\s+|\n")).map { it.trim() to h } }
            .filter { (s, _) -> s.length in 40..220 && s.any { it.isDigit() } && words.any { s.contains(it, true) } }
            .distinctBy { it.first.lowercase() }
            .sortedByDescending { (s, _) -> words.count { s.contains(it, true) } }
            .take(12).forEach { (s, h) -> facts.put(JSONObject().put("text", s).put("url", h.url)) }
        val images = JSONArray(found.await().take(3))
        Found(JSONObject().put("url", (read.firstOrNull()?.first ?: news.first()).url).put("results", results).put("images", images).put("facts", facts).put("query", q).put("research", true).put("text", ""), evidence.toString(), read.size)
    }
}
