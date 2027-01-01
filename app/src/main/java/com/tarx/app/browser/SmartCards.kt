package com.tarx.app.browser

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject

/** One design for each kind of special answer. */
internal object SmartCards {
    private fun list(a: JSONArray?) = a?.let { (0 until it.length()).mapNotNull { i -> it.optJSONObject(i) } }.orEmpty()
    private fun strings(a: JSONArray?) = a?.let { (0 until it.length()).map { i -> it.optString(i) } }.orEmpty()
    private fun cap(s: String) = s.replaceFirstChar { it.uppercase() }

    /** False when [kind] has no design of its own here. */
    fun fill(k: Kit, body: LinearLayout, kind: String, card: JSONObject, query: String, host: Host): Boolean {
        when (kind) {
            "calc" -> calc(k, body, card, host)
            "currency" -> currency(k, body, card, query, host)
            "price" -> price(k, body, card, host)
            "compare" -> compare(k, body, card, query, host)
            "news" -> news(k, body, card, host)
            "steps" -> steps(k, body, card, host)
            "about" -> about(k, body, card, host)
            "video" -> video(k, body, card, host)
            "images" -> images(k, body, card, host)
            "place" -> place(k, body, card, query, host)
            else -> return false
        }
        return true
    }

    /** Follow-up searches one tap away. */
    fun followUps(k: Kit, body: LinearLayout, subject: String, host: Host, skip: String = "") {
        val actions = listOf(Triple("Photos", Solid.PHOTO, "photos of $subject"), Triple("News", Solid.NEWS, "$subject news"), Triple("Videos", Solid.VIDEO, "$subject video"))
            .filter { it.first != skip }
        k.put(body, k.row().apply {
            actions.forEachIndexed { i, (name, icon, q) ->
                addView(k.row().apply {
                    gravity = android.view.Gravity.CENTER
                    background = k.round(k.soft, 12); setPadding(k.dp(8), k.dp(10), k.dp(8), k.dp(10))
                    addView(k.icon(icon, k.accent, true), LinearLayout.LayoutParams(k.dp(14), k.dp(14)).apply { marginEnd = k.dp(6) })
                    addView(k.text(name, 11f, k.ink, true, 1))
                    setOnClickListener { host.ask(q) }
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = k.dp(8) })
            }
        }, 14)
    }

