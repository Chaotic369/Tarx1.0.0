package com.tarx.app.browser

import android.content.ClipData
import android.content.ClipboardManager
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/** Every fetch card: a one-line header and a small body. Used by the floating window and the in-app card. */
internal class CardUi(private val k: Kit, private val open: (String) -> Unit, private val close: () -> Unit) {
    private val c = k.c

    private fun list(a: JSONArray?) = a?.let { (0 until it.length()).mapNotNull { i -> it.optJSONObject(i) } }.orEmpty()
    private fun host(u: String) = android.net.Uri.parse(u).host.orEmpty().removePrefix("www.")

    /** The card for [data]: weather, a special answer, or search results. */
    fun build(heading: String, data: JSONObject, limit: Int): View {
        data.optJSONObject("weather")?.let { return frame(null, it.getString("place"), limit, link = WebData.searchUrl("weather " + it.getString("place"))) { body -> weather(body, it) } }
        data.optJSONObject("places")?.let { p ->
            return frame(Icons.PIN, "Places near " + p.optString("area", "you"), limit, null) { body -> PlacesCard.fill(k, body, p) }
        }
        data.optJSONObject("card")?.let { card ->
            val kind = card.getString("kind")
            val (icon, name) = look(kind)
            val link = list(card.optJSONArray("rows")).firstNotNullOfOrNull { it.optString("url").takeIf { u -> u.startsWith("http") } }
                ?: card.optString("play").takeIf { it.isNotBlank() }
            return frame(icon, name, limit, link) { body ->
                if (kind == "train" || kind == "trains") body.addView(TrainCard.view(k, card)) else special(body, kind, card)
            }
        }
        val research = if (data.optBoolean("research")) data else asCard(heading, data)
        val query = research.optString("query").ifBlank { heading }
        val results = list(research.optJSONArray("results"))
        val copy = query + "\n\n" + results.take(3).joinToString("\n\n") { it.optString("snippet") + "\n" + it.optString("url") }
        return frame(Icons.SEARCH, query, limit, results.firstOrNull()?.optString("url"), copy) { body -> search(body, research, results) }
    }

