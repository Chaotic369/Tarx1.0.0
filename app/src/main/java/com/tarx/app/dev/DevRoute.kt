package com.tarx.app.dev

/** Pure (no Android) choices of Dev mode: who writes the patch, when a reply is finished, what the chat hears. */
object DevRoute {
    /** The saved choice for an AI the user named; null when the words name none. */
    fun prefFor(app: String): String? =
        listOf("Gemini", "Claude", "ChatGPT").firstOrNull { app.contains(it, true) }?.let { "browser:$it" }

    /**
     * How long the page must hold still before the reply is taken. A patch ends with @@END_OF_REPLY ([marked]):
     * without it a short pause is probably the AI still writing, and taking half the code breaks the loop.
     */
    fun quietMs(end: Boolean, busy: Boolean, sawBusy: Boolean, marked: Boolean): Long = when {
        end && !busy -> 250L
        marked && !sawBusy -> 20_000L   // no Stop button was ever seen, so a pause proves little
        marked -> 8_000L
        sawBusy -> 800L
        else -> 650L
    }

    private val STAGE = Regex("^(Fetching|Waiting for|Retrying|Asking Gemini|Gemini is busy|Committing|Build failed|Hot-push|Downloading|Paused)")

    /** Log lines worth showing in the chat, so a long job is never silent. */
    fun isStage(line: String) = STAGE.containsMatchIn(line)
}
