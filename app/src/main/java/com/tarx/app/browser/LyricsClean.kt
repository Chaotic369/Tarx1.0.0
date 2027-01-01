package com.tarx.app.browser

/** Removes English meanings mixed into Hindi / Urdu / Punjabi lyrics. Pure Kotlin. */
object LyricsClean {
    private val HEADER = Regex("(?i)^\\W*(?:english\\s+)?(?:translation|meaning)s?(?:\\s+in\\s+english)?\\W*$")
    private val ENGLISH = setOf("the", "a", "an", "you", "your", "i", "my", "me", "is", "are", "am", "of", "and", "in", "on", "it", "this", "that", "with", "for", "will", "be", "not", "have", "has", "we", "our", "from", "when", "what", "like", "without")
    private val HINDI = setOf("hai", "hain", "mein", "tera", "teri", "tere", "mera", "meri", "mere", "tum", "tu", "dil", "ki", "ka", "ke", "ko", "se", "nahi", "na", "kya", "jo", "ho", "hum", "yeh", "woh", "bhi", "aaja", "pyaar", "ishq")
    private val SPLIT = Regex("[^\\p{L}\\p{M}']+")

    private fun words(l: String) = l.lowercase().split(SPLIT).filter { it.isNotEmpty() }
    private fun english(l: String): Boolean {
        val w = words(l)
        return w.isNotEmpty() && w.none { it in HINDI } && w.count { it in ENGLISH || it.substringBefore('\'') in ENGLISH } >= maxOf(1, w.size / 4)
    }
    private fun hindi(l: String) = words(l).let { w -> w.any { it in HINDI } || l.any { it in '\u0900'..'\u0A7F' || it in '\u0600'..'\u06FF' } }

    /** Easy to read: one blank line between verses. A long unbroken block is split every four lines. */
    fun paragraphs(text: String): String = text.trim().split(Regex("\n\\s*\n")).joinToString("\n\n") { block ->
        val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.size <= 6) lines.joinToString("\n")
        else lines.chunked(4).fold(mutableListOf<List<String>>()) { out, part ->
            if (part.size == 1 && out.isNotEmpty()) out[out.lastIndex] = out.last() + part else out.add(part)
            out
        }.joinToString("\n\n") { it.joinToString("\n") }
    }

    fun strip(text: String): String {
        var lines = text.lines()
        // a "Translation" heading after the words: everything below it is the meaning
        lines.indexOfFirst { HEADER.matches(it.trim()) }.let { at -> if (at > 0 && lines.take(at).count { hindi(it) } >= 2) lines = lines.take(at) }
        val original = lines.count { hindi(it) }
        if (original < 3) return lines.joinToString("\n").trim()   // an English song stays as it is
        // meanings in brackets at the end of a line
        lines = lines.map { l -> Regex("\\s*[(\\[]([^()\\[\\]]*)[)\\]]\\s*$").find(l)?.takeIf { english(it.groupValues[1]) && words(it.groupValues[1]).size >= 3 }?.let { l.removeRange(it.range) } ?: l }
        // meanings on their own lines: about one for every original line, mostly right after one
        val said = lines.filter { it.isNotBlank() }
        val meanings = said.indices.filter { english(said[it]) }
        val paired = meanings.count { it > 0 && hindi(said[it - 1]) }
        if (meanings.size >= 3 && meanings.size * 10 >= original * 6 && paired * 10 >= meanings.size * 7) lines = lines.filterNot { it.isNotBlank() && english(it) }
        return lines.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trim()
    }
}
