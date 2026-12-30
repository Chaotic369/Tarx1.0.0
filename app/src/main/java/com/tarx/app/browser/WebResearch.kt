package com.tarx.app.browser

import android.net.Uri
import android.text.Html
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Asks several search sources at once, starts reading pages while the other engines are still answering,
 * keeps the passages that answer the question, and checks figures across sites.
 * Used by the quick fetch card and, when Tavily has run out, by place research.
 */
object WebResearch {
    class Hit(val title: String, val url: String, val snippet: String, val from: String) { var score = 0.0 }
    class Found(val card: JSONObject, val evidence: String, val pages: Int)
    class Source(val hit: Hit, val page: PageExtract.Page)
    class Entity(val title: String, val extract: String, val thumb: String, val url: String)
    class Gathered(val sources: List<Source>, val news: List<Hit>, val entity: Entity?, val images: List<PageExtract.Img>)

    private val http = OkHttpClient.Builder().connectTimeout(1500, TimeUnit.MILLISECONDS).callTimeout(3500, TimeUnit.MILLISECONDS).build()
    /** Page reads: a page that cannot load in three seconds is skipped, the others are already in. */
    private val quick = http.newBuilder().callTimeout(3000, TimeUnit.MILLISECONDS).build()
    private const val AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0 Mobile Safari/537.36"
    private const val DESKTOP = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
    private val NEWS = Regex("(?i)\\b(news|latest|today|yesterday|score|result|aaj|khabar)\\b|खबर|आज")
    private val pool = java.util.concurrent.Executors.newCachedThreadPool()

    private fun get(url: String, client: OkHttpClient = http, agent: String = AGENT): String = runCatching {
        client.newCall(Request.Builder().url(url).header("User-Agent", agent).header("Accept-Language", "en-IN,en;q=0.8,hi;q=0.6").build())
            .execute().use { r ->
                val type = r.header("Content-Type").orEmpty()
                if (!r.isSuccessful || !(type.isEmpty() || "text" in type || "xml" in type || "json" in type)) "" else r.peekBody(600_000).string()
            }
    }.getOrDefault("")

