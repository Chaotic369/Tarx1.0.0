package com.tarx.app.assistant

/** Home's to-do card and device status bar stay hidden until the user asks to see them. */
object HomeCards {
    private const val SHOW = "show|display|unhide|enable|bring back|turn on"
    private const val HIDE = "hide|remove|close|disable|dismiss|turn off"
    private const val SHOW_HI = "dikhao|dikha do|dikha|lagao|laga do|on karo|on kar do"
    private const val HIDE_HI = "chhupao|chupao|chhupa do|chupa do|hatao|hata do|band karo|band kar do|off karo|off kar do"
    private const val TODO = "to ?-?do(?:'?s)?(?: list| card)?"
    private const val BAR = "(?:device )?status ?bar|(?:device |system )?stats(?: bar| card)?"
    private const val ITEM = "(?:$TODO|$BAR)"
    private const val ITEMS = "$ITEM(?:\\s+(?:and|aur|or|&)\\s+(?:(?:the|my)\\s+)?$ITEM)?"
    private const val LEAD = "^(?:(?:hey|ok|okay|tarx|tars|please|can you|could you|zara)\\s+)*"
    private const val HOME = "(?:\\s+(?:on|in|from|to) (?:the )?home(?: ?screen)?|\\s+home(?: ?screen)? (?:par|pe|se))?"
    private const val TAIL = "(?:\\s+(?:please|now|na))?$"
    /** "show my to do list and status bar" */
    private val ENGLISH = Regex("$LEAD($SHOW|$HIDE)\\s+(?:(?:me|the|my)\\s+)*($ITEMS)$HOME$TAIL")
    /** "make to do list visible in home screen" */
    private val MAKE = Regex("${LEAD}make\\s+(?:(?:the|my)\\s+)?($ITEMS)\\s+(visible|invisible|hidden)$HOME$TAIL")
    /** "to do list aur status bar dikhao" */
    private val HINGLISH = Regex("$LEAD(?:(?:mera|meri|mere)\\s+)?($ITEMS)$HOME\\s+($SHOW_HI|$HIDE_HI)$TAIL")

    /** The setting key and whether to show it, or null when [text] is not such a command. */
    fun parse(text: String): Pair<String, Boolean>? {
        val said = text.lowercase().trim().trimEnd('.', '!', '?')
        MAKE.find(said)?.let { return key(it.groupValues[1]) to (it.groupValues[2] == "visible") }
        val (verb, items) = ENGLISH.find(said)?.let { it.groupValues[1] to it.groupValues[2] }
            ?: HINGLISH.find(said)?.let { it.groupValues[2] to it.groupValues[1] }
            ?: return null
        return key(items) to verb.matches(Regex("$SHOW|$SHOW_HI"))
    }

    private fun key(items: String): String {
        val todo = Regex(TODO).containsMatchIn(items)
        val bar = Regex(BAR).containsMatchIn(items)
        return if (todo && bar) "homeBoth" else if (todo) "homeTodo" else "homeStats"
    }
}
