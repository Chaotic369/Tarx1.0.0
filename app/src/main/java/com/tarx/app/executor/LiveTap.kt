package com.tarx.app.executor

import android.view.accessibility.AccessibilityNodeInfo

/** Asks the front app for one element by name: much quicker than reading the whole tree, and always its current place. */
object LiveTap {
    fun click(svc: TarxAccessibilityService, name: String): Boolean = runCatching {
        one(svc, name)?.let { RealNode(it, svc).click() } ?: false
    }.getOrDefault(false)

    fun longClick(svc: TarxAccessibilityService, name: String): Boolean = runCatching {
        one(svc, name)?.let { RealNode(it, svc).longClick() } ?: false
    }.getOrDefault(false)

    /** Returns the single live clickable/matching UiNode for [name], or null if missing/ambiguous. */
    fun findNode(svc: TarxAccessibilityService, name: String): UiNode? = runCatching {
        one(svc, name)?.let { RealNode(it, svc) }
    }.getOrNull()

    /** Exactly one thing on screen has this name right now. Asks the app, so a stale cache does not matter. */
    fun has(svc: TarxAccessibilityService, name: String): Boolean = runCatching { one(svc, name) != null }.getOrDefault(false)

    /** Two or more different things on screen have this name: nothing may guess between them. */
    fun ambiguous(svc: TarxAccessibilityService, name: String): Boolean = runCatching { matches(svc, name).size > 1 }.getOrDefault(false)

    private fun one(svc: TarxAccessibilityService, name: String): AccessibilityNodeInfo? = matches(svc, name).singleOrNull()

    private fun matches(svc: TarxAccessibilityService, name: String): List<AccessibilityNodeInfo> {
        val root = svc.rootInActiveWindow ?: return emptyList()
        if (root.packageName?.toString() == svc.packageName) return emptyList()
        val want = LabelMatch.key(name)
        val hits = root.findAccessibilityNodeInfosByText(name).orEmpty().filter { n: AccessibilityNodeInfo ->
            n.isVisibleToUser && n.isEnabled &&
                (LabelMatch.key(n.text?.toString().orEmpty()) == want || LabelMatch.key(n.contentDescription?.toString().orEmpty()) == want)
        }
        // an icon and its caption inside one button are one target; two different buttons of the same name: do not guess
        // a heading with the same words as a button is not a second button
        val pressable = hits.filter { clickable(it) != null }.ifEmpty { hits }
        return pressable.distinctBy { clickable(it) ?: it }
    }

    private fun clickable(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var c: AccessibilityNodeInfo? = n
        var depth = 0
        while (c != null && !c.isClickable && depth++ < 8) c = c.parent
        return c?.takeIf { it.isClickable }
    }
}
