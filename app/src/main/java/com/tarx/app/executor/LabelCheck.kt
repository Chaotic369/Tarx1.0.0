package com.tarx.app.executor

/** Does element #N carry the text the model meant to tap? Pure Kotlin. */
object LabelCheck {
    private val SPLIT = Regex("[^\\p{L}\\p{M}\\p{N}]+")
    private val FILLER = setOf("button", "btn", "icon", "tab", "option", "link", "field", "the")

    private fun words(s: String) = s.lowercase().split(SPLIT).filter { it.isNotEmpty() }

    /**
     * True when the tap may go ahead. [shown] is the text the element displays or describes, [ids] its other names.
     * Nothing claimed, or an element with no text at all, cannot be judged and is allowed.
     */
    fun matches(claimed: String, shown: List<String>, ids: List<String> = emptyList()): Boolean {
        val all = words(claimed)
        val want = all.filter { it !in FILLER }.ifEmpty { all }
        if (want.isEmpty() || shown.all { words(it).isEmpty() }) return true
        val q = " " + want.joinToString(" ") + " "
        return (shown + ids).any { (" " + words(it).joinToString(" ") + " ").contains(q) }
    }
}
