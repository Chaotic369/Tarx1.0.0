package com.tarx.app.executor

/**
 * The current screen and the one before it, names only, in RAM. Pure Kotlin.
 * No positions are replayed from here: a remembered name only says "look for this right away".
 */
class ScreenMemory {
    class Seen(val pkg: String, val names: List<String>, val text: List<String>)

    private var current: Seen? = null
    private var previous: Seen? = null

    @Synchronized fun remember(pkg: String, labels: List<String>) {
        val names = labels.map(LabelMatch::key).filter { it.isNotEmpty() }.distinct()
        if (pkg.isBlank() || names.isEmpty()) return
        val now = current
        // a small change (a counter, a new row) is still the same screen; another app or mostly new names is a new one
        if (now != null && (now.pkg != pkg || names.count { it in now.names } * 2 < names.size)) previous = now
        current = Seen(pkg, names, labels.filter { it.isNotBlank() }.distinct().take(25))
    }

    @Synchronized fun knows(pkg: String, name: String): Boolean = listOfNotNull(current, previous).any { s ->
        s.pkg == pkg && (LabelMatch.key(name) in s.names || LabelMatch.loose(s.names, name) != null)
    }

    /** Short text of the previous screen, for the model. */
    @Synchronized fun digest(): String = previous?.let { "- ${it.pkg}: ${it.text.joinToString(", ").take(300)}" }.orEmpty()

    @Synchronized fun clear() { current = null; previous = null }

    companion object { val shared = ScreenMemory() }
}
