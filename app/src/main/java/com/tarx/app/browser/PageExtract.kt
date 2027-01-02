package com.tarx.app.browser

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * Reads a web page the way a person skims it: the article body only, the lines that answer the question,
 * the steps, the headings and the pictures that belong to the story. Pure Kotlin + jsoup, no Android views.
 */
object PageExtract {
    class Img(val url: String, val caption: String, val page: String)
    class Page(
        val title: String,
        /** Plain lines that answer the question, for cards. */
        val text: String,
        /** The same lines under their headings, for the model. */
        val evidence: String,
        val summary: String,
        val steps: List<String>,
        val headings: List<String>,
        val images: List<Img>,
        val date: String,
    )

    private val STOP = setOf(
        "the", "and", "for", "with", "what", "who", "how", "when", "where", "which", "whom", "why", "are", "was", "were", "this", "that", "these", "those",
        "from", "into", "about", "show", "tell", "give", "please", "latest", "news", "today", "explained", "detail", "details", "photo", "photos", "image",
        "images", "picture", "pictures", "pic", "pics", "kya", "hai", "hain", "ka", "ki", "ke", "ko", "mein", "aur", "batao", "bata", "dikhao", "can", "you", "tarx",
    )
    private val JUNK = Regex("(?i)\\b(cookies?|subscribe|newsletter|sign (?:up|in)|log ?in|all rights reserved|privacy policy|terms of (?:use|service)|advertisement|sponsored|read more|click here|follow us|share this|accept all|javascript is disabled|enable javascript)\\b")
    private val GENERIC_HEAD = Regex("(?i)^(contents?|references?|see also|external links|further reading|notes|navigation menu|related( articles| posts| stories)?|share|comments?|menu|search|sources?|footnotes|table of contents|advertisement|trending|more stories|latest news)$")
    private val BAD_IMG = Regex("(?i)(?<![a-z])(?:logo|icon|icons|sprite|avatar|favicon|placeholder|pixel|tracking|banner|badge|button|blank|spacer|loader|emoji|ads?)(?![a-z])|googlelogo|\\.svg|\\.gif(?:\\?|$)|^data:|gstatic\\.com/images|/1x1|\\bsprite")
    private val NOISE = Regex("(?i)(^|[\\s_-])(cookie|consent|advert|ad-slot|promo|share|social|related|comments?|sidebar|popup|modal|newsletter|subscribe|breadcrumb|toc|outbrain|taboola|footer|masthead)([\\s_-]|$)")
    private val STEP = Regex("(?i)^step\\s*\\d+\\s*[.:)\\-–]?\\s*(.*)")

    /** The words of a question that carry meaning. */
    fun terms(q: String): List<String> = q.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+"))
        .filter { it.length > 2 && it !in STOP }.distinct()

    private fun squash(s: String) = s.replace(Regex("\\s+"), " ").trim()

    private class Block(val text: String, val head: String)

    /** Picks the best lines. Scored by question words (long words count more), numbers, and the opening lines; kept in page order. */
    private fun choose(blocks: List<Block>, words: List<String>, keep: Int): List<Block> {
        if (blocks.isEmpty()) return emptyList()
        val scored = blocks.mapIndexed { i, b ->
            val low = b.text.lowercase()
            val head = b.head.lowercase()
            var s = 0.0
            for (w in words) {
                if (low.contains(w)) s += if (w.length > 6) 1.5 else 1.0
                if (head.isNotEmpty() && head.contains(w)) s += 0.5
            }
            if (s > 0 && b.text.any { it.isDigit() }) s += 0.3
            Triple(i, s, if (i < 3) 0.4 else 0.0)
        }
        val matched = scored.filter { it.second > 0 }
        val ranked = if (matched.isEmpty()) scored.take(6).map { it.first }   // nothing matches: the opening lines are better than nothing
        else matched.sortedByDescending { it.second + it.third }.map { it.first }
        val out = ArrayList<Int>()
        var size = 0
        for (i in ranked) {
            val n = minOf(blocks[i].text.length, 620)
            if (out.size >= 12 || (size + n > keep && out.isNotEmpty())) break
            out += i; size += n
        }
        return out.sorted().map { blocks[it] }
    }

    private fun lines(chosen: List<Block>) = chosen.joinToString("\n") { it.text.take(620) }
    private fun withHeads(chosen: List<Block>): String {
        val sb = StringBuilder(); var last = ""
        for (b in chosen) {
            if (b.head.isNotEmpty() && b.head != last) { sb.append("\n## ").append(b.head).append('\n'); last = b.head }
            sb.append(b.text.take(620)).append('\n')
        }
        return sb.toString().trim()
    }

