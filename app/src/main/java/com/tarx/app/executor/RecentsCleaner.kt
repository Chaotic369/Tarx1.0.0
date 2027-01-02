package com.tarx.app.executor

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay

/** Recents / Overview manager: clears all apps, closes the current app, or finds and closes a specific named app. */
object RecentsCleaner {
    private val LABEL = Regex("(?i)^(close all|clear all|clear|remove all)$")
    private val ID = Regex("(?i)(clear_all|clearall|btn_clear|clear_button)")
    private val RECENTS_OWNER = Regex("(?i)(launcher|quickstep|systemui|recents|home|trebuchet|miui\\.home|poco)")
    private val TASK_ID = Regex("(?i)(task|snapshot|recent|overview|card)")
    private val ALIASES = mapOf(
        "insta" to "instagram", "ig" to "instagram",
        "yt" to "youtube", "wa" to "whatsapp",
        "tg" to "telegram", "fb" to "facebook",
        "snap" to "snapchat", "gpay" to "google pay",
        "x" to "twitter", "mmt" to "makemytrip",
        "playstore" to "play store",
    )

    private fun recentsRoots(svc: AccessibilityService): List<AccessibilityNodeInfo> =
        runCatching { svc.windows }.getOrDefault(emptyList()).mapNotNull { it.root }
            .filter { RECENTS_OWNER.containsMatchIn(it.packageName?.toString().orEmpty()) }

    /** True when Android's Recents / Overview screen is currently visible. */
    fun isRecentsOpen(svc: AccessibilityService): Boolean {
        val roots = recentsRoots(svc)
        if (roots.isEmpty()) return false
        return roots.any { r ->
            findClearButton(r) != null || hasRecentsIndicator(r)
        }
    }

    private fun hasRecentsIndicator(n: AccessibilityNodeInfo): Boolean {
        val id = n.viewIdResourceName.orEmpty()
        val desc = n.contentDescription?.toString().orEmpty()
        if (id.contains("recents", true) || id.contains("overview", true) || id.contains("task_view", true) ||
            desc.contains("recent apps", true) || desc.contains("screenshot", true) && id.contains("action", true)
        ) return true
        for (i in 0 until n.childCount) {
            n.getChild(i)?.let { if (hasRecentsIndicator(it)) return true }
        }
        return false
    }

    /** "Clear all recent apps": opens recents (unless already open) and taps the launcher's Clear-all button. */
    suspend fun run(svc: AccessibilityService): Boolean {
        if (!isRecentsOpen(svc)) {
            svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
            delay(700)
        }
        repeat(4) {
            val hit = recentsRoots(svc).firstNotNullOfOrNull { findClearButton(it) }
            if (hit != null && click(hit)) { delay(600); return true }
            delay(280)
        }
        return false
    }

