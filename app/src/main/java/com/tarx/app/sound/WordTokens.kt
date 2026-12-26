package com.tarx.app.sound

/** Splits a phrase into the model's word pieces (best-scoring split, as sentencepiece does). Pure code. */
class WordTokens(private val pieces: Map<String, Float>) {
    /** Null: the phrase has something the English model cannot spell (digits, Hindi script, symbols). */
    fun of(phrase: String): String? {
        val words = phrase.trim().uppercase().split(Regex("\\s+"))
        if (words.any { w -> w.isEmpty() || w.any { it !in 'A'..'Z' && it != '\'' } }) return null
        return words.map { word("▁$it") ?: return null }.joinToString(" ")
    }

    private fun word(s: String): String? {
        val best = FloatArray(s.length + 1) { -Float.MAX_VALUE }
        val back = IntArray(s.length + 1) { -1 }
        best[0] = 0f
        for (end in 1..s.length) for (start in 0 until end) {
            if (start > 0 && back[start] < 0) continue
            val score = pieces[s.substring(start, end)] ?: continue
            if (best[start] + score > best[end]) { best[end] = best[start] + score; back[end] = start }
        }
        if (back[s.length] < 0) return null
        val out = ArrayList<String>()
        var e = s.length
        while (e > 0) { out.add(s.substring(back[e], e)); e = back[e] }
        return out.asReversed().joinToString(" ")
    }
}
