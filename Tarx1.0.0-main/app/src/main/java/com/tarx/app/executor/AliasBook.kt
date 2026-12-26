package com.tarx.app.executor

/**
 * What the AI said each element is called, remembered per screen. Pure Kotlin.
 * Names are tied to an element's identity, never to coordinates or #numbers, so an old answer cannot tap a new place.
 */
class AliasBook(private val max: Int = 40) {
    private val screens = object : LinkedHashMap<String, Map<String, String>>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Map<String, String>>) = size > max
    }

    @Synchronized fun has(screen: String) = screens.containsKey(screen)
    /** [names]: spoken name to element identity. A name given to two elements must already be left out. */
    @Synchronized fun put(screen: String, names: Map<String, String>) { screens[screen] = names }
    @Synchronized fun element(screen: String, name: String): String? = screens[screen]?.get(name)
    @Synchronized fun names(screen: String): Set<String> = screens[screen]?.keys?.toSet().orEmpty()
    @Synchronized fun clear() = screens.clear()
    @Synchronized fun dump(): Map<String, Map<String, String>> = LinkedHashMap<String, Map<String, String>>().also { out -> screens.entries.forEach { out[it.key] = it.value } }

    companion object {
        /** The same screen gives the same signature even when clocks, counters and timers differ. */
        fun signature(pkg: String, elements: List<String>): String =
            pkg + ":" + elements.map { it.replace(Regex("\\d+"), "0") }.sorted().joinToString("\n").hashCode()

        /** Keeps only names that point at exactly one element. */
        fun unique(pairs: List<Pair<String, String>>): Map<String, String> =
            pairs.filter { it.first.length in 2..40 }.groupBy({ it.first }, { it.second })
                .filterValues { it.distinct().size == 1 }.mapValues { it.value.first() }
    }
}
