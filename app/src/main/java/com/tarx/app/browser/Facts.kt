package com.tarx.app.browser

import kotlin.math.abs

/** Numbers and years found in result text, so they can be drawn. Plain Kotlin, no Android. */
object Facts {
    class Figure(val value: Double, val unit: String, val shown: String, val sentence: String, val url: String, val about: String = "")
    class Event(val year: Int, val sentence: String, val url: String)

    private val SCALE = mapOf("thousand" to 1e3, "lakh" to 1e5, "lakhs" to 1e5, "million" to 1e6, "crore" to 1e7, "crores" to 1e7, "billion" to 1e9, "trillion" to 1e12)
    private val NUMBER = Regex("(?i)(₹|rs\\.?\\s?|inr\\s?|\\$|usd\\s?)?(?<![\\w.])(\\d{1,3}(?:,\\d{2,3})+(?:\\.\\d+)?|\\d+(?:\\.\\d+)?)" +
        "(?:\\s?(thousand|lakhs?|million|crores?|billion|trillion)\\b)?" +
        "(?:\\s?(%|percent\\b|per cent\\b|km/h\\b|kmph\\b|km²|sq\\.? ?km\\b|km\\b|kg\\b|mah\\b|gb\\b|mp\\b|°c|°f|inch(?:es)?\\b|hours?\\b|metres?\\b|meters?\\b|m\\b|runs\\b|wickets\\b|people\\b))?")

    private fun unit(money: String, word: String): String {
        val m = money.lowercase()
        if (m.startsWith("₹") || m.startsWith("rs") || m.startsWith("inr")) return "₹"
        if (m.startsWith("$") || m.startsWith("usd")) return "$"
        return when (val w = word.lowercase()) {
            "percent", "per cent" -> "%"
            "kmph" -> "km/h"
            "sq km", "sq. km", "sqkm", "sq.km" -> "km²"
            "metre", "metres", "meter", "meters" -> "m"
            "hour", "hours" -> "hours"
            "inches" -> "inch"
            "mah" -> "mAh"
            "gb" -> "GB"
            "mp" -> "MP"
            else -> w
        }
    }

    private val FILLER = setOf("the", "and", "was", "were", "are", "has", "have", "had", "its", "their", "that", "this", "with", "from", "for", "of", "in", "at", "to",
        "by", "about", "around", "nearly", "over", "than", "more", "less", "approximately", "roughly", "almost", "been", "which", "who", "also", "now", "is", "as", "a", "an", "on")

    /** The few words that say what a figure is about: the words just before it in its sentence, or just after it. */
    private fun about(sentence: String, from: Int, to: Int): String {
        fun words(s: String) = s.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 && it.lowercase() !in FILLER && !it.first().isDigit() }
        val before = words(sentence.substring(0, from)).takeLast(3)
        val pick = before.ifEmpty { words(sentence.substring(minOf(to, sentence.length))).take(3) }
        return pick.joinToString(" ").replaceFirstChar { it.uppercase() }
    }

    fun short(v: Double): String {
        fun trim(x: Double) = if (abs(x - Math.rint(x)) < 0.005) "%.0f".format(x) else "%.2f".format(x).trimEnd('0').trimEnd('.')
        return when {
            abs(v) >= 1e12 -> trim(v / 1e12) + "T"
            abs(v) >= 1e9 -> trim(v / 1e9) + "B"
            abs(v) >= 1e6 -> trim(v / 1e6) + "M"
            abs(v) >= 1e5 -> trim(v / 1e3) + "K"
            else -> trim(v)
        }
    }

    fun label(v: Double, unit: String): String = when (unit) {
        "₹", "$" -> unit + short(v)
        "%", "°c", "°f" -> short(v) + unit
        "" -> short(v)
        else -> short(v) + " " + unit
    }

    fun sentences(text: String): List<String> = text.replace('\n', ' ').split(Regex("(?<=[.!?\u0964])(?<!\\bRs\\.)\\s+"))
        .map { it.trim() }.filter { it.length in 25..260 }

    /** Figures that carry a unit (or a scale such as "million"), grouped by unit; only groups worth comparing. */
    fun figures(texts: List<Pair<String, String>>, atLeast: Int = 2): Map<String, List<Figure>> {
        val all = ArrayList<Figure>()
        for ((text, url) in texts) for (s in sentences(text)) for (m in NUMBER.findAll(s)) {
            val (money, digits, scale, word) = m.destructured
            val u = unit(money, word)
            if (u.isEmpty() && scale.isEmpty()) continue
            val v = (digits.replace(",", "").toDoubleOrNull() ?: continue) * (SCALE[scale.lowercase()] ?: 1.0)
            all += Figure(v, u, label(v, u), s, url, about(s, m.range.first, m.range.last + 1))
        }
        return all.distinctBy { it.unit to it.value }.groupBy { it.unit }
            .mapValues { it.value.take(6) }.filterValues { it.size >= atLeast }
            .entries.sortedByDescending { it.value.size }.take(4).associate { it.key to it.value }
    }

    /** One sentence per year, oldest first. */
    fun timeline(texts: List<Pair<String, String>>): List<Event> {
        val year = Regex("(?<![\\d,.₹$])(1[5-9]\\d\\d|20\\d\\d)(?![\\d,]|\\.\\d|\\s?(?:%|km|kg|mah|people|runs))")
        val out = LinkedHashMap<Int, Event>()
        for ((text, url) in texts) for (s in sentences(text)) {
            val y = year.find(s)?.value?.toInt() ?: continue
            out.getOrPut(y) { Event(y, s, url) }
        }
        return out.values.sortedBy { it.year }.takeLast(10)
    }

    /** The view the words of a search ask for; "" for the usual one. */
    fun wanted(query: String): String {
        val q = query.lowercase()
        fun has(words: String) = Regex("\\b($words)\\b").containsMatchIn(q)
        return when {
            has("rain|raining|baarish|barish|umbrella|chhata") -> "rain"
            has("week|weekly|7 days|seven days|hafta|hafte|tomorrow|kal") -> "week"
            has("sunrise|sunset|uv|humidity|wind") -> "details"
            has("photos?|pictures?|images?|gallery|tasveer|tasvir") -> "photos"
            has("diagram|shapes?|visual|3d|structure|solid") -> "visual"
            has("timeline|history|itihaas|over the years") -> "timeline"
            has("graph|chart|stats|statistics|figures|data|numbers") -> "graph"
            has("sources|links|websites") -> "sources"
            has("map") -> "map"
            else -> ""
        }
    }
}
