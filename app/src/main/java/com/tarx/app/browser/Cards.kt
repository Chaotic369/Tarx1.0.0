package com.tarx.app.browser

import android.text.Html
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray
import org.json.JSONObject

/** Special answer cards. Each returns null when it does not apply or has no data, so normal search runs. */
object Cards {
    private fun get(url: String): String = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 2000; c.readTimeout = 2000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) Chrome/124.0 Mobile Safari/537.36")
        try { c.inputStream.bufferedReader().use { r ->
            val out = StringBuilder(); val buf = CharArray(8192)
            while (out.length < 1_500_000) { val n = r.read(buf); if (n < 0) break; out.append(buf, 0, n) }
            out.toString()
        } } finally { c.disconnect() }
    }.getOrDefault("")

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun plain(s: String) = Html.fromHtml(s.replace("<![CDATA[", "").replace("]]>", ""), Html.FROM_HTML_MODE_LEGACY).toString().replace(Regex("\\s+"), " ").trim()
    private fun row(top: String, body: String, url: String = "") = JSONObject().put("top", top).put("body", body).put("url", url)
    private fun card(kind: String, title: String, rows: List<JSONObject> = emptyList()) = JSONObject().put("kind", kind).put("title", title).put("rows", JSONArray(rows))
    private fun strip(q: String, words: String) = q.replace(Regex("(?i)\\b($words|graph|chart|map|timeline|history|kya|hai|ka|ki|ke|of|the|show|dikhao|batao|me|about)\\b|[?!]"), " ").replace(Regex("\\s+"), " ").trim()
    private fun has(q: String, words: String) = Regex("(?i)\\b($words)\\b").containsMatchIn(q)

    private val NEAR = "near me|nearby|nearest|ke paas|paas mein"
    private val WHERE = "where is|where's|kahan hai|kaha hai|kahan par|kidhar|location|address of|$NEAR"

    /** True for "cafes near me": the phone's position is needed. */
    fun nearMe(q: String) = has(q, NEAR)

    fun find(q: String, at: android.location.Location? = null): JSONObject? = runCatching {
        TrainCard.find(q) ?: calculator(q) ?: currency(q) ?: when {
            has(q, PICS) -> images(strip(q, "$PICS|her|his|their"))
            has(q, WHERE) -> place(q, at)
            has(q, "video") -> video(strip(q, "video|play"))
            has(q, "vs|versus") && !has(q, "score|match") -> compare(q)
            has(q, "news|khabar|headlines") -> news(strip(q, "news|khabar|headlines|latest|today|aaj"))
            has(q, "price|kimat|keemat") -> price(strip(q, "price|kimat|keemat|in|india"))
            has(q, "how to|how do i|how can i|step by step|recipe|kaise banaye|kaise banate|steps") -> steps(q)
            has(q, "who is|kaun hai|kaun tha") -> about(strip(q, "who is|kaun|tha"))
            else -> null
        }
    }.getOrNull()

    private val PICS = "image|images|photo|photos|picture|pictures|pic|pics|tasveer"

    /** Pictures already on a card, per subject, so "show other photos" brings new ones. */
    private val shownPics = HashMap<String, MutableSet<String>>()
    private var lastPicName = ""

    @Synchronized private fun images(asked: String): JSONObject? {
        val name = asked.replace(Regex("(?i)\\b(other|others|more|another|new|different|next|some|aur|dusri|doosri|naya|nayi)\\b"), " ")
            .replace(Regex("\\s+"), " ").trim().ifEmpty { lastPicName }
        if (name.isEmpty()) return null
        lastPicName = name
        val cover = java.util.concurrent.CompletableFuture.supplyAsync { runCatching { picture(name) }.getOrDefault("") }
        val more = WebResearch.pictures(name, 30)
        val all = (listOf(cover.join()) + more).filter { it.isNotBlank() }.distinct()
        val shown = shownPics.getOrPut(name.lowercase()) { HashSet() }
        if (all.all { it in shown }) shown.clear()   // every picture has been seen: start over
        val found = all.filter { it !in shown }.take(8)
        shown += found
        return if (found.isEmpty()) null else card("images", name).put("images", JSONArray(found))
    }

    private fun calculator(q: String): JSONObject? {
        val s = q.lowercase().replace(",", "").replace("x", "*").replace("\u00d7", "*").replace("\u00f7", "/")
            .replace("% of", "%*").replace(Regex("what is|calculate|kitna|hota|hai|=|\\?"), "").replace(" ", "")
        if (!Regex("[0-9.]+(%\\*|[-+*/])[0-9.]+([-+*/][0-9.]+)*").matches(s)) return null
        var sum = 0.0
        for (term in s.replace("%*", "/100*").replace("-", "+-").split("+")) {
            var value = 1.0; var op = '*'
            for (t in Regex("[*/]|-?[0-9.]+").findAll(term).map { it.value }) {
                if (t == "*" || t == "/") op = t[0] else value = if (op == '*') value * t.toDouble() else value / t.toDouble()
            }
            sum += value
        }
        if (!sum.isFinite()) return null
        return card("calc", q).put("big", java.math.BigDecimal(sum).round(java.math.MathContext(12)).stripTrailingZeros().toPlainString())
    }

    private fun currency(q: String): JSONObject? {
        val m = Regex("(?i)([0-9.]+)?\\s*\\b(usd|inr|eur|gbp|aed|jpy|cad|aud|dollars?|rupees?|euros?|pounds?)\\b\\s*(?:to|in|into)\\s+\\b(usd|inr|eur|gbp|aed|jpy|cad|aud|dollars?|rupees?|euros?|pounds?)\\b").find(q) ?: return null
        fun code(w: String) = w.lowercase().let { when { it.startsWith("dollar") -> "USD"; it.startsWith("rupee") -> "INR"; it.startsWith("euro") -> "EUR"; it.startsWith("pound") -> "GBP"; else -> it.uppercase() } }
        val from = code(m.groupValues[2]); val to = code(m.groupValues[3])
        val amount = m.groupValues[1].toDoubleOrNull() ?: 1.0
        val d = JSONObject(get("https://open.er-api.com/v6/latest/$from"))
        val value = amount * d.getJSONObject("rates").getDouble(to)
        // a year of daily European Central Bank rates for the graph; not every currency is there, then no graph is drawn
        val history = JSONArray()
        runCatching {
            val since = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, -365) }
            val start = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(since.time)
            val days = JSONObject(get("https://api.frankfurter.dev/v1/$start..?base=$from&symbols=$to")).getJSONObject("rates")
            days.keys().asSequence().toList().sorted().forEach { history.put(JSONObject().put("d", it).put("v", days.getJSONObject(it).getDouble(to))) }
        }
        return card("currency", "$amount $from").put("big", String.format("%,.2f %s", value, to))
            .put("from", from).put("to", to).put("amount", amount).put("rate", d.getJSONObject("rates").getDouble(to)).put("history", history)
            .put("note", "Rates By Exchange Rate API \u2022 " + d.optString("time_last_update_utc").take(16))
    }

    private fun rss(url: String) = Regex("(?s)<item>(.*?)</item>").findAll(get(url)).map { m ->
        { tag: String -> plain(Regex("(?s)<$tag[^>]*>(.*?)</$tag>").find(m.groupValues[1])?.groupValues?.get(1).orEmpty()) }
    }.toList()

    private fun news(topic: String): JSONObject? {
        val base = "https://news.google.com/rss" + (if (topic.isEmpty()) "?" else "/search?q=" + enc(topic) + "&")
        val stamp = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US)
        val rows = rss(base + "hl=en-IN&gl=IN&ceid=IN:en").take(10).map { t ->
            row(t("source") + " \u2022 " + t("pubDate").take(22), t("title").removeSuffix(" - " + t("source")), t("link"))
                .put("source", t("source")).put("time", runCatching { stamp.parse(t("pubDate"))!!.time }.getOrDefault(0L))
        }.sortedByDescending { it.getLong("time") }
        return if (rows.isEmpty()) null else card("news", if (topic.isEmpty()) "Top headlines" else "$topic news", rows)
    }

    private val OSM_WORDS = mapOf("petrol pump" to "fuel", "petrol pumps" to "fuel", "gas station" to "fuel", "chemist" to "pharmacy", "medical store" to "pharmacy",
        "coffee shop" to "cafe", "coffee shops" to "cafe", "cafes" to "cafe", "restaurants" to "restaurant", "hospitals" to "hospital", "hotels" to "hotel",
        "atms" to "atm", "parks" to "park", "schools" to "school", "banks" to "bank", "pharmacies" to "pharmacy")

    private fun search(query: String): JSONArray = runCatching {
        // OpenStreetMap asks every app to say who it is
        val c = URL("https://nominatim.openstreetmap.org/search?format=jsonv2&$query").openConnection() as HttpURLConnection
        c.connectTimeout = 3000; c.readTimeout = 3000
        c.setRequestProperty("User-Agent", "Tarx/1.0 (Android)")
        try { JSONArray(c.inputStream.bufferedReader().use { it.readText() }) } finally { c.disconnect() }
    }.getOrDefault(JSONArray())

    /** Places come from OpenStreetMap, never from a person's Wikipedia page. */
    private fun place(q: String, at: android.location.Location?): JSONObject? {
        val near = nearMe(q)
        val asked = strip(q, "where is|where's|kahan|kaha|par|kidhar|location|address|near me|nearby|nearest|ke paas|paas mein|find|search")
        val name = OSM_WORDS[asked.lowercase()] ?: asked
        if (name.isEmpty()) return null
        fun maps(query: String) = "https://www.google.com/maps/search/?api=1&query=" + enc(query)
        // a box of about 8 km around the phone
        val found = if (!near) search("limit=4&q=" + enc(name)) else if (at == null) JSONArray() else
            search("limit=20&bounded=1&viewbox=" + (at.longitude - 0.08) + "," + (at.latitude + 0.07) + "," + (at.longitude + 0.08) + "," + (at.latitude - 0.07) + "&q=" + enc(name))
        val places = (0 until found.length()).map { found.getJSONObject(it) }.map { o ->
            val metres = if (near && at != null) FloatArray(1).also {
                android.location.Location.distanceBetween(at.latitude, at.longitude, o.getString("lat").toDouble(), o.getString("lon").toDouble(), it)
            }[0] else -1f
            o to metres
        }.sortedBy { it.second }.take(4)
        val rows = places.map { (o, metres) ->
            val full = o.getString("display_name")
            val title = o.optString("name").ifBlank { full.substringBefore(",") }
            row(title, full.substringAfter(", "), maps(o.getString("lat") + "," + o.getString("lon")))
                .put("lat", o.getString("lat").toDouble()).put("lon", o.getString("lon").toDouble())
                .put("far", if (metres < 0f) "" else if (metres < 1000f) "${metres.toInt()} m" else String.format("%.1f km", metres / 1000f))
        }.ifEmpty { listOf(row("Open in Maps", if (near) "$asked near you" else asked, maps(asked))) }
        val image = if (near) "" else runCatching { picture(asked) }.getOrDefault("")
        return card("place", if (near) "$asked near you" else asked, rows).put("image", image).put("note", "\u00a9 OpenStreetMap")
            .apply { if (near && at != null) put("me", JSONObject().put("lat", at.latitude).put("lon", at.longitude)) }
    }

    /** The lead picture of the article with exactly this name; nothing when the name differs, so it is never a wrong one. */
    private fun picture(name: String): String {
        val p = wiki(name) ?: return ""
        fun key(t: String) = t.lowercase().replace(Regex("[^\\p{L}\\p{M}\\p{N}]"), "")
        return if (key(p.getString("title")) == key(name)) p.optJSONObject("thumbnail")?.optString("source").orEmpty() else ""
    }

    private fun wiki(name: String, sentences: Int = 3): JSONObject? {
        if (name.isEmpty()) return null
        val pages = JSONObject(get("https://en.wikipedia.org/w/api.php?action=query&format=json&generator=search&gsrlimit=4&gsrsearch=" + enc(name) +
            "&prop=extracts%7Cpageimages&exintro=1&explaintext=1&exsentences=$sentences&piprop=thumbnail&pithumbsize=600")).getJSONObject("query").getJSONObject("pages")
        return pages.keys().asSequence().map { pages.getJSONObject(it) }.sortedBy { it.optInt("index") }
            .firstOrNull { !it.optString("extract").contains(Regex("(?i)(may|most often|commonly|usually) refers? to")) }
    }

    private fun about(name: String): JSONObject? {
        val p = wiki(name) ?: return null
        val title = p.getString("title")
        return card("about", title, listOf(row("Wikipedia", p.getString("extract"), "https://en.wikipedia.org/wiki/" + enc(title.replace(' ', '_')))))
            .put("image", p.optJSONObject("thumbnail")?.optString("source").orEmpty())
    }

    private fun compare(q: String): JSONObject? {
        val sides = q.split(Regex("(?i)\\b(vs\\.?|versus)\\b")).map { strip(it, "compare") }.filter { it.isNotEmpty() }
        if (sides.size != 2) return null
        val rows = sides.map { val p = wiki(it, 8) ?: return null; row(p.getString("title"), p.getString("extract"),
            "https://en.wikipedia.org/wiki/" + enc(p.getString("title").replace(' ', '_'))).put("image", p.optJSONObject("thumbnail")?.optString("source").orEmpty()) }
        return card("compare", "${sides[0]} vs ${sides[1]}", rows)
    }

    private fun price(item: String): JSONObject? {
        if (item.isEmpty()) return null
        val amount = Regex("(?:\u20b9|Rs\\.?\\s?)\\s?[0-9][0-9,]{2,}")
        val rows = rss("https://www.bing.com/search?format=rss&q=" + enc("$item price India")).mapNotNull { t ->
            val found = amount.find(t("title") + " " + t("description"))?.value ?: return@mapNotNull null
            row(URL(t("link")).host.removePrefix("www."), found, t("link"))
        }.distinctBy { it.getString("top") }.take(4)
        return if (rows.isEmpty()) null else card("price", item, rows)
            .put("image", WebResearch.pictures(item).firstOrNull().orEmpty())
            .put("note", "Search snippets se liye gaye rate, live nahi. Kharidne se pehle store par check karein.")
    }

    private fun steps(q: String): JSONObject? {
        for (hit in rss("https://www.bing.com/search?format=rss&q=" + enc(q)).take(3)) {
            val link = hit("link")
            val html = get(link)
            var found = Regex("\"@type\"\\s*:\\s*\"HowToStep\"[^}]*?\"text\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(html).map { plain(it.groupValues[1].replace("\\n", " ").replace("\\/", "/").replace("\\\"", "\"")) }.toList()
            if (found.size < 3) found = Regex("(?is)<ol[^>]*>(.*?)</ol>").findAll(html).map { ol ->
                Regex("(?is)<li[^>]*>(.*?)</li>").findAll(ol.groupValues[1]).map { plain(it.groupValues[1]) }.filter { it.length in 20..300 }.toList()
            }.firstOrNull { it.size >= 3 }.orEmpty()
            if (found.size >= 3) return card("steps", q, found.take(8).mapIndexed { i, s -> row("Step ${i + 1}", s, link) }).put("note", URL(link).host)
        }
        return null
    }

    private fun video(name: String): JSONObject? {
        if (name.isEmpty()) return null
        val found = Regex("\"videoId\":\"([\\w-]{11})\".{0,1500}?\"title\":\\{\"runs\":\\[\\{\"text\":\"(.*?)\"\\}")
            .findAll(get("https://www.youtube.com/results?search_query=" + enc(name))).distinctBy { it.groupValues[1] }.take(5)
            .map { it.groupValues[1] to it.groupValues[2].replace("\\u0026", "&").replace("\\\"", "\"") }.toList()
        val (id, title) = found.firstOrNull() ?: return null
        fun thumb(v: String) = "https://i.ytimg.com/vi/$v/hqdefault.jpg"
        fun watch(v: String) = "https://www.youtube.com/watch?v=$v"
        val more = found.drop(1).map { (v, t) -> row(t, "", watch(v)).put("image", thumb(v)) }
        return card("video", title).put("image", thumb(id)).put("play", watch(id)).put("more", JSONArray(more))
    }
}