    /** Plain text (for example search-API page content, which may be markdown): the same selection, without a DOM. */
    fun best(raw: String, words: List<String>, keep: Int = 3000): String {
        val text = raw.replace(Regex("!\\[[^\\]]*]\\([^)]*\\)"), " ").replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1")
        var head = ""
        val blocks = ArrayList<Block>()
        val seen = HashSet<String>()
        for (line in text.split('\n')) {
            val t = squash(line.replace(Regex("^[#>*\\-•\\s]+"), "").replace(Regex("[*_`]{1,3}"), ""))
            if (t.isEmpty()) continue
            if (line.trimStart().startsWith("#")) { if (t.length in 3..90 && !GENERIC_HEAD.matches(t)) head = t; continue }
            // long paragraphs are cut at sentence ends so one precise line can win over a wall of text
            val parts = if (t.length > 520) t.split(Regex("(?<=[.!?\u0964])\\s+")).chunked(2).map { it.joinToString(" ") } else listOf(t)
            for (p in parts) {
                if (p.length < 45 && !(p.length >= 25 && p.any { it.isDigit() })) continue
                if (p.length < 200 && JUNK.containsMatchIn(p)) continue
                if (seen.add(p.lowercase())) blocks += Block(p, head)
            }
            if (blocks.size > 900) break
        }
        return lines(choose(blocks, words, keep))
    }

    private fun resolve(base: String, u: String?): String? {
        val s = u?.trim().orEmpty()
        if (s.isEmpty() || s.startsWith("data:")) return null
        val abs = when {
            s.startsWith("https://") -> s
            s.startsWith("//") -> "https:$s"
            s.startsWith("http://") -> return null
            else -> runCatching { java.net.URI(base).resolve(s).toString() }.getOrNull()
        }
        return abs?.takeIf { it.startsWith("https://") && it.length < 600 }
    }

    /** Same picture at several sizes counts once. */
    fun stem(url: String) = url.substringBefore('?').lowercase().removePrefix("https://")
        .replace(Regex("-\\d{2,4}x\\d{2,4}(?=\\.)"), "").replace(Regex("/(?:thumb|thumbs|small|medium)/"), "/")

    private class Ld { var body = ""; var desc = ""; var date = ""; val images = ArrayList<String>() }

    private fun str(o: JSONObject, k: String) = o.optString(k).takeIf { it != "null" }.orEmpty()

    private fun jsonLd(doc: Document): Ld {
        val out = Ld()
        fun image(x: Any?) {
            when (x) {
                is String -> out.images += x
                is JSONObject -> image(x.opt("url"))
                is JSONArray -> for (i in 0 until minOf(x.length(), 4)) image(x.opt(i))
            }
        }
        fun walk(x: Any?, depth: Int) {
            if (depth > 3) return
            when (x) {
                is JSONArray -> for (i in 0 until minOf(x.length(), 25)) walk(x.opt(i), depth + 1)
                is JSONObject -> {
                    if (out.body.length < 200) out.body = str(x, "articleBody").ifBlank { out.body }
                    if (out.desc.isBlank()) out.desc = str(x, "description")
                    if (out.date.isBlank()) out.date = str(x, "datePublished").ifBlank { str(x, "dateModified") }
                    image(x.opt("image")); image(x.opt("thumbnailUrl"))
                    walk(x.opt("@graph"), depth + 1); walk(x.opt("mainEntity"), depth + 1)
                }
            }
        }
        for (e in doc.select("script[type=application/ld+json]").take(6)) {
            val raw = e.data().trim()
            if (raw.length > 400_000) continue
            runCatching { walk(if (raw.startsWith("[")) JSONArray(raw) else JSONObject(raw), 0) }
        }
        return out
    }

    /** Null when the page has nothing readable. [words] are the meaningful words of the question (see [terms]). */
    fun read(html: String, base: String, words: List<String>, keep: Int = 3600): Page? = runCatching { parse(html, base, words, keep) }.getOrNull()

