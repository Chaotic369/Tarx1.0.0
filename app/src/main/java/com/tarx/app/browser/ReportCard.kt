package com.tarx.app.browser

import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import org.json.JSONObject

/** Research results drawn with the fetch card's own parts: sort chips, photo rows, tap a place for everything. */
internal object ReportCard {
    private fun tint(scene: String) = android.graphics.Color.parseColor(when (scene) {
        "Waterfall" -> "#38BDF8"; "Dam or lake" -> "#3B82F6"; "Riverside" -> "#14B8A6"; "Hill" -> "#D97706"; "Hill with water" -> "#8B5CF6"
        "Forest or wildlife" -> "#22C55E"; "Temple or heritage" -> "#F97316"; "Park or garden" -> "#84CC16"; else -> "#8B9098"
    })

    fun fill(k: Kit, body: LinearLayout, data: JSONObject, open: (String) -> Unit) {
        fun draw() { body.removeAllViews(); fill(k, body, data, open); Motion.cascade(body) }
        fun chip(label: String, on: Boolean, tap: () -> Unit) = k.text(label, 11f, if (on) k.surface else k.accent, true).apply {
            background = k.round(if (on) k.accent else k.soft, 12); setPadding(k.dp(10), k.dp(7), k.dp(10), k.dp(7)); setOnClickListener { tap() }
        }
        val places = data.getJSONArray("places").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        val sort = data.optString("sort", "score")
        k.put(body, k.chipRow(listOf("score" to "Best", "km" to "Nearest", "cost" to "Cheapest", "rules" to "Fewest rules").map { (key, label) ->
            chip(label, sort == key) { data.put("sort", key); draw() }
        }), 4)
        // scene filter: only the kinds that were found, each with its count
        val scene = data.optString("scene")
        val kinds = places.groupingBy { it.optString("scene", "Other") }.eachCount()
        k.put(body, k.chipRow(listOf("" to "All ${places.size}").plus(kinds.map { (name, n) -> name to "$name $n" }).map { (key, label) ->
            chip(label, scene == key) { data.put("scene", key); draw() }
        }), 6)
        val shown = places.filter { scene.isEmpty() || it.optString("scene", "Other") == scene }
        val sorted = if (sort == "score") shown.sortedByDescending { it.optDouble("score", 0.0) } else shown.sortedBy { it.optDouble(sort, 1e9) }
        sorted.forEachIndexed { i, p ->
            val photos = p.getJSONArray("photos")
            val facts = listOfNotNull(
                if (p.has("km")) "%.0f km".format(p.getDouble("km")) else null,
                if (p.has("mins")) "${p.getInt("mins")} min" else null,
                if (p.has("cost")) "₹${p.getDouble("cost").toInt()}" else null,
                "score %.1f".format(p.getDouble("score")),
            ).joinToString(" • ")
            val scene1 = p.optString("scene", "Other")
            val row = k.row()
            if (photos.length() > 0) row.addView(k.picture(photos.getString(0)), LinearLayout.LayoutParams(k.dp(68), k.dp(68)).apply { marginEnd = k.dp(10) })
            val words = k.column()
            words.addView(k.text("${i + 1}. ${p.getString("name")}", 13f, k.ink, true, 2))
            words.addView(k.text(facts, 11f, k.mute))
            // coloured scene tag, with "Top pick" on the best of the current list
            val tags = k.row()
            tags.addView(k.text(scene1, 10f, tint(scene1), true).apply { background = k.round(k.soft, 8); setPadding(k.dp(8), k.dp(3), k.dp(8), k.dp(3)) })
            if (i == 0 && sort == "score") tags.addView(k.text("Top pick", 10f, k.surface, true).apply { background = k.round(k.accent, 8); setPadding(k.dp(8), k.dp(3), k.dp(8), k.dp(3)) },
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = k.dp(6) })
            k.put(words, tags, 4)
            // score out of 10 as a bar in the scene colour
            val share = (p.getDouble("score") / 10).toFloat().coerceIn(0.03f, 1f)
            k.put(words, k.row().apply {
                addView(View(k.c).apply { background = k.round(tint(scene1), 4) }, LinearLayout.LayoutParams(0, k.dp(4), share))
                addView(View(k.c).apply { background = k.round(k.soft, 4) }, LinearLayout.LayoutParams(0, k.dp(4), 1.001f - share))
            }, 5)
            row.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
            k.divider(body)
            k.put(body, row)
            val details = k.column().apply { visibility = View.GONE }
            val strip = k.row()
            k.put(details, HorizontalScrollView(k.c).apply { isHorizontalScrollBarEnabled = false; addView(strip) })
            if (photos.length() == 0) k.put(details, k.text("No photo matched this place by name.", 11f, k.mute))
            val info = p.getJSONObject("info")
            info.keys().forEach { key ->
                if (!info.isNull(key)) {
                    k.put(details, k.text(key.replace("_text", "").replace('_', ' ').replaceFirstChar { it.uppercase() }, 11f, k.accent, true))
                    k.put(details, k.text(info.optString(key), 12f), 2)
                }
            }
            val links = mutableListOf<View>(chip("Map", false) { open(p.getString("map")) })
            val src = p.getJSONArray("sources")
            for (n in 0 until minOf(src.length(), 4)) links += chip("Source ${n + 1}", false) { open(src.getString(n)) }
            k.put(details, k.chipRow(links))
            k.put(body, details)
            row.setOnClickListener {
                // the big photos load only when a place is first opened
                if (strip.childCount == 0) for (n in 0 until photos.length()) strip.addView(k.column().apply {
                    // the place's name under each photo
                    addView(k.picture(photos.getString(n)), LinearLayout.LayoutParams(k.dp(150), k.dp(100)))
                    addView(k.text("${p.getString("name")} • ${n + 1}/${photos.length()}", 10f, k.mute, false, 1), LinearLayout.LayoutParams(k.dp(150), -2))
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = k.dp(6) })
                details.visibility = if (details.visibility == View.GONE) View.VISIBLE else View.GONE
            }
        }
    }
}
