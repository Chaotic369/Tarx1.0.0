package com.tarx.app.executor

/** Browser safety: no pull-to-refresh by accident, and no carrying on after typed code is lost. */
internal object BrowserGuard {
    fun isBrowser(pkg: String?): Boolean {
        val p = pkg?.lowercase() ?: return false
        return listOf("chrome", "browser", "firefox", "brave", "emmx", "edge", "opera").any { it in p }
    }

    /** The page is at the top when its largest scrollable area cannot scroll up (unknown when none is exposed, so the swipe still runs). */
    fun atTop(root: UiNode?): Boolean {
        val page = root?.walk()?.filter { it.visible && it.scrollable }?.maxByOrNull { it.bounds.area }
        return page != null && !page.canScrollUp
    }

    private class Typed(val pkg: String, val url: String?, val probes: List<String>, val at: Long)
    @Volatile private var typed: Typed? = null
    private const val KEEP_MS = 120_000L

    private fun squash(s: String) = s.filterNot { it.isWhitespace() }.lowercase()
    private fun url(root: UiNode) = root.walk().firstOrNull { Guards.AddressBar.matches(it) && !it.focused }?.text?.toString()

    /** Call after a text entry was verified. Only code-like text typed into a web page is watched. */
    fun remember(pkg: String?, root: UiNode?, value: String, now: Long = System.currentTimeMillis()) {
        typed = null
        val code = '\n' in value || '{' in value || ('<' in value && '>' in value)
        if (!code || !isBrowser(pkg) || root == null) return
        // Several short pieces: an editor may only expose the lines that are on screen.
        val whole = squash(value)
        if (whole.length < 12) return
        val probes = whole.chunked(16).filter { it.length >= 12 }
        typed = Typed(pkg!!, url(root), probes, now)
    }

    /**
     * Why the next step must not run, or null. Lost means: same browser and address, none of the typed
     * text anywhere, and an empty editor. A new address is normal navigation (for example after Commit).
     */
    fun lost(pkg: String?, root: UiNode?, now: Long = System.currentTimeMillis()): String? {
        val t = typed ?: return null
        if (now - t.at > KEEP_MS) { typed = null; return null }
        if (root == null || pkg != t.pkg) return null
        val cur = url(root)
        if (cur != null && t.url != null && cur != t.url) { typed = null; return null }
        val nodes = root.walk().toList()
        val seen = squash(nodes.joinToString("") { (it.text ?: it.contentDesc)?.toString().orEmpty() })
        if (t.probes.any { it in seen }) return null
        val emptied = nodes.any {
            it.editable && !it.password && it.visible && !Guards.AddressBar.matches(it) &&
                (it.showingHint || it.text.isNullOrBlank())
        }
        if (!emptied) return null
        typed = null
        return "STOPPED: the code typed earlier is gone and the editor is empty, so the page seems to have reloaded. " +
            "Do not run the remaining steps. Tell the user, and type the code again only if they ask."
    }
}
