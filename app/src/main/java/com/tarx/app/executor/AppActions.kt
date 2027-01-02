package com.tarx.app.executor

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay

/** Runs [com.tarx.app.assistant.AppCommands] on the app in front, straight through accessibility. */
object AppActions {
    private val BROWSERS = setOf("com.android.chrome", "com.chrome.beta", "com.brave.browser", "com.microsoft.emmx", "org.mozilla.firefox",
        "com.sec.android.app.sbrowser", "com.opera.browser", "com.vivaldi.browser", "com.duckduckgo.mobile.android", "com.kiwibrowser.browser")
    /** Apps whose own search page opens directly from a link: faster and surer than tapping. */
    private val LINKS = mapOf(
        "com.google.android.youtube" to "https://www.youtube.com/results?search_query=",
        "com.android.vending" to "https://play.google.com/store/search?q=",
        "in.amazon.mShop.android.shopping" to "https://www.amazon.in/s?k=",
        "com.flipkart.android" to "https://www.flipkart.com/search?q=",
        "com.spotify.music" to "https://open.spotify.com/search/",
        "com.google.android.apps.maps" to "https://www.google.com/maps/search/?api=1&query=")

    fun isBrowser(pkg: String) = pkg in BROWSERS

    private fun walk(n: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo>, depth: Int = 0) {
        if (n == null || depth > 40 || out.size > 1500) return
        if (n.isVisibleToUser) out.add(n)
        for (i in 0 until n.childCount) walk(n.getChild(i), out, depth + 1)
    }
    private fun nodes(svc: AccessibilityService) = ArrayList<AccessibilityNodeInfo>().also { walk(svc.rootInActiveWindow, it) }
    private fun id(n: AccessibilityNodeInfo) = n.viewIdResourceName?.substringAfter('/').orEmpty()
    private fun hint(n: AccessibilityNodeInfo) = if (Build.VERSION.SDK_INT >= 26) n.hintText?.toString().orEmpty() else ""
    private fun searchBox(n: AccessibilityNodeInfo) = SearchField.matches(listOf(id(n), n.contentDescription?.toString().orEmpty(), n.className?.toString().orEmpty(), hint(n)))
    private fun searchButton(n: AccessibilityNodeInfo) = SearchField.matches(listOf(id(n), n.contentDescription?.toString().orEmpty(), n.text?.toString().orEmpty()))

    private fun click(n: AccessibilityNodeInfo): Boolean {
        var at: AccessibilityNodeInfo? = n
        repeat(4) {
            val x = at ?: return false
            if (x.isClickable) return x.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            at = x.parent
        }
        return false
    }

