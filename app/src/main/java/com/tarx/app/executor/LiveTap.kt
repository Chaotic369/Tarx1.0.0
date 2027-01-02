package com.tarx.app.executor

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/** Asks the front app (and topmost popups/sheets) for one element by name: fast, live, and icon-aware. */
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

    private fun roots(svc: TarxAccessibilityService): List<AccessibilityNodeInfo> {
        val h = svc.resources.displayMetrics.heightPixels
        val out = ArrayList<AccessibilityNodeInfo>(3)
        val wins = runCatching { svc.windows }.getOrDefault(emptyList())
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION || it.type == AccessibilityWindowInfo.TYPE_SYSTEM }
            .sortedByDescending { it.layer }
        val r = Rect()
        for (w in wins) {
            if (w.type == AccessibilityWindowInfo.TYPE_SYSTEM) {
                w.getBoundsInScreen(r)
                if ((r.top <= 4 || r.bottom >= h - 4) && r.height() < h * 0.12f) continue
            }
            val root = runCatching {
                if (Build.VERSION.SDK_INT >= 33) w.getRoot(AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_HYBRID) else w.root
            }.getOrNull() ?: continue
            if (root.packageName?.toString() != svc.packageName) out.add(root)
        }
        if (out.isEmpty()) {
            svc.rootInActiveWindow?.takeIf { it.packageName?.toString() != svc.packageName }?.let { out.add(it) }
        }
        return out
    }

    private fun matches(svc: TarxAccessibilityService, name: String): List<AccessibilityNodeInfo> {
        val want = LabelMatch.key(name)
        if (want.isEmpty()) return emptyList()
        val hits = ArrayList<AccessibilityNodeInfo>(4)
        for (root in roots(svc)) {
            val byText = root.findAccessibilityNodeInfosByText(name).orEmpty().filter { n: AccessibilityNodeInfo ->
                n.isVisibleToUser && n.isEnabled &&
                    (LabelMatch.key(n.text?.toString().orEmpty()) == want ||
                        LabelMatch.key(n.contentDescription?.toString().orEmpty()) == want)
            }
            if (byText.isNotEmpty()) {
                hits.addAll(byText)
                break
            }
            // Fast bounded contentDescription scan for icon-only buttons missed by findAccessibilityNodeInfosByText.
            collectByDesc(root, want, hits, 0, false)
            if (hits.isEmpty() && want.length >= 4) collectByDesc(root, want, hits, 0, true)
            if (hits.isNotEmpty()) break
        }
        // an icon and its caption inside one button are one target; two different buttons of the same name: do not guess
        val pressable = hits.filter { clickable(it) != null }.ifEmpty { hits }
        return pressable.distinctBy { clickable(it) ?: it }
    }

    private fun collectByDesc(node: AccessibilityNodeInfo, want: String, out: MutableList<AccessibilityNodeInfo>, depth: Int, prefixOk: Boolean = false) {
        if (depth > 18 || out.size >= 4) return
        if (node.isVisibleToUser && node.isEnabled) {
            val d = node.contentDescription?.toString()
            if (!d.isNullOrEmpty()) {
                val k = LabelMatch.key(d)
                if (k == want || (prefixOk && want.length >= 4 && k.startsWith("$want "))) out.add(node)
            }
        }
        val count = node.childCount
        for (i in 0 until count) {
            val c = node.getChild(i) ?: continue
            collectByDesc(c, want, out, depth + 1, prefixOk)
        }
    }

    private fun clickable(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var c: AccessibilityNodeInfo? = n
        var depth = 0
        while (c != null && !c.isClickable && depth++ < 8) c = c.parent
        return c?.takeIf { it.isClickable }
    }
}
