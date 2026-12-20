package com.tarx.app.executor

/**
 * One place that knows how a tool result says "this worked / this did not". Tools still return text (the model reads it),
 * but every other part of the app asks Outcome instead of searching the text for phrases, so a wording change cannot silently break a check.
 */
object Outcome {
    enum class Status { VERIFIED, OK, UNCONFIRMED, FAILED, AMBIGUOUS, NEEDS_CONFIRMATION, BLOCKED }

    /** The two phrases a tap/step puts in its note when the screen showed no effect. Producers must use these constants. */
    const val NOT_CONFIRMED = "NOT confirmed"
    const val NO_CHANGE = "did not visibly change"

    fun of(note: String?): Status {
        val t = note?.trimStart() ?: return Status.OK
        return when {
            t.startsWith("VERIFIED") -> Status.VERIFIED
            t.startsWith("FAILED") -> Status.FAILED
            t.startsWith("UNCONFIRMED") -> Status.UNCONFIRMED
            t.startsWith("AMBIGUOUS") -> Status.AMBIGUOUS
            t.startsWith("NEEDS CONFIRMATION") -> Status.NEEDS_CONFIRMATION
            t.startsWith("BLOCKED") -> Status.BLOCKED
            else -> Status.OK
        }
    }

    /** The screen showed no sign the action did anything. */
    fun noEffect(note: String?): Boolean = note != null && (note.contains(NOT_CONFIRMED) || note.contains(NO_CHANGE, ignoreCase = true))

    /** Clean result: nothing failed, nothing unconfirmed, and the screen showed an effect. */
    fun clean(note: String?): Boolean = of(note).let { it == Status.OK || it == Status.VERIFIED } && !noEffect(note)

    /** The result that must stop the model from saying "done". */
    fun bad(note: String?): Boolean = of(note).let { it == Status.FAILED || it == Status.UNCONFIRMED || it == Status.NEEDS_CONFIRMATION || it == Status.BLOCKED }
}
