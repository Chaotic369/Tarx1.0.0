package com.tarx.app.assistant

/** A link the user taught: saying [name] opens [url]. "{q}" in the url takes the words said after the name. */
data class TaughtLink(val name: String, val url: String, val pkg: String = "")

/** Where one spoken phrase goes. */
data class HotLink(val url: String, val pkg: String, val label: String)

/** Spoken phrase -> deep link. Pure Kotlin. Whole-phrase matches only, and never anything that sends or pays. */
object HotLinkRules {
    private fun key(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ").trim()
    private fun enc(s: String) = java.net.URLEncoder.encode(s.trim(), "UTF-8")

    private val YOUTUBE = listOf("app.morphe.android.youtube", "com.google.android.youtube")
    private val WHATSAPP = listOf("com.whatsapp", "com.whatsapp.w4b")
    private val TELEGRAM = listOf("org.telegram.messenger", "org.telegram.messenger.web")

    private class Fixed(val say: String, val url: String, val apps: List<String>)

    private val fixed = listOf(
        Fixed("youtube subscriptions", "https://www.youtube.com/feed/subscriptions", YOUTUBE),
        Fixed("youtube history", "https://www.youtube.com/feed/history", YOUTUBE),
        Fixed("youtube shorts", "https://www.youtube.com/shorts", YOUTUBE),
        Fixed("youtube library", "https://www.youtube.com/feed/library", YOUTUBE),
        Fixed("instagram reels", "https://www.instagram.com/reels/", listOf("com.instagram.android")),
        Fixed("instagram messages", "https://www.instagram.com/direct/inbox/", listOf("com.instagram.android")),
        Fixed("instagram inbox", "https://www.instagram.com/direct/inbox/", listOf("com.instagram.android")),
        Fixed("new tweet", "https://x.com/compose/post", listOf("com.twitter.android")),
        Fixed("compose email", "mailto:", listOf("com.google.android.gm")),
        Fixed("new email", "mailto:", listOf("com.google.android.gm")),
    )

    private val waChat = listOf(
        Regex("^(?:open )?(?:the )?(?:whatsapp )?chat (?:with|of) (.+?)(?: (?:on|in) whatsapp)?$"),
        Regex("^open (.+?)(?: s)? (?:whatsapp )?chat(?: (?:on|in) whatsapp)?$"),
        Regex("^(.+?) (?:ka|ki|ke) (?:whatsapp )?chat (?:kholo|khol do|open karo)$"),
    )
    private val tgChat = listOf(
        Regex("^(?:open )?(?:the )?telegram chat (?:with|of) (.+)$"),
        Regex("^open (.+?)(?: s)? telegram chat$"),
    )

    /**
     * [said] is the whole command. [digits] gives the international number of one person, or null when the name is
     * unknown or shared. [has] says whether a package is installed.
     */
    fun resolve(said: String, taught: List<TaughtLink>, digits: (name: String, telegram: Boolean) -> String?, has: (String) -> Boolean): HotLink? {
        val c = key(said)
        if (c.isEmpty()) return null
        for (t in taught) {
            val k = key(t.name)
            if (k.isEmpty()) continue
            if ("{q}" !in t.url) {
                if (c == k || c == "open $k") return HotLink(t.url, t.pkg, t.name)
            } else {
                val e = Regex.escape(k)
                val q = Regex("^(?:search|find|play) (?:for )?(.+?) (?:on|in) $e$").find(c)?.groupValues?.get(1)
                    ?: Regex("^(?:(?:search|open) )?$e (.+)$").find(c)?.groupValues?.get(1)
                if (q != null) return HotLink(t.url.replace("{q}", enc(q)), t.pkg, "${t.name} $q")
            }
        }
        val bare = c.removePrefix("open ")
        fixed.firstOrNull { it.say == bare }?.let { f -> f.apps.firstOrNull(has)?.let { return HotLink(f.url, it, f.say) } }
        for (rx in tgChat) rx.find(c)?.let { m ->
            val who = m.groupValues[1]
            val app = TELEGRAM.firstOrNull(has) ?: return null
            return digits(who, true)?.let { HotLink("tg://resolve?phone=$it", app, "$who on Telegram") }
        }
        for (rx in waChat) rx.find(c)?.let { m ->
            val who = m.groupValues[1]
            val app = WHATSAPP.firstOrNull(has) ?: return null
            return digits(who, false)?.let { HotLink("https://wa.me/$it", app, "$who on WhatsApp") }
        }
        return null
    }

    private val SAVE_A = Regex("^(?:save|remember|teach|add) (?:the |this )?(?:deep ?link|link) (\\S+) (?:as|for) (.+)$", RegexOption.IGNORE_CASE)
    private val SAVE_B = Regex("^(?:teach|save link|add link) (.+?)\\s*=\\s*(\\S+)$", RegexOption.IGNORE_CASE)
    private val SAVE_C = Regex("^when i say (.+?),? open ((?:[a-z][a-z0-9+.-]*://|www\\.|mailto:|tel:|spotify:)\\S*)$", RegexOption.IGNORE_CASE)
    private val FORGET = Regex("^(?:forget|delete|remove) (?:the )?(?:deep ?link|link) (.+)$", RegexOption.IGNORE_CASE)

    /** (name, url) when [raw] is a lesson, else null. */
    fun lesson(raw: String): Pair<String, String>? {
        val t = raw.trim()
        SAVE_A.find(t)?.let { return it.groupValues[2].trim() to it.groupValues[1] }
        SAVE_B.find(t)?.let { return it.groupValues[1].trim() to it.groupValues[2] }
        SAVE_C.find(t)?.let { return it.groupValues[1].trim() to it.groupValues[2] }
        return null
    }

    fun forgetName(raw: String): String? = FORGET.find(raw.trim())?.groupValues?.get(1)?.trim()

    /** A link that may be saved, with https added to a bare address. Null for scripts, files, raw intents and payments. */
    fun clean(url: String): String? {
        var u = url.trim()
        if (u.isEmpty() || u.any { it.isWhitespace() }) return null
        if (!Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(u)) { if ('.' !in u) return null; u = "https://$u" }
        val scheme = u.substringBefore(':').lowercase()
        return u.takeIf { scheme !in setOf("javascript", "file", "data", "content", "intent", "android-app", "upi") }
    }
}
