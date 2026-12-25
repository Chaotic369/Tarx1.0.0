package com.tarx.app.executor

/** What "it", "again", "next one" and "previous one" point at: the last element tapped by voice, in the same app. */
object TapRecall {
    private class Last(val pkg: String, val name: String, val x: Int, val y: Int, val at: Long)
    @Volatile private var last: Last? = null
    private const val KEEP_MS = 60_000L

    private val SAME = setOf("it", "that", "that one", "same", "same one", "it again", "that again", "wahi", "wahi wala", "usko", "isko", "usko phir", "wapas wahi",
        "that button", "same button", "wahi button", "same wala", "usko dobara", "usi ko", "isi ko")
    private val NEXT = setOf("next one", "the next one", "agla", "agla wala", "agle wale", "the one below", "neeche wala", "niche wala",
        "next wala", "uske neeche wala", "uske niche wala", "uske baad wala", "one below")
    private val PREVIOUS = setOf("previous one", "the previous one", "pichla", "pichla wala", "the one above", "upar wala",
        "uske upar wala", "usse pehle wala", "peeche wala", "one above")

    fun isReference(query: String): Boolean = NameKey.of(query).let { it in SAME || it in NEXT || it in PREVIOUS }

    fun has(): Boolean = last?.let { System.currentTimeMillis() - it.at <= KEEP_MS } == true

    private fun nameOf(n: IndexedNode) = NameKey.of(n.label).ifEmpty { n.numbered?.substringBeforeLast(' ').orEmpty() }

    /** Null [node] (or one that pays, sends, deletes) forgets, so "it" never means an older tap. */
    fun note(pkg: String, node: IndexedNode?) {
        last = node?.takeIf { nameOf(it).isNotEmpty() && !LabelMatch.risky(it.label) }
            ?.let { Last(pkg, nameOf(it), it.cx, it.cy, System.currentTimeMillis()) }
    }

    /** Found by position, not by number: numbers shift when a tapped button changes its text ("Like" to "Liked"). */
    fun find(query: String): IndexedNode? {
        val l = last?.takeIf { has() } ?: return null
        val snap = ScreenIndex.snapshot
        if (snap.pkg != l.pkg || ScreenIndex.stamp.moved(snap.mark)) return null
        val key = NameKey.of(query)
        val alike = snap.nodes.filter { (it.clickable || it.editable) && nameOf(it) == l.name }
        fun near(n: IndexedNode) = kotlin.math.abs(n.cy - l.y) <= n.bounds.b - n.bounds.t
        return when (key) {
            in NEXT -> alike.filter { it.cy > l.y && !near(it) }.minByOrNull { it.cy }
            in PREVIOUS -> alike.filter { it.cy < l.y && !near(it) }.maxByOrNull { it.cy }
            in SAME -> alike.filter { near(it) }.minByOrNull { kotlin.math.abs(it.cx - l.x) }
            else -> null
        }
    }
}
