package com.tarx.app.assistant

/** Home's to-do card and device status bar stay hidden until the user asks to see them. */
object HomeCards {
    private val SHOW = "show|display|unhide|enable|bring back|turn on"
    private val HIDE = "hide|remove|close|disable|dismiss|turn off"
    private val COMMAND = Regex(
        "^(?:(?:hey|ok|okay|tarx|tars|please|can you|could you)\\s+)*($SHOW|$HIDE)\\s+(?:(?:me|the|my)\\s+)*" +
            "(to ?-?do(?:'?s)?(?: list| card)?|(?:device )?status bar|(?:device |system )?stats(?: bar| card)?)" +
            "(?:\\s+(?:on|from) (?:the )?home(?: screen)?)?(?:\\s+(?:please|now))?$"
    )

    /** The setting key and whether to show it, or null when [text] is not such a command. */
    fun parse(text: String): Pair<String, Boolean>? {
        val m = COMMAND.find(text.lowercase().trim().trimEnd('.', '!', '?')) ?: return null
        val key = if (m.groupValues[2].startsWith("to")) "homeTodo" else "homeStats"
        return key to m.groupValues[1].matches(Regex(SHOW))
    }
}
