package com.tarx.app.assistant

/**
 * A saved skill gets better the more it is used: when the user asks for it in new words and the skill runs correctly, those
 * words are remembered as another way to ask, so next time it starts at once with no model call. Pure Kotlin, no Android.
 */
object PhraseLearn {
    const val MAX_PHRASES = 24
    private const val MAX_WORDS = 10

    private val GENERIC = setOf("do", "it", "this", "that", "again", "same", "repeat", "kar", "karo", "do", "please", "ok", "okay", "hey", "tarx", "tars", "tarz",
        "now", "the", "a", "an", "to", "for", "and", "one", "more", "once", "phir", "se", "dobara", "fir", "wahi", "wo", "woh", "yeh", "ye")

    /** A sentence with several jobs in it describes the whole chain, not this one skill. */
    private val CONNECTORS = setOf("and", "then", "also", "after", "before", "aur", "phir", "fir", "uske", "baad", "plus")

    /** Sound-alike key: Hindi written in Roman letters is spelled differently by speech recognition each time ("kola karo" / "call kro"). Consonant skeleton per word. */
    fun key(s: String): String = norm(s).split(' ').filter { it.isNotEmpty() }.joinToString(" ") { w ->
        val t = w.replace("ph", "f").replace("x", "ks").replace("c", "k").replace("q", "k").replace("w", "v").replace("z", "s")
        val sb = StringBuilder(); var prev = ' '
        for (ch in t) { if (ch in "aeiouyh") { prev = ch; continue }; if (ch != prev) sb.append(ch); prev = ch }
        if (sb.isEmpty()) w else sb.toString()
    }
    /** The vowels right after a word's first sound, roughly grouped: "like" and "lock" differ here though their consonants match. */
    private fun vowels(w: String): String {
        var i = 0
        if (w.isNotEmpty() && w[0] !in "aeiou") { i = if (w.startsWith("ph")) 2 else 1 }
        while (i < w.length && w[i] in "yh") i++
        val sb = StringBuilder()
        while (i < w.length && w[i] in "aeiouy") {
            val v = when (w[i]) { 'a' -> 'a'; 'e', 'i', 'y' -> 'e'; else -> 'o' }
            if (sb.isEmpty() || sb.last() != v) sb.append(v)
            i++
        }
        return sb.toString()
    }

    /** Same consonants word for word, and the same vowels unless one spelling left them out ("karo" / "kro"). */
    fun sameSound(a: String, b: String): Boolean {
        if (norm(a) == norm(b)) return true
        if (key(a).isEmpty() || key(a) != key(b)) return false
        return norm(a).split(' ').zip(norm(b).split(' ')).all { (x, y) ->
            val p = vowels(x); val q = vowels(y)
            p == q || p.isEmpty() || q.isEmpty()
        }
    }

    /** The skill's phrases without the one that started a run the user marked wrong. Its name always stays. */
    fun without(phrases: List<String>, name: String, said: String): List<String> =
        phrases.filter { norm(it) == norm(name) || norm(it) != norm(said) }

    private fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()

    /**
     * The sentence to add as a new phrase of a skill called [name] that already answers to [phrases], or null when it should not be
     * learned. [inputs] are the values this run used: a sentence that contains one is about that one value, not about the skill.
     */
    fun candidate(said: String, name: String, phrases: List<String>, inputs: Map<String, String>): String? {
        val n = norm(said)
        if (n.isEmpty()) return null
        val words = n.split(' ')
        if (words.size < 2 || words.size > MAX_WORDS) return null
        if (n.any(Char::isDigit) || '{' in said) return null
        if (phrases.size >= MAX_PHRASES) return null
        if (words.all { it in GENERIC }) return null
        if (words.any { it in CONNECTORS }) return null
        if (n == norm(name) || phrases.any { norm(it) == n }) return null
        for (v in inputs.values) { val x = norm(v); if (x.length >= 2 && " $n ".contains(" $x ")) return null }
        return said.trim().trim('.', '!', '?', ',').trim().takeIf { it.isNotEmpty() }
    }
}
