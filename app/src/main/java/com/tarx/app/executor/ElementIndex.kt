package com.tarx.app.executor

/** How every shown or spoken name is spelled for lookup. A plain loop: it runs for every element of every screen read. */
object NameKey {
    /** Lowercase; letters, numbers and vowel marks (Hindi matras) are kept, anything else becomes one space. */
    fun of(s: String?): String {
        if (s.isNullOrEmpty()) return ""
        val low = s.lowercase()
        val out = StringBuilder(low.length)
        var gap = false
        var i = 0
        while (i < low.length) {
            val c = low.codePointAt(i)
            i += Character.charCount(c)
            val type = Character.getType(c).toByte()
            when {
                Character.isLetter(c) || type == Character.DECIMAL_DIGIT_NUMBER ||
                    type == Character.LETTER_NUMBER || type == Character.OTHER_NUMBER -> {
                    if (gap && out.isNotEmpty()) out.append(' ')
                    gap = false
                    out.appendCodePoint(c)
                }
                // a mark belongs to the letter before it; on its own (after an emoji) it is nothing
                (type == Character.NON_SPACING_MARK || type == Character.COMBINING_SPACING_MARK) && !gap && out.isNotEmpty() ->
                    out.appendCodePoint(c)
                else -> gap = true
            }
        }
        return out.toString()
    }

    /** "wi fi" and "wifi" are one name. */
    fun squash(key: String) = if (' ' in key) key.replace(" ", "") else key
}

/** A camera mode word must never land on the last-shot thumbnail ("View last photo", "Photo gallery"), which only contains it. */
object ThumbTrap {
    private val MODE = setOf("photo", "video", "photo mode", "video mode")
    private val THUMB = Regex("\\b(gallery|thumbnail|(last|latest|recent|captured|previous) (\\w+ )?(photo|video|picture|image|media|shot)|(view|open) (\\w+ )?(photo|video|picture|media))\\b")

    fun blocks(query: String, label: String) = NameKey.of(query) in MODE && THUMB.containsMatchIn(NameKey.of(label))
}

/** One element, as far as naming it goes. [names] are everything it may be called; [label] is what it shows. */
class Named(val label: String, val names: List<String>, val tappable: Boolean, val bounds: Bounds, val numbered: String? = null)

/**
 * Name lookup over one screen read, built once when the read is published, so a lookup does no text cleaning.
 * Answers with a position in the list, [NONE] or [AMBIGUOUS]. It never guesses between two different elements.
 */
class ElementIndex(private val items: List<Named>) {
    private val labels = Array(items.size) { " " + NameKey.of(items[it].label) + " " }
    private val exact = HashMap<String, MutableList<Int>>(items.size * 4)
    private val squashed = HashMap<String, MutableList<Int>>(items.size * 4)

    init {
        items.forEachIndexed { i, item ->
            for (name in item.names) {
                val k = NameKey.of(name)
                if (k.isEmpty()) continue
                add(exact, k, i)
                add(squashed, NameKey.squash(k), i)
            }
        }
    }

    private val numbered: Map<String, Int> = items.indices.mapNotNull { i ->
        items[i].numbered?.let { NameKey.squash(it) to i }
    }.toMap()

    private fun numberedAt(query: String): Int? {
        val key = NameKey.of(query)
        numbered[NameKey.squash(key)]?.let { return it }
        if (exact.containsKey(key)) return null   // a real element is called exactly this
        val (name, n) = ElementHandles.parse(key) ?: return null
        if (n > 0) return numbered[NameKey.squash("$name $n")]
        return items.indices.filter { items[it].numbered?.substringBeforeLast(' ') == name }
            .maxByOrNull { items[it].numbered!!.substringAfterLast(' ').toInt() }
    }

    fun isNumbered(query: String): Boolean = numberedAt(query) != null

    private fun add(map: HashMap<String, MutableList<Int>>, key: String, i: Int) {
        val list = map.getOrPut(key) { ArrayList(2) }
        if (list.isEmpty() || list.last() != i) list.add(i)
    }

