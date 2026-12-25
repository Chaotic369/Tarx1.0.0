package com.tarx.app.executor

import android.view.accessibility.AccessibilityNodeInfo

/** Asks the front app for one element by name: much quicker than reading the whole tree, and always its current place. */
object LiveTap {
    fun click(svc: TarxAccessibilityService, name: String): Boolean = runCatching {
        one(svc, name)?.let { RealNode(it, svc).click() } ?: false
    }.getOrDefault(false)

    /** Exactly one thing on screen has this name right now. Asks the app, so a stale cache does not matter. */
    fun has(svc: TarxAccessibilityService, name: String): Boolean = runCatching { one(svc, name) != null }.getOrDefault(false)

    private fun one(svc: TarxAccessibilityService, name: String): AccessibilityNodeInfo? {
        val root = svc.rootInActiveWindow ?: return null
        if (root.packageName?.toString() == svc.packageName) return null
        val want = LabelMatch.key(name)
        val hits = root.findAccessibilityNodeInfosByText(name).orEmpty().filter { n: AccessibilityNodeInfo ->
            n.isVisibleToUser && n.isEnabled &&
                (LabelMatch.key(n.text?.toString().orEmpty()) == want || LabelMatch.key(n.contentDescription?.toString().orEmpty()) == want)
        }
        // an icon and its caption inside one button are one target; two different buttons of the same name: do not guess
        return hits.distinctBy { clickable(it) ?: it }.singleOrNull()
    }

    private fun clickable(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var c: AccessibilityNodeInfo? = n
        var depth = 0
        while (c != null && !c.isClickable && depth++ < 8) c = c.parent
        return c?.takeIf { it.isClickable }
    }
}
