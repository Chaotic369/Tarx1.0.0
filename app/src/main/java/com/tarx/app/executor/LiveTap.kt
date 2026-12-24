package com.tarx.app.executor

import android.view.accessibility.AccessibilityNodeInfo

/** Asks the front app for one element by name: much quicker than reading the whole tree, and always its current place. */
object LiveTap {
    fun click(svc: TarxAccessibilityService, name: String): Boolean = runCatching {
        val root = svc.rootInActiveWindow ?: return false
        if (root.packageName?.toString() == svc.packageName) return false
        val want = LabelMatch.key(name)
        val hits = root.findAccessibilityNodeInfosByText(name).orEmpty().filter { n: AccessibilityNodeInfo ->
            n.isVisibleToUser && n.isEnabled &&
                (LabelMatch.key(n.text?.toString().orEmpty()) == want || LabelMatch.key(n.contentDescription?.toString().orEmpty()) == want)
        }
        hits.size == 1 && RealNode(hits[0], svc).click()   // two of the same name: do not guess
    }.getOrDefault(false)
}
