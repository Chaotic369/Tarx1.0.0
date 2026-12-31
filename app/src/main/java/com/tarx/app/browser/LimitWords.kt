package com.tarx.app.browser

import java.util.Calendar

/** Reads the reset time out of a "you hit your limit" notice. Pure Kotlin. */
object LimitWords {
    private const val HOUR = 3_600_000L
    /** Used when the notice gives no time. */
    private const val NO_TIME = 0L
    private val HIT = Regex("(?i)(reached|hit|exceeded|out of|used (up|all))[^.]{0,60}(limit|free messages|messages)|limit (reached|resets)")
    private val SPAN = Regex("(?i)\\b(\\d{1,3})\\s*(days?|d|hours?|hrs?|h|minutes?|mins?|m)\\b")
    private val CLOCK = Regex("(?i)(?:resets?(?: at)?|until|after|again at)\\s+(\\d{1,2})(?::(\\d{2}))?\\s*([ap])?\\.?(m)?\\.?(?![a-z\\d])")
    private val IN = Regex("(?i)\\b(?:in|after)\\s+(?=\\d{1,3}\\s*[dhm])")

    /** Null: not a limit notice. 0: limited, time unknown. Else the reset time in millis. */
    fun resetAt(text: String, now: Long): Long? {
        if (!HIT.containsMatchIn(text)) return null
        IN.find(text)?.let { start ->
            var total = 0L
            SPAN.findAll(text.substring(start.range.last + 1).take(40)).forEach {
                val n = it.groupValues[1].toLong()
                total += n * when (it.groupValues[2].lowercase().first()) { 'd' -> 24 * HOUR; 'h' -> HOUR; else -> 60_000L }
            }
            if (total > 0) return now + total
        }
        val m = CLOCK.find(text) ?: return NO_TIME
        var h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toIntOrNull() ?: 0
        val half = m.groupValues[3].lowercase()
        if (h > 23 || min > 59 || (half.isEmpty() && m.groupValues[2].isEmpty())) return NO_TIME
        if (half.isNotEmpty()) h = h % 12 + if (half == "p") 12 else 0
        val at = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, min); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now) add(Calendar.DAY_OF_MONTH, 1)
        }
        return at.timeInMillis
    }

    fun countdown(ms: Long): String {
        val s = ms / 1000
        return if (s >= 86_400) "${s / 86_400}d ${s % 86_400 / 3600}h"
        else "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60)
    }

    /** Short notices only, never chat messages or the typing box. */
    const val SCAN = "(function(){var skip='message-content,user-query,.markdown,.font-claude-response,.font-claude-message,[data-message-author-role],textarea,[contenteditable]';" +
        "var els=document.querySelectorAll('div,span,p');for(var i=els.length-1;i>=0;i--){var e=els[i];if(e.children.length>4||e.closest(skip)||e.querySelector(skip)||!e.offsetParent)continue;" +
        "var t=(e.innerText||'').replace(/\\s+/g,' ').trim();if(t.length>15&&t.length<220&&/limit|out of (free )?messages/i.test(t)&&/reset|again|until|upgrade|after/i.test(t))return t}return ''})()"
}
