package com.tarx.app.executor

/**
 * OCR reads a row of tabs as one line ("Games   Apps   Search"), whose centre is the wrong place to tap for any of them.
 * A gap wider than the text is tall starts a new item. Pure Kotlin.
 */
object OcrSplit {
    data class Word(val text: String, val l: Int, val t: Int, val r: Int, val b: Int)

    fun items(words: List<Word>): List<OcrLine> {
        val groups = ArrayList<ArrayList<Word>>()
        for (w in words.sortedBy { it.l }) {
            val last = groups.lastOrNull()?.last()
            if (last == null || w.l - last.r > (last.b - last.t)) groups.add(arrayListOf(w)) else groups.last().add(w)
        }
        return groups.map { g ->
            OcrLine(g.joinToString(" ") { it.text }, (g.first().l + g.maxOf { it.r }) / 2, (g.minOf { it.t } + g.maxOf { it.b }) / 2)
        }
    }
}
