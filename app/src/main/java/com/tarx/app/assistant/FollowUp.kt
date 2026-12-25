package com.tarx.app.assistant

/** Whether a sentence belongs to the task already being recorded. Pure Kotlin. */
object FollowUp {
    private const val ANSWER_MS = 45_000L
    private val NEXT = Regex("(?i)^\\s*(?:and then|then|after that|next|now|also|phir|fir|uske baad|ab|aur|yes|yeah|ok|okay|haan|ha)(?![\\p{L}\\p{N}])")

    /** [sinceAskMs] = time since Tarx last asked a question. */
    fun continues(text: String, sinceAskMs: Long): Boolean = sinceAskMs in 0..ANSWER_MS || NEXT.containsMatchIn(text)
}
