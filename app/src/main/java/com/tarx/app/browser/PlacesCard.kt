package com.tarx.app.browser

import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import org.json.JSONObject

/** The interactive inside of the places card: list, photo gallery and comparison with bar graphs. */
internal object PlacesCard {
    private fun glyph(type: String) = when {
        type.contains("water") || type.contains("dam") || type.contains("reservoir") -> Icons.DROP
        type.contains("park") || type.contains("picnic") || type.contains("garden") -> Icons.SUN
        type.contains("view") || type.contains("peak") -> Icons.WIND
        else -> Icons.PIN
    }

    private fun dist(p: JSONObject) = if (p.has("road")) p.getDouble("road") else p.getDouble("straight")

    fun fill(k: Kit, body: LinearLayout, data: JSONObject) {
        val c = k.c
        fun draw() { body.removeAllViews(); fill(k, body, data); Motion.cascade(body) }
        fun chip(label: String, on: Boolean = false, tap: () -> Unit) = k.text(label, 11f, if (on) k.surface else k.accent, true).apply {
            background = k.round(if (on) k.accent else k.soft, 99); setPadding(k.dp(10), k.dp(7), k.dp(10), k.dp(7)); setOnClickListener { tap() }
        }
        fun chips(vararg views: View) = k.row().apply { views.forEach { addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = k.dp(6) }) } }
        fun background(work: () -> Unit) = Thread { runCatching(work); body.post { draw() } }.start()
        data.optString("error").takeIf { it.isNotEmpty() }?.let { k.put(body, k.text(it, 12f)); return }
        val spots = data.getJSONArray("spots")
        val pick = data.optJSONArray("pick")?.let { a -> (0 until a.length()).map { a.getInt(it) } }.orEmpty().toMutableList()
        val top = (0 until spots.length()).maxOf { dist(spots.getJSONObject(it)) }.coerceAtLeast(0.1)

        fun bar(share: Double) = k.row().apply {
            val s = share.toFloat().coerceIn(0.03f, 1f)
            addView(View(c).apply { background = k.round(k.accent, 4) }, LinearLayout.LayoutParams(0, k.dp(5), s))
            addView(View(c).apply { background = k.round(k.soft, 4) }, LinearLayout.LayoutParams(0, k.dp(5), 1.001f - s))
        }
        fun label(p: JSONObject) = if (p.has("road")) "%.1f km road \u2022 %d min".format(p.getDouble("road"), p.getInt("min"))
            else "%.1f km straight line".format(p.getDouble("straight"))
        fun photo(p: JSONObject) = p.optJSONArray("photos")?.optString(0).orEmpty()
        fun directions(p: JSONObject) {
            val url = "https://www.google.com/maps/dir/?api=1&destination=${p.getDouble("lat")},${p.getDouble("lon")}"
            runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }

        CardCommands.bind(body) { said ->
            val mode = when {
                CardCommands.asks(said, "map|radar") -> "map"
                CardCommands.asks(said, "graph|chart|distance graph") -> "graph"
                CardCommands.asks(said, "list|places") -> "list"
                else -> null
            }
            if (mode == null) null else { data.put("mode", mode); draw(); FloatingBrowser.hold(120); "Showing the $mode." }
        }
        val views = k.chipRow(listOf("list" to "List", "map" to "Map", "graph" to "Graph").map { (m, name) ->
            chip(name, data.optString("mode") == m) { data.put("mode", m); draw() }
        })
        val visible = (0 until minOf(data.getInt("shown"), spots.length())).map { spots.getJSONObject(it) }
        when (data.optString("mode")) {
            "map" -> {
                k.put(body, views)
                val read = k.column()
                k.put(body, Radar(k, data.getDouble("lat") to data.getDouble("lon"), visible.map { it.getDouble("lat") to it.getDouble("lon") }) { i ->
                    val p = visible[i]
                    read.removeAllViews()
                    k.put(read, k.text("${i + 1}. " + p.getString("name"), 12f, bold = true, lines = 2))
                    k.put(read, k.text(label(p), 10f, k.mute), 3)
                    k.put(read, chips(chip("Directions") { directions(p) }), 6)
                    FloatingBrowser.hold(120)
                }, 8, k.dp(210))
                k.put(body, read, 8)
                k.put(body, k.text("Straight-line direction from the centre. Tap a number.", 9.5f, k.mute))
            }
            "graph" -> {
                k.put(body, views)
                val names = visible.indices.map { "${it + 1}" }
                val km = k.text("Distance in km", 10.5f, k.mute, lines = 2)
                k.put(body, km, 10)
                k.put(body, Plot(k, visible.map { dist(it) }, names, true, { "%.1f km".format(it) }, 0.0) { i ->
                    km.text = visible[i].getString("name") + "  \u2022  " + label(visible[i])
                }, 6, k.dp(96))
                if (visible.all { it.has("min") }) {
                    val time = k.text("Drive time in minutes", 10.5f, k.mute, lines = 2)
                    k.put(body, time, 12)
                    k.put(body, Plot(k, visible.map { it.getDouble("min") }, names, true, { "${it.toInt()} min" }, 0.0) { i ->
                        time.text = visible[i].getString("name") + "  \u2022  " + visible[i].getInt("min") + " min"
                    }, 6, k.dp(96))
                }
            }
            "photos" -> {
                val p = spots.getJSONObject(pick.firstOrNull() ?: 0)
                k.put(body, chips(chip("Back") { data.put("mode", "list"); draw() }, chip("Directions") { directions(p) }))
                k.put(body, k.text(p.getString("name"), 13f, bold = true))
                val list = p.optJSONArray("photos")
                if (list == null || list.length() == 0) k.put(body, k.text("No matching photo found.", 11.5f, k.mute))
                else {
                    val strip = k.row()
                    for (i in 0 until list.length()) strip.addView(k.picture(list.getString(i), 14), LinearLayout.LayoutParams(k.dp(240), k.dp(170)).apply { marginEnd = k.dp(8) })
                    k.put(body, HorizontalScrollView(c).apply { overScrollMode = android.view.View.OVER_SCROLL_NEVER; isHorizontalScrollBarEnabled = false; addView(strip) })
                    k.put(body, k.text("Web photos matched by name. Swipe for more.", 9.5f, k.mute))
                }
            }
            "compare" -> {
                k.put(body, chips(chip("Back") { data.put("mode", "list"); draw() }))
                val picked = pick.map { spots.getJSONObject(it) }
                val longest = picked.maxOf { dist(it) }.coerceAtLeast(0.1)
                val columns = k.row().apply { gravity = android.view.Gravity.TOP }
                picked.forEach { p ->
                    val col = k.column()
                    k.put(col, k.picture(photo(p), 12), 0, k.dp(76))
                    k.put(col, k.text(p.getString("name"), 11.5f, bold = true, lines = 2))
                    k.put(col, k.text(p.getString("type"), 10f, k.mute), 3)
                    k.put(col, k.text(label(p), 10.5f), 6)
                    k.put(col, bar(dist(p) / longest), 6)
                    k.put(col, chip("Directions") { directions(p) })
                    columns.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = k.dp(8) })
                }
                k.put(body, columns)
                k.put(body, k.text("Nearest: " + picked.minByOrNull { dist(it) }!!.getString("name"), 11f, k.accent, true))
            }
            else -> {
                val shown = minOf(data.getInt("shown"), spots.length())
                k.put(body, views)
                k.put(body, k.text("$shown of ${spots.length()} \u2022 within ${data.getInt("radius") / 1000} km \u2022 ${data.getString("from")}", 10f, k.mute))
                for (i in 0 until shown) {
                    val p = spots.getJSONObject(i)
                    k.divider(body)
                    k.put(body, k.row().apply {
                        val art = android.widget.FrameLayout(c).apply {
                            background = k.round(k.soft, 12)
                            addView(k.icon(glyph(p.getString("type")), k.accent), android.widget.FrameLayout.LayoutParams(k.dp(24), k.dp(24), android.view.Gravity.CENTER))
                            if (photo(p).isNotEmpty()) addView(k.picture(photo(p), 12), android.widget.FrameLayout.LayoutParams(-1, -1))
                            setOnClickListener { data.put("mode", "photos").put("pick", org.json.JSONArray(listOf(i))); draw() }
                        }
                        addView(art, LinearLayout.LayoutParams(k.dp(72), k.dp(64)).apply { marginEnd = k.dp(10) })
                        addView(k.column().apply {
                            k.put(this, k.text("${i + 1}. " + p.getString("name"), 12f, bold = true, lines = 2))
                            k.put(this, k.text(p.getString("type") + " \u2022 " + label(p), 10f, k.mute), 3)
                            k.put(this, bar(dist(p) / top), 6)
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                    }, 8)
                    k.put(body, chips(chip("Directions") { directions(p) }, chip("Compare", i in pick) {
                        if (!pick.remove(i)) pick.add(i)
                        while (pick.size > 3) pick.removeAt(0)
                        data.put("pick", org.json.JSONArray(pick)); if (pick.size >= 2) data.put("mode", "compare"); draw()
                    }), 6)
                }
                val foot = ArrayList<View>()
                if (shown < spots.length()) foot += chip("More spots") { background { Places.more(data) } }
                foot += chip("Search web") { BrowserVoice.openFull(c.applicationContext, WebData.searchUrl(data.getString("query"))) }
                k.put(body, chips(*foot.toTypedArray()), 12)
                k.put(body, k.text("Map data \u00a9 OpenStreetMap. Check timings and safety locally.", 9f, k.mute))
            }
        }
    }
}
