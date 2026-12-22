package com.tarx.app.executor

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay

/** "Clear all recent apps": opens recents and presses the launcher's own clear-all button. */
object RecentsCleaner {
    private val LABEL = Regex("(?i)^(close all|clear all|clear|remove all)$")
    private val ID = Regex("(?i)(clear_all|clearall|btn_clear|clear_button)")
    private val RECENTS_OWNER = Regex("(?i)(launcher|quickstep|systemui|recents|home)")

    suspend fun run(svc: AccessibilityService): Boolean {
        svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
        delay(800)
        repeat(4) {
            // Only the launcher's / system windows are searched, so a "Clear" button inside an app is never pressed.
            val roots = runCatching { svc.windows }.getOrDefault(emptyList()).mapNotNull { it.root }
                .filter { RECENTS_OWNER.containsMatchIn(it.packageName?.toString().orEmpty()) }
            val hit = roots.firstNotNullOfOrNull { find(it) }
            if (hit != null && click(hit)) { delay(700); return true }
            delay(300)
        }
        return false   // recents stays open, so the cards can be swiped away one by one
    }

    private fun find(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val words = listOfNotNull(n.text?.toString(), n.contentDescription?.toString())
        if (words.any { LABEL.matches(it.trim()) } || ID.containsMatchIn(n.viewIdResourceName.orEmpty())) return n
        for (i in 0 until n.childCount) n.getChild(i)?.let { c -> find(c)?.let { return it } }
        return null
    }

    private fun click(n: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = n
        while (cur != null) {
            if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            cur = cur.parent
        }
        return false
    }
}
