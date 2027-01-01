package com.tarx.app.browser

import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout

/** What a card can ask of the window that holds it. */
internal class Host(val open: (String) -> Unit, val ask: (String) -> Unit, val keep: (Int) -> Unit)

internal fun Kit.chip(label: String, on: Boolean = false, tap: () -> Unit) = text(label, 11f, if (on) surface else accent, true).apply {
    background = round(if (on) accent else soft, 12); setPadding(dp(11), dp(8), dp(11), dp(8)); setOnClickListener { tap() }
}

/** One line of chips that slides sideways when it does not fit. */
internal fun Kit.chipRow(views: List<View>): HorizontalScrollView = HorizontalScrollView(c).apply {
    overScrollMode = android.view.View.OVER_SCROLL_NEVER
    isHorizontalScrollBarEnabled = false
    addView(row().apply { views.forEach { addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) }) } })
}

/** A thin bar filled to [share]. */
internal fun Kit.meter(share: Double, color: Int = accent): LinearLayout = row().apply {
    val s = share.toFloat().coerceIn(0.02f, 1f)
    addView(View(c).apply { background = round(color, 4) }, LinearLayout.LayoutParams(0, dp(5), s))
    addView(View(c).apply { background = round(soft, 4) }, LinearLayout.LayoutParams(0, dp(5), 1.001f - s))
}

/** Big numbers with small names, side by side. */
internal fun Kit.tiles(items: List<Pair<String, String>>): LinearLayout = row().apply {
    items.forEachIndexed { i, (value, name) ->
        addView(column().apply {
            background = round(soft, 12); setPadding(dp(9), dp(8), dp(9), dp(8))
            put(this, text(value, 13f, ink, true, 1))
            put(this, text(name, 9f, mute, lines = 1), 3)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = dp(5) })
    }
}

/** A numbered or marked line: something small on the left, a title and a quieter second line. */
internal fun Kit.line(mark: String, title: String, sub: String = "", lines: Int = 2, tap: (() -> Unit)? = null): LinearLayout = row().apply {
    gravity = Gravity.TOP
    addView(text(mark, 11f, accent, true), LinearLayout.LayoutParams(dp(22), -2))
    addView(column().apply {
        put(this, text(title, 11.5f, ink, lines = lines))
        if (sub.isNotBlank()) put(this, text(sub, 9.5f, mute, lines = 1), 3)
    }, LinearLayout.LayoutParams(0, -2, 1f))
    if (tap != null) setOnClickListener { tap() }
}

/** Views of the same answer. [names] are shown on chips, [words] are what can be said to open each. */
internal class Tabs(private val k: Kit, body: LinearLayout, private val items: List<Item>, start: String = "") {
    class Item(val key: String, val name: String, val words: String, val draw: (LinearLayout) -> Unit)

    private val bar = k.row().apply { background = k.round(k.soft, 14); setPadding(k.dp(3), k.dp(3), k.dp(3), k.dp(3)) }
    private val page = k.column()
    var at = 0; private set

    init {
        if (items.size > 1) k.put(body, bar, 6)
        k.put(body, page, 12)
        select(items.indexOfFirst { it.key == start }.coerceAtLeast(0))
    }

    private fun icon(key: String) = when (key) {
        "answer" -> Solid.ARTICLE
        "graph" -> Solid.CHART
        "photos" -> Solid.PHOTO
        "visual" -> Solid.SHAPES
        "timeline", "hours" -> Solid.CLOCK
        "sources" -> Solid.LINK
        "map" -> Solid.PIN
        "list", "week" -> Solid.LIST
        "side" -> Solid.COMPARE
        "rain" -> Solid.DROP
        else -> Solid.INFO
    }

    /** One bar with equal parts, a solid icon over each name; only the open one is coloured. */
    fun select(i: Int) {
        if (i !in items.indices) return
        at = i
        bar.removeAllViews()
        items.forEachIndexed { n, item ->
            val color = if (n == i) k.surface else k.mute
            bar.addView(k.column().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                if (n == i) background = k.round(k.accent, 11)
                setPadding(k.dp(2), k.dp(7), k.dp(2), k.dp(6))
                addView(k.icon(icon(item.key), color, true), LinearLayout.LayoutParams(k.dp(16), k.dp(16)))
                addView(k.text(item.name, 10f, color, true, 1).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = k.dp(4) })
                contentDescription = item.name
                setOnClickListener { select(n) }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        page.removeAllViews()
        items[i].draw(page)
        Motion.cascade(page)
    }

    /** The reply when [said] named one of the views. */
    fun command(said: String): String? {
        val i = items.indexOfFirst { CardCommands.asks(said, it.words) }
        if (i < 0) return null
        select(i)
        return "Showing ${items[i].name}."
    }
}