    private fun write(n: AccessibilityNodeInfo, text: String): Boolean {
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val b = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)
    }

    /** Types into the search box of the app in front and presses search. Never writes into a message box. */
    suspend fun search(svc: TarxAccessibilityService, pkg: String, text: String): Boolean {
        LINKS[pkg]?.let { base ->
            val opened = runCatching {
                svc.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(base + Uri.encode(text))).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
            if (opened) return true
        }
        // A browser searches in itself: no hunting for a box on whatever page is showing.
        if (BrowserGuard.isBrowser(pkg)) {
            val base = if ("brave" in pkg) "https://search.brave.com/search?q=" else "https://www.google.com/search?q="
            val opened = runCatching {
                svc.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(base + Uri.encode(text))).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
            if (opened) return true
        }
        val tried = HashSet<String>()
        var opened = false
        repeat(3) {
            val all = nodes(svc)
            val boxes = all.filter { it.isEditable && !it.isPassword }
            val box = boxes.firstOrNull { it.isFocused && searchBox(it) }
                ?: boxes.firstOrNull { searchBox(it) && !id(it).contains("url") }
                ?: boxes.firstOrNull { searchBox(it) }
                ?: if (opened) boxes.firstOrNull { it.isFocused } else null
            if (box != null) {
                if (!write(box, text)) return false
                delay(120)
                if (Build.VERSION.SDK_INT >= 30 && box.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) return true
                return svc.driver().submit()
            }
            val button = all.firstOrNull { n ->
                !n.isEditable && searchButton(n) && Rect().also { r -> n.getBoundsInScreen(r) }.toShortString() !in tried
            } ?: return false
            tried.add(Rect().also { button.getBoundsInScreen(it) }.toShortString())
            if (click(button)) opened = true
            delay(450)
        }
        return false
    }

    /** Types into the focused box; otherwise the search box, or the only box there is. */
    suspend fun type(svc: TarxAccessibilityService, text: String, submit: Boolean): Boolean {
        val boxes = nodes(svc).filter { it.isEditable && !it.isPassword }
        val box = boxes.firstOrNull { it.isFocused } ?: boxes.firstOrNull { searchBox(it) } ?: boxes.singleOrNull() ?: return false
        if (!write(box, text)) return false
        if (!submit) return true
        delay(120)
        return svc.driver().submit()   // in chats this uses the Send button rules
    }

    private fun find(svc: AccessibilityService, label: Regex) = nodes(svc).firstOrNull { n ->
        listOfNotNull(n.text, n.contentDescription).any { label.matches(it.toString().trim()) }
    }
    private suspend fun press(svc: AccessibilityService, label: Regex, wait: Long = 400): Boolean {
        val ok = find(svc, label)?.let { click(it) } == true
        if (ok) delay(wait)
        return ok
    }

    private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)
    private val MENU = rx("more options|main menu|menu|customi[sz]e and control.*|browser menu")
    private val SWITCHER = rx("(?!new ).*\\b(?:switch or close tabs|open tabs?|tabs? open|tab switcher|tabs)\\b.*|\\d+ tabs?")

    private suspend fun fromMenu(svc: AccessibilityService, item: Regex): Boolean {
        if (press(svc, item)) return true
        if (!press(svc, MENU)) return false
        if (press(svc, item)) return true
        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)   // close the menu we opened
        delay(200)
        return false
    }
    private suspend fun switcher(svc: AccessibilityService) =
        nodes(svc).firstOrNull { id(it).contains("tab_switcher") }?.let { click(it) }?.also { delay(450) } == true || press(svc, SWITCHER, 450)

    suspend fun tab(svc: TarxAccessibilityService, op: String): Boolean = when (op) {
        "new_tab" -> rx("(?:open )?new tab").let { fromMenu(svc, it) || (switcher(svc) && press(svc, it)) }
        "private_tab" -> rx("new (?:incognito|private|inprivate|secret) tab").let { fromMenu(svc, it) || (switcher(svc) && fromMenu(svc, it)) }
        "reload" -> fromMenu(svc, rx("refresh|reload(?: page)?"))
        "close_all_tabs" -> rx("close all(?: tabs)?").let { item ->
            val done = fromMenu(svc, item) || (switcher(svc) && fromMenu(svc, item))
            if (done) press(svc, item)   // the confirm button, when the browser asks
            done
        }
        "close_tab" -> fromMenu(svc, rx("close (?:current |this )?tab")) || (switcher(svc) && closeShown(svc))
        else -> false
    }

    /** In the tab list: close the selected tab, or the only one. Never guesses between several. */
    private suspend fun closeShown(svc: AccessibilityService): Boolean {
        val close = rx("close\\b(?!.*\\ball\\b).*")
        fun isClose(n: AccessibilityNodeInfo) = close.matches(n.contentDescription?.toString().orEmpty())
        val all = nodes(svc)
        val inSelected = all.filter { it.isSelected }.firstNotNullOfOrNull { s -> ArrayList<AccessibilityNodeInfo>().also { walk(s, it) }.firstOrNull(::isClose) }
        val target = inSelected ?: all.filter(::isClose).singleOrNull() ?: return false
        return click(target).also { delay(300) }
    }
}