    /** Closes the currently centered/active app from Recents without toggling Recents off if already open. */
    suspend fun closeCurrent(svc: AccessibilityService, driver: ScreenDriver): Boolean {
        if (!isRecentsOpen(svc)) {
            if (!svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)) return false
            delay(750)
        }
        val (w, h) = driver.screenSize()
        // Try centered card dismiss action first, then crisp upward fling from center
        val centerCard = recentsRoots(svc).firstNotNullOfOrNull { findCenterCard(it, w, h) }
        if (centerCard != null && centerCard.performAction(AccessibilityNodeInfo.ACTION_DISMISS)) {
            delay(350); return true
        }
        val ok = driver.swipeBy(w / 2, (h * 0.56f).toInt(), w / 2, (h * 0.06f).toInt(), 180)
        if (ok) delay(350)
        return ok
    }

    /**
     * Finds [appQuery] (e.g. "Instagram", "YouTube") in Android Recents and dismisses its task card.
     * Browses the horizontal carousel if the card is off-center, tries ACTION_DISMISS, then swipes the card away.
     */
    suspend fun closeApp(svc: AccessibilityService, driver: ScreenDriver, appQuery: String): Boolean {
        val raw = appQuery.trim().lowercase()
        if (raw.isBlank()) return closeCurrent(svc, driver)
        val want = ALIASES[raw] ?: raw
        val (w, h) = driver.screenSize()

        if (!isRecentsOpen(svc)) {
            if (!svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)) return false
            delay(750)
        }

        // Scan current recents view, then browse left/right up to 5 cards to locate the target app
        for (pass in 0..5) {
            val roots = recentsRoots(svc)
            val hit = roots.firstNotNullOfOrNull { findAppNode(it, want) }
            if (hit != null) {
                val card = findTaskCardAncestor(hit, w, h) ?: hit
                // 1. Direct accessibility dismiss if launcher supports it
                if (card.performAction(AccessibilityNodeInfo.ACTION_DISMISS) ||
                    hit.performAction(AccessibilityNodeInfo.ACTION_DISMISS)
                ) {
                    delay(400)
                    if (recentsRoots(svc).none { findAppNode(it, want) != null }) return true
                }
                // 2. Upward fling from the actual card bounds (works on Pixel/Moto/Stock/OneUI/HyperOS)
                val rect = Rect()
                card.getBoundsInScreen(rect)
                val cx = rect.centerX().coerceIn((w * 0.15f).toInt(), (w * 0.85f).toInt())
                val startY = rect.centerY().coerceIn((h * 0.35f).toInt(), (h * 0.72f).toInt())
                driver.swipeBy(cx, startY, cx, (h * 0.05f).toInt(), 170)
                delay(450)
                if (recentsRoots(svc).none { findAppNode(it, want) != null }) return true

                // 3. Stronger upward fling from lower in the card
                val lowerY = (rect.bottom - (rect.height() * 0.2f).toInt()).coerceIn((h * 0.45f).toInt(), (h * 0.80f).toInt())
                driver.swipeBy(cx, lowerY, cx, (h * 0.04f).toInt(), 130)
                delay(450)
                if (recentsRoots(svc).none { findAppNode(it, want) != null }) return true

                // 4. Horizontal dismiss fallback (for grid/2-column recents launchers like MIUI/HyperOS)
                val goRight = cx >= w / 2
                val endX = if (goRight) (w * 0.96f).toInt() else (w * 0.04f).toInt()
                driver.swipeBy(cx, startY, endX, startY, 150)
                delay(450)
                return recentsRoots(svc).none { findAppNode(it, want) != null }
            }
            if (pass < 4) {
                // Swipe right-to-left (or left-to-right on pass 3) to reveal older recent cards
                val dirRight = pass <= 2
                val x1 = if (dirRight) (w * 0.22f).toInt() else (w * 0.78f).toInt()
                val x2 = if (dirRight) (w * 0.82f).toInt() else (w * 0.18f).toInt()
                driver.swipeBy(x1, (h * 0.50f).toInt(), x2, (h * 0.50f).toInt(), 240)
                delay(420)
            }
        }
        return false
    }

    private fun matchesApp(node: AccessibilityNodeInfo, want: String): Boolean {
        val t = node.text?.toString()?.trim()?.lowercase().orEmpty()
        val d = node.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
        return (t.isNotEmpty() && (t == want || t.contains(want))) ||
            (d.isNotEmpty() && (d == want || d.contains(want)))
    }

    private fun findAppNode(n: AccessibilityNodeInfo, want: String): AccessibilityNodeInfo? {
        if (matchesApp(n, want)) return n
        for (i in 0 until n.childCount) {
            n.getChild(i)?.let { c -> findAppNode(c, want)?.let { return it } }
        }
        return null
    }

    private fun findTaskCardAncestor(n: AccessibilityNodeInfo, w: Int, h: Int): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = n
        var best: AccessibilityNodeInfo? = null
        val r = Rect()
        while (cur != null) {
            cur.getBoundsInScreen(r)
            val id = cur.viewIdResourceName.orEmpty()
            val goodSize = r.width() >= w * 0.25f && r.height() >= h * 0.22f && r.height() <= h * 0.88f
            if (goodSize && (TASK_ID.containsMatchIn(id) || cur.isClickable || cur.isDismissable)) {
                best = cur
                if (TASK_ID.containsMatchIn(id)) return cur
            }
            cur = cur.parent
        }
        return best
    }

    private fun findCenterCard(n: AccessibilityNodeInfo, w: Int, h: Int): AccessibilityNodeInfo? {
        val r = Rect()
        n.getBoundsInScreen(r)
        val id = n.viewIdResourceName.orEmpty()
        if (r.contains(w / 2, h / 2) && r.width() >= w * 0.35f && r.height() >= h * 0.30f && r.height() <= h * 0.85f &&
            (TASK_ID.containsMatchIn(id) || n.isDismissable)
        ) return n
        for (i in 0 until n.childCount) {
            n.getChild(i)?.let { c -> findCenterCard(c, w, h)?.let { return it } }
        }
        return null
    }

    private fun findClearButton(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val words = listOfNotNull(n.text?.toString(), n.contentDescription?.toString())
        if (words.any { LABEL.matches(it.trim()) } || ID.containsMatchIn(n.viewIdResourceName.orEmpty())) return n
        for (i in 0 until n.childCount) n.getChild(i)?.let { c -> findClearButton(c)?.let { return it } }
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
