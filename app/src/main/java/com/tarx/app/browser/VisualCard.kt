package com.tarx.app.browser

import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import org.json.JSONObject
import kotlin.concurrent.thread

/** number, steps, table, gallery, list, progress or error. One item per line: "label | detail | more". */
internal object VisualCard {
    fun fill(k: Kit, body: LinearLayout, d: JSONObject, open: (String) -> Unit, close: () -> Unit) {
        val kind = d.optString("kind")
        val rows = d.optString("items").lines().filter { it.isNotBlank() }.map { l -> l.split("|").map { it.trim() } }
        val made = d.optLong("at", System.currentTimeMillis())
        fun button(label: String, tap: () -> Unit) = k.text(label, 14f, k.accent, true).apply { minHeight = k.dp(48); setOnClickListener { tap() } }
        var x = 0f
        k.put(body, k.text(d.optString("title") + "  (swipe here to close)", 15f, k.ink, true).apply {
            minHeight = k.dp(48)
            setOnTouchListener { view, e ->
                if (e.action == android.view.MotionEvent.ACTION_DOWN) { x = e.rawX; view.parent.requestDisallowInterceptTouchEvent(true) }
                if (e.action == android.view.MotionEvent.ACTION_UP && kotlin.math.abs(e.rawX - x) > k.dp(80)) close()
                true
            }
        }, 4)
        if (rows.isEmpty() || kind == "error") {
            k.put(body, k.text(rows.firstOrNull()?.get(0) ?: "No data found.", 13f), 8)
            k.put(body, button("Retry on the web") { open(WebData.searchUrl(d.optString("title"))) }, 8)
        } else when (kind) {
            "number" -> {
                k.put(body, k.text(rows[0][0], 40f, k.ink, true), 8)
                rows[0].getOrNull(1)?.let { k.put(body, k.text(it, 12f, k.mute), 2) }
            }
            "steps" -> {
                var at = 0
                val words = k.text("", 17f)
                fun draw() { words.text = "Step ${at + 1} of ${rows.size}\n\n${rows[at].joinToString("\n")}" }
                draw()
                k.put(body, words, 10)
                k.put(body, button("Next step") { at = (at + 1) % rows.size; draw() }, 8)
                k.put(body, button("Previous step") { at = (at - 1 + rows.size) % rows.size; draw() }, 0)
            }
            "progress" -> rows.forEach { r ->
                val pct = r.getOrNull(1)?.removeSuffix("%")?.toIntOrNull()?.coerceIn(0, 100) ?: 0
                k.put(body, k.text("${r[0]}: $pct%", 13f), 10)
                k.put(body, ProgressBar(k.c, null, android.R.attr.progressBarStyleHorizontal).apply { progress = pct }, 2)
            }
            "table" -> {
                val grid = android.widget.TableLayout(k.c)
                rows.forEachIndexed { n, r ->
                    val differs = n > 0 && r.drop(1).distinct().size > 1
                    grid.addView(android.widget.TableRow(k.c).apply {
                        r.forEachIndexed { i, cell ->
                            addView(k.text(if (i == 0 && differs) "* $cell" else cell, 12f, k.ink, n == 0 || differs).apply {
                                maxWidth = k.dp(130); setPadding(k.dp(6), k.dp(8), k.dp(6), k.dp(8))
                            })
                        }
                    })
                }
                k.put(body, android.widget.HorizontalScrollView(k.c).apply { overScrollMode = android.view.View.OVER_SCROLL_NEVER; addView(grid) }, 8)
                k.put(body, k.text("* differs", 10f, k.mute), 4)
            }
            "chart" -> {
                fun value(r: List<String>) = r.getOrNull(1)?.replace(",", "")?.let { Regex("-?\\d+(\\.\\d+)?").find(it)?.value?.toFloatOrNull() } ?: 0f
                val top = rows.maxOf { kotlin.math.abs(value(it)) }.coerceAtLeast(0.001f)
                rows.forEach { r ->
                    k.put(body, k.text("${r[0]}: ${r.getOrElse(1) { "no data" }}", 12f), 8)
                    val share = (kotlin.math.abs(value(r)) / top).coerceIn(0.01f, 1f)
                    k.put(body, k.row().apply {
                        addView(View(k.c).apply { background = k.round(k.accent, 4) }, LinearLayout.LayoutParams(0, k.dp(8), share))
                        addView(View(k.c), LinearLayout.LayoutParams(0, k.dp(8), 1.001f - share))
                    }, 2)
                }
            }
            "graph" -> k.put(body, Graph(k, rows.filter { it.size > 1 }), 8, k.dp(280))
            else -> rows.forEach { r -> item(k, body, r, open) }
        }
        val mins = (System.currentTimeMillis() - made) / 60000
        k.put(body, k.text("Updated $mins min ago", 10f, k.mute), 12)
    }

