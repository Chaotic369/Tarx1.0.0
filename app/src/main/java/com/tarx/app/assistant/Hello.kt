package com.tarx.app.assistant

/** The short line Tarx may say when it is switched on: usually one, sometimes none, never the same kind twice in a row. */
object Hello {
    private val KINDS = listOf("a warm hello that fits the time of day", "a light, playful one-liner", "a short check on how the user is doing",
        "a quick 'ready' in your own words", "an offer to help, said a new way", "a cheerful remark about today's weekday")
    private var last = -1

    /** The note for the model, or null to stay quiet this time. */
    fun note(): String? {
        if (Math.random() < 0.3) return null
        var i = KINDS.indices.random()
        if (i == last) i = (i + 1) % KINDS.size
        last = i
        return "(App note: Tarx was just switched on. Greet the user with one very short spoken line: ${KINDS[i]}. " +
            "Use new wording, in the user's usual language (English or Hinglish). Call no tools and claim no action.)"
    }
}
