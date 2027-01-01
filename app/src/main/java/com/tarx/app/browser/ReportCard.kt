package com.tarx.app.browser

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import org.json.JSONObject

/** Research results drawn with the fetch card's own parts: a scene mix bar, sort and filter chips, ranked rows, and everything about a place on tap. */
internal object ReportCard {
    private fun tint(scene: String) = android.graphics.Color.parseColor(when (scene) {
        "Waterfall" -> "#38BDF8"; "Dam or lake" -> "#3B82F6"; "Riverside" -> "#14B8A6"; "Hill" -> "#D97706"; "Hill with water" -> "#8B5CF6"
        "Forest or wildlife" -> "#22C55E"; "Temple or heritage" -> "#F97316"; "Park or garden" -> "#84CC16"; else -> "#8B9098"
    })

    private val SECTIONS = listOf(
        Triple("Getting there", Solid.TRAIN, listOf("area" to "Area", "how_by_car" to "By car", "how_by_train" to "By train")),
        Triple("Plan and cost", Solid.PRICE, listOf("best_time" to "Best time", "budget_text" to "Budget")),
        Triple("The place", Solid.PHOTO, listOf("about" to "About", "scenery_text" to "Scenery", "benefits" to "Good for")),
        Triple("Rules and safety", Solid.INFO, listOf("restrictions" to "Rules", "safety_text" to "Safety")),
    )

    private fun host(u: String) = android.net.Uri.parse(u).host.orEmpty().removePrefix("www.")

    fun fill(k: Kit, body: LinearLayout, data: JSONObject, open: (String) -> Unit) {
        fun draw() { body.removeAllViews(); fill(k, body, data, open); Motion.cascade(body) }
        fun chip(label: String, on: Boolean, tap: () -> Unit) = k.text(label, 11f, if (on) k.surface else k.accent, true).apply {
            background = k.round(if (on) k.accent else k.soft, 99); setPadding(k.dp(10), k.dp(7), k.dp(10), k.dp(7)); setOnClickListener { tap() }
        }
        fun pill(label: String) = k.text(label, 10f, k.ink, false).apply { background = k.round(k.soft, 9); setPadding(k.dp(8), k.dp(4), k.dp(8), k.dp(4)) }
        fun stat(icon: String, text: String) = k.row().apply {
            addView(k.icon(icon, k.mute, true), LinearLayout.LayoutParams(k.dp(11), k.dp(11)).apply { marginEnd = k.dp(4) })
            addView(k.text(text, 11f, k.mute, lines = 1))
        }

        val places = data.getJSONArray("places").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        val sort = data.optString("sort", "score")
        val scene = data.optString("scene")
        val kinds = places.groupingBy { it.optString("scene", "Other") }.eachCount()

        // the mix of place kinds as one bar, in the same colours as the tags below
        k.put(body, k.row().apply {
            kinds.forEach { (name, n) ->
                addView(View(k.c).apply { background = GradientDrawable().apply { setColor(tint(name)); cornerRadius = k.dp(3).toFloat() } },
                    LinearLayout.LayoutParams(0, k.dp(6), n.toFloat()).apply { marginEnd = k.dp(2) })
            }
        }, 2, k.dp(6))
        k.put(body, k.chipRow(listOf("score" to "Best", "km" to "Nearest", "cost" to "Cheapest", "rules" to "Fewest rules").map { (key, label) ->
            chip(label, sort == key) { data.put("sort", key); draw() }
        }), 8)
        k.put(body, k.chipRow(listOf("" to "All ${places.size}").plus(kinds.map { (name, n) -> name to "$name $n" }).map { (key, label) ->
            chip(label, scene == key) { data.put("scene", key); draw() }
        }), 6)

        val shown = places.filter { scene.isEmpty() || it.optString("scene", "Other") == scene }
        val sorted = if (sort == "score") shown.sortedByDescending { it.optDouble("score", 0.0) } else shown.sortedBy { it.optDouble(sort, 1e9) }
        sorted.forEachIndexed { i, p ->
            val photos = p.getJSONArray("photos")
            val captions = p.optJSONArray("captions")
            val scene1 = p.optString("scene", "Other")
            val score = p.getDouble("score")
            val row = k.row().apply { gravity = Gravity.TOP }

            // photo with its rank on it; a plain square when no photo matched this place by name
            val box = FrameLayout(k.c).apply { background = k.round(k.soft, 10) }
            if (photos.length() > 0) box.addView(k.picture(photos.getString(0)), FrameLayout.LayoutParams(-1, -1))
            else box.addView(k.icon(Solid.PHOTO, k.mute, true), FrameLayout.LayoutParams(k.dp(22), k.dp(22), Gravity.CENTER))
            box.addView(k.text("${i + 1}", 9f, k.surface, true).apply {
                gravity = Gravity.CENTER; background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(k.accent) }
            }, FrameLayout.LayoutParams(k.dp(18), k.dp(18), Gravity.TOP or Gravity.START).apply { setMargins(k.dp(4), k.dp(4), 0, 0) })
            row.addView(box, LinearLayout.LayoutParams(k.dp(72), k.dp(72)).apply { marginEnd = k.dp(10) })

            val words = k.column()
            words.addView(k.text(p.getString("name"), 13f, k.ink, true, 2))
            val facts = k.row()
            if (p.has("km")) facts.addView(stat(Solid.PIN, "%.0f km".format(p.getDouble("km")) + if (p.has("mins")) " · ${p.getInt("mins")} min" else ""),
                LinearLayout.LayoutParams(-2, -2).apply { marginEnd = k.dp(10) })
            if (p.has("cost")) facts.addView(stat(Solid.PRICE, "₹${p.getDouble("cost").toInt()}"), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = k.dp(10) })
            if (p.has("rules")) facts.addView(stat(Solid.INFO, "${p.getDouble("rules").toInt()} rules"))
            if (facts.childCount > 0) k.put(words, facts, 4)

