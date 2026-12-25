package com.tarx.app.assistant

/**
 * Stops the same post or account from being created twice: remembers (app, button, what was typed) for 24 hours.
 * Only a hash of the typed text is stored. Pure Kotlin, testable on the JVM.
 */
class DupGuard(private val file: java.io.File, private val clock: () -> Long = { System.currentTimeMillis() }) {
    private fun read(): Map<String, Long> = runCatching {
        file.readLines().mapNotNull { l ->
            val at = l.substringAfter('\t').toLongOrNull() ?: return@mapNotNull null
            if (clock() - at < KEEP_MS) l.substringBefore('\t') to at else null
        }.toMap()
    }.getOrDefault(emptyMap())

    /** Null when [label] is not a button that creates something. */
    fun key(pkg: String, label: String, typed: List<String>): String? {
        val l = label.trim().lowercase().replace(Regex("\\s+"), " ")
        if (!CREATES.matches(l)) return null
        return "$pkg|$l|" + typed.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n").hashCode()
    }

    @Synchronized fun seen(key: String): Boolean = key in read()

    @Synchronized fun record(key: String) {
        runCatching { file.writeText((read() + (key to clock())).entries.joinToString("\n") { "${it.key}\t${it.value}" }) }
    }

    companion object {
        const val KEEP_MS = 24 * 60 * 60 * 1000L
        private val CREATES = Regex("post|publish|tweet|upload|sign ?up|register|create( new)? account|post karo")
        val AGAIN = Regex("(?i)\\b(again|dobara|phir se|fir se|one more)\\b")
    }
}
