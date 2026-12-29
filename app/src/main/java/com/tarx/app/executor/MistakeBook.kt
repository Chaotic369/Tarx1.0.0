package com.tarx.app.executor

import java.io.File

/** Taps the user called wrong, remembered per app and screen, plus one built-in rule for account switching. Pure Kotlin. */
object MistakeBook {
    private class Tap(val pkg: String, val name: String, val screen: Set<String>)

    private val COMPLAINT = Regex("(?i)\\b(?:wahi|vahi|same) button (?:ko )?(?:fir se |phir se )?daba|button ko daba (?:de )?rahe|\\b(?:galat|wrong) (?:button|jagah|tap|one)\\b|\\bgalat daba|\\bye nahi dabana|\\bnot that (?:button|one)\\b")
    private val FORGET = Regex("(?i)\\b(?:forget (?:all )?(?:the )?mistakes|galti(?:yan|yaan)? bhool ja(?:o)?)\\b")
    private val SWITCH = Regex("(?i)account.{0,40}(?:change|switch|badl|badal)|(?:change|switch|badal|dusra|doosra).{0,20}account")
    private val REMEMBERED = Regex("(?i)^continue as\\b.*")
    private val OTHER = Regex("(?i)(?:sign|log) ?in (?:in )?another way|use another account|add another account|different account")

    private var last: Tap? = null
    private var lastAt = 0L
    private var switchingUntil = 0L

    private fun norm(s: String) = s.lowercase().replace(Regex("\\s+"), " ").trim()
    private fun book(dir: File) = File(dir, "mistakes.tsv")
    private fun load(dir: File): List<Tap> = runCatching {
        book(dir).readLines().mapNotNull { line -> line.split('\t').takeIf { it.size >= 2 }?.let { Tap(it[0], it[1], it.drop(2).toSet()) } }
    }.getOrDefault(emptyList())

    /** Call with everything the user says. */
    @Synchronized fun heard(dir: File, said: String, now: Long = System.currentTimeMillis()) {
        if (FORGET.containsMatchIn(said)) { book(dir).delete(); last = null; return }
        if (SWITCH.containsMatchIn(said)) switchingUntil = now + 10 * 60_000L
        val t = last ?: return
        if (now - lastAt > 60_000L || !COMPLAINT.containsMatchIn(said)) return
        val line = (listOf(t.pkg, t.name) + t.screen).joinToString("\t")
        runCatching { book(dir).writeText((book(dir).takeIf { it.exists() }?.readLines().orEmpty() + line).takeLast(100).joinToString("\n")) }
        last = null
    }

    /** Why this tap must not happen, or null. */
    @Synchronized fun refuse(dir: File, pkg: String, name: String, screen: Collection<String>, said: String, now: Long = System.currentTimeMillis()): String? {
        val n = norm(name)
        if (n.isEmpty()) return null
        val seen = screen.map(::norm).toSet()
        if (now < switchingUntil && REMEMBERED.matches(n) && seen.any { OTHER.containsMatchIn(it) })
            return "NOT TAPPED: \"$name\" signs the same account in again. Tap the \"another way\" / \"another account\" option instead."
        // the user naming this very button now overrides an old complaint
        if (!COMPLAINT.containsMatchIn(said) && " $n " in " ${norm(said)} ") return null
        val bad = load(dir).any { m -> m.pkg == pkg && m.name == n && m.screen.count { it in seen } * 2 >= m.screen.size }
        return if (bad) "NOT TAPPED: the user said \"$name\" was the wrong button on this screen. Choose a different one, or ask." else null
    }

    /** Call after a tap went through: this is what a complaint in the next minute refers to. */
    @Synchronized fun tapped(pkg: String, name: String, screen: Collection<String>, now: Long = System.currentTimeMillis()) {
        val n = norm(name)
        if (n.isEmpty()) return
        last = Tap(pkg, n, screen.map(::norm).filter { it.isNotEmpty() }.take(30).toSet())
        lastAt = now
    }
}
