package com.tarx.app.executor

/**
 * "4th video", "doosra wala video", "hold the last chat", "option 2": which thing on screen is meant.
 * Pure Kotlin. Cards come from the accessibility tree; duration badges and "views" lines (tree or OCR) back it up.
 */
object ScreenItems {
    enum class Act { TAP, HOLD, DOUBLE, SWIPE_LEFT, SWIPE_RIGHT }
    enum class Kind(val word: String) { VIDEO("video"), SONG("song"), ROW("item"), PHOTO("photo"), OPTION("option"), ANY("item") }
    class Cmd(val act: Act, val kind: Kind, val n: Int)   // n = -1: last
    class El(val text: String, val l: Int, val t: Int, val r: Int, val b: Int, val tappable: Boolean, val ref: Int = -1) {
        val cx get() = (l + r) / 2
        val cy get() = (t + b) / 2
        val w get() = r - l
        val h get() = b - t
    }

    private val KINDS = mapOf(
        "video" to Kind.VIDEO, "वीडियो" to Kind.VIDEO, "गाना" to Kind.SONG, "videos" to Kind.VIDEO, "vidio" to Kind.VIDEO, "short" to Kind.VIDEO, "shorts" to Kind.VIDEO, "reel" to Kind.VIDEO,
        "song" to Kind.SONG, "gana" to Kind.SONG, "gaana" to Kind.SONG, "track" to Kind.SONG,
        "chat" to Kind.ROW, "message" to Kind.ROW, "result" to Kind.ROW, "link" to Kind.ROW, "item" to Kind.ROW, "post" to Kind.ROW,
        "contact" to Kind.ROW, "product" to Kind.ROW, "file" to Kind.ROW,
        "photo" to Kind.PHOTO, "image" to Kind.PHOTO, "picture" to Kind.PHOTO, "pic" to Kind.PHOTO,
        "option" to Kind.OPTION, "one" to Kind.ANY,
    )
    private val ORD = mapOf(
        "first" to 1, "pehle" to 1, "पहला" to 1, "पहली" to 1, "दूसरा" to 2, "दूसरी" to 2, "तीसरा" to 3, "तीसरी" to 3, "चौथा" to 4, "चौथी" to 4, "आखिरी" to -1, "pehla" to 1, "pehli" to 1, "pahla" to 1, "second" to 2, "dusra" to 2, "doosra" to 2, "dusri" to 2, "doosri" to 2,
        "third" to 3, "teesra" to 3, "tisra" to 3, "teesri" to 3, "fourth" to 4, "forth" to 4, "chautha" to 4, "chauthi" to 4,
        "fifth" to 5, "paanchva" to 5, "panchva" to 5, "sixth" to 6, "chhatha" to 6, "chatha" to 6, "seventh" to 7, "saatva" to 7,
        "eighth" to 8, "aathva" to 8, "ninth" to 9, "nauva" to 9, "tenth" to 10, "dasva" to 10, "last" to -1, "aakhri" to -1, "akhri" to -1,
    )
    private val NUM = mapOf("one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10,
        "ek" to 1, "do" to 2, "teen" to 3, "char" to 4, "paanch" to 5)
    private val NTH = Regex("(\\d{1,2})(?:st|nd|rd|th)")
    private val NOISE = setOf("tarx", "hey", "ok", "okay", "please", "zara", "the", "wala", "wali", "vala", "vali")
    private val NOT_WORD = Regex("[^\\p{L}\\p{M}\\p{N} ]")

