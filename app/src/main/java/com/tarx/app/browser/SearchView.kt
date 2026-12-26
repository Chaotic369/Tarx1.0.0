package com.tarx.app.browser

import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/** A researched answer, with its figures drawn, its dates on a timeline and its sources. */
internal object SearchView {
    private fun list(a: JSONArray?) = a?.let { (0 until it.length()).mapNotNull { i -> it.optJSONObject(i) } }.orEmpty()
    private fun site(u: String) = android.net.Uri.parse(u).host.orEmpty().removePrefix("www.")

    fun fill(k: Kit, body: LinearLayout, d: JSONObject, results: List<JSONObject>, asked: String, host: Host) {
        val query = d.optString("query").ifBlank { asked }
        val images = d.optJSONArray("images")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty().take(3)
        val detailed = Regex("(?i)\\b(detail|details|detailed|list|top \\d+|steps|step by step|explain|full)\\b").containsMatchIn("$query $asked")
        val facts = list(d.optJSONArray("facts"))
        val texts = listOf(d.optString("answer") to d.optString("url")) + results.map { it.optString("snippet") to it.optString("url") } +
            facts.map { it.optString("text") to it.optString("url") }
        val figures = Facts.figures(texts)
        val events = Facts.timeline(texts)
        val first = results.firstOrNull()?.optString("snippet").orEmpty()
        val lead = d.optString("answer").ifBlank { Facts.sentences(first).take(if (detailed) 8 else 3).joinToString(" ").ifBlank { first } }.take(if (detailed) 1400 else 500)

        fun answer(page: LinearLayout) {
            if (images.isNotEmpty()) k.put(page, k.row().apply {
                images.forEachIndexed { i, src ->
                    addView(k.picture(src), LinearLayout.LayoutParams(0, -1, if (i == 0) 1.5f else 1f).apply { if (i > 0) marginStart = k.dp(4) })
                }
            }, 0, k.dp(112))
            if (lead.isNotBlank()) k.put(page, k.text(lead, 12f, lines = if (detailed) 40 else 7).apply { setOnClickListener { maxLines = 40; host.keep(30) } })
            facts.take(if (detailed) 10 else 3).forEach { f ->
                k.put(page, k.row().apply {
                    gravity = Gravity.TOP
                    addView(k.icon(Solid.CHECK, k.accent, true), LinearLayout.LayoutParams(k.dp(12), k.dp(12)).apply { marginEnd = k.dp(8); topMargin = k.dp(2) })
                    addView(k.text(f.optString("text"), 11.5f), LinearLayout.LayoutParams(0, -2, 1f))
                    f.optString("url").takeIf { it.startsWith("http") }?.let { u -> setOnClickListener { host.open(u) } }
                }, 8)
            }
            if (lead.isBlank() && facts.isEmpty()) k.put(page, k.text("Nothing readable was found.", 11.5f, k.mute))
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
                        k.put(this, k.text(site(url), 9.5f, k.mute, lines = 1), 2)
                        val about = r.optString("snippet").replace('\n', ' ')
                        if (about.isNotBlank()) k.put(this, k.text(about, 10.5f, k.mute, lines = if (detailed) 4 else 2), 3)
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    r.optString("image").takeIf { it.isNotBlank() }?.let { addView(k.picture(it), LinearLayout.LayoutParams(k.dp(64), k.dp(52)).apply { marginStart = k.dp(10) }) }
                    setOnClickListener { host.open(url) }
                })
            }
        }

        val items = mutableListOf(Tabs.Item("answer", "Answer", "answer|summary", ::answer))
        if (figures.isNotEmpty()) items += Tabs.Item("graph", "Graph", "graph|chart|figures|data|stats", ::graph)
        if (events.size >= 3) items += Tabs.Item("timeline", "Timeline", "timeline|history|dates", ::timeline)
        if (results.isNotEmpty()) items += Tabs.Item("sources", "Sources · ${minOf(results.size, 7)}", "sources|links|websites|results", ::sources)
        val tabs = Tabs(k, body, items, Facts.wanted(asked))
        CardCommands.bind(body) { tabs.command(it)?.also { host.keep(40) } }
        if (query.length in 3..60) SmartCards.followUps(k, body, query, host)
    }
}