    /**
     * [sameNameOnly]: just the element's own name, however it is spaced. Used when the screen has changed since the read,
     * because a looser match could now have a better rival that was not read yet.
     */
    fun find(query: String, sameNameOnly: Boolean = false): Int {
        val hit = findAsSaid(query, sameNameOnly)
        if (hit != NONE || sameNameOnly) return hit
        // speech writes "and" where the screen shows "&", and "two" where it shows "2"
        val words = NameKey.of(query).split(' ')
        val written = words.filter { it != "and" }.joinToString(" ") { DIGITS[it] ?: it }
        return if (written == words.joinToString(" ")) NONE else findAsSaid(written, false)
    }

    private fun findAsSaid(query: String, sameNameOnly: Boolean): Int {
        val key = NameKey.of(query)
        if (key.length < 2) return NONE
        numberedAt(query)?.let { return if (sameNameOnly) NONE else it }
        pick(exact[key]).let { if (it != NONE) return it }
        pick(squashed[NameKey.squash(key)]).let { if (it != NONE) return it }
        if (!sameNameOnly) {
            // "back" is "navigate up", "settings" is "preferences"
            val others = LabelMatch.synonyms(key)
            if (others.isNotEmpty()) pick(others.flatMap { exact[it].orEmpty() }.distinct()).let { if (it != NONE) return it }
        }
        // the whole words inside a longer label: "subscribe" in "Subscribe to Tarx"
        val inside = holding(key)
        if (inside.isNotEmpty()) return if (sameNameOnly) NONE else pick(inside)
        // "new tab button" is "new tab"; only tried when nothing carries the full words
        val short = ElementNames.withoutKind(key) ?: return NONE
        pick(exact[short]).let { if (it != NONE) return it }
        pick(squashed[NameKey.squash(short)]).let { if (it != NONE) return it }
        return if (sameNameOnly) NONE else pick(holding(short))
    }

    /** The one tappable element whose label merely contains the letters. The weakest match: try everything else first. */
    fun partial(query: String): Int {
        val key = NameKey.of(query)
        if (key.length < 4) return NONE
        // whole words only ("play" is not "Playlists"), and never drift onto a risky button that was not named
        return pick(items.indices.filter { items[it].tappable && " $key " in labels[it] && !ThumbTrap.blocks(key, items[it].label) &&
            (LabelMatch.risky(query) || !LabelMatch.risky(items[it].label)) })
    }

    private val tappable by lazy { items.indices.filter { items[it].tappable } }
    private val forgiving by lazy { LabelMatch.Loose(tappable.map { items[it].label }) }

    /** The word said a little differently from what is written. See [LabelMatch.loose]. */
    fun loose(query: String): Int = forgiving.find(query)?.let { tappable[it] } ?: NONE

    /** How many tappable elements show these words. */
    fun countHolding(key: String): Int = if (key.isEmpty()) 0 else holding(key).size

    /** A longer tappable label starts with these words, so more of the name may still be coming. */
    fun longer(key: String): Boolean {
        if (key.isEmpty()) return false
        val start = " $key "
        return items.indices.any { items[it].tappable && labels[it].length > start.length && labels[it].startsWith(start) }
    }

    private fun holding(key: String): List<Int> {
        val words = " $key "
        return items.indices.filter { items[it].tappable && words in labels[it] && !ThumbTrap.blocks(key, items[it].label) }
    }

    private fun pick(hits: List<Int>?): Int {
        if (hits.isNullOrEmpty()) return NONE
        if (hits.size == 1) return hits[0]
        val pool = hits.filter { items[it].tappable }.ifEmpty { hits }
        // A button and the icon or caption inside it carry the same name: one target, take the inner one.
        val inner = pool.filter { a -> pool.none { b -> b != a && wraps(a, b) && !(a < b && wraps(b, a)) } }
        return inner.singleOrNull() ?: AMBIGUOUS
    }

    private fun wraps(outer: Int, inner: Int): Boolean {
        val o = items[outer].bounds
        val i = items[inner].bounds
        return i.area > 0 && o.l <= i.l && o.t <= i.t && o.r >= i.r && o.b >= i.b
    }

    companion object {
        const val NONE = -1
        const val AMBIGUOUS = -2
        private val DIGITS = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten")
            .withIndex().associate { it.value to it.index.toString() }
    }
}
