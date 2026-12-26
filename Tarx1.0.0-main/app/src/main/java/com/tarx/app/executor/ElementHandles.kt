package com.tarx.app.executor

/** A unique spoken name for elements that share a name or have none: "like 1", "like 2", "button 1". */
object ElementHandles {
    fun assign(nodes: List<IndexedNode>): List<IndexedNode> {
        val tappable = nodes.filter { it.clickable || it.editable }
        fun base(n: IndexedNode) = NameKey.of(n.label).ifEmpty { NameKey.of(n.aliases.firstOrNull()) }
        fun wraps(o: Bounds, i: Bounds) = i.area > 0 && o.l <= i.l && o.t <= i.t && o.r >= i.r && o.b >= i.b
        val taken = tappable.mapTo(HashSet()) { NameKey.squash(base(it)) }
        val handles = HashMap<Int, String>()
        tappable.groupBy { n -> base(n).ifEmpty { if (n.editable) "\u0000field" else "\u0000button" } }.forEach { (key, group) ->
            val unnamed = key.startsWith("\u0000")
            // a button and the caption inside it are one target: number the inner one only
            val targets = group.filter { a -> group.none { b -> b !== a && wraps(a.bounds, b.bounds) && !wraps(b.bounds, a.bounds) } }
                .distinctBy { it.bounds }
                .sortedWith(compareBy<IndexedNode> { it.bounds.t }.thenBy { it.bounds.l })
            if (targets.size < 2 && !unnamed) return@forEach
            val word = key.removePrefix("\u0000")
            var number = 0
            for (n in targets) {
                var name: String
                do { number++; name = "$word $number" } while (NameKey.squash(name) in taken)
                handles[n.idx] = name
            }
        }
        return nodes.map { n -> handles[n.idx]?.let { n.copy(numbered = it, aliases = n.aliases + it) } ?: n }
    }

    private val ORDINALS = mapOf(
        "first" to 1, "1st" to 1, "pehla" to 1, "pehle" to 1, "pahla" to 1, "पहला" to 1,
        "second" to 2, "2nd" to 2, "dusra" to 2, "doosra" to 2, "दूसरा" to 2,
        "third" to 3, "3rd" to 3, "teesra" to 3, "tisra" to 3, "तीसरा" to 3,
        "fourth" to 4, "4th" to 4, "chautha" to 4, "चौथा" to 4,
        "fifth" to 5, "5th" to 5, "paanchva" to 5, "पांचवा" to 5,
        "last" to -1, "aakhri" to -1, "akhri" to -1, "आखिरी" to -1,
    )
    private val COUNTS = mapOf("one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5)

    /** "second like", "like wala dusra", "like two" -> name and number (-1 = last). */
    fun parse(key: String): Pair<String, Int>? {
        val w = key.split(' ').filter { it != "wala" && it != "vala" && it != "the" }
        if (w.size < 2) return null
        ORDINALS[w.first()]?.let { return w.drop(1).joinToString(" ") to it }
        (ORDINALS[w.last()] ?: COUNTS[w.last()])?.let { return w.dropLast(1).joinToString(" ") to it }
        return null
    }
}