    private val LEAD = listOf(
        "long press on" to Act.HOLD, "long press" to Act.HOLD, "long tap" to Act.HOLD, "press and hold" to Act.HOLD, "hold on" to Act.HOLD, "hold" to Act.HOLD,
        "double tap on" to Act.DOUBLE, "double tap" to Act.DOUBLE, "double click" to Act.DOUBLE,
        "swipe left on" to Act.SWIPE_LEFT, "swipe right on" to Act.SWIPE_RIGHT, "swipe left" to Act.SWIPE_LEFT, "swipe right" to Act.SWIPE_RIGHT,
        "tap on" to Act.TAP, "click on" to Act.TAP, "tap" to Act.TAP, "click" to Act.TAP, "open" to Act.TAP, "play" to Act.TAP, "watch" to Act.TAP,
        "select" to Act.TAP, "choose" to Act.TAP, "press" to Act.TAP,
    )
    private val TAIL = Regex("(?: (?:ko|pe|par))?(?: (long press|hold|double tap))?(?: (?:click|tap|open|play|chalao|chalado|chala do|lagao|laga do|sunao|bajao|baja do|kholo|khol do|dabao|daba do|karo|kar do|kardo))+$")

    private fun tokens(said: String) = said.lowercase().replace(NOT_WORD, " ").split(' ').filter { it.isNotEmpty() && it !in NOISE }

    private fun ordinal(w: String): Int? = ORD[w] ?: NTH.matchEntire(w)?.groupValues?.get(1)?.toInt()

    /** The WHOLE sentence must be an item command, so "play second hand news" is still a song. */
    fun parse(said: String): Cmd? {
        var s = tokens(said).joinToString(" ")
        if (s.isEmpty() || s.length > 60) return null
        var act = Act.TAP
        LEAD.firstOrNull { s == it.first || s.startsWith(it.first + " ") }?.let { act = it.second; s = s.removePrefix(it.first).trim() }
        TAIL.find(" $s")?.let { m ->
            if (m.groupValues[1] == "double tap") act = Act.DOUBLE else if (m.groupValues[1].isNotEmpty()) act = Act.HOLD
            s = " $s".substring(0, m.range.first).trim()
        }
        val w = s.split(' ').filter { it.isNotEmpty() }
        return when {
            w.size == 2 && ordinal(w[0]) != null -> KINDS[w[1]]?.let { Cmd(act, it, ordinal(w[0])!!) }
            w.size in 2..3 && (w.size == 2 || w[1] == "number" || w[1] == "no") -> {
                val kind = KINDS[w[0]]?.takeIf { it != Kind.ANY }
                val n = w.last().toIntOrNull() ?: if (w.size == 3) NUM[w.last()] else NUM[w.last()]?.takeIf { w.last() != "do" }
                if (kind != null && n != null && n in 1..50) Cmd(act, kind, n) else null
            }
            else -> null
        }
    }

    /** "the second", "last": the kind word has not been heard yet, so it is not a song name. */
    fun unfinished(query: String): Boolean = tokens(query).let { w -> w.isNotEmpty() && w.all { ordinal(it) != null || it == "number" } }

    // ---- which elements are of a kind ----
    private val CARD = Regex("(?i)play (?:video|short)|\\bviews?\\b|\\bwatching\\b|\\b\\d+ (?:hours?|minutes?|seconds?)\\b.* - ")
    private val STAMP = Regex("^\\d{1,2}:\\d{2}(?::\\d{2})?$")
    private val META = Regex("(?i)\\b[\\d.,]+ ?[kmb]? views\\b|\\bwatching\\b|\\blakh views\\b|\\bcrore views\\b")
    private val PICTURE = Regex("(?i)\\b(?:photo|image|picture)\\b")

    /** Reading order: rows top to bottom, left to right inside a row. */
    private fun order(list: List<El>, h: Int): List<El> {
        val rows = ArrayList<MutableList<El>>()
        for (e in list.sortedBy { it.cy }) {
            val row = rows.lastOrNull()
            if (row != null && e.cy - row.first().cy <= h * 0.04) row.add(e) else rows.add(mutableListOf(e))
        }
        return rows.flatMap { r -> r.sortedBy { it.cx } }
    }

