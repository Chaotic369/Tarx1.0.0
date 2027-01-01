package com.tarx.app.browser

/** The spoken browser phrases as plain rules: no Android, nothing runs here. */
object BrowserPhrases {
    data class Hit(val action: String, val target: String = "", val text: String = "", val pane: String = "") {
        /** Can run while the browser is closed. */
        val worksClosed get() = action in setOf("open", "dual", "show_player")
    }

    /** While Gemini Live is on these stay where they were: the phone's own scroll and back, and answers the AI speaks. */
    private val NOT_LIVE = setOf("scroll_up", "scroll_down", "back", "read_page", "read_reply", "which_account")
    private val TYPED = setOf("type", "type_send")
    private val SECOND_STEP = Regex("(?i)\\b(?:and|then) (?:go|scroll|click|tap|download|save|open|type|share|copy|close|reload|zoom|find|send)\\b")
    private val LEAD = Regex("(?i)^(?:(?:hey|ok|okay|tarx|tars|tarz|please|can you|could you)[ ,]+)+")

    /** The command to run straight from a Gemini Live transcript, or null to leave the sentence alone. */
    fun live(heard: String): Hit? {
        val said = heard.trim().replace(LEAD, "")
        val hit = parse(said) ?: return null
        if (hit.action in NOT_LIVE) return null
        // two steps in one sentence are the AI's to order
        if (hit.action !in TYPED && SECOND_STEP.containsMatchIn(said)) return null
        return hit
    }

    /** How long the words must stop growing before it runs. */
    fun settleMs(hit: Hit): Long = when (hit.action) {
        "send", "type_send" -> 900L
        "click", "type", "act", "scroll_to", "find", "switch_account", "open" -> 450L
        else -> 250L
    }

    private fun search(q: String) = "https://www.google.com/search?q=" + java.net.URLEncoder.encode(q, "UTF-8")

    fun parse(phrase: String): Hit? {
        var t = phrase.trim().trimEnd('.', '!', '?')
        var pane = ""
        Regex("(?i)\\s+(?:in|on) (gemini|claude|chatgpt|chat gpt)$").find(t)?.let { pane = it.groupValues[1]; t = t.substring(0, it.range.first) }
        fun match(r: String) = Regex(r, RegexOption.IGNORE_CASE).matchEntire(t)?.groupValues
        fun go(action: String, target: String = "", text: String = "") = Hit(action, target, text, pane)
        match("open (?:both(?: in half)?|gemini and claude(?: in half)?)")?.let { return go("dual") }
        match("(?:split (?!(?:the )?screen\\b)(.+)|open (.+) in half)")?.let { return go("open", it[1].ifEmpty { it[2] }) }
        match("open (?:the )?(browser|chrome|claude|chatgpt|gemini)(?: browser)?")?.let { return go("open", if (it[1].lowercase() in setOf("browser", "chrome")) "" else it[1]) }
        match("(?:search|google)(?: for)? (.+?) (?:in|on) (?:the )?(?:browser|chrome)")?.let { return go("open", search(it[1])) }
        match("(?:open|show)(?: me)?(?: the| my)? (?:player|video)")?.let { return go("show_player") }
        // the hold-menu actions, straight from speech
        val picture = "((?:(?:first|second|third|fourth|\\d+(?:st|nd|rd|th)?) )?(?:image|photo|picture))"
        match("(download|save|share|copy|search) (?:the |this |that )?$picture")?.let {
            val verb = when (it[1].lowercase()) { "share" -> "share_image"; "copy" -> "copy_image"; "search" -> "search_image"; else -> "save_image" }
            return go("act", it[2], verb)
        }
        match("(translate|bookmark|share) (?:this|the) page")?.let { return go("act", "page", it[1].lowercase()) }
        match("(download|share|copy|bookmark|translate) (?:the )?link (?:of |for |to )?(.+)")?.let {
            return go("act", it[2], it[1].lowercase().let { v -> if (v == "copy") "copy_link" else v })
        }
        match("open (.+) in (?:the )?background")?.let { return go("act", it[1], "background_tab") }
        match("(show|hide) numbers")?.let { return go("${it[1].lowercase()}_numbers") }
        match("(?:hide|close) (?:the )?browser")?.let { return go("hide") }
        match("(?:exit|close|leave) full ?screen")?.let { return go("exit_full") }
        match("(?:make (?:it|the browser) |browser )?full ?screen(?: the browser)?")?.let { return go("full") }
        match("give (?:the )?browser (\\d+) ?(?:%|percent)")?.let { return go("split", text = it[1]) }
        match("(?:switch|next) account")?.let { return go("next_account") }
        match("go forward")?.let { return go("forward") }
        match("stop loading")?.let { return go("stop_loading") }
        match("swap (?:the )?(?:panes|screens)")?.let { return go("swap") }
        match("(?:start (?:a )?)?new chat")?.let { return go("new_chat") }
        match("zoom (in|out|reset)")?.let { return go("zoom_" + it[1].lowercase()) }
        match("fix (?:the )?log ?in")?.let { return go("fix_login") }
        match("copy (?:the )?(?:link|url|address)")?.let { return go("copy_url") }
        match("share (?:this )?(?:page|link)")?.let { return go("share_url") }
        match("open (?:this )?(?:page )?(?:in (?:chrome|my browser)|outside)")?.let { return go("open_external") }
        match("read (?:this |the )?page")?.let { return go("read_page") }
        match("copy (?:the )?(?:last )?reply")?.let { return go("copy_reply") }
        match("stop (?:generating|the reply)")?.let { return go("stop_reply") }
        match("send(?: it| (?:the )?message)?|press enter")?.let { return go("send") }
        match("(?:scroll|go) to (?:the )?(top|bottom)")?.let { return go(it[1].lowercase()) }
        match("scroll to (.+)")?.let { return go("scroll_to", it[1]) }
        match("add (?:a )?(?:new )?account")?.let { return go("add_account") }
        match("which account(?: am i on)?")?.let { return go("which_account") }
        match("switch account to (.+)|switch to (.+?) account")?.let { return go("switch_account", it[1].ifEmpty { it[2] }) }
        match("(?:account|browser) (?:menu|settings)")?.let { return go("account_menu") }
        match("(?:open (?:a )?)?new tab")?.let { return go("new_tab") }
        match("close (?:this )?tab")?.let { return go("close_tab") }
        match("(?:show|list) (?:my )?tabs")?.let { return go("tabs") }
        match("(?:switch to |go to )?tab (\\d+)")?.let { return go("switch_tab", text = it[1]) }
        match("bookmark (?:this|the)(?: page)?")?.let { return go("bookmark") }
        match("(?:show|open) (?:my )?(bookmarks|history)")?.let { return go(it[1].lowercase()) }
        match("(?:find )?next match")?.let { return go("find_next") }
        match("scroll (up|down)")?.let { return go("scroll_" + it[1].lowercase()) }
        match("go back")?.let { return go("back") }
        match("reload|refresh")?.let { return go("reload") }
        match("read (?:the )?(?:last )?reply")?.let { return go("read_reply") }
        match("copy code(?: block)? ?(\\d*)")?.let { return go("copy_code", text = it[1]) }
        match("find (.+?) on (?:the )?page")?.let { return go("find", text = it[1]) }
        match("(?:click|tap) (.+)")?.let { return go("click", it[1]) }
        match("type (.+) and send")?.let { return go("type_send", text = it[1]) }
        match("type (.+)")?.let { return go("type", text = it[1]) }
        return null
    }
}
