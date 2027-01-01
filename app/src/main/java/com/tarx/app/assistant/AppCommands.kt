package com.tarx.app.assistant

/** Everyday commands for whatever app is in front: search, type, tabs. Pure Kotlin, no AI. */
object AppCommands {
    data class Cmd(val op: String, val text: String = "", val submit: Boolean = false)

    private val newTab = Regex("(?:open )?(?:a |the )?new tab(?: kholo| khol do)?|naya tab(?: kholo| khol do)?")
    private val private_ = Regex("(?:open )?(?:a |the )?(?:new )?(?:incognito|private) tab")
    private val closeTab = Regex("close (?:this |the |current )?tab|(?:yeh |ye )?tab band (?:karo|kar do)")
    private val closeAll = Regex("close (?:all|every)(?: of)?(?: the| my)? tabs?|(?:saare|sare|sab) tabs? band (?:karo|kar do)")
    private val reload = Regex("(?:refresh|reload)(?: the| this)? (?:page|tab)")
    private val search = Regex("(?:please )?search(?: for| up)? (.+)")
    private val searchHi = Regex("(.+?) search (?:karo|kro|kar do|kr do)")
    private const val PLACES = "youtube|yt|youtube music|yt music|spotify|amazon|flipkart|play ?store|wikipedia|maps|google maps|google|chrome|brave|" +
        "browser|internet|web|instagram|reddit|twitter|x|linkedin|ebay|myntra|meesho|netflix|github|pinterest|bing|duckduckgo|whatsapp|telegram"
    /** A named place, a file or a follow-up step belongs to another path. */
    private val elsewhere = Regex("(?:.+ (?:on|in|using|at) (?:the |my )?(?:$PLACES)(?: app)?)|(?:on|in) .+|(?:$PLACES) (?:for .+)|" +
        "(?:my )?(?:files?|contacts?|photos?|messages?|downloads?)(?: .+)?|it|this|that|.+ (?:and|then) (?:open|play|send|share|download|save|tap|click|message)\\b.*")

    fun parse(said: String): Cmd? {
        val c = said.trim().lowercase().trimEnd('.', '!', '?', ',').removePrefix("please ").removeSuffix(" please")
        if (private_.matches(c)) return Cmd("private_tab")
        if (newTab.matches(c)) return Cmd("new_tab")
        if (closeAll.matches(c)) return Cmd("close_all_tabs")
        if (closeTab.matches(c)) return Cmd("close_tab")
        if (reload.matches(c)) return Cmd("reload")
        val q = (search.matchEntire(c) ?: searchHi.matchEntire(c))?.groupValues?.get(1)
            ?.removeSuffix(" here")?.removeSuffix(" in this app")?.trim()
        if (q != null) return if (q.isEmpty() || elsewhere.matches(q)) null else Cmd("search", q, true)
        return TypeCommand.parse(said)?.let { Cmd("type", it.text, it.submit) }
    }
}
