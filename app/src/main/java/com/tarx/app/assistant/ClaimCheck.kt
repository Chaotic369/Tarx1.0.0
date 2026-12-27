package com.tarx.app.assistant

/** "I did it" wording, for replies where no tool ran. Pure Kotlin. */
object ClaimCheck {
    private val DID = Regex(
        "(?i)\\bI(?:'ve| have)\\s+(?:just\\s+|now\\s+)?(?:set|switched|changed|opened|sent|started|played|turned|called|saved|deleted|added|created)\\b" +
            "|\\b(?:maine|mainne)\\b.{0,60}\\b(?:diya|di|kiya)\\b" +
            "|\\bmai?n\\b.{0,40}\\b(?:chala|bhej|khol|laga|kar)\\s+(?:raha|rahi)\\s+h(?:oo?n|u)\\b")
    private val NOT_DONE = Regex("(?i)\\b(?:not|never|nahi[nm]?|nhi|couldn'?t|can'?t|cannot|unable|failed|didn'?t|haven'?t)\\b")

    fun claims(reply: String): Boolean =
        !reply.trimEnd().endsWith("?") && DID.containsMatchIn(reply) && !NOT_DONE.containsMatchIn(reply)
}