    private fun calc(k: Kit, body: LinearLayout, card: JSONObject, host: Host) {
        val expression = card.getString("title")
        val start = card.getString("big").toDoubleOrNull()
        k.put(body, k.text(expression, 11f, k.mute, lines = 2))
        val big = k.text(card.getString("big"), 30f, k.ink, true, 2)
        k.put(body, big, 4)
        if (start == null) return
        var value: Double = start
        val trail = k.text("", 10f, k.mute, lines = 3).apply { visibility = View.GONE }
        fun exact(v: Double) = java.math.BigDecimal(v).round(java.math.MathContext(12)).stripTrailingZeros().toPlainString()
        fun change(name: String, op: (Double) -> Double): String {
            val next = op(value)
            if (!next.isFinite()) return "That cannot be calculated."
            trail.text = (if (trail.text.isEmpty()) exact(value) else trail.text.toString()) + "  \u2192  $name = " + exact(next)
            trail.visibility = View.VISIBLE
            value = next; big.text = exact(next); host.keep(30)
            return exact(next)
        }
        fun reset() { value = start; big.text = card.getString("big"); trail.text = ""; trail.visibility = View.GONE }
        k.put(body, trail, 4)

        val share = Regex("^\\s*(?:what is )?([0-9.]+)\\s*% of\\s*([0-9.,]+)", RegexOption.IGNORE_CASE).find(expression)
        if (share != null) {
            val percent = share.groupValues[1].toFloatOrNull() ?: 0f
            val whole = share.groupValues[2].replace(",", "").toDoubleOrNull() ?: 0.0
            if (percent <= 100f) k.put(body, k.row().apply {
                addView(Ring(k, percent / 100f), LinearLayout.LayoutParams(k.dp(86), k.dp(86)).apply { marginEnd = k.dp(12) })
                addView(k.column().apply {
                    k.put(this, k.text("Part: " + exact(start), 12f, k.accent, true))
                    k.put(this, k.text("Remaining: " + exact(whole - start), 12f), 6)
                    k.put(this, k.text("Total: " + exact(whole), 12f, k.mute), 6)
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }, 10)
        } else {
            // a plain sum of several numbers is worth seeing as bars
            val plain = expression.replace(",", "").replace(Regex("(?i)what is|calculate|[= ?]"), "")
            if (Regex("\\d+(\\.\\d+)?(\\+\\d+(\\.\\d+)?){2,}").matches(plain)) {
                val terms = plain.split('+').map { it.toDouble() }
                k.put(body, Plot(k, terms, terms.map { Facts.short(it) }, true, { Facts.short(it) }, 0.0), 10, k.dp(84))
            }
        }
        k.put(body, k.chipRow(listOf(
            k.chip("+18% GST") { change("+18%") { it * 1.18 } },
            k.chip("\u221210%") { change("\u221210%") { it * 0.9 } },
            k.chip("\u00d72") { change("\u00d72") { it * 2 } },
            k.chip("\u00f72") { change("\u00f72") { it / 2 } },
            k.chip("Reset") { reset() },
        )), 12)
        CardCommands.bind(body) { said ->
            val percent = Regex("(add|plus|minus|subtract|less) ([0-9.]+) ?(?:%|percent)( gst)?").matchEntire(said)
            val plain = Regex("(add|plus|minus|subtract|multiply by|times|divide by) ([0-9.]+)").matchEntire(said)
            when {
                percent != null -> percent.groupValues[2].toDoubleOrNull()?.let { p ->
                    val up = percent.groupValues[1] in listOf("add", "plus")
                    change((if (up) "+" else "\u2212") + exact(p) + "%") { it * (1 + (if (up) p else -p) / 100) }
                }
                plain != null -> plain.groupValues[2].toDoubleOrNull()?.let { n ->
                    when (plain.groupValues[1]) {
                        "add", "plus" -> change("+" + exact(n)) { it + n }
                        "minus", "subtract" -> change("\u2212" + exact(n)) { it - n }
                        "multiply by", "times" -> change("\u00d7" + exact(n)) { it * n }
                        else -> change("\u00f7" + exact(n)) { it / n }
                    }
                }
                said == "double it" -> change("\u00d72") { it * 2 }
                said == "half it" || said == "halve it" -> change("\u00f72") { it / 2 }
                else -> null
            }
        }
    }

    private fun currency(k: Kit, body: LinearLayout, card: JSONObject, query: String, host: Host) {
        var from = card.optString("from")
        var to = card.optString("to")
        var rate = card.optDouble("rate", 0.0)
        var amount = card.optDouble("amount", 1.0)
        var history = list(card.optJSONArray("history")).map { it.getString("d") to it.getDouble("v") }
        if (rate <= 0.0) { k.put(body, k.text(card.getString("big"), 28f, k.ink, true, 2)); return }
        var days = Regex("(?i)\\b(week|month|year)\\b").find(query)?.value?.lowercase().let { if (it == "week") 7 else if (it == "year") 365 else if (it == "month") 30 else 90 }

        fun draw() {
            body.removeAllViews()
            k.put(body, k.text(Facts.short(amount) + " " + from + " =", 11f, k.mute))
            k.put(body, k.text("%,.2f %s".format(amount * rate, to), 28f, k.ink, true, 2), 4)
            k.put(body, k.text("1 $from = %.4f $to".format(rate) + "   \u00b7   1 $to = %.4f $from".format(1 / rate), 9.5f, k.mute, lines = 2), 4)
            val amounts = listOf(1, 10, 100, 500, 1000, 10000).map { n -> k.chip(Facts.short(n.toDouble()), amount == n.toDouble()) { amount = n.toDouble(); host.keep(30); draw() } }
            k.put(body, k.chipRow(listOf(k.chip("\u21c4 Swap") {
                from = to.also { to = from }; rate = 1 / rate; history = history.map { it.first to 1 / it.second }; host.keep(30); draw()
            }) + amounts), 10)
            val since = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, -days) }
            val cut = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(since.time)
            val part = history.filter { it.first >= cut }
            if (part.size >= 2) {
                val change = (part.last().second - part.first().second) / part.first().second * 100
                val up = change >= 0
                val read = k.text("%s%.2f%% in this period".format(if (up) "\u25b2 " else "\u25bc ", kotlin.math.abs(change)), 11f, if (up) 0xFF3FBF7F.toInt() else 0xFFEF6A6A.toInt(), true, 1)
                k.put(body, read, 12)
                k.put(body, Plot(k, part.map { it.second }, part.map { it.first.substring(5) }, false, { "%.2f".format(it) }) { i ->
                    read.text = part[i].first + "  \u00b7  %.4f %s".format(part[i].second, to); read.setTextColor(k.ink)
                }, 6, k.dp(100))
                k.put(body, k.chipRow(listOf(7 to "1W", 30 to "1M", 90 to "3M", 365 to "1Y").map { (n, name) -> k.chip(name, days == n) { days = n; host.keep(30); draw() } }), 8)
                k.put(body, k.tiles(listOf("%.2f".format(part.minOf { it.second }) to "Low", "%.2f".format(part.maxOf { it.second }) to "High",
                    "%.2f".format(part.map { it.second }.average()) to "Average")), 8)
            }
            val note = card.optString("note")
            if (note.isNotBlank()) k.put(body, k.text(note, 9f, k.mute, lines = 3).apply { setOnClickListener { host.open("https://www.exchangerate-api.com") } }, 10)
        }
        draw()
        CardCommands.bind(body) { said ->
            val n = Regex("(?:convert )([0-9][0-9,.]*)(?: ${from.lowercase()})?").matchEntire(said)?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()
            val span = Regex("(?:show )?(?:the )?(?:1 |one |last )?(week|month|year|3 months)(?: graph| chart)?").matchEntire(said)?.groupValues?.get(1)
            val reply = when {
                n != null -> { amount = n; "%,.2f %s".format(n * rate, to) }
                said == "swap" || said == "swap it" || said == "reverse it" -> {
                    from = to.also { to = from }; rate = 1 / rate; history = history.map { it.first to 1 / it.second }; "1 $from is %.4f $to".format(rate)
                }
                span != null -> { days = when (span) { "week" -> 7; "month" -> 30; "year" -> 365; else -> 90 }; "Showing one $span." }
                else -> null
            }
            if (reply != null) { host.keep(30); draw() }
            reply
        }
    }

