package com.tarx.app.browser

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils

/** Picks and draws a picture that explains an answer: a turning solid, a step flow, a share ring or a structure tree. */
internal object Visuals {
    class Plan(val draw: (LinearLayout) -> Unit)

    private val SOLIDS = listOf(
        "cube" to Regex("(?i)\\bcubes?\\b|\\bcubic\\b"),
        "cuboid" to Regex("(?i)\\bcuboids?\\b|rectangular prism|rectangular box"),
        "sphere" to Regex("(?i)\\bspheres?\\b|\\bspherical\\b"),
        "cylinder" to Regex("(?i)\\bcylinders?\\b|\\bcylindrical\\b"),
        "cone" to Regex("(?i)\\bcones?\\b|\\bconical\\b"),
        "pyramid" to Regex("(?i)\\bpyramids?\\b"),
        "prism" to Regex("(?i)\\bprisms?\\b"),
    )
    private val NOT_GEOMETRY = Regex("(?i)cube root|ice cube|stock cube|sugar cube|pyramid scheme|food pyramid|maslow|population pyramid|age pyramid|cone snail|ice cream cone|traffic cone")
    private val HOW = Regex("(?i)\\b(how|steps?|process|procedure|recipe|guide|ways?|method|stages?|apply|register|install|setup|set up|kaise|tarika|banaye|banate)\\b")
    private val STRUCTURE = Regex("(?i)\\b(types?|kinds?|categories|classification|components?|parts?|structure|layers?|branches|elements|sections|levels|features|anatomy|architecture|hierarchy|overview)\\b")
    private val PALETTE = listOf("#4C8DF6", "#F59E0B", "#10B981", "#EF4444", "#8B5CF6", "#06B6D4")

    private class Info(val title: String, val formulas: List<Pair<String, String>>, val facts: String)
    private val INFO = mapOf(
        "cube" to Info("Cube", listOf("Volume" to "a³", "Surface area" to "6a²"), "6 faces · 12 edges · 8 vertices"),
        "cuboid" to Info("Cuboid", listOf("Volume" to "l × w × h", "Surface area" to "2(lw + wh + hl)"), "6 faces · 12 edges · 8 vertices"),
        "sphere" to Info("Sphere", listOf("Volume" to "4⁄3 π r³", "Surface area" to "4 π r²"), "1 curved surface · no edges"),
        "cylinder" to Info("Cylinder", listOf("Volume" to "π r² h", "Surface area" to "2 π r (r + h)"), "2 flat faces · 1 curved surface"),
        "cone" to Info("Cone", listOf("Volume" to "⅓ π r² h", "Surface area" to "π r (r + l)"), "1 flat face · 1 curved surface · 1 vertex"),
        "pyramid" to Info("Square pyramid", listOf("Volume" to "⅓ × base area × h", "Surface area" to "base + ½ × perimeter × slant"), "5 faces · 8 edges · 5 vertices"),
        "prism" to Info("Triangular prism", listOf("Volume" to "base area × length", "Surface area" to "2 × base + side faces"), "5 faces · 9 edges · 6 vertices"),
    )

    /** A solid icon that fits what was asked. */
    fun icon(q: String): String {
        fun has(w: String) = Regex("(?i)\\b($w)\\b").containsMatchIn(q)
        return when {
            has("weather|rain|temperature|mausam|baarish") -> Solid.DROP
            has("train|railway|pnr|metro") -> Solid.TRAIN
            has("news|khabar|headlines?") -> Solid.NEWS
            has("price|cost|rate|kimat|fee|salary") -> Solid.PRICE
            has("near|nearby|map|route|distance|address|location") -> Solid.PIN
            has("video|trailer|youtube") -> Solid.VIDEO
            has("photos?|pictures?|images?") -> Solid.PHOTO
            has("history|timeline|date|when") -> Solid.CLOCK
            has("vs|versus|compare|difference|better") -> Solid.COMPARE
            has("calculate|convert|calculator|emi") -> Solid.CALC
            has("steps?|how to|guide|process") -> Solid.LIST
            else -> Solid.SEARCH
        }
    }

    /** The pictures worth drawing for this answer, at most two. Empty when nothing fits, so no tab is shown. */
    val CHART_ASKED = Regex("(?i)\\b(graphs?|charts?|stats|statistics|figures|data)\\b")

