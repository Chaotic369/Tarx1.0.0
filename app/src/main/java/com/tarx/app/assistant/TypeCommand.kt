package com.tarx.app.assistant

/** "type chandan press enter": the words to type, and whether Enter follows. Handled on the phone, no AI. */
object TypeCommand {
    data class Typed(val text: String, val submit: Boolean)

    private val I = RegexOption.IGNORE_CASE
    private val ENTER = Regex("(?:[\\s,.]+(?:and then|and|then))?[\\s,.]+(?:press|hit) (?:enter|search)[.!]*$|[\\s,.]+(?:and|then) (?:enter|send it)[.!]*$", I)
    private val HEAD = Regex("^(?:please )?type (.+)$", I)
    private val HINGLISH = Regex("^(.+?) type (?:karo|kro|kar do|kr do|karde|kardo)$", I)
    private val SECRET = Regex("^(?:in )?(?:my |the )?(?:saved |upi )?(?:pin|mpin|password|passcode)$", I)

    fun parse(said: String): Typed? {
        var s = said.trim()
        val submit = ENTER.containsMatchIn(s)
        if (submit) s = s.replace(ENTER, "")
        val text = (HEAD.find(s.trim()) ?: HINGLISH.find(s.trim()))?.groupValues?.get(1)?.trim()?.trimEnd('.', ',') ?: return null
        return if (text.isEmpty() || SECRET.matches(text)) null else Typed(text, submit)
    }
}