            val tags = k.row()
            tags.addView(k.text(scene1, 10f, tint(scene1), true).apply { background = k.round(k.soft, 8); setPadding(k.dp(8), k.dp(3), k.dp(8), k.dp(3)) })
            if (i == 0 && sort == "score") tags.addView(k.text("Top pick", 10f, k.surface, true).apply { background = k.round(k.accent, 8); setPadding(k.dp(8), k.dp(3), k.dp(8), k.dp(3)) },
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = k.dp(6) })
            val known = p.optInt("known", -1)
            if (known >= 0) tags.addView(k.text(if (known <= 4) "Thin data" else "$known/${p.optInt("of", 9)} facts", 9f, k.mute),
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = k.dp(8) })
            k.put(words, tags, 5)

            // score out of 10 as a bar in the scene colour, with the number
            val share = (score / 10).toFloat().coerceIn(0.03f, 1f)
            k.put(words, k.row().apply {
                addView(View(k.c).apply { background = k.round(tint(scene1), 4) }, LinearLayout.LayoutParams(0, k.dp(4), share))
                addView(View(k.c).apply { background = k.round(k.soft, 4) }, LinearLayout.LayoutParams(0, k.dp(4), 1.001f - share))
                addView(k.text("%.1f".format(score), 10f, k.ink, true), LinearLayout.LayoutParams(-2, -2).apply { marginStart = k.dp(6) })
            }, 6)
            row.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
            k.divider(body)
            k.put(body, row)

            val details = k.column().apply { visibility = View.GONE }
            val strip = k.row()
            k.put(details, HorizontalScrollView(k.c).apply { overScrollMode = android.view.View.OVER_SCROLL_NEVER; isHorizontalScrollBarEnabled = false; addView(strip) })
            if (photos.length() == 0) k.put(details, k.text("No photo matched this place by name.", 11f, k.mute))
            val info = p.getJSONObject("info")
            val marks = p.optJSONArray("highlights")
            if (marks != null && marks.length() > 0) k.put(details, k.chipRow((0 until marks.length()).map { pill(marks.getString(it)) }), 8)
            SECTIONS.forEach { (title, icon, keys) ->
                val rows = keys.filter { (key, _) -> !info.isNull(key) && info.optString(key).isNotBlank() && info.optString(key) != "null" }
                if (rows.isEmpty()) return@forEach
                k.put(details, k.row().apply {
                    addView(k.icon(icon, k.accent, true), LinearLayout.LayoutParams(k.dp(12), k.dp(12)).apply { marginEnd = k.dp(6) })
                    addView(k.text(title, 10.5f, k.accent, true))
                }, 12)
                rows.forEach { (key, label) ->
                    k.put(details, k.text(label, 10f, k.mute, true), 6)
                    k.put(details, k.text(info.optString(key), 12f), 1)
                }
            }
            val links = mutableListOf<View>(chip("Map", false) { open(p.getString("map")) })
            val src = p.getJSONArray("sources")
            for (n in 0 until minOf(src.length(), 4)) links += chip(host(src.getString(n)).ifBlank { "Source ${n + 1}" }, false) { open(src.getString(n)) }
            k.put(details, k.chipRow(links), 12)
            k.put(body, details)
            row.setOnClickListener {
                // the big photos load only when a place is first opened, each with its caption
                if (strip.childCount == 0) for (n in 0 until photos.length()) strip.addView(k.column().apply {
                    addView(k.picture(photos.getString(n)), LinearLayout.LayoutParams(k.dp(150), k.dp(100)))
                    setOnClickListener {
                        PhotoViewer.show(k, p.getString("name"), (0 until photos.length()).map { photos.getString(it) },
                            (0 until photos.length()).map { captions?.optString(it).orEmpty() }, n, open)
                    }
                    val cap = captions?.optString(n).orEmpty().ifBlank { p.getString("name") }
                    addView(k.text(cap, 10f, k.mute, false, 2), LinearLayout.LayoutParams(k.dp(150), -2).apply { topMargin = k.dp(2) })
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = k.dp(6) })
                details.visibility = if (details.visibility == View.GONE) View.VISIBLE else View.GONE
            }
        }
        data.optString("via").takeIf { it.isNotBlank() }?.let {
            k.put(body, k.text("Searched with $it. Scores are estimates: check fees and rules before you go.", 9f, k.mute, lines = 2), 12)
        }
    }
}