    /** Placeholder lines and the latest research step. */
    fun loading(heading: String, step: String): View = frame(Icons.SEARCH, heading, k.dp(200), null) { body ->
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

    private fun thumb(src: String, w: Int, h: Int, parent: LinearLayout) {
        parent.addView(k.picture(src), LinearLayout.LayoutParams(k.dp(w), k.dp(h)).apply { marginStart = k.dp(10) })
    }

    private fun special(body: LinearLayout, kind: String, card: JSONObject) {
        val rows = list(card.optJSONArray("rows"))
        val image = card.optString("image")
        val note = card.optString("note")
        when (kind) {
            "calc", "currency" -> {
                k.put(body, k.text(card.getString("title"), 11f, k.mute, lines = 2))
                k.put(body, k.text(card.getString("big"), 28f, k.ink, true, 2), 4)
            }
            "images" -> {
                val all = card.getJSONArray("images")
                k.put(body, k.picture(all.getString(0), 12), 0, k.dp(170))
                if (all.length() > 1) k.put(body, k.row().apply {
                    for (i in 1 until all.length()) addView(k.picture(all.getString(i)), LinearLayout.LayoutParams(0, k.dp(72), 1f).apply { if (i > 1) marginStart = k.dp(4) })
                }, 4)
            }
            "video" -> {
                val play = card.getString("play")
                k.put(body, FrameLayout(c).apply {
                    addView(k.picture(image, 12), -1, -1)
                    addView(FrameLayout(c).apply {
                        background = k.round(0xB3000000.toInt(), 18)
                        addView(k.icon(Icons.PLAY, -1, filled = true), FrameLayout.LayoutParams(k.dp(14), k.dp(14), Gravity.CENTER))
                    }, FrameLayout.LayoutParams(k.dp(36), k.dp(36), Gravity.CENTER))
                    setOnClickListener { open(play) }
                }, 0, k.dp(118))
                k.put(body, k.text(card.getString("title"), 12f, k.ink, true, 2))
            }
            "compare" -> {
                val pair = k.row().apply { gravity = Gravity.TOP }
                rows.forEachIndexed { i, r ->
                    pair.addView(k.column().apply {
                        r.optString("image").takeIf { it.isNotBlank() }?.let { k.put(this, k.picture(it), 0, k.dp(64)) }
                        k.put(this, k.text(r.getString("top"), 12f, k.accent, true, 2), 6)
                        k.put(this, k.text(r.getString("body"), 10.5f, k.ink, lines = 6), 4)
                        setOnClickListener { r.optString("url").takeIf { it.startsWith("http") }?.let(open) }
                    }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = k.dp(10) })
                }
                k.put(body, pair)
            }
            "about" -> {
                val top = k.row()
                top.addView(k.text(card.getString("title"), 15f, k.ink, true, 2), LinearLayout.LayoutParams(0, -2, 1f))
                if (image.isNotBlank()) thumb(image, 54, 54, top)
                k.put(body, top, 0)
                rows.firstOrNull()?.let { k.put(body, k.text(it.getString("body"), 11.5f, lines = 6)) }
            }
            "place" -> {
                val top = k.row()
                top.addView(k.text(card.getString("title").replaceFirstChar { it.uppercase() }, 14f, k.ink, true, 2), LinearLayout.LayoutParams(0, -2, 1f))
                if (image.isNotBlank()) thumb(image, 54, 40, top)
                k.put(body, top, 0)
                rows.forEach { r ->
                    k.divider(body)
                    k.put(body, k.row().apply {
                        addView(k.icon(Icons.PIN, k.accent), LinearLayout.LayoutParams(k.dp(14), k.dp(14)).apply { marginEnd = k.dp(9) })
                        addView(k.column().apply {
                            k.put(this, k.text(r.getString("top"), 12f, k.ink, true, 1))
                            k.put(this, k.text(r.getString("body"), 10f, k.mute, lines = 1), 2)
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                        r.optString("far").takeIf { it.isNotBlank() }?.let { addView(k.text(it, 10f, k.accent, true), LinearLayout.LayoutParams(-2, -2).apply { marginStart = k.dp(8) }) }
                        setOnClickListener { open(r.getString("url")) }
                    })
                }
                if (rows.isEmpty()) k.put(body, k.text("No places found.", 11f, k.mute))
            }
            "ask" -> {
                k.put(body, k.text(card.getString("title"), 13f, k.ink, true))
            }
            else -> {
                val top = k.row()
                top.addView(k.text(card.getString("title").replaceFirstChar { it.uppercase() }, 14f, k.ink, true, 2), LinearLayout.LayoutParams(0, -2, 1f))
                if (image.isNotBlank()) thumb(image, 54, 40, top)
                k.put(body, top, 0)
                fun amount(r: JSONObject) = r.getString("body").filter { it.isDigit() }.toLongOrNull() ?: Long.MAX_VALUE
                val lowest = if (kind == "price" && rows.size > 1) rows.minOf { amount(it) } else null
                rows.forEachIndexed { n, r ->
                    k.divider(body)
                    val line = k.row().apply { gravity = Gravity.TOP }
                    val mark = k.text("${n + 1}", 11f, k.accent, true)
                    if (kind != "price") line.addView(mark, LinearLayout.LayoutParams(k.dp(18), -2))
                    val words = k.column()
                    if (kind == "price") {
                        line.gravity = Gravity.CENTER_VERTICAL
                        words.addView(k.text(r.getString("top"), 11f, k.mute, lines = 1))
                        line.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
                        line.addView(k.text(r.getString("body"), 15f, if (amount(r) == lowest) k.accent else k.ink, true))
                    } else {
                        k.put(words, k.text(r.getString("body"), 11.5f, lines = if (kind == "steps") 0 else 3))
                        if (kind == "news") k.put(words, k.text(r.getString("top"), 9.5f, k.mute, lines = 1), 3)
                        line.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
                    }
                    if (kind == "steps") line.setOnClickListener {
                        it.isSelected = !it.isSelected
                        mark.text = if (it.isSelected) "\u2713" else "${n + 1}"
                        words.alpha = if (it.isSelected) 0.4f else 1f
                    } else r.optString("url").takeIf { it.startsWith("http") }?.let { u -> line.setOnClickListener { open(u) } }
                    k.put(body, line)
                }
            }
        }
        if (note.isNotBlank()) k.put(body, k.text(note, 9f, k.mute, lines = 3).apply {
            if (kind == "currency") setOnClickListener { open("https://www.exchangerate-api.com") }
        }, 10)
    }

    private fun sentences(t: String) = t.replace('\n', ' ').split(Regex("(?<=[.!?\u0964])\\s+")).map { it.trim() }.filter { it.length > 25 }

    /** The answer, up to three pictures, then where it came from. */
    private fun search(body: LinearLayout, d: JSONObject, results: List<JSONObject>) {
        val images = d.optJSONArray("images")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty().take(3)
        // a taller picture strip when there is something to show
        if (images.isNotEmpty()) {
            val strip = k.row()
            images.forEachIndexed { i, src ->
                strip.addView(k.picture(src), LinearLayout.LayoutParams(0, -1, if (i == 0) 1.5f else 1f).apply { if (i > 0) marginStart = k.dp(4) })
            }
            k.put(body, strip, 0, k.dp(112))
        }
        val detailed = Regex("(?i)\\b(detail|details|detailed|list|top \\d+|steps|step by step|explain|full)\\b").containsMatchIn(d.optString("query"))
        val first = results.firstOrNull()?.optString("snippet").orEmpty()
        val lead = d.optString("answer").ifBlank { sentences(first).take(if (detailed) 8 else 4).joinToString(" ").ifBlank { first } }.take(if (detailed) 1400 else 600)
        if (lead.isNotBlank()) k.put(body, k.text(lead, 12f, lines = if (detailed) 40 else 8).apply { setOnClickListener { maxLines = 40 } })
        list(d.optJSONArray("facts")).take(if (detailed) 12 else 4).forEach { f ->
            k.put(body, k.row().apply {
                gravity = android.view.Gravity.TOP
                addView(k.icon(Icons.CHECK, k.accent), LinearLayout.LayoutParams(k.dp(12), k.dp(12)).apply { marginEnd = k.dp(8); topMargin = k.dp(2) })
                addView(k.text(f.optString("text"), 11.5f), LinearLayout.LayoutParams(0, -2, 1f))
            }, 8)
        }
        results.take(if (detailed) 7 else 4).forEachIndexed { n, r ->
            val url = r.optString("url")
            k.divider(body)
            k.put(body, k.row().apply {
                addView(k.text("${n + 1}", 11f, k.accent, true), LinearLayout.LayoutParams(k.dp(18), -2))
                if (host(url).isNotBlank()) addView(k.picture("https://www.google.com/s2/favicons?sz=64&domain=" + host(url), 4),
                    LinearLayout.LayoutParams(k.dp(16), k.dp(16)).apply { marginEnd = k.dp(8) })
                addView(k.column().apply {
                    k.put(this, k.text(r.optString("title"), 11f, k.ink, true, 1))
                    k.put(this, k.text(host(url), 9.5f, k.mute, lines = 1), 2)
                    val about = r.optString("snippet").replace('\n', ' ')
                    if (about.isNotBlank()) k.put(this, k.text(about, 10.5f, k.mute, lines = if (detailed) 4 else 2), 3)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                r.optString("image").takeIf { it.isNotBlank() }?.let { thumb(it, 64, 52, this) }
                setOnClickListener { open(url) }
            })
        }
        if (body.childCount == 0) k.put(body, k.text("Nothing readable was found.", 11.5f, k.mute))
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

    private fun weatherIcon(code: Int, day: Boolean, size: Int): View = FrameLayout(c).apply {
        fun layer(path: String, color: Int) = addView(k.icon(path, color), FrameLayout.LayoutParams(k.dp(size), k.dp(size), Gravity.CENTER))
        val sun = 0xFFF5B942.toInt()
        val moon = 0xFFA9B4D9.toInt()
        val cloud = k.mute
        val water = 0xFF5AA7F0.toInt()
        when (code) {
            0 -> layer(if (day) Icons.SUN else Icons.MOON, if (day) sun else moon)
            1, 2 -> { layer(Icons.SMALL_SUN, if (day) sun else moon); layer(Icons.CLOUD, cloud) }
            45, 48 -> { layer(Icons.HIGH_CLOUD, cloud); layer(Icons.FOG, cloud) }
            in 51..67, in 80..82 -> { layer(Icons.HIGH_CLOUD, cloud); layer(Icons.RAIN, water) }
            in 71..77, 85, 86 -> { layer(Icons.HIGH_CLOUD, cloud); layer(Icons.SNOW, water) }
            in 95..99 -> { layer(Icons.HIGH_CLOUD, cloud); layer(Icons.BOLT, sun) }
            else -> layer(Icons.CLOUD, cloud)
        }
    }

    private fun words(code: Int) = when (code) {
        0 -> "Clear"
        1, 2 -> "Partly cloudy"
        3 -> "Cloudy"
        45, 48 -> "Fog"
        in 51..57 -> "Drizzle"
        in 58..67, in 80..82 -> "Rain"
        in 71..77, 85, 86 -> "Snow"
        in 95..99 -> "Thunderstorm"
        else -> "Weather"
    }

    private fun weather(body: LinearLayout, w: JSONObject) {
        val code = w.getInt("code")
        val today = w.getJSONObject("today")
        val next = w.getJSONObject("tomorrow")
        k.put(body, k.row().apply {
            addView(k.text("${w.getInt("temp")}\u00b0", 40f, k.ink, true))
            addView(k.column().apply {
                k.put(this, k.text(words(code), 12f, k.ink, true, 1))
                k.put(this, k.text("Feels ${w.getInt("feels")}\u00b0  \u00b7  H ${today.getInt("max")}\u00b0  L ${today.getInt("min")}\u00b0", 10f, k.mute, lines = 1), 4)
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = k.dp(10) })
            addView(weatherIcon(code, w.optInt("day", 1) == 1, 34), LinearLayout.LayoutParams(k.dp(38), k.dp(38)))
        }, 0)
        fun stat(icon: String, value: String, label: String) = k.row().apply {
            contentDescription = label
            addView(k.icon(icon, k.mute), LinearLayout.LayoutParams(k.dp(12), k.dp(12)).apply { marginEnd = k.dp(5) })
            addView(k.text(value, 10.5f, k.ink))
        }
        k.put(body, k.row().apply {
            listOf(stat(Icons.DROP, "${today.getInt("rain")}% rain", "Chance of rain"), stat(Icons.WIND, "${w.optInt("wind")} km/h", "Wind"),
                stat(Icons.INFO, "${w.optInt("humidity")}% humid", "Humidity")).forEach { addView(it, LinearLayout.LayoutParams(0, -2, 1f)) }
        }, 10)
        k.divider(body)
        val hours = w.getJSONArray("hours")
        k.put(body, k.row().apply {
            for (i in 0 until hours.length()) {
                val h = hours.getJSONObject(i)
                addView(k.column().apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    addView(k.text(h.getString("time"), 9.5f, k.mute))
                    addView(weatherIcon(h.getInt("code"), h.optInt("day", 1) == 1, 18), LinearLayout.LayoutParams(k.dp(22), k.dp(22)).apply { topMargin = k.dp(4); bottomMargin = k.dp(3) })
                    addView(k.text("${h.getInt("temp")}\u00b0", 11f, k.ink, true))
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
        })
        k.divider(body)
        k.put(body, k.row().apply {
            addView(k.text("Tomorrow", 11f, k.mute), LinearLayout.LayoutParams(0, -2, 1f))
            addView(weatherIcon(next.optInt("code", 3), true, 16), LinearLayout.LayoutParams(k.dp(20), k.dp(20)).apply { marginEnd = k.dp(8) })
            addView(k.text("${next.getInt("max")}\u00b0 / ${next.getInt("min")}\u00b0  \u00b7  ${next.getInt("rain")}%", 11f, k.ink, true))
        })
        k.put(body, k.text("Open-Meteo.com", 8.5f, k.mute).apply { setOnClickListener { open("https://open-meteo.com") } }, 10)
    }
}