    /** One entry per card: an element inside (or on top of) a kept one is the same thing. */
    private fun cards(list: List<El>): List<El> {
        val out = ArrayList<El>()
        for (e in list.sortedByDescending { it.w.toLong() * it.h }) {
            if (out.none { o -> (e.cx in o.l..o.r && e.cy in o.t..o.b) }) out.add(e)
        }
        return out
    }

    private fun points(list: List<El>, w: Int, h: Int): List<El> {
        val out = ArrayList<El>()
        for (e in list.sortedByDescending { it.tappable }) {
            if (out.none { kotlin.math.abs(it.cx - e.cx) < w * 0.15 && kotlin.math.abs(it.cy - e.cy) < h * 0.04 }) out.add(e)
        }
        return out
    }

    private fun videos(els: List<El>, w: Int, h: Int): List<El> {
        val body = els.filter { it.cy > h * 0.06 && it.cy < h * 0.95 }
        val tree = cards(body.filter { it.tappable && it.ref >= 0 && (it.h > h * 0.07 || it.w > w * 0.6) && it.h < h * 0.7 && CARD.containsMatchIn(it.text) })
        val badges = points(body.filter { STAMP.matches(it.text.trim()) }, w, h)
        val meta = points(body.filter { META.containsMatchIn(it.text) }, w, h)
        return listOf(tree, badges, meta).maxByOrNull { it.size }.orEmpty()
    }

    /** The biggest column of look-alike rows. */
    private fun rows(els: List<El>, w: Int, h: Int, minWidth: Double): List<El> {
        val c = cards(els.filter { it.tappable && it.ref >= 0 && it.cy > h * 0.09 && it.cy < h * 0.91 && it.w >= w * minWidth && it.h in (h * 0.025).toInt()..(h * 0.45).toInt() })
        return c.map { a -> c.filter { kotlin.math.abs(it.l - a.l) <= w * 0.05 && kotlin.math.abs(it.w - a.w) <= w * 0.1 } }
            .maxByOrNull { it.size }.orEmpty()
    }

    private fun photos(els: List<El>, w: Int, h: Int): List<El> {
        val body = els.filter { it.tappable && it.ref >= 0 && it.cy > h * 0.09 && it.cy < h * 0.91 && it.w > w * 0.18 }
        val named = cards(body.filter { PICTURE.containsMatchIn(it.text) })
        if (named.size >= 2) return named
        val c = cards(body)
        return c.map { a -> c.filter { kotlin.math.abs(it.w - a.w) <= w * 0.08 && kotlin.math.abs(it.h - a.h) <= h * 0.05 } }.maxByOrNull { it.size }.orEmpty()
    }

    fun signature(text: String) = tokens(text).joinToString(" ")

    /** [beforeHold]: what was on screen before the last long press, so "options" are only what it opened. */
    fun list(kind: Kind, els: List<El>, w: Int, h: Int, beforeHold: Set<String>? = null): List<El> {
        val menu = beforeHold?.let { before ->
            val fresh = els.filter { val k = signature(it.text); k.isNotEmpty() && k !in before && it.cy > h * 0.06 }
            val tree = cards(fresh.filter { it.ref >= 0 && it.tappable && it.h < h * 0.2 })
            if (tree.size >= 2) tree else points(fresh.filter { it.ref < 0 }, w, h)
        }.orEmpty()
        val found = when (kind) {
            Kind.VIDEO, Kind.SONG -> videos(els, w, h).ifEmpty { rows(els, w, h, 0.45) }
            Kind.ROW -> rows(els, w, h, 0.45)
            Kind.PHOTO -> photos(els, w, h)
            Kind.OPTION -> menu.ifEmpty { rows(els, w, h, 0.25) }
            Kind.ANY -> menu.ifEmpty { videos(els, w, h).takeIf { it.size >= 2 } ?: rows(els, w, h, 0.45) }
        }
        return order(found, h)
    }

    fun pick(items: List<El>, n: Int): El? = if (n < 0) items.lastOrNull() else items.getOrNull(n - 1)
}
