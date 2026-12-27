package com.tarx.app.executor

import kotlin.math.abs
import kotlin.math.hypot

/** Which saved gesture was meant, and what each one looks like. Pure Kotlin, so it can be tested without a phone. */
object GestureMatch {
    class Result(val name: String? = null, val choices: List<String> = emptyList())

    private val LEAD = listOf("fire", "run", "perform", "do")
    private val TAIL = listOf("fire karo", "fire kar do", "kar do", "karo", "fire", "please")
    private val MEDIA_LEAD = listOf("play", "chalao")
    private val MEDIA_TAIL = listOf("chala do", "chalao", "play karo")

    /** The spoken words without command words around the name. "play" and "chalao" are dropped only when "gesture" was said. */
    fun bare(said: String): String {
        val gesture = Regex("\\bgesture\\b").containsMatchIn(said)
        val lead = if (gesture) LEAD + MEDIA_LEAD + "gesture" else LEAD
        val tail = if (gesture) MEDIA_TAIL + TAIL + "gesture" + "wala" else TAIL
        var t = said
        while (true) {
            val before = t
            lead.firstOrNull { t.startsWith("$it ") }?.let { t = t.removePrefix("$it ") }
            tail.firstOrNull { t.endsWith(" $it") }?.let { t = t.removeSuffix(" $it") }
            if (t == before) return t
        }
    }

    /**
     * [said] and [names] are already normalised. Voice uses strict: the name itself, give or take command words and spaces.
     * Not strict (the AI's tool call) also allows one typo or swapped word order, but only when exactly one name fits.
     */
    fun resolve(said: String, names: Collection<String>, strict: Boolean): Result {
        if (said in names) return Result(said)
        val t = bare(said)
        if (t in names) return Result(t)
        fun pick(found: List<String>) = when (found.size) { 0 -> null; 1 -> Result(found[0]); else -> Result(choices = found.sorted()) }
        val all = names.distinct()
        pick(all.filter { it.replace(" ", "") == t.replace(" ", "") })?.let { return it }
        if (strict || t.isEmpty()) return Result()
        val words = t.split(' ').toSet()
        pick(all.filter { it.split(' ').toSet() == words })?.let { return it }
        pick(all.filter { t.length >= 6 && digits(it) == digits(t) && oneEdit(it, t) })?.let { return it }
        // Only part of a name was said: never guess, offer the names.
        return Result(choices = all.filter { it.split(' ').containsAll(words) }.sorted())
    }

    private fun digits(s: String) = s.filter { it.isDigit() }
    private fun oneEdit(a: String, b: String): Boolean {
        if (abs(a.length - b.length) > 1) return false
        var i = 0
        while (i < a.length && i < b.length && a[i] == b[i]) i++
        return when {
            a.length == b.length -> a.drop(i + 1) == b.drop(i + 1)
            a.length > b.length -> a.drop(i + 1) == b.drop(i)
            else -> a.drop(i) == b.drop(i + 1)
        }
    }

    /** A short factual description of the drawn movement, from points (x, y, ms). */
    fun shape(strokes: List<List<FloatArray>>, w: Float, h: Float): String {
        val s = strokes.filter { it.isNotEmpty() }
        if (s.isEmpty() || w <= 0f || h <= 0f) return ""
        val fingers = s.maxOf { a -> s.count { b -> b.first()[2] <= a.first()[2] && b.last()[2] >= a.first()[2] } }
        fun pct(v: Float, of: Float) = (v / of * 100).toInt()
        fun one(p: List<FloatArray>): String {
            val a = p.first(); val z = p.last(); val ms = (z[2] - a[2]).toInt()
            val from = "${pct(a[0], w)},${pct(a[1], h)}"
            val far = p.maxOf { hypot(it[0] - a[0], it[1] - a[1]) }
            if (far < w * 0.03f) return (if (ms >= 450) "hold ${ms}ms" else "tap") + " at $from"
            val dx = z[0] - a[0]; val dy = z[1] - a[1]
            val dir = if (hypot(dx, dy) < far / 2) "loop" else if (abs(dx) > abs(dy)) (if (dx > 0) "swipe right" else "swipe left") else (if (dy > 0) "swipe down" else "swipe up")
            return "$dir ${ms}ms $from to ${pct(z[0], w)},${pct(z[1], h)}"
        }
        val total = (s.maxOf { it.last()[2] } - s.minOf { it.first()[2] }).toInt()
        return (if (fingers > 1) "$fingers fingers together: " else "") + s.take(4).joinToString(", then ") { one(it) } +
            (if (s.size > 4) ", ${s.size} strokes, ${total}ms in all" else "")
    }

    /** The factor that maps a recorded axis onto this screen. Old recordings stored the panel's size, a little under the screen's. */
    fun scale(recordedW: Float, recordedH: Float, screenW: Float, screenH: Float, exactSize: Boolean): Pair<Float, Float> {
        val panel = !exactSize && recordedW / screenW in 0.85f..1.001f && recordedH / screenH in 0.85f..1.001f
        return if (panel) 1f to 1f else screenW / recordedW to screenH / recordedH
    }
}
