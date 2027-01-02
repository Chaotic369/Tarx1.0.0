package com.tarx.app.assistant

/** Did the user ask for Brave or Chrome, in Hindi, Hinglish or English? Then Tarx's own browser and cards stay out of it. */
object OutsideBrowser {
    private val RX = Regex(
        "\\b(brave|chrome)(?: browser)? (?:mein|me|mai|main|may|pe|par|m|ke andar|kholo|khol|open)\\b|" +
            "\\b(?:in|on|open) (?:the |my )?(brave|chrome)\\b")

    fun named(said: String): String? =
        RX.find(Roman.of(said).lowercase())?.let { m -> m.groupValues.drop(1).first { it.isNotEmpty() } }
}