    private fun parse(html: String, base: String, words: List<String>, keep: Int): Page? {
        if (html.length < 300) return null
        val doc = Jsoup.parse(html, base)
        fun meta(sel: String) = doc.selectFirst(sel)?.attr("content").orEmpty().trim()
        val title = squash(meta("meta[property=og:title]").ifBlank { doc.title() }).take(160)
        val desc = squash(meta("meta[property=og:description]").ifBlank { meta("meta[name=description]") })
        val ld = jsonLd(doc)
        val date = ld.date.ifBlank { meta("meta[property=article:published_time]") }.ifBlank { doc.selectFirst("time[datetime]")?.attr("datetime").orEmpty() }.take(10)

        val images = LinkedHashMap<String, Img>()
        fun add(u: String?, caption: String, always: Boolean) {
            val url = resolve(base, u) ?: return
            if (BAD_IMG.containsMatchIn(url)) return
            val cap = squash(caption).takeIf { it.length >= 4 && !it.equals("image", true) && !it.equals("photo", true) }.orEmpty().take(140)
            if (cap.isEmpty() && !always) return
            images.getOrPut(stem(url)) { Img(url, cap, base) }
        }
        // the page's own cover pictures first: they were chosen to represent the story
        add(meta("meta[property=og:image]"), title, true)
        add(meta("meta[name=twitter:image]"), title, true)
        ld.images.take(2).forEach { add(it, title, true) }

        // everything that is not content goes: menus, ads, cookie banners, share bars, related lists
        doc.select("script,style,noscript,svg,nav,header,footer,aside,form,iframe,button,select,dialog,[role=navigation],[role=banner],[role=complementary],[aria-hidden=true]").remove()
        for (e in doc.select("[class],[id]").toList()) {
            if (e.normalName() in setOf("html", "body", "article", "main")) continue
            if (!NOISE.containsMatchIn(e.className() + " " + e.id())) continue
            if (e.selectFirst("article,main") != null || e.text().length > 2500) continue
            e.remove()
        }
        val root = doc.select("article").maxByOrNull { it.text().length }?.takeIf { it.text().length > 300 }
            ?: doc.selectFirst("main,[role=main]")?.takeIf { it.text().length > 300 }
            ?: doc.body() ?: return null

        val blocks = ArrayList<Block>()
        val headings = ArrayList<String>()
        val seen = HashSet<String>()
        var head = ""
        for (e in root.select("h1,h2,h3,h4,p,li,tr,blockquote,dd")) {
            val tag = e.normalName()
            if (tag[0] == 'h') {
                val h = squash(e.text())
                if (h.length in 3..90 && !GENERIC_HEAD.matches(h)) { head = h; if (tag != "h1" && h !in headings) headings += h }
                continue
            }
            if ((tag == "li" && e.selectFirst("p,li") != null) || (tag == "blockquote" && e.selectFirst("p") != null)) continue
            val t = if (tag == "tr") squash(e.select("th,td").joinToString(" | ") { it.text().trim() }) else squash(e.text())
            val min = when { tag == "tr" -> 14; tag == "li" && (t.any { it.isDigit() } || ':' in t) -> 25; else -> 45 }
            if (t.length < min || t.length > 2500) continue
            val linked = e.select("a").text().length
            if (linked * 10 > t.length * 6) continue                        // a row of links, not a sentence
            if (t.length < 200 && JUNK.containsMatchIn(t)) continue
            if (seen.add(t.lowercase())) blocks += Block(if (tag == "li" || tag == "tr") "• $t" else t, head)
            if (blocks.size > 1500) break
        }

        // pictures that belong to the story: big enough, named, not a logo or an ad
        for (img in root.select("img").take(60)) {
            val w = img.attr("width").filter { it.isDigit() }.toIntOrNull()
            val h = img.attr("height").filter { it.isDigit() }.toIntOrNull()
            if ((w != null && w < 120) || (h != null && h < 90)) continue
            if (BAD_IMG.containsMatchIn(img.className() + " " + img.id())) continue
            val src = img.attr("data-src").ifBlank { img.attr("data-lazy-src") }.ifBlank { img.attr("data-original") }
                .ifBlank { img.attr("srcset").ifBlank { img.attr("data-srcset") }.split(',').lastOrNull()?.trim()?.substringBefore(' ').orEmpty() }
                .ifBlank { img.attr("src") }
            val cap = img.attr("alt").ifBlank { img.parent()?.closest("figure")?.selectFirst("figcaption")?.text().orEmpty() }.ifBlank { img.attr("title") }
            add(src, cap, false)
            if (images.size >= 8) break
        }

        val chosen = choose(blocks, words, keep)
        val text = lines(chosen).ifBlank { desc }
        if (text.isBlank() && ld.body.isBlank()) return null
        var body = text
        // a structured article body is the best source when the page's markup gave nothing
        if (body.length < 200 && ld.body.length > 200) body = best(ld.body, words, keep)
        if (body.isBlank()) return null

        var steps: List<String> = root.select("ol > li").map { squash(it.text()) }.filter { it.length in 15..240 }.take(8)
        if (steps.size < 3) {
            steps = headings.mapNotNull { h -> STEP.matchEntire(h)?.let { m -> m.groupValues[1].ifBlank { h } } }.take(8)
        }
        if (steps.size < 3) steps = emptyList()

        return Page(title, body, withHeads(chosen).ifBlank { body }, if (desc.length >= 60) desc.take(300) else squash(ld.desc).take(300), steps, headings.take(10), images.values.take(6), date)
    }

    /** First pictures of [page] whose caption or file name shares a word with the question. */
    fun relevant(images: List<Img>, words: List<String>, max: Int): List<Img> {
        fun hit(i: Img) = words.count { (i.caption + " " + i.url.substringAfterLast('/')).lowercase().contains(it) }
        return images.sortedByDescending { hit(it) }.filter { hit(it) > 0 || it.caption.isNotEmpty() }.take(max)
    }
}
