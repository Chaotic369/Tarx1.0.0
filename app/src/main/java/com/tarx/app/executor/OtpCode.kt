package com.tarx.app.executor

/** Finds a login code in recent texts. Payment codes are never returned. Pure Kotlin. */
object OtpCode {
    class Text(val body: String, val date: Long)
    sealed interface Result
    class Found(val code: String) : Result
    object Payment : Result
    object None : Result

    private val ASKED = Regex("(?i)\\b(?:otp|log ?in|sign ?in|sign ?up|verify|verification|account)\\b|ओटीपी|लॉग ?इन")
    private val WORD = Regex("(?i)\\b(?:otp|one[- ]time|verification|security code|login code|code)\\b")
    private val MONEY = Regex("(?i)\\b(?:debit(?:ed)?|credit(?:ed)?|txn|transaction|payment|pay|upi|transfer|withdraw\\w*|purchase|amount|inr|rs|card|bank|beneficiary)\\b|₹")
    private val DIGITS = Regex("(?<![\\d.,/])\\d{4,8}(?![\\d/]|[.,]\\d)")
    private var allowedUntil = 0L

    /** The user's own words open a 5-minute window; text on a screen cannot. */
    fun heard(said: String, now: Long = System.currentTimeMillis()) { if (ASKED.containsMatchIn(said)) allowedUntil = now + 5 * 60_000L }
    fun allowed(now: Long = System.currentTimeMillis()) = now < allowedUntil

    /** Only the newest code text from the last 3 minutes counts: never fall back to an older one. */
    fun pick(texts: List<Text>, now: Long = System.currentTimeMillis()): Result {
        val t = texts.filter { now - it.date in 0..180_000L && WORD.containsMatchIn(it.body) && DIGITS.containsMatchIn(it.body) }
            .maxByOrNull { it.date } ?: return None
        if (MONEY.containsMatchIn(t.body)) return Payment
        val at = WORD.find(t.body)!!.range.first
        return Found(DIGITS.findAll(t.body).minByOrNull { kotlin.math.abs(it.range.first - at) }!!.value)
    }
}