    private fun plain(s: String) = Html.fromHtml(s, Html.FROM_HTML_MODE_LEGACY).toString().replace(Regex("\\s+"), " ").trim()
    private fun tokens(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+"))
    fun host(u: String) = Uri.parse(u).host.orEmpty().removePrefix("www.").lowercase()

    // ---- who is worth believing -------------------------------------------------------------------------------

    private val NEWS_SITES = listOf("bbc.com", "bbc.co.uk", "reuters.com", "apnews.com", "thehindu.com", "indianexpress.com", "ndtv.com", "hindustantimes.com",
        "timesofindia.indiatimes.com", "livemint.com", "economictimes.indiatimes.com", "theguardian.com", "nytimes.com", "bloomberg.com", "aajtak.in",
        "news18.com", "indiatoday.in", "business-standard.com", "espncricinfo.com", "cricbuzz.com", "pib.gov.in")
    private val WEAK_SITES = listOf("quora.com", "pinterest.com", "facebook.com", "instagram.com", "tiktok.com", "twitter.com", "x.com", "linkedin.com",
        "scribd.com", "slideshare.net", "chegg.com", "brainly.in", "brainly.com", "answers.com")

    /** "Official", "Reference", "News" or "". Shown next to a source so the person can weigh it. */
    fun label(url: String): String {
        val h = host(url)
        return when {
            h.endsWith(".gov") || h.endsWith(".gov.in") || h.endsWith(".nic.in") || h.endsWith(".edu") || h.endsWith(".ac.in") || h.endsWith(".edu.in") ||
                h.endsWith("who.int") || h.endsWith("un.org") -> "Official"
            h.endsWith("wikipedia.org") || h.endsWith("britannica.com") -> "Reference"
            NEWS_SITES.any { h == it || h.endsWith(".$it") } -> "News"
            else -> ""
        }
    }

    fun trust(url: String): Double {
        val h = host(url)
        return when (label(url)) {
            "Official" -> 0.6; "Reference" -> 0.5; "News" -> 0.35
            else -> if (WEAK_SITES.any { h == it || h.endsWith(".$it") }) -0.5 else 0.0
        }
    }

    private fun readable(url: String): Boolean {
        val h = host(url)
        return "news.google.com" !in url && h != "youtube.com" && h != "m.youtube.com" && h != "youtu.be" && !h.endsWith("instagram.com") &&
            !h.endsWith("facebook.com") && !h.endsWith("tiktok.com") && !h.contains("pinterest") && !url.substringBefore('?').lowercase().endsWith(".pdf")
    }

    // ---- search engines ---------------------------------------------------------------------------------------

    private fun rss(xml: String, from: String): List<Hit> = Regex("(?s)<item>(.*?)</item>").findAll(xml).take(8).mapNotNull { m ->
        fun tag(t: String) = Regex("(?s)<$t[^>]*>(.*?)</$t>").find(m.groupValues[1])?.groupValues?.get(1)
            ?.removePrefix("<![CDATA[")?.removeSuffix("]]>").orEmpty()
        val url = plain(tag("link"))
        if (!url.startsWith("http")) null else Hit(plain(tag("title")), url, plain(plain(tag("description"))), from)
    }.toList()

    private fun unwrap(raw: String): String {
        var url = raw.replace("&amp;", "&")
        if ("uddg=" in url) url = Uri.decode(url.substringAfter("uddg=").substringBefore("&"))
        if (url.startsWith("//")) url = "https:$url"
        return url
    }

    private fun duck(q: String): List<Hit> {
        val html = get("https://html.duckduckgo.com/html/?q=" + Uri.encode(q))
        val links = Regex("(?s)class=\"result__a\" href=\"([^\"]+)\"[^>]*>(.*?)</a>").findAll(html).take(8).toList()
        val snippets = Regex("(?s)class=\"result__snippet\"[^>]*>(.*?)</a>").findAll(html).map { plain(it.groupValues[1]) }.toList()
        val found = links.mapIndexedNotNull { i, m ->
            val url = unwrap(m.groupValues[1])
            if (!url.startsWith("http") || "duckduckgo.com/y.js" in url) null else Hit(plain(m.groupValues[2]), url, snippets.getOrElse(i) { "" }, "DuckDuckGo")
        }
        return found.ifEmpty { duckLite(q) }   // the main page sometimes answers with a check instead of results
    }

    private fun duckLite(q: String): List<Hit> {
        val html = get("https://lite.duckduckgo.com/lite/?q=" + Uri.encode(q))
        val links = Regex("(?s)<a[^>]*href=\"([^\"]+)\"[^>]*class=['\"]result-link['\"][^>]*>(.*?)</a>").findAll(html).take(8).toList()
        val snippets = Regex("(?s)<td[^>]*class=['\"]result-snippet['\"][^>]*>(.*?)</td>").findAll(html).map { plain(it.groupValues[1]) }.toList()
        return links.mapIndexedNotNull { i, m ->
            val url = unwrap(m.groupValues[1])
            if (!url.startsWith("http")) null else Hit(plain(m.groupValues[2]), url, snippets.getOrElse(i) { "" }, "DuckDuckGo")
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

    /** A short "who or what is this" panel, only when the question names the article's subject outright. */
    fun entity(q: String): Entity? {
        try {
            val found = JSONObject(get("https://en.wikipedia.org/w/api.php?action=query&list=search&format=json&srlimit=1&srsearch=" + Uri.encode(q)))
                .getJSONObject("query").getJSONArray("search")
            if (found.length() == 0) return null
            val title = found.getJSONObject(0).getString("title")
            val own = tokens(title).filter { it.length > 2 }
            val asked = tokens(q).toSet()
            if (own.isEmpty() || !own.all { it in asked }) return null
            val o = JSONObject(get("https://en.wikipedia.org/api/rest_v1/page/summary/" + Uri.encode(title.replace(' ', '_'))))
            if (o.optString("type") == "disambiguation" || o.optString("extract").length < 40) return null
            return Entity(title, o.optString("extract"), o.optJSONObject("thumbnail")?.optString("source").orEmpty(),
                o.optJSONObject("content_urls")?.optJSONObject("desktop")?.optString("page").orEmpty())
        } catch (e: Exception) { return null }
    }

    // ---- pictures ---------------------------------------------------------------------------------------------

    private val NOT_A_PICTURE = Regex("(?i)(?<![a-z])(?:logo|icon|sprite|avatar|favicon|placeholder)(?![a-z])|googlelogo|\\.svg|gstatic\\.com/images|google\\.com/images|googlelogo")

    fun usablePicture(url: String) = url.startsWith("https://") && !NOT_A_PICTURE.containsMatchIn(url)

    private val FILLER = setOf("the", "and", "for", "with", "what", "who", "how", "when", "where", "latest", "news", "today", "about", "show", "tell", "photo", "photos", "image", "images", "picture", "pictures", "pic", "pics", "of", "explained", "detail", "details", "kya", "hai")

    private fun plainJson(s: String) = s.replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    /** Image search thumbnails (quick to load) with their titles, best title matches first. */
    private fun bing(words: List<String>, query: String): List<PageExtract.Img> {
        val html = get("https://www.bing.com/images/async?first=0&count=35&adlt=strict&q=" + Uri.encode(query), agent = DESKTOP)
        // each result carries its details as escaped JSON in an m="..." attribute, in no promised order
        val all = Regex("\\bm=\"(\\{[^\"]+\\})\"").findAll(html).mapNotNull { m ->
            runCatching { JSONObject(plainJson(m.groupValues[1])) }.getOrNull()
        }.map { PageExtract.Img(it.optString("turl"), it.optString("t").replace(Regex("[\\uE000\\uE001]"), "").trim(), it.optString("purl")) to it.optString("murl") }
            .filter { usablePicture(it.first.url) && !NOT_A_PICTURE.containsMatchIn(it.second) }.toList()
        return relevant(all.map { it.first }, words)
    }

    private val OFF_TOPIC = setOf("meme", "quotes", "clipart", "cartoon", "drawing", "sketch", "poster", "template", "coloring", "vector", "status", "shayari")

    /** Only pictures whose title names what was asked: every word of a short name, two thirds of a long one. The exact phrase comes first. */
    private fun relevant(all: List<PageExtract.Img>, words: List<String>): List<PageExtract.Img> {
        fun stem(w: String) = if (w.length > 3) w.removeSuffix("s") else w
        val asked = words.map(::stem)
        if (asked.isEmpty()) return all
        val phrase = asked.joinToString(" ")
        val scored = all.mapNotNull { img ->
            val t = tokens(img.caption).map(::stem)
            if (t.any { it in OFF_TOPIC && it !in asked }) return@mapNotNull null
            val hit = asked.count { it in t }
            val exact = " $phrase " in " ${t.joinToString(" ")} "
            Triple(img, hit, hit + if (exact) asked.size else 0)
        }
        val need = if (asked.size <= 2) asked.size else (asked.size * 2 + 2) / 3
        val good = scored.filter { it.second >= need }
            .ifEmpty { if (asked.size > 2) scored.filter { it.second * 2 >= asked.size } else emptyList() }
        return good.sortedByDescending { it.third }.map { it.first }.distinctBy { PageExtract.stem(it.url) }
    }

    /** Wikimedia Commons: a plain data service, so it still answers when the image search page changes or refuses. */
    private fun commons(query: String): List<PageExtract.Img> = runCatching {
        val pages = JSONObject(get("https://commons.wikimedia.org/w/api.php?action=query&format=json&generator=search&gsrnamespace=6&gsrlimit=12" +
            "&prop=imageinfo&iiprop=url&iiurlwidth=480&gsrsearch=" + Uri.encode("$query filetype:bitmap"))).getJSONObject("query").getJSONObject("pages")
        pages.keys().asSequence().map { pages.getJSONObject(it) }.sortedBy { it.optInt("index") }.mapNotNull { p ->
            val info = p.optJSONArray("imageinfo")?.optJSONObject(0) ?: return@mapNotNull null
            val thumb = info.optString("thumburl").takeIf { usablePicture(it) } ?: return@mapNotNull null
            val name = p.optString("title").removePrefix("File:").substringBeforeLast('.').replace('_', ' ')
            PageExtract.Img(thumb, name, info.optString("descriptionurl"))
        }.toList()
    }.getOrDefault(emptyList())

    /** Pictures with their captions and the page they came from. Both sources are asked at once. */
    fun pictureSet(q: String, max: Int = 6): List<PageExtract.Img> {
        val words = tokens(q).filter { it.length > 1 && it !in FILLER }.distinct()
        val query = words.joinToString(" ").ifBlank { q }
        val spare = pool.submit<List<PageExtract.Img>> { commons(query) }
        val found = bing(words, query)
        if (found.size >= minOf(3, max)) return found.take(max)
        return (found + relevant(runCatching { spare.get(2500, TimeUnit.MILLISECONDS) }.getOrDefault(emptyList()), words)).distinctBy { PageExtract.stem(it.url) }.take(max)
    }

    fun pictures(q: String, max: Int = 6): List<String> = pictureSet(q, max).map { it.url }

    /** Picture addresses for sending: the full-size original of each matching result first, its thumbnail as the spare. */
    fun photoUrls(q: String, max: Int = 4): List<String> {
        val words = tokens(q).filter { it.length > 1 && it !in FILLER }.distinct()
        val query = words.joinToString(" ").ifBlank { q }
        val html = get("https://www.bing.com/images/async?first=0&count=35&adlt=strict&q=" + Uri.encode(query), agent = DESKTOP)
        val all = Regex("\\bm=\"(\\{[^\"]+\\})\"").findAll(html).mapNotNull { m ->
            runCatching { JSONObject(plainJson(m.groupValues[1])) }.getOrNull()
        }.map { PageExtract.Img(it.optString("turl"), it.optString("t").replace(Regex("[\\uE000\\uE001]"), "").trim(), it.optString("purl")) to it.optString("murl") }
            .filter { usablePicture(it.first.url) }.toList()
        val full = all.associate { it.first.url to it.second }
        val good = relevant(all.map { it.first }, words).take(max)
        val found = good.flatMap { listOf(full[it.url].orEmpty(), it.url) }.filter { usablePicture(it) }
        return found.ifEmpty { pictures(q, max) }
    }

    /** The bytes of one picture, or null when it is not a picture, is over 8 MB or is too slow. */
    fun photoBytes(url: String): Pair<ByteArray, String>? = runCatching {
        http.newBuilder().callTimeout(6000, TimeUnit.MILLISECONDS).build()
            .newCall(Request.Builder().url(url).header("User-Agent", AGENT).build()).execute().use { r ->
                val type = r.header("Content-Type").orEmpty().substringBefore(';').trim().lowercase()
                val source = r.body?.source()
                if (!r.isSuccessful || type !in setOf("image/jpeg", "image/png", "image/webp") || source == null || source.request(8_000_001L)) null
                else source.buffer.readByteArray() to type
            }
    }.getOrNull()

    // ---- the research itself ----------------------------------------------------------------------------------

    /**
     * Searches, reads and ranks. A page starts loading the moment the first engine names it. Whatever is read when
     * the slowest page times out is what comes back, so one slow site never holds the answer.
     */
    suspend fun gather(q: String, limit: Int = 7, step: (String) -> Unit = {}, early: (List<Hit>) -> Unit = {}): Gathered = coroutineScope {
        val scope = this
        val words = PageExtract.terms(q).ifEmpty { tokens(q).filter { it.length > 1 } }
        step("Searching: $q")
        val reads = java.util.concurrent.ConcurrentHashMap<String, Deferred<PageExtract.Page?>>()
        fun read(h: Hit): Deferred<PageExtract.Page?> = reads.computeIfAbsent(h.url) {
            scope.async(Dispatchers.IO) {
                PageExtract.read(get(h.url, quick), h.url, words)?.also { step("Read " + host(h.url)) }
            }
        }
        val engines = mutableListOf<Pair<String, () -> List<Hit>>>(
            "DuckDuckGo" to { duck(q) },
            "Bing" to { rss(get("https://www.bing.com/search?format=rss&q=" + Uri.encode(q)), "Bing") },
            "Wikipedia" to { wiki(q) },
        )
        if (NEWS.containsMatchIn(q)) engines += "Google News" to {
            rss(get("https://news.google.com/rss/search?hl=en-IN&gl=IN&ceid=IN:en&q=" + Uri.encode(q)), "Google News")
        }
        val pictures = async(Dispatchers.IO) { runCatching { pictureSet(q, 8) }.getOrDefault(emptyList()) }
        val about = async(Dispatchers.IO) { entity(q) }
        val first = AtomicBoolean(false)
        val lists = engines.map { (name, find) ->
            async(Dispatchers.IO) {
                find().also { hits ->
                    step("$name: ${hits.size} results")
                    if (hits.isNotEmpty() && first.compareAndSet(false, true)) {
                        early(hits)
                        hits.filter { readable(it.url) }.sortedByDescending { trust(it.url) }.take(4).forEach { read(it) }
                    }
                }
            }
        }.awaitAll()

        val merged = LinkedHashMap<String, Hit>()
        for (list in lists) list.forEachIndexed { rank, h ->
            val kept = merged.getOrPut(h.url.substringBefore('#').trimEnd('/')) { h }
            kept.score += 1.0 / (rank + 2)   // found high up, or by several engines
        }
        val best = merged.values.sortedByDescending { h -> h.score + trust(h.url) + 0.1 * words.count { h.title.contains(it, true) } }
        val open = best.filter { readable(it.url) }.take(limit)
        if (open.isNotEmpty()) step("Opening ${open.size} pages")
        open.forEach { read(it) }
        val sources = open.mapNotNull { h -> reads[h.url]?.await()?.let { Source(h, it) } }
        reads.filterKeys { k -> open.none { it.url == k } }.values.forEach { it.cancel() }
        Gathered(sources, best.filter { "news.google.com" in it.url }.take(5), about.await(), pictures.await())
    }

    /** One list of captioned pictures: the subject's own photo first, then pictures from the pages read, then image search. */
    private fun collect(read: List<Source>, extra: List<PageExtract.Img>, words: List<String>, max: Int): List<PageExtract.Img> {
        fun hit(i: PageExtract.Img) = words.count { (i.caption + " " + i.url.substringAfterLast('/')).lowercase().contains(it) }
        val all = ArrayList<PageExtract.Img>()
        read.forEach { all += PageExtract.relevant(it.page.images, words, 2) }
        all += extra
        return all.filter { usablePicture(it.url) }.distinctBy { PageExtract.stem(it.url) }.sortedByDescending { hit(it) }.take(max)
    }

    private val NUM = Regex("\\d[\\d,]*(?:\\.\\d+)?")
    private fun numbers(s: String) = NUM.findAll(s).map { it.value.replace(",", "").trimEnd('.') }.filter { it.length >= 2 }.toSet()

    /** Null when nothing could be read, so the caller can use the real browser instead. */
    suspend fun run(q: String, early: (JSONObject) -> Unit, step: (String) -> Unit): Found? {
        val words = PageExtract.terms(q).ifEmpty { tokens(q).filter { it.length > 1 } }
        val shown = AtomicBoolean(false)
        val g = gather(q, 7, step) { hits ->
            // Show the first engine's summaries at once; the pages that are read replace them.
            val useful = hits.filter { it.snippet.length >= 40 }.take(4)
            if (useful.isNotEmpty() && shown.compareAndSet(false, true)) {
                val list = JSONArray()
                useful.forEach { list.put(JSONObject().put("title", it.title).put("url", it.url).put("snippet", it.snippet)) }
                early(JSONObject().put("url", useful.first().url).put("results", list).put("query", q).put("research", true).put("text", ""))
            }
        }
        val read = g.sources
        val news = g.news
        if (read.isEmpty() && news.isEmpty()) return null
        step("Cross-checking figures")

        // A figure that two different sites state is worth more than one that only one site states.
        val sites = HashMap<String, MutableSet<String>>()
        val lines = ArrayList<Triple<String, String, Int>>()
        for (s in read) for (line in Facts.sentences(s.page.text.replace("• ", ""))) {
            val hits = words.count { line.contains(it, true) }
            if (hits == 0) continue
            numbers(line).forEach { sites.getOrPut(it) { HashSet() }.add(host(s.hit.url)) }
            if (line.length in 40..220 && line.any { it.isDigit() }) lines += Triple(line, s.hit.url, hits)
        }
        class Fact(val text: String, val url: String, val support: Int, val hits: Int)
        val facts = lines.distinctBy { it.first.lowercase() }
            .map { (t, u, h) -> Fact(t, u, numbers(t).maxOfOrNull { sites[it]?.size ?: 1 } ?: 1, h) }
            .sortedWith(compareByDescending<Fact> { it.support }.thenByDescending { it.hits }).take(12)

        val results = JSONArray()
        val evidence = StringBuilder()
        val confirmed = facts.filter { it.support >= 2 }
        if (confirmed.isNotEmpty()) {
            evidence.append("CROSS-CHECK (figures stated by more than one site):\n")
            confirmed.forEach { evidence.append("- ").append(it.text).append(" (").append(it.support).append(" sites)\n") }
        }
        read.forEachIndexed { i, s ->
            val tag = label(s.hit.url)
            results.put(JSONObject().put("title", s.hit.title.ifBlank { s.page.title }).put("url", s.hit.url).put("snippet", s.page.text.replace("• ", "").take(800))
                .put("image", s.page.images.firstOrNull()?.url.orEmpty()).put("label", tag).put("date", s.page.date))
            evidence.append("\n[").append(i + 1).append("] ").append(s.hit.title.ifBlank { s.page.title }).append(" (").append(s.hit.url).append(')')
            if (tag.isNotEmpty()) evidence.append(" [").append(tag).append(']')
            if (s.page.date.isNotEmpty()) evidence.append(" ").append(s.page.date)
            evidence.append('\n').append(s.page.evidence).append('\n')
        }
        for (h in news) evidence.append("\nheadline: ").append(h.title).append(" - ").append(h.snippet.take(200))
        if (read.isEmpty()) for (h in news) results.put(JSONObject().put("title", h.title).put("url", h.url).put("snippet", h.snippet))
        step("Writing the answer")

        val extra = (g.entity?.takeIf { it.thumb.isNotBlank() }?.let { listOf(PageExtract.Img(it.thumb, it.title, it.url)) }.orEmpty()) + g.images
        val pictures = JSONArray()
        collect(read, extra, words, 8).forEach { pictures.put(JSONObject().put("u", it.url).put("c", it.caption).put("s", it.page)) }
        val factList = JSONArray()
        facts.forEach { factList.put(JSONObject().put("text", it.text).put("url", it.url).put("support", it.support)) }
        val card = JSONObject().put("url", (read.firstOrNull()?.hit ?: news.first()).url).put("results", results).put("images", pictures)
            .put("facts", factList).put("query", q).put("research", true).put("text", "")
        g.entity?.let { card.put("entity", JSONObject().put("title", it.title).put("extract", Facts.sentences(it.extract).take(2).joinToString(" ").ifBlank { it.extract.take(240) }).put("thumb", it.thumb).put("url", it.url)) }
        read.firstOrNull { it.page.steps.size >= 3 }?.let { card.put("steps", JSONArray(it.page.steps)) }
        read.firstOrNull { it.page.headings.size >= 3 }?.let { card.put("outline", JSONArray(it.page.headings.take(8))) }
        return Found(card, evidence.toString(), read.size)
    }
}
