package com.tarx.app.browser

import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.launch
import org.json.JSONObject

/** One command set for spoken phrases and the Gemini Live "browser" tool. Main thread only. */
object BrowserVoice {
    var space: BrowserWorkspace? = null
    var app: android.content.Context? = null
    private val sites = mapOf("gemini" to "Gemini", "claude" to "Claude", "chatgpt" to "ChatGPT", "chat gpt" to "ChatGPT")

    @Volatile private var openedLink = ""
    @Volatile private var openedAt = 0L

    /** [url] full screen in Tarx's own browser, from anywhere, without waiting for the voice model. */
    fun openFull(ctx: android.content.Context, url: String) {
        val now = android.os.SystemClock.elapsedRealtime()
        // the phone's fast path and the model's tool call may both ask
        if (url == openedLink && now - openedAt < 5_000L) return
        openedLink = url; openedAt = now
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        main.post {
            FloatingBrowser.hide()
            if (space?.isOnScreen() != true) runCatching {
                ctx.startActivity(Intent(ctx, com.tarx.app.ui.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP))
            }
            fun load(tries: Int) {
                val s = space
                if (s != null && s.isOnScreen()) s.openWeb(url) else if (tries > 0) main.postDelayed({ load(tries - 1) }, 50)
            }
            load(100)
        }
    }

    /** "open the first link" / "open in browser" after a search. False when that was not said or nothing was searched. */
    fun openResult(ctx: android.content.Context, phrase: String): Boolean {
        val index = LastSearch.pick(phrase) ?: return false
        openFull(ctx, LastSearch.address(index) ?: return false)
        return true
    }

