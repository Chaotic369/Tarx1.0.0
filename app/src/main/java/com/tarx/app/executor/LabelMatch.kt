package com.tarx.app.executor

/** Picking a spoken name out of text read from pixels, and which names are too risky to fire without "tap". Pure Kotlin. */
object LabelMatch {
    private val RISKY = setOf("pay", "payment", "upi", "transfer", "checkout", "buy", "order", "send", "delete", "remove", "erase",
        "uninstall", "confirm", "submit", "call", "post", "share", "allow", "accept", "install", "reset", "logout", "yes", "ok")

    fun key(s: String) = NameKey.of(s)

    /** Index of the only line that is [query], else the only line containing it as whole words; null when none or several. */
    fun pick(lines: List<String>, query: String): Int? {
        val q = key(query)
        if (q.length < 2) return null
        val keys = lines.map { " " + key(it) + " " }
        val exact = keys.indices.filter { keys[it] == " $q " }
        if (exact.isNotEmpty()) return exact.singleOrNull()
        return keys.indices.filter { " $q " in keys[it] && !ThumbTrap.blocks(q, lines[it]) }.singleOrNull()
    }

    private val FILLER = setOf("the", "a", "button", "icon", "tab", "option", "options", "on", "please")
    private val SAME = listOf(setOf("settings", "setting", "preferences"), setOf("search", "find"), setOf("close", "dismiss"),
        setOf("back", "navigate up", "go back"), setOf("more", "overflow"), setOf("menu", "navigation drawer", "open navigation drawer"))

    /** The other words that mean [key]: "back" also answers to "navigate up". */
    fun synonyms(key: String): Set<String> = SAME.firstOrNull { key in it }?.minus(key).orEmpty() +
        IconBook.labels("", key).map { key(it) }.filter { it != key && !risky(it) }

    private fun core(s: String): String {
        val k = key(s)
        SAME.firstOrNull { k in it }?.let { return it.first() }
        val c = k.split(' ').filter { it !in FILLER }.joinToString(" ").ifEmpty { k }
        return SAME.firstOrNull { c in it }?.first() ?: c
    }

    private fun oneEdit(a: String, b: String): Boolean {
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        var i = 0
        while (i < a.length && i < b.length && a[i] == b[i]) i++
        var j = 0
        while (j < a.length - i && j < b.length - i && a[a.length - 1 - j] == b[b.length - 1 - j]) j++
        return maxOf(a.length, b.length) - i - j <= 1
    }

    /** The same name said another way: filler words, spacing ("you tube"), a few synonyms. */
    fun same(a: String, b: String) = core(a).replace(" ", "") == core(b).replace(" ", "")

    /** Forgiving match for a spoken word: [same], else one letter off. Only when exactly one label fits, never a risky one. */
    fun loose(labels: List<String>, query: String): Int? = Loose(labels).find(query)

    /** [loose] over one fixed list of labels: each label is prepared once, however many words are tried against it. */
    class Loose(labels: List<String>) {
        private val cores by lazy { labels.map { if (it.isBlank() || risky(it)) null else core(it).replace(" ", "") } }

        fun find(query: String): Int? {
            val q = core(query).replace(" ", "")
            if (q.length < 3 || risky(query)) return null
            val exact = cores.indices.filter { cores[it] == q }
            if (exact.isNotEmpty()) return exact.singleOrNull()
            if (q.length < 5) return null
            return cores.indices.filter { i -> cores[i]?.let { oneEdit(it, q) } == true }.singleOrNull()
        }
    }

    fun risky(label: String) = key(label).split(' ').any { it in RISKY }
}
