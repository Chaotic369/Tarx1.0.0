package com.tarx.app.browser

/** The links of the latest search, so "open the first link" works at once. Plain Kotlin, no Android. */
object LastSearch {
    private const val FRESH = 10 * 60_000L
    @Volatile private var query = ""
    @Volatile private var links: List<String> = emptyList()
    @Volatile private var at = 0L

    fun set(q: String, urls: List<String>, now: Long = System.currentTimeMillis()) {
        query = q; links = urls.filter { it.startsWith("http") }.distinct(); at = now
    }

    fun clear() { query = ""; links = emptyList(); at = 0L }

    private val LEAD = Regex("^(?:(?:hey|ok|okay|tarx|tars|please|can you|could you|now) )+")
    private val TAIL = Regex("(?: (?:please|now|for me))+$")
    private const val NTH = "first|1st|top|second|2nd|third|3rd|fourth|4th|fifth|5th|last|pehla|pehli|doosra|dusra|doosri|teesra|tisra"
    private const val THING = "link|result|one|website|site|page|article|video"
    private const val WHERE = "(?: (?:in|on) (?:the |your |tarx )?(?:browser|full ?screen))"
    private val NUMBERED = Regex("(?:open|show)(?: me)?(?: the)? ($NTH) (?:$THING)$WHERE?|($NTH) (?:$THING) (?:kholo|khol do|open karo)")
    private val PLAIN = Regex("(?:open|show)(?: me)?(?: the| that| this)? (?:link|result)$WHERE?" +
        "|open(?: it| this| that| the (?:$THING))?$WHERE|(?:isko |ise )?browser (?:me|mein) (?:kholo|khol do|open karo)")

    /** Which result the words ask for (0 = first, -1 = last); null when they ask for something else. */
    fun pick(said: String): Int? {
        val t = said.lowercase().replace(Regex("[.,!?\u0964]"), " ").replace(Regex("\\s+"), " ").trim().replace(LEAD, "").replace(TAIL, "")
        NUMBERED.matchEntire(t)?.let { m ->
            return when (m.groupValues[1].ifEmpty { m.groupValues[2] }) {
                "second", "2nd", "doosra", "dusra", "doosri" -> 1
                "third", "3rd", "teesra", "tisra" -> 2
                "fourth", "4th" -> 3
                "fifth", "5th" -> 4
                "last" -> -1
                else -> 0
            }
        }
        return if (PLAIN.matches(t)) 0 else null
    }

    /** The address to open for result [index]; the search itself when it had no links; null when nothing was searched lately. */
    fun address(index: Int, now: Long = System.currentTimeMillis()): String? {
        if (query.isEmpty() || now - at > FRESH) return null
        if (links.isEmpty()) return "https://www.google.com/search?q=" + java.net.URLEncoder.encode(query, "UTF-8")
        return if (index < 0) links.last() else links.getOrNull(index)
    }
}