    fun command(action: String, target: String = "", text: String = "", pane: String = "", done: (String) -> Unit) {
        if (action == "open_result") {
            val ctx = app ?: return done("error: open Tarx first")
            val number = text.filter { it.isDigit() }.toIntOrNull() ?: target.filter { it.isDigit() }.toIntOrNull() ?: 1
            val link = LastSearch.address(number - 1) ?: return done("error: nothing was searched in the last few minutes, or there is no result $number")
            openFull(ctx, link)
            return done("ok")
        }
        val s = space?.takeIf { it.isOnScreen() } ?: return done("error: open Tarx first")
        if (action !in setOf("open", "dual", "show_player") && !s.isOpen) return done("error: the browser is closed")
        // Using the page is more than reading data from it: bring the whole page up first.
        if (action in USES_PAGE && pane.isBlank() && s.peeking && s.mode == "hidden") s.openWeb()
        val p = s.paneFor(sites[pane.lowercase()] ?: pane)
        fun ok() = done("ok")
        fun dom(cmd: String, args: JSONObject = JSONObject()) =
            (p.agent()?.run(cmd, args) { done(it.ifBlank { "nothing found" }) }) ?: done("error: no page")
        when (action) {
            "open" -> {
                // never split the home screen for this: a full page, or the one the user already split
                val site = sites[target.lowercase()]
                val split = s.mode == "half" || s.mode == "dual"   // already split by the user or a code job: leave it
                if (site != null) { if (split) s.closeWeb() else s.set("full"); s.paneFor(site).show(site) }
                else if (target.isNotBlank()) s.openWeb(if (target.contains('.') && !target.contains(' ')) target else WebData.searchUrl(target))
                else if (s.peeking) s.openWeb()
                else if (!split) s.set("full")
                ok()
            }
            "show_player" -> { s.openPlayer(); ok() }
            "dual" -> { s.set("dual"); ok() }
            "hide" -> { s.closeAll(); ok() }
            "full" -> { if (s.peeking && s.mode == "hidden") s.openWeb() else if (!s.webFull) s.set("full"); ok() }
            "exit_full" -> { if (s.webFull) s.closeWeb() else s.set("hidden"); ok() }
            "split" -> { s.set("half"); text.toIntOrNull()?.let { s.split(it) }; ok() }
            "back" -> { p.back(); ok() }
            "reload" -> { p.reload(); ok() }
            "next_account" -> { s.nextAccount(); ok() }
            "switch_account" -> if (p.switchAccount(target)) ok() else done("error: no account called $target")
            "add_account" -> if (p.addAccount()) ok() else done("error: this phone supports one account")
            "which_account" -> done("Account ${p.accountName}")
            "account_menu" -> { p.openMenu(); ok() }
            "forward" -> { p.forward(); ok() }
            "stop_loading" -> { p.stopLoading(); ok() }
            "swap" -> { s.swap(); ok() }
            "new_chat" -> { p.newChat(); ok() }
            "zoom_in" -> { p.zoom(15); ok() }
            "zoom_out" -> { p.zoom(-15); ok() }
            "zoom_reset" -> { p.zoom(0); ok() }
            "fix_login" -> { p.fixLogin(); ok() }
            "copy_url" -> { copy(p.url); ok() }
            "share_url", "open_external" -> {
                val intent = if (action == "share_url") Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, p.url)
                    else Intent(Intent.ACTION_VIEW, Uri.parse(p.url))
                runCatching { s.activity.startActivity(Intent.createChooser(intent, null)) }
                ok()
            }
            "act" -> (p.agent()?.run("item", JSONObject().put("target", target)) { r ->
                val item = runCatching { JSONObject(r) }.getOrNull()
                if (item == null) done(r.ifBlank { "error: not found" })
                else done(p.act(text.lowercase(), item.optString("link"), item.optString("image"), item.optString("text")))
            }) ?: done("error: no page")
            "read_page" -> dom("page")
            "copy_reply" -> dom("lastReply")
            "stop_reply" -> dom("stop")
            "send" -> dom("send")
            "top", "bottom" -> dom("edge", JSONObject().put("up", action == "top"))
            "scroll_to" -> dom("show", JSONObject().put("target", target))
            "snapshot" -> dom("snapshot")
            "quiet" -> dom("quiet")
            "show_numbers" -> dom("numbers")
            "hide_numbers" -> dom("hideNumbers")
            "media" -> dom("media", JSONObject().put("op", text.lowercase()))
            "select" -> dom("select", JSONObject().put("target", target).put("text", text))
            "clear" -> dom("clear", JSONObject().put("target", target))
            "read_reply" -> dom("lastReply")
            "copy_code" -> dom("code", JSONObject().put("index", (text.toIntOrNull() ?: 1) - 1))
            "scroll_up", "scroll_down" -> dom("scroll", JSONObject().put("up", action == "scroll_up"))
            "find" -> { p.find(text); ok() }
            "find_next" -> { p.findNext(); ok() }
            "new_tab" -> { p.newTab(); if (target.isNotBlank()) p.go(target); ok() }
            "close_tab" -> { p.closeTab(); ok() }
            "tabs" -> { p.showTabs(); ok() }
            "switch_tab" -> if (p.switchTab(text.toIntOrNull() ?: 0)) ok() else done("error: no tab $text")
            "bookmark" -> { p.bookmark(); ok() }
            "bookmarks", "history" -> { p.showList(action); ok() }
            "click" -> dom("click", JSONObject().put("target", target))
            "type", "type_send" -> dom("type", JSONObject().put("target", target.ifBlank { "composer" }).put("text", text).put("submit", action == "type_send"))
            else -> done("error: unknown browser action")
        }
    }

    private val USES_PAGE = setOf("click", "type", "type_send", "send", "scroll_up", "scroll_down", "top", "bottom", "scroll_to", "find", "find_next", "fix_login", "show_numbers", "hide_numbers", "media", "select", "clear", "act")
    private val APP_HOSTS = Regex("(?i)(^|\\.)(music\\.youtube\\.com|spotify\\.com|wa\\.me|t\\.me|play\\.google\\.com)$")
    private val BROWSERS = listOf("chrome", "browser", "firefox", "brave", "emmx", "opera")

    /** Web pages and searches open inside Tarx, never in an outside browser. False = not a web page, open it as before. */
    fun web(ctx: android.content.Context, url: String, pkg: String?): Boolean {
        val uri = Uri.parse(url)
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return false
        if (pkg != null && BROWSERS.none { pkg.contains(it, true) }) return false
        if (pkg == null && APP_HOSTS.containsMatchIn(uri.host.orEmpty())) return false
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        if (space?.isOnScreen() != true) runCatching {
            ctx.startActivity(Intent(ctx, com.tarx.app.ui.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        }.onFailure { return false }
        // A plain search only needs its data (floating card); any other address is a site the user wants to see.
        val search = uri.host.orEmpty().contains("google.") && uri.path == "/search" && uri.getQueryParameter("tbm") == null && uri.getQueryParameter("udm") == null
        val query = if (search) uri.getQueryParameter("q").orEmpty() else ""
        if (query.isNotBlank()) {
            val song = if (com.tarx.app.assistant.DefaultsTalk.wantsSong(query)) com.tarx.app.assistant.SongPlay.query(query) else null
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
                if (song != null) com.tarx.app.assistant.SongPlay.play(ctx.applicationContext, song) else WebData.fetch(ctx.applicationContext, query)
            }
            return true
        }
        fun load(tries: Int) {
            val s = space
            if (s == null || !s.isOnScreen()) { if (tries > 0) main.postDelayed({ load(tries - 1) }, 250); return }
            s.openWeb(url)
        }
        main.post { load(24) }
        return true
    }

    /** True if the phrase was a browser command. "say" gets the result. */
    fun handle(phrase: String, say: (String) -> Unit): Boolean {
        // "keep it" / "keep it for 30 seconds" holds the fetch card
        Regex("(?:keep|hold) (?:it|this|the card)(?: open| up)?(?: for (\\d{1,3}) ?(seconds?|minutes?))?[.!]?", RegexOption.IGNORE_CASE)
            .matchEntire(phrase.trim())?.takeIf { FloatingBrowser.showing }?.let {
                val n = it.groupValues[1].toIntOrNull() ?: 60
                FloatingBrowser.hold(if (it.groupValues[2].startsWith("m", true)) n * 60 else n)
                return true
            }
        CardCommands.run(phrase)?.let { say(it.take(400)); return true }
        if (app?.let { openResult(it, phrase) } == true) { say("Done"); return true }
        val s = space?.takeIf { it.isOnScreen() } ?: return false
        var t = phrase.trim().trimEnd('.', '!', '?')
        var pane = ""
        Regex("(?i)\\s+(?:in|on) (gemini|claude|chatgpt|chat gpt)$").find(t)?.let { pane = it.groupValues[1]; t = t.substring(0, it.range.first) }
        fun match(r: String) = Regex(r, RegexOption.IGNORE_CASE).matchEntire(t)?.groupValues
        fun go(action: String, target: String = "", text: String = ""): Boolean {
            command(action, target, text, pane) { r -> if (action.startsWith("copy_") && action != "copy_url" && !r.startsWith("error")) copy(r); say(if (r == "ok") "Done" else r.take(400)) }
            return true
        }
        match("open (?:both(?: in half)?|gemini and claude(?: in half)?)")?.let { return go("dual") }
        match("(?:split (.+)|open (.+) in half)")?.let { return go("open", it[1].ifEmpty { it[2] }) }
        match("open (?:the )?(browser|chrome|claude|chatgpt|gemini)(?: browser)?")?.let { return go("open", if (it[1].lowercase() in setOf("browser", "chrome")) "" else it[1]) }
        match("(?:search|google)(?: for)? (.+?) (?:in|on) (?:the )?(?:browser|chrome)")?.let { return go("open", WebData.searchUrl(it[1])) }
        match("(?:open|show)(?: me)?(?: the| my)? (?:player|video)")?.let { if (TarxPlayer.active) return go("show_player") }
        if (!s.isOpen) return false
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
        return false
    }

    private fun copy(text: String) {
        space?.activity?.getSystemService(android.content.ClipboardManager::class.java)
            ?.setPrimaryClip(android.content.ClipData.newPlainText("code", text))
    }
}
