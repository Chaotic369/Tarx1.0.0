package com.tarx.app.executor

/** Is this a search or address box? Given the focused field's id, description, class, hint and text. */
object SearchField {
    private val WORD = Regex("search|url.?bar|(?<![a-z])url(?![a-z])|web address|omnibox|query|(?<![a-z])find(?![a-z])|खोज", RegexOption.IGNORE_CASE)
    private val ID = Regex("search|url|omni|query", RegexOption.IGNORE_CASE)

    /** names = id, description, class, hint. Typed text is never passed: a message may say "search". */
    fun matches(names: List<String>): Boolean =
        names.firstOrNull()?.let { ID.containsMatchIn(it) } == true || names.drop(1).take(3).any { WORD.containsMatchIn(it) }
}