    private fun price(k: Kit, body: LinearLayout, card: JSONObject, host: Host) {
        val rows = list(card.optJSONArray("rows"))
        val offers = rows.mapNotNull { r -> r.getString("body").filter { it.isDigit() }.toLongOrNull()?.let { r to it } }.sortedBy { it.second }
        val image = card.optString("image")
        k.put(body, k.row().apply {
            addView(k.text(cap(card.getString("title")), 14f, k.ink, true, 2), LinearLayout.LayoutParams(0, -2, 1f))
            if (image.isNotBlank()) addView(k.picture(image), LinearLayout.LayoutParams(k.dp(54), k.dp(44)).apply { marginStart = k.dp(10) })
        }, 0)
        if (offers.isEmpty()) return
        fun money(v: Long) = "\u20b9%,d".format(v)
        val low = offers.first().second
        val high = offers.last().second
        k.put(body, k.tiles(listOf(money(low) to "Lowest seen", money(high) to "Highest seen",
            money(high - low) to "Difference")), 8)
        offers.forEach { (r, v) ->
            k.put(body, k.column().apply {
                k.put(this, k.row().apply {
                    addView(k.text(r.getString("top") + if (v == low) "  \u2022 cheapest" else "", 11f, if (v == low) k.accent else k.mute, v == low, 1), LinearLayout.LayoutParams(0, -2, 1f))
                    addView(k.text(money(v), 13f, k.ink, true))
                })
                k.put(this, k.meter(v.toDouble() / high, if (v == low) k.accent else k.mute), 5)
                setPadding(0, k.dp(3), 0, k.dp(3))
                r.optString("url").takeIf { it.startsWith("http") }?.let { u -> setOnClickListener { host.open(u) } }
            }, 9)
        }
        card.optString("note").takeIf { it.isNotBlank() }?.let { k.put(body, k.text(it, 9f, k.mute, lines = 3), 10) }
        followUps(k, body, card.getString("title"), host)
    }