    /** Nodes on a circle, one line per link: "from | to". */
    private class Graph(private val k: Kit, private val links: List<List<String>>) : View(k.c) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textAlign = android.graphics.Paint.Align.CENTER; textSize = k.dp(12).toFloat() }
        override fun onDraw(canvas: android.graphics.Canvas) {
            val names = links.flatMap { it.take(2) }.distinct().take(10)
            val at = names.mapIndexed { i, n ->
                val turn = 2 * Math.PI * i / names.size - Math.PI / 2
                n to Pair((width / 2 + width * 0.34 * Math.cos(turn)).toFloat(), (height / 2 + height * 0.38 * Math.sin(turn)).toFloat())
            }.toMap()
            paint.color = k.line; paint.strokeWidth = k.dp(2).toFloat()
            links.forEach { val a = at[it[0]]; val b = at[it[1]]; if (a != null && b != null) canvas.drawLine(a.first, a.second, b.first, b.second, paint) }
            at.forEach { (n, p) ->
                paint.color = k.accent; canvas.drawCircle(p.first, p.second, k.dp(6).toFloat(), paint)
                paint.color = k.ink; paint.typeface = com.tarx.app.executor.uiFont(k.c, false); canvas.drawText(n.take(18), p.first, p.second + k.dp(20), paint)
            }
        }
    }

    private val cache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

    /** One card per item; tapping opens its photos, facts and more, in place. */
    private fun item(k: Kit, body: LinearLayout, r: List<String>, open: (String) -> Unit) {
        val name = r[0]
        val details = k.column().apply { visibility = View.GONE }
        val strip = k.row()
        val urls = mutableListOf<String>()
        var limit = 6
        fun load() {
            strip.removeAllViews()
            repeat(3) {
                val box = View(k.c).apply { background = k.round(k.soft, 10) }
                strip.addView(box, LinearLayout.LayoutParams(k.dp(140), k.dp(100)).apply { marginEnd = k.dp(6) })
            }
            thread {
                val found = cache["$name $limit"] ?: photos(name, limit).also { if (it.isNotEmpty()) cache["$name $limit"] = it }
                strip.post {
                    strip.removeAllViews(); urls.clear(); urls += found
                    if (found.isEmpty()) strip.addView(k.text("No reliable photo found. Tap More photos to retry.", 12f, k.mute))
                    found.forEachIndexed { i, u ->
                        strip.addView(k.picture(u).apply { setOnClickListener { PhotoViewer.show(k, name, urls, emptyList(), i, open) } },
                            LinearLayout.LayoutParams(k.dp(140), k.dp(100)).apply { marginEnd = k.dp(6) })
                    }
                }
            }
        }
        fun button(label: String, tap: () -> Unit) = k.text(label, 13f, k.accent, true).apply { minHeight = k.dp(48); setOnClickListener { tap() } }
        k.divider(body)
        k.put(body, k.column().apply {
            addView(k.text(name, 15f, k.ink, true))
            r.getOrNull(1)?.let { addView(k.text(it, 12f, k.mute)) }
            minimumHeight = k.dp(48)
            setOnClickListener {
                details.visibility = if (details.visibility == View.GONE) View.VISIBLE else View.GONE
                if (strip.childCount == 0) load()
            }
        })
        k.put(details, android.widget.HorizontalScrollView(k.c).apply { overScrollMode = android.view.View.OVER_SCROLL_NEVER; addView(strip) }, 6)
        r.getOrNull(2)?.let { k.put(details, k.text(it, 13f), 6) }
        k.put(details, button("More photos") { limit += 6; load() }, 4)
        k.put(details, button("More info and sources") { open(WebData.searchUrl(name)) }, 0)
        k.put(details, button("Map") { open("https://www.google.com/maps/search/?api=1&query=" + java.net.URLEncoder.encode(name, "UTF-8")) }, 0)
        k.put(body, details)
    }

    private fun photos(name: String, limit: Int): List<String> = runCatching {
        val api = "https://commons.wikimedia.org/w/api.php?action=query&format=json&generator=search&gsrnamespace=6&prop=imageinfo&iiprop=url&iiurlwidth=900"
        val c = java.net.URL("$api&gsrlimit=$limit&gsrsearch=" + java.net.URLEncoder.encode(name, "UTF-8")).openConnection()
        c.setRequestProperty("User-Agent", "Tarx/1.0 (personal Android app)")
        c.connectTimeout = 8000; c.readTimeout = 8000
        val pages = JSONObject(c.getInputStream().bufferedReader().readText()).getJSONObject("query").getJSONObject("pages")
        pages.keys().asSequence().mapNotNull { pages.getJSONObject(it).optJSONArray("imageinfo")?.optJSONObject(0)?.optString("thumburl") }
            .filter { u -> u.substringBefore('?').lowercase().let { it.endsWith(".jpg") || it.endsWith(".jpeg") || it.endsWith(".png") } }
            .distinct().toList()
    }.getOrDefault(emptyList())
}
