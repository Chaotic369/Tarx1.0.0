package com.tarx.app.dev

/** Pure (no Android) choices of Dev mode: who writes the patch, when a reply is finished, what the chat hears. */
object DevRoute {
    /** The saved choice for an AI the user named; null when the words name none. */
    fun prefFor(app: String): String? = when {
        Regex("(?i)\\bapi\\b").containsMatchIn(app) -> "api"
        else -> listOf("Gemini", "Claude", "ChatGPT").firstOrNull { app.contains(it, true) }?.let { "browser:$it" }
    }

    /** The API only when the user chose it. Otherwise the AI's own page in the Tarx browser does the work. */
    fun useApi(pref: String?, hasKey: Boolean) = pref == "api" && hasKey

    /**
     * How long the page must hold still before the reply is taken. A patch ends with @@END_OF_REPLY ([marked]):
     * without it a short pause is probably the AI still writing, and taking half the code breaks the loop.
     */
    fun quietMs(end: Boolean, busy: Boolean, sawBusy: Boolean, marked: Boolean): Long = when {
        end && !busy -> 250L
        marked -> 8_000L
        sawBusy -> 800L
        else -> 650L
    }

    private val STAGE = Regex("^(Fetching|Waiting for|Asking Gemini|Gemini is busy|Committing|Build failed|Hot-push|Downloading)")

    /** Log lines worth showing in the chat, so a long job is never silent. */
    fun isStage(line: String) = STAGE.containsMatchIn(line)
}