    private fun compare(k: Kit, body: LinearLayout, card: JSONObject, query: String, host: Host) {
        val rows = list(card.optJSONArray("rows"))
        if (rows.size < 2) return
        val names = rows.map { it.getString("top") }
        k.put(body, k.row().apply {
            gravity = Gravity.TOP
            rows.forEachIndexed { i, r ->
                addView(k.column().apply {
                    r.optString("image").takeIf { it.isNotBlank() }?.let { k.put(this, k.picture(it), 0, k.dp(72)) }
                    k.put(this, k.text(names[i], 12.5f, if (i == 0) k.accent else k.ink, true, 2), 6)
                    r.optString("url").takeIf { it.startsWith("http") }?.let { u -> setOnClickListener { host.open(u) } }
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = k.dp(10) })
            }
        }, 0)
        val found = rows.map { Facts.figures(listOf(it.getString("body") to it.optString("url")), 1) }
        val shared = found[0].keys.intersect(found[1].keys).toList()

        fun side(page: LinearLayout) {
            val pair = k.row().apply { gravity = Gravity.TOP }
            rows.forEachIndexed { i, r ->
                pair.addView(k.text(r.getString("body"), 10.5f, k.ink, lines = 9).apply { setOnClickListener { maxLines = 40 } },
                    LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = k.dp(10) })
            }
            k.put(page, pair)
        }
        fun figures(page: LinearLayout) {
            shared.forEach { unit ->
                val pair = found.map { it.getValue(unit).first() }
                val top = pair.maxOf { kotlin.math.abs(it.value) }.coerceAtLeast(1e-9)
                val why = k.text(pair.indices.joinToString("\n\n") { names[it] + ": " + pair[it].sentence }, 10f, k.mute).apply { visibility = View.GONE }
                k.put(page, k.column().apply {
                    pair.forEachIndexed { i, f ->
                        k.put(this, k.row().apply {
                            addView(k.text(names[i], 10.5f, k.mute, lines = 1), LinearLayout.LayoutParams(0, -2, 1f))
                            addView(k.text(f.shown, 12f, k.ink, true))
                        }, 5)
                        k.put(this, k.meter(kotlin.math.abs(f.value) / top, if (i == 0) k.accent else k.mute), 3)
                    }
                    setOnClickListener { why.visibility = if (why.visibility == View.VISIBLE) View.GONE else View.VISIBLE; host.keep(40) }
                }, 8)
                k.put(page, why, 6)
                k.divider(page)
            }
            k.put(page, k.text("Numbers found in each summary. Tap a pair to check they measure the same thing.", 9f, k.mute, lines = 3))
        }
        val items = mutableListOf(Tabs.Item("side", "Side by side", "side by side|details|text|answer", ::side))
        if (shared.isNotEmpty() && Visuals.CHART_ASKED.containsMatchIn(query)) items += Tabs.Item("graph", "Figures", "graph|chart|figures|comparison graph", ::figures)
        val tabs = Tabs(k, body, items, Facts.wanted(query))
        CardCommands.bind(body) { tabs.command(it)?.also { host.keep(30) } }
    }

    private fun news(k: Kit, body: LinearLayout, card: JSONObject, host: Host) {
        val rows = list(card.optJSONArray("rows"))
        val now = System.currentTimeMillis()
        fun ago(t: Long) = if (t <= 0) "" else ((now - t) / 60_000).coerceAtLeast(0).let { m ->
            if (m < 60) "$m min ago" else if (m < 1440) "${m / 60} h ago" else "${m / 1440} d ago"
        }
        k.put(body, k.text(cap(card.getString("title")), 14f, k.ink, true, 2))
        val times = rows.map { it.optLong("time") }.filter { it > 0 }
        if (times.isNotEmpty()) k.put(body, k.tiles(listOf(
            "${times.count { now - it < 21_600_000L }}" to "Last 6 hours",
            "${times.count { now - it < 86_400_000L }}" to "Last 24 hours",
            ago(times.maxOrNull()!!) to "Newest",
        )), 8)
        val holder = k.column()
        var source = ""
        var open = -1
        fun draw() {
            holder.removeAllViews()
            rows.filter { source.isEmpty() || it.optString("source") == source }.forEachIndexed { n, r ->
                val expanded = open == n
                k.divider(holder)
                k.put(holder, k.line(if (expanded) "\u25be" else "\u2022", r.getString("body"),
                    listOf(r.optString("source"), ago(r.optLong("time"))).filter { it.isNotBlank() }.joinToString("  \u00b7  "), if (expanded) 8 else 2) {
                    open = if (expanded) -1 else n; host.keep(30); draw()
                })
                if (expanded) k.put(holder, k.chipRow(listOf(k.chip("Read full story") { host.open(r.getString("url")) })), 6)
            }
        }
        val sources = rows.map { it.optString("source") }.filter { it.isNotBlank() }.distinct()
        if (sources.size > 1) {
            val bar = k.column()
            fun chips() {
                bar.removeAllViews()
                k.put(bar, k.chipRow((listOf("") + sources).map { s -> k.chip(s.ifEmpty { "All" }, source == s) { source = s; open = -1; host.keep(30); chips(); draw() } }))
            }
            chips()
            k.put(body, bar, 10)
        }
        k.put(body, holder, 8)
        draw()
        CardCommands.bind(body) { said ->
            val words = mapOf("first" to 0, "1" to 0, "second" to 1, "2" to 1, "third" to 2, "3" to 2, "fourth" to 3, "4" to 3, "fifth" to 4, "5" to 4)
            val pick = Regex("(?:read|expand)(?: the)? (first|second|third|fourth|fifth|[1-5])(?: (?:one|news|story|headline))?").matchEntire(said)?.let { words[it.groupValues[1]] }
            val shown = rows.filter { source.isEmpty() || it.optString("source") == source }
            if (pick != null && pick < shown.size) { open = pick; host.keep(40); draw(); shown[pick].getString("body") } else null
        }
    }

    private fun steps(k: Kit, body: LinearLayout, card: JSONObject, host: Host) {
        val steps = list(card.optJSONArray("rows")).map { it.getString("body") }
        if (steps.isEmpty()) return
        val done = BooleanArray(steps.size)
        var at = 0
        var all = false
        var left = 0
        var clock: android.widget.TextView? = null
        fun time() = "%d:%02d".format(left / 60, left % 60)
        val tick = object : Runnable {
            override fun run() {
                if (left <= 0) return
                left--
                clock?.text = if (left == 0) "Time is up" else time()
                if (left == 0) {
                    body.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    runCatching { android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 80).startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 800) }
                } else body.postDelayed(this, 1000L)
            }
        }
        fun seconds(step: String): Int? {
            val m = Regex("(?i)(\\d{1,3})(?:\\s?(?:-|to)\\s?\\d{1,3})?\\s?(seconds?|secs?|minutes?|mins?|hours?)\\b").find(step) ?: return null
            val n = m.groupValues[1].toInt()
            return when (m.groupValues[2].lowercase().first()) { 's' -> n; 'h' -> n * 3600; else -> n * 60 }
        }
        var draw: () -> Unit = {}
        fun start(n: Int) { body.removeCallbacks(tick); left = n; host.keep(n + 20); draw(); body.postDelayed(tick, 1000L) }
        fun go(n: Int) { at = n.coerceIn(0, steps.size - 1); host.keep(300); draw() }
        draw = {
            body.removeAllViews()
            clock = null
            k.put(body, k.text(cap(card.getString("title")), 13f, k.ink, true, 2))
            k.put(body, k.meter(done.count { it }.toDouble() / steps.size), 8)
            k.put(body, k.text("${done.count { it }} of ${steps.size} done", 9.5f, k.mute), 4)
            k.put(body, k.chipRow(listOf(k.chip("One at a time", !all) { all = false; draw() }, k.chip("All steps", all) { all = true; draw() })), 8)
            if (all) steps.forEachIndexed { i, s ->
                k.divider(body)
                k.put(body, k.line(if (done[i]) "\u2713" else "${i + 1}", s, lines = 0) { done[i] = !done[i]; host.keep(300); draw() }.apply { alpha = if (done[i]) 0.4f else 1f })
            } else {
                k.put(body, k.text("STEP ${at + 1}", 10f, k.accent, true), 12)
                k.put(body, k.text(steps[at], 14f, k.ink), 6)
                seconds(steps[at])?.let { n ->
                    if (left > 0) { clock = k.text(time(), 26f, k.accent, true); k.put(body, clock!!, 10) }
                    k.put(body, k.chipRow(listOf(k.chip(if (left > 0) "Restart timer" else "Start ${if (n >= 60) "${n / 60} min" else "$n sec"} timer") { start(n) })), 8)
                }
                k.put(body, k.chipRow(listOf(
                    k.chip("\u2039 Back") { go(at - 1) },
                    k.chip(if (done[at]) "\u2713 Done" else "Mark done", done[at]) { done[at] = !done[at]; host.keep(300); draw() },
                    k.chip("Next \u203a", true) { done[at] = true; go(at + 1) },
                )), 14)
            }
            card.optString("note").takeIf { it.isNotBlank() }?.let { k.put(body, k.text(it, 9f, k.mute, lines = 1), 10) }
        }
        draw()
        host.keep(120)
        CardCommands.bind(body) { said ->
            fun say() = "Step ${at + 1} of ${steps.size}: ${steps[at]}"
            when {
                said.matches(Regex("next(?: step)?|agla(?: step)?")) -> { done[at] = true; all = false; go(at + 1); say() }
                said.matches(Regex("(?:previous|last) step|back a step|pichla step")) -> { all = false; go(at - 1); say() }
                said.matches(Regex("repeat(?: (?:it|the step|that step))?|read (?:the |this )?step")) -> { host.keep(300); say() }
                said.matches(Regex("(?:start|set)(?: the| a)? timer")) -> seconds(steps[at])?.let { all = false; start(it); "Timer started." } ?: "This step has no time."
                said.matches(Regex("(?:show )?all(?: the)? steps")) -> { all = true; host.keep(300); draw(); "Showing all steps." }
                else -> Regex("(?:go to )?step (\\d{1,2})").matchEntire(said)?.let { all = false; go(it.groupValues[1].toInt() - 1); say() }
            }
        }
    }

    private fun about(k: Kit, body: LinearLayout, card: JSONObject, host: Host) {
        val title = card.getString("title")
        val row = list(card.optJSONArray("rows")).firstOrNull()
        val image = card.optString("image")
        if (image.isNotBlank()) k.picture(image, 14).let { v -> k.put(body, v, 0, k.dp(150)); k.grow(v, v, 150, 240) { host.keep(30) } }
        k.put(body, k.text(title, 17f, k.ink, true, 2), 10)
        val extract = row?.getString("body").orEmpty()
        k.put(body, k.text(extract, 11.5f, lines = 5).apply { setOnClickListener { maxLines = 40; host.keep(30) } }, 6)
        val years = Facts.timeline(listOf(extract to row?.optString("url").orEmpty()))
        if (years.size >= 2) years.forEach { e -> k.put(body, k.line("\u25cf", e.sentence, e.year.toString(), 2), 8) }
        row?.let { r -> k.put(body, k.text(r.getString("top") + " \u2192", 10f, k.accent, true).apply { setOnClickListener { host.open(r.getString("url")) } }, 10) }
        followUps(k, body, title, host)
    }

    private fun video(k: Kit, body: LinearLayout, card: JSONObject, host: Host) {
        fun player(image: String, url: String, height: Int) = FrameLayout(k.c).apply {
            addView(k.picture(image, 12), -1, -1)
            addView(FrameLayout(k.c).apply {
                background = k.round(0xB3000000.toInt(), 18)
                addView(k.icon(Icons.PLAY, -1, filled = true), FrameLayout.LayoutParams(k.dp(14), k.dp(14), Gravity.CENTER))
            }, FrameLayout.LayoutParams(k.dp(36), k.dp(36), Gravity.CENTER))
            setOnClickListener { host.open(url) }
        }.also { k.put(body, it, 0, k.dp(height)) }
        player(card.optString("image"), card.getString("play"), 150)
        k.put(body, k.text(card.getString("title"), 12f, k.ink, true, 2))
        list(card.optJSONArray("more")).forEach { v ->
            k.divider(body)
            k.put(body, k.row().apply {
                addView(k.picture(v.getString("image"), 8), LinearLayout.LayoutParams(k.dp(84), k.dp(48)).apply { marginEnd = k.dp(10) })
                addView(k.text(v.getString("top"), 11f, k.ink, lines = 3), LinearLayout.LayoutParams(0, -2, 1f))
                setOnClickListener { host.open(v.getString("url")) }
            })
        }
    }

    private fun images(k: Kit, body: LinearLayout, card: JSONObject, host: Host) {
        val all = strings(card.optJSONArray("images"))
        if (all.isEmpty()) return
        var at = 0
        val big = ImageView(k.c)
        val stage = FrameLayout(k.c)
        val count = k.text("", 9.5f, k.mute)
        val thumbs = ArrayList<View>()
        fun show(n: Int) {
            at = (n + all.size) % all.size
            stage.removeAllViews()
            stage.addView(k.picture(all[at], 14), -1, -1)
            count.text = "${at + 1} of ${all.size}  \u00b7  swipe to change, tap to enlarge"
            thumbs.forEachIndexed { i, v -> v.alpha = if (i == at) 1f else 0.45f }
        }
        var downX = 0f
        stage.isClickable = true
        stage.setOnTouchListener { _, e ->
            if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) { downX = e.x }
            if (e.actionMasked == android.view.MotionEvent.ACTION_UP) {
                val moved = e.x - downX
                if (kotlin.math.abs(moved) > k.dp(30)) show(if (moved > 0) at - 1 else at + 1)
                else { val lp = stage.layoutParams; lp.height = if (lp.height >= k.dp(280)) k.dp(190) else k.dp(280); stage.layoutParams = lp }
                host.keep(30)
            }
            true
        }
        k.put(body, stage, 0, k.dp(190))
        k.put(body, count, 6)
        if (all.size > 1) {
            all.forEachIndexed { i, src ->
                thumbs += k.picture(src, 8).apply { layoutParams = LinearLayout.LayoutParams(k.dp(52), k.dp(52)); setOnClickListener { show(i); host.keep(30) } }
            }
            k.put(body, android.widget.HorizontalScrollView(k.c).apply {
                overScrollMode = android.view.View.OVER_SCROLL_NEVER
                isHorizontalScrollBarEnabled = false
                addView(k.row().apply { thumbs.forEach { addView(it, LinearLayout.LayoutParams(k.dp(52), k.dp(52)).apply { marginEnd = k.dp(5) }) } })
            }, 6)
        }
        show(0)
        val name = card.getString("title")
        k.put(body, k.chipRow(listOf(k.chip("More photos") { host.ask("more photos of $name") }, k.chip("About") { host.ask("about page $name") })), 10)
        CardCommands.bind(body) { said ->
            when {
                said.matches(Regex("next(?: (?:photo|picture|pic|image|one))?")) -> { show(at + 1); host.keep(30); "Photo ${at + 1}." }
                said.matches(Regex("(?:previous|last) (?:photo|picture|pic|image|one)")) -> { show(at - 1); host.keep(30); "Photo ${at + 1}." }
                else -> null
            }
        }
    }

    private fun place(k: Kit, body: LinearLayout, card: JSONObject, query: String, host: Host) {
        val rows = list(card.optJSONArray("rows"))
        val image = card.optString("image")
        k.put(body, k.row().apply {
            addView(k.text(cap(card.getString("title")), 14f, k.ink, true, 2), LinearLayout.LayoutParams(0, -2, 1f))
            if (image.isNotBlank()) addView(k.picture(image), LinearLayout.LayoutParams(k.dp(54), k.dp(40)).apply { marginStart = k.dp(10) })
        }, 0)
        fun listPage(page: LinearLayout) {
            rows.forEachIndexed { i, r ->
                k.put(page, k.line("${i + 1}", r.getString("top"), listOf(r.optString("far"), r.getString("body")).filter { it.isNotBlank() }.joinToString("  \u00b7  "), 1) {
                    host.open(r.getString("url"))
                }, 8)
            }
            if (rows.isEmpty()) k.put(page, k.text("No places found.", 11f, k.mute))
        }
        val items = mutableListOf(Tabs.Item("list", "List", "list|places", ::listPage))
        val me = card.optJSONObject("me")
        val mapped = rows.filter { it.has("lat") }
        if (me != null && mapped.isNotEmpty()) items += Tabs.Item("map", "Map", "map|radar") { page ->
            val read = k.column()
            k.put(page, Radar(k, me.getDouble("lat") to me.getDouble("lon"), mapped.map { it.getDouble("lat") to it.getDouble("lon") }) { i ->
                read.removeAllViews()
                k.put(read, k.line("${i + 1}", mapped[i].getString("top"), mapped[i].optString("far") + "  \u00b7  tap to open", 1) { host.open(mapped[i].getString("url")) })
                host.keep(40)
            }, 0, k.dp(190))
            k.put(page, read, 8)
        }
        val tabs = Tabs(k, body, items, Facts.wanted(query))
        CardCommands.bind(body) { tabs.command(it)?.also { host.keep(30) } }
        card.optString("note").takeIf { it.isNotBlank() }?.let { k.put(body, k.text(it, 9f, k.mute), 10) }
    }
}
