package com.tarx.app.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.view.View
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.launch

/** Every fetch card: a one-line header and a small body. Used by the floating window and the in-app card. */
internal class CardUi(private val k: Kit, private val open: (String) -> Unit, private val close: () -> Unit, private val keep: (Int) -> Unit = {}) {
    private val c = k.c
    private val host = Host(open, { q ->
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { WebData.fetch(c.applicationContext, q) }
    }, keep)

    private fun list(a: JSONArray?) = a?.let { (0 until it.length()).mapNotNull { i -> it.optJSONObject(i) } }.orEmpty()

    /** The card for [data]: weather, a special answer, or search results. */
    fun build(heading: String, data: JSONObject, limit: Int): View {
        CardCommands.clear()
        data.optJSONObject("weather")?.let { return frame(null, it.getString("place"), limit, link = WebData.searchUrl("weather " + it.getString("place"))) { body -> WeatherView.fill(k, body, it, heading, host) } }
        data.optJSONObject("places")?.let { p ->
            return frame(Icons.PIN, "Places near " + p.optString("area", "you"), limit, null) { body -> PlacesCard.fill(k, body, p) }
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
        return frame(Icons.SEARCH, query, limit, results.firstOrNull()?.optString("url"), copy) { body -> SearchView.fill(k, body, research, results, heading, host) }
    }

    /** Placeholder lines and the latest research step. */
    fun loading(heading: String, step: String): View = frame(Icons.SEARCH, heading, k.dp(200), null) { body ->
        CardCommands.clear()
        for ((i, w) in intArrayOf(210, 180, 130).withIndex()) {
            val bar = View(c).apply { background = k.round(k.soft, 6) }
            body.addView(bar, LinearLayout.LayoutParams(k.dp(w), k.dp(10)).apply { topMargin = if (i == 0) 0 else k.dp(8) })
            bar.animate().alpha(0.35f).setStartDelay(i * 120L).setDuration(600L).withEndAction { bar.animate().alpha(1f).setDuration(600L).start() }.start()
        }
        if (step.isNotBlank()) k.put(body, k.text(step, 10f, k.mute, lines = 1), 10)
    }

    private fun frame(icon: String?, title: String, limit: Int, link: String?, copy: String? = null, fill: (LinearLayout) -> Unit): View {
        val root = k.column().apply { background = k.panel(); setPadding(k.dp(14), k.dp(6), k.dp(14), k.dp(14)); isClickable = true }
        val head = k.row()
        val badge = android.widget.FrameLayout(c).apply {
            background = k.round(androidx.core.graphics.ColorUtils.setAlphaComponent(k.accent, 36), 14)
            addView(k.icon(icon ?: Icons.PIN, k.accent), android.widget.FrameLayout.LayoutParams(k.dp(16), k.dp(16), android.view.Gravity.CENTER))
        }
        head.addView(badge, LinearLayout.LayoutParams(k.dp(28), k.dp(28)).apply { marginEnd = k.dp(10) })
        head.addView(k.text(title.replaceFirstChar { it.uppercase() }, 11.5f, k.mute, true, 1), LinearLayout.LayoutParams(0, -2, 1f))
        if (copy != null) head.addView(k.button(Icons.COPY, "Copy", size = 13) {
            c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Tarx", copy))
            it.setPath(Icons.CHECK)
        }, LinearLayout.LayoutParams(k.dp(28), k.dp(30)))
        if (!link.isNullOrBlank()) head.addView(k.button(Icons.OUT, "Open in browser", size = 13) { open(link) }, LinearLayout.LayoutParams(k.dp(28), k.dp(30)))
        head.addView(k.button(Icons.CLOSE, "Close", size = 13) { close() }, LinearLayout.LayoutParams(k.dp(26), k.dp(30)))
        root.addView(head, -1, -2)
        val body = k.column()
        fill(body)
        Motion.cascade(body)
        root.addView(CapScroll(c, limit).apply { addView(body) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = k.dp(4) })
        return root
    }

    private fun look(kind: String) = when (kind) {
        "calc" -> Icons.CALC to "Calculator"
        "currency" -> Icons.SWAP to "Currency"
        "news" -> Icons.NEWS to "News"
        "price" -> Icons.PRICE to "Price"
        "compare" -> Icons.COMPARE to "Compare"
        "steps" -> Icons.STEPS to "Steps"
        "video" -> Icons.PLAY to "Video"
        "images" -> Icons.INFO to "Photos"
        "place" -> Icons.PIN to "Places"
        "train", "trains" -> Icons.TRAIN to "Trains"
        else -> Icons.INFO to "About"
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
