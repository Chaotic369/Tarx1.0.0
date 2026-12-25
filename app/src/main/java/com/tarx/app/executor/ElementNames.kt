package com.tarx.app.executor

/** The other names a person uses for an element: from its hint, its id and what kind of thing it is. Pure Kotlin. */
object ElementNames {
    private val CAMEL = Regex("(?<=[a-z])(?=[A-Z])")
    private val ID_NOISE = setOf("btn", "button", "iv", "img", "image", "icon", "view", "tv", "et", "id", "menu", "action", "layout", "container")
    private val KIND = setOf("bar", "box", "field", "button", "icon", "tab", "option")

    fun of(viewId: String?, hint: String?, editable: Boolean, label: String): List<String> {
        val out = LinkedHashSet<String>()
        if (!hint.isNullOrBlank()) out += hint
        val words = viewId?.substringAfter(":id/")?.replace(CAMEL, " ")?.lowercase()
            ?.split('_', ' ', '-')?.filter { it.isNotEmpty() && it !in ID_NOISE }.orEmpty()
        if (words.isNotEmpty()) out += words.joinToString(" ")
        val all = (words.joinToString(" ") + " " + hint.orEmpty() + " " + label).lowercase()
        if ("search" in all || "url bar" in all) {
            if (editable) { out += "search"; out += "search bar"; out += "search box" }
            if ("url" in all) out += "address bar"
        }
        return out.toList()
    }

    /** "new tab button" is "new tab". Null when there is no such word to drop. */
    fun withoutKind(key: String): String? {
        val w = key.split(' ')
        return if (w.size > 1 && w.last() in KIND) w.dropLast(1).joinToString(" ") else null
    }
}
