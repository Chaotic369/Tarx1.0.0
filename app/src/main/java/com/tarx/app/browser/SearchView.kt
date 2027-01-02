package com.tarx.app.browser

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/** A researched answer: who it is about, the pictures, the figures, the facts several sites agree on, and the sources. */
internal object SearchView {
    private class Pic(val url: String, val caption: String, val page: String)

    private fun list(a: JSONArray?) = a?.let { (0 until it.length()).mapNotNull { i -> it.optJSONObject(i) } }.orEmpty()
    private fun strings(a: JSONArray?) = a?.let { (0 until it.length()).map { i -> it.optString(i) }.filter { s -> s.isNotBlank() } }.orEmpty()
    private fun site(u: String) = android.net.Uri.parse(u).host.orEmpty().removePrefix("www.")

    /** Pictures come as plain addresses (browser pages) or as objects with a caption and the page they belong to (research). */
    private fun pictures(d: JSONObject): List<Pic> {
        val a = d.optJSONArray("images") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            when (val e = a.opt(i)) {
                is String -> Pic(e, "", "")
                is JSONObject -> e.optString("u").takeIf { it.isNotBlank() }?.let { Pic(it, e.optString("c"), e.optString("s")) }
                else -> null
            }
        }
    }

    private fun knowledge(k: Kit, page: LinearLayout, e: JSONObject, host: Host) {
        k.put(page, k.row().apply {
            background = k.round(k.soft, 14); setPadding(k.dp(10), k.dp(10), k.dp(10), k.dp(10))
            e.optString("thumb").takeIf { it.startsWith("https://") }?.let { addView(k.picture(it, 10), LinearLayout.LayoutParams(k.dp(56), k.dp(56)).apply { marginEnd = k.dp(10) }) }
            addView(k.column().apply {
                k.put(this, k.text(e.optString("title"), 12.5f, k.ink, true, 1))
                k.put(this, k.text(e.optString("extract"), 10.5f, k.mute, lines = 4), 3)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            e.optString("url").takeIf { it.startsWith("http") }?.let { u -> setOnClickListener { host.open(u) } }
        }, 0)
    }

    private fun sourceChip(k: Kit, r: JSONObject, host: Host): View {
        val url = r.optString("url")
        val label = r.optString("label")
        return k.row().apply {
            background = k.round(k.soft, 12); setPadding(k.dp(8), k.dp(6), k.dp(10), k.dp(6))
            if (site(url).isNotBlank()) addView(k.picture("https://www.google.com/s2/favicons?sz=64&domain=" + site(url), 4), LinearLayout.LayoutParams(k.dp(14), k.dp(14)).apply { marginEnd = k.dp(6) })
            addView(k.text(site(url) + if (label.isNotBlank()) " · $label" else "", 10f, k.ink, true, 1))
            setOnClickListener { host.open(url) }
        }
    }

    fun fill(k: Kit, body: LinearLayout, d: JSONObject, results: List<JSONObject>, asked: String, host: Host) {
        val query = d.optString("query").ifBlank { asked }
        val pics = pictures(d)
        val detailed = Regex("(?i)\\b(detail|details|detailed|list|top \\d+|steps|step by step|explain|full)\\b").containsMatchIn("$query $asked")
        val facts = list(d.optJSONArray("facts"))
        val entity = d.optJSONObject("entity")
        val texts = listOf(d.optString("answer") to d.optString("url")) + results.map { it.optString("snippet") to it.optString("url") } +
            facts.map { it.optString("text") to it.optString("url") }
        val figures = Facts.figures(texts)
        val events = Facts.timeline(texts)
        val first = results.firstOrNull()?.optString("snippet").orEmpty()
        val lead = d.optString("answer").ifBlank { Facts.sentences(first).take(if (detailed) 8 else 3).joinToString(" ").ifBlank { first } }.take(if (detailed) 1400 else 500)
        val plans = Visuals.plan(k, query, asked, figures, strings(d.optJSONArray("steps")), strings(d.optJSONArray("outline")), host)

        fun answer(page: LinearLayout) {
            entity?.let { knowledge(k, page, it, host) }
            val entityThumb = entity?.optString("thumb").orEmpty()
            val shown = pics.filter { it.url != entityThumb }.take(3)
            if (shown.isNotEmpty()) {
                val strip = k.row()
                k.put(page, strip.apply {
                    shown.forEachIndexed { i, p ->
                        addView(k.picture(p.url).apply { k.grow(this, strip, 112, 180) { host.keep(30) }; setOnLongClickListener { host.open(p.page.ifBlank { p.url }); true } },
                            LinearLayout.LayoutParams(0, -1, if (i == 0) 1.6f else 1f).apply { if (i > 0) marginStart = k.dp(4) })
                    }
                }, if (entity != null) 8 else 0, k.dp(112))
                val cap = shown.first().caption
                if (cap.isNotBlank()) k.put(page, k.text(cap + if (shown.first().page.isNotBlank()) " · " + site(shown.first().page) else "", 9.5f, k.mute, lines = 1), 4)
            }
            if (lead.isNotBlank()) k.put(page, k.text(lead, 12f, lines = if (detailed) 40 else 7).apply { setOnClickListener { maxLines = 40; host.keep(30) } }, 10)

            // the main figures as tiles: big number, what it is about; tap one to read the sentence it came from
            val stats = figures.values.flatten().filter { it.about.isNotBlank() }.take(3)
            if (stats.size >= 2) {
                val read = k.text("", 10f, k.mute, lines = 4).apply { visibility = View.GONE }
                var link = ""
                k.put(page, k.row().apply {
                    stats.forEachIndexed { i, f ->
                        addView(k.column().apply {
                            background = k.round(k.soft, 12); setPadding(k.dp(9), k.dp(8), k.dp(9), k.dp(8))
                            k.put(this, k.text(f.shown, 14f, k.accent, true, 1))
                            k.put(this, k.text(f.about, 9.5f, k.mute, lines = 1), 3)
                            setOnClickListener { read.text = f.sentence; read.setTextColor(k.ink); read.visibility = View.VISIBLE; link = f.url; host.keep(40) }
                        }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = k.dp(5) })
                    }
                }, 10)
                k.put(page, read.apply { setOnClickListener { if (link.startsWith("http")) host.open(link) } }, 6)
            }

            // facts: "×3" says three different sites state the same figure
            facts.take(if (detailed) 10 else 3).forEach { f ->
                val support = f.optInt("support", 1)
                k.put(page, k.row().apply {
                    gravity = Gravity.TOP
                    if (support >= 2) addView(k.text("×$support", 9.5f, k.accent, true).apply {
                        gravity = Gravity.CENTER; background = k.round(k.soft, 8); setPadding(k.dp(4), k.dp(2), k.dp(4), k.dp(2))
                    }, LinearLayout.LayoutParams(k.dp(26), -2).apply { marginEnd = k.dp(6); topMargin = k.dp(1) })
                    else addView(k.icon(Solid.CHECK, k.mute, true), LinearLayout.LayoutParams(k.dp(12), k.dp(12)).apply { marginStart = k.dp(7); marginEnd = k.dp(7); topMargin = k.dp(2) })
                    addView(k.text(f.optString("text"), 11.5f), LinearLayout.LayoutParams(0, -2, 1f))
                    f.optString("url").takeIf { it.startsWith("http") }?.let { u -> setOnClickListener { host.open(u) } }
                }, 8)
            }
            if (facts.any { it.optInt("support", 1) >= 2 }) k.put(page, k.text("×2 or more: stated by that many different sites", 9f, k.mute), 4)
            if (lead.isBlank() && facts.isEmpty()) k.put(page, k.text("Nothing readable was found.", 11.5f, k.mute))

            if (results.isNotEmpty()) {
                k.put(page, k.text("Checked ${results.size} source${if (results.size == 1) "" else "s"}", 9.5f, k.mute), 12)
                k.put(page, k.chipRow(results.take(4).map { sourceChip(k, it, host) }), 4)
            }
        }

        fun photos(page: LinearLayout) {
            pics.take(8).chunked(2).forEachIndexed { n, pair ->
                k.put(page, k.row().apply {
                    gravity = Gravity.TOP
                    pair.forEachIndexed { i, p ->
                        val tile = k.column()
                        tile.addView(k.picture(p.url, 10) { tile.visibility = View.GONE }.apply { k.grow(this, this, 100, 180) { host.keep(30) }; setOnLongClickListener { host.open(p.page.ifBlank { p.url }); true } }, LinearLayout.LayoutParams(-1, k.dp(100)))
                        if (p.caption.isNotBlank()) k.put(tile, k.text(p.caption, 10f, k.ink, lines = 2), 4)
                        if (p.page.isNotBlank()) k.put(tile, k.text(site(p.page), 9f, k.mute, lines = 1), 2)
                        addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = k.dp(6) })
                    }
                    if (pair.size == 1) addView(View(k.c), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = k.dp(6) })
                }, if (n == 0) 0 else 10)
            }
            k.put(page, k.text("Captions come from the page or image source. Tap to enlarge, hold to open the page.", 9f, k.mute, lines = 2), 10)
        }

        fun visual(page: LinearLayout) {
            plans.forEachIndexed { i, p -> if (i > 0) k.divider(page); p.draw(page) }
        }

        fun graph(page: LinearLayout) {
            figures.forEach { (unit, items) ->
                val read = k.text("Tap a bar to see what it is", 10f, k.mute, lines = 4)
                var link = ""
                k.put(page, k.text(when (unit) { "%" -> "Percentages"; "₹" -> "Rupee amounts"; "$" -> "Dollar amounts"; "" -> "Counts"; else -> "In $unit" }, 11f, k.ink, true), 12)
                k.put(page, Plot(k, items.map { it.value }, items.map { it.shown }, true, { Facts.label(it, unit) }, minOf(0.0, items.minOf { it.value })) { i ->
                    read.text = items[i].sentence; read.setTextColor(k.ink); link = items[i].url; host.keep(40)
                }, 6, k.dp(88))
                k.put(page, read.apply { setOnClickListener { if (link.startsWith("http")) host.open(link) } }, 6)
            }
            k.put(page, k.text("These figures are quoted from the pages read and may measure different things. Check the sentence.", 9f, k.mute, lines = 3), 10)
        }

        fun timeline(page: LinearLayout) {
            events.forEach { e ->
                k.put(page, k.row().apply {
                    gravity = Gravity.TOP
                    addView(k.text(e.year.toString(), 11.5f, k.accent, true), LinearLayout.LayoutParams(k.dp(40), -2))
                    addView(View(k.c).apply { setBackgroundColor(k.accent) }, LinearLayout.LayoutParams(k.dp(2), -1).apply { marginEnd = k.dp(10) })
                    addView(k.text(e.sentence, 11f, k.ink, lines = 3).apply { setOnClickListener { maxLines = 12 } }, LinearLayout.LayoutParams(0, -2, 1f))
                }, 10)
            }
        }

        fun sources(page: LinearLayout) {
            results.take(7).forEachIndexed { n, r ->
                val url = r.optString("url")
                if (n > 0) k.divider(page)
                k.put(page, k.row().apply {
                    addView(k.text("${n + 1}", 11f, k.accent, true), LinearLayout.LayoutParams(k.dp(18), -2))
                    if (site(url).isNotBlank()) addView(k.picture("https://www.google.com/s2/favicons?sz=64&domain=" + site(url), 4),
                        LinearLayout.LayoutParams(k.dp(16), k.dp(16)).apply { marginEnd = k.dp(8) })
                    addView(k.column().apply {
                        k.put(this, k.text(r.optString("title"), 11f, k.ink, true, 1))
                        val meta = listOf(site(url), r.optString("label"), r.optString("date")).filter { it.isNotBlank() }.joinToString(" · ")
                        k.put(this, k.text(meta, 9.5f, k.mute, lines = 1), 2)
                        val about = r.optString("snippet").replace('\n', ' ')
                        if (about.isNotBlank()) k.put(this, k.text(about, 10.5f, k.mute, lines = if (detailed) 4 else 2), 3)
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    r.optString("image").takeIf { it.isNotBlank() }?.let { addView(k.picture(it), LinearLayout.LayoutParams(k.dp(64), k.dp(52)).apply { marginStart = k.dp(10) }) }
                    setOnClickListener { host.open(url) }
                })
            }
        }

        val items = mutableListOf(Tabs.Item("answer", "Answer", "answer|summary", ::answer))
        if (pics.size >= 2) items += Tabs.Item("photos", "Photos", "photos?|pictures?|images?|gallery", ::photos)
        if (plans.isNotEmpty()) items += Tabs.Item("visual", "Visual", "visual|diagram|shapes?|3d|structure", ::visual)
        if (figures.isNotEmpty() && Visuals.CHART_ASKED.containsMatchIn("$query $asked")) items += Tabs.Item("graph", "Graph", "graph|chart|figures|data|stats", ::graph)
        if (events.size >= 3) items += Tabs.Item("timeline", "Timeline", "timeline|history|dates", ::timeline)
        if (results.isNotEmpty()) items += Tabs.Item("sources", "Sources", "sources|links|websites|results", ::sources)
        val tabs = Tabs(k, body, items, Facts.wanted(asked))
        CardCommands.bind(body) { tabs.command(it)?.also { host.keep(40) } }
        if (query.length in 3..60) SmartCards.followUps(k, body, query, host)
    }
}
