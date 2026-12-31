package com.tarx.app.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.view.View
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.launch

/** Every fetch card: a one-line header and a small body. Used by the floating window and the in-app card. */
internal class CardUi(private val k: Kit, private val open: (String) -> Unit, private val close: () -> Unit, private val keep: (Int) -> Unit = {}, private val full: (String) -> Unit = open) {
    private val c = k.c
    private val host = Host(open, { q ->
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { WebData.fetch(c.applicationContext, q) }
    }, keep)

    private fun list(a: JSONArray?) = a?.let { (0 until it.length()).mapNotNull { i -> it.optJSONObject(i) } }.orEmpty()

    /** The card for [data]: weather, a special answer, or search results. */
    fun build(heading: String, data: JSONObject, limit: Int): View {
        CardCommands.clear()
        data.optJSONObject("visual")?.let { v -> return frame(Solid.SEARCH, heading, limit, null) { body -> VisualCard.fill(k, body, v, open, close) } }
        data.optJSONObject("report")?.let { r -> return frame(Solid.SEARCH, heading, limit, null) { body -> ReportCard.fill(k, body, r, open) } }
        data.optJSONObject("weather")?.let { return frame(null, it.getString("place"), limit, link = WebData.searchUrl("weather " + it.getString("place"))) { body -> WeatherView.fill(k, body, it, heading, host) } }
        data.optJSONObject("places")?.let { p ->
            return frame(Solid.PIN, "Places near " + p.optString("area", "you"), limit, null) { body -> PlacesCard.fill(k, body, p) }
        }
        data.optJSONObject("card")?.let { card ->
            val kind = card.getString("kind")
            val (icon, name) = look(kind)
            val link = list(card.optJSONArray("rows")).firstNotNullOfOrNull { it.optString("url").takeIf { u -> u.startsWith("http") } }
                ?: card.optString("play").takeIf { it.isNotBlank() }
            return frame(icon, name, limit, link) { body ->
                if (kind == "train" || kind == "trains") body.addView(TrainCard.view(k, card))
                else if (!SmartCards.fill(k, body, kind, card, heading, host)) plain(body, card)
            }
        }
        val research = if (data.optBoolean("research")) data else asCard(heading, data)
        val query = research.optString("query").ifBlank { heading }
        val results = list(research.optJSONArray("results"))
        val copy = query + "\n\n" + results.take(3).joinToString("\n\n") { it.optString("snippet") + "\n" + it.optString("url") }
        return frame(Visuals.icon(query), query, limit, results.firstOrNull()?.optString("url"), copy) { body -> SearchView.fill(k, body, research, results, heading, host) }
    }

    /** Placeholder lines, then the research steps so far: finished ones ticked, the current one highlighted. */
    fun loading(heading: String, steps: List<String>): View = frame(Visuals.icon(heading), heading, k.dp(200), null) { body ->
        CardCommands.clear()
        for ((i, w) in intArrayOf(210, 180, 130).withIndex()) {
            val bar = View(c).apply { background = k.round(k.soft, 6) }
            body.addView(bar, LinearLayout.LayoutParams(k.dp(w), k.dp(10)).apply { topMargin = if (i == 0) 0 else k.dp(8) })
            bar.animate().alpha(0.35f).setStartDelay(i * 120L).setDuration(600L).withEndAction { bar.animate().alpha(1f).setDuration(600L).start() }.start()
        }
        val recent = steps.takeLast(4)
        recent.forEachIndexed { i, line ->
            val now = i == recent.lastIndex
            k.put(body, k.row().apply {
                addView(k.icon(if (now) Solid.SEARCH else Solid.CHECK, if (now) k.accent else k.mute, true), LinearLayout.LayoutParams(k.dp(11), k.dp(11)).apply { marginEnd = k.dp(6) })
                addView(k.text(line, 10f, if (now) k.ink else k.mute, lines = 1), LinearLayout.LayoutParams(0, -2, 1f))
            }, if (i == 0) 10 else 4)
        }
    }

    fun loading(heading: String, step: String): View = loading(heading, if (step.isBlank()) emptyList() else listOf(step))

    private fun frame(icon: String?, title: String, limit: Int, link: String?, copy: String? = null, fill: (LinearLayout) -> Unit): View {
        val root = k.column().apply { background = k.panel(); setPadding(k.dp(14), k.dp(6), k.dp(14), k.dp(14)); isClickable = true }
        val head = k.row()
        // a bare solid icon, no box behind it
        head.addView(k.icon(icon ?: Solid.PIN, k.accent, true), LinearLayout.LayoutParams(k.dp(18), k.dp(18)).apply { marginEnd = k.dp(10) })
        head.addView(k.text(title.replaceFirstChar { it.uppercase() }, 12.5f, k.ink, true, 1), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = k.dp(6) })
        if (copy != null) head.addView(k.button(Solid.COPY, "Copy", size = 15, filled = true) {
            c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Tarx", copy))
            it.setPath(Solid.CHECK)
        }, LinearLayout.LayoutParams(k.dp(32), k.dp(36)))
        if (!link.isNullOrBlank()) head.addView(k.button(Solid.OUT, "Open in full browser", size = 15, filled = true) { full(link) }, LinearLayout.LayoutParams(k.dp(32), k.dp(36)))
        head.addView(k.button(Solid.CLOSE, "Close", size = 16, filled = true) { close() }, LinearLayout.LayoutParams(k.dp(30), k.dp(36)))
        root.addView(head, -1, -2)
        val body = k.column()
        fill(body)
        Motion.cascade(body)
        root.addView(CapScroll(c, limit).apply { addView(body) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = k.dp(4) })
        return root
    }

    private fun look(kind: String) = when (kind) {
        "calc" -> Solid.CALC to "Calculator"
        "currency" -> Solid.SWAP to "Currency"
        "news" -> Solid.NEWS to "News"
        "price" -> Solid.PRICE to "Price"
        "compare" -> Solid.COMPARE to "Compare"
        "steps" -> Solid.LIST to "Steps"
        "video" -> Solid.VIDEO to "Video"
        "images" -> Solid.PHOTO to "Photos"
        "place" -> Solid.PIN to "Places"
        "train", "trains" -> Solid.TRAIN to "Trains"
        else -> Solid.INFO to "About"
    }

    /** A question back to the person, or a message. */
    private fun plain(body: LinearLayout, card: JSONObject) {
        k.put(body, k.text(card.getString("title"), 13f, k.ink, true))
        card.optString("note").takeIf { it.isNotBlank() }?.let { k.put(body, k.text(it, 9f, k.mute, lines = 3), 10) }
    }

    /** A page or browser result, put in the same shape as research. */
    private fun asCard(heading: String, d: JSONObject): JSONObject {
        val url = d.optString("url")
        val answer = d.optString("answer")
        val results = JSONArray()
        list(d.optJSONArray("results")).forEach { results.put(it) }
        if (results.length() == 0 && url.isNotBlank()) results.put(JSONObject().put("url", url).put("title", d.optString("title").ifBlank { heading })
            .put("snippet", DataCard.excerpt(d, 400)))
        return JSONObject().put("query", heading).put("answer", answer).put("results", results).put("images", d.optJSONArray("images") ?: JSONArray())
    }
}