    fun plan(k: Kit, query: String, asked: String, figures: Map<String, List<Facts.Figure>>, steps: List<String>, outline: List<String>, host: Host): List<Plan> {
        val q = "$query $asked"
        val out = ArrayList<Plan>()
        if (!NOT_GEOMETRY.containsMatchIn(q)) SOLIDS.firstOrNull { it.second.containsMatchIn(q) }?.let { found -> out += Plan { solid(k, it, found.first, host) } }
        if (steps.size >= 3 && HOW.containsMatchIn(q)) out += Plan { flow(k, it, steps) }
        val shares = figures["%"].orEmpty().filter { it.value in 0.0..100.0 }.take(6)
        if (CHART_ASKED.containsMatchIn(q) && shares.size >= 3 && shares.sumOf { it.value } in 85.0..105.0) out += Plan { share(k, it, shares) }
        if (outline.size >= 3 && STRUCTURE.containsMatchIn(q)) out += Plan { tree(k, it, query, outline) }
        return out.take(2)
    }

    private fun solid(k: Kit, page: LinearLayout, kind: String, host: Host) {
        val info = INFO.getValue(kind)
        k.put(page, k.text(info.title, 12f, k.ink, true))
        k.put(page, SolidView(k, kind, k.accent) { host.keep(40) }, 6, k.dp(150))
        k.put(page, k.text("Drag to turn it", 9f, k.mute), 2)
        info.formulas.forEach { (name, formula) ->
            k.put(page, k.row().apply {
                addView(k.text(name, 10.5f, k.accent, true), LinearLayout.LayoutParams(k.dp(86), -2))
                addView(k.text(formula, 12f, k.ink, lines = 2), LinearLayout.LayoutParams(0, -2, 1f))
            }, 6)
        }
        k.put(page, k.text(info.facts, 10.5f, k.mute), 8)
    }

    private fun flow(k: Kit, page: LinearLayout, steps: List<String>) {
        val shown = steps.take(8)
        k.put(page, k.text("Step by step", 12f, k.ink, true), 0)
        shown.forEachIndexed { i, text ->
            val last = i == shown.lastIndex
            k.put(page, k.row().apply {
                gravity = Gravity.TOP
                addView(k.column().apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    addView(k.text("${i + 1}", 10f, k.surface, true).apply {
                        gravity = Gravity.CENTER
                        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(k.accent) }
                    }, LinearLayout.LayoutParams(k.dp(22), k.dp(22)))
                    if (!last) addView(View(k.c).apply { setBackgroundColor(ColorUtils.setAlphaComponent(k.mute, 110)) },
                        LinearLayout.LayoutParams(k.dp(2), 0, 1f).apply { topMargin = k.dp(2); bottomMargin = k.dp(2) })
                }, LinearLayout.LayoutParams(k.dp(30), -1))
                addView(k.text(text, 11.5f, k.ink, lines = 4).apply { setPadding(0, k.dp(3), 0, k.dp(10)) }, LinearLayout.LayoutParams(0, -2, 1f))
            }, if (i == 0) 8 else 0)
        }
    }

    private fun share(k: Kit, page: LinearLayout, items: List<Facts.Figure>) {
        val colors = PALETTE.map { Color.parseColor(it) }
        k.put(page, k.text("How it divides", 12f, k.ink, true), 0)
        k.put(page, k.row().apply {
            addView(Donut(k, items.map { it.value }, colors, "${items.size} parts"), LinearLayout.LayoutParams(k.dp(110), k.dp(110)))
            addView(k.column().apply {
                items.forEachIndexed { i, f ->
                    k.put(this, k.row().apply {
                        addView(View(k.c).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(colors[i % colors.size]) } },
                            LinearLayout.LayoutParams(k.dp(8), k.dp(8)).apply { marginEnd = k.dp(7) })
                        addView(k.text(f.about.ifBlank { "Part ${i + 1}" } + "  " + f.shown, 11f, k.ink, lines = 1), LinearLayout.LayoutParams(0, -2, 1f))
                    }, 6)
                }
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = k.dp(12) })
        }, 8)
    }

    private fun tree(k: Kit, page: LinearLayout, query: String, outline: List<String>) {
        k.put(page, k.text("Structure", 12f, k.ink, true), 0)
        val root = query.trim().replaceFirstChar { it.uppercase() }.take(48)
        k.put(page, TreeView(k, root, outline.take(8)), 8)
    }
}
