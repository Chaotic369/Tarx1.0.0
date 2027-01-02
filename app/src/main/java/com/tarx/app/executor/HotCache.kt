package com.tarx.app.executor

import android.view.accessibility.AccessibilityNodeInfo

/**
 * High-speed RAM element cache with incremental subtree patching.
 *
 * Fires verified cached elements in sub-50ms even on large real-world screens (>300 nodes) and
 * across noisy animations/video ticks without redundant Binder tree walks.
 */
object HotCache {
    /** Elements from the part of the screen that just changed, usable before the full re-read finishes. */
    private class Patch(val node: UiNode, val label: String, val pkg: String, val at: Long)
    private val patches = java.util.concurrent.ConcurrentHashMap<String, Patch>()
    private const val PATCH_MAX_AGE_MS = 5_000L
    private const val PATCH_MAX_NODES = 300

    /** Indexes only the changed subtree [root]. Returns true when a tappable name was added. */
    fun patch(root: UiNode): Boolean {
        val now = System.currentTimeMillis()
        patches.values.removeAll { now - it.at > PATCH_MAX_AGE_MS }
        val pkg = ScreenIndex.snapshot.pkg
        var budget = PATCH_MAX_NODES
        var added = false
        fun go(n: UiNode) {
            if (budget-- <= 0) return
            if (n.visible && !n.password && (n.clickable || n.editable)) {
                val label = ScreenReader.labelOf(n).first
                if (label.isNotBlank()) {
                    indexNode(n, label, pkg, now)
                    added = true
                }
            }
            for (c in n.children) { if (budget <= 0) return; go(c) }
        }
        runCatching { go(root) }
        if (added) ScreenIndex.bumpVersion()
        return added
    }

    /**
     * Indexes a changed [AccessibilityNodeInfo] subtree, walking up to the clickable/editable
     * ancestor whenever a child TextView/ImageView carries the visible label.
     */
    fun patchInfo(src: AccessibilityNodeInfo, svc: TarxAccessibilityService): Boolean {
        val now = System.currentTimeMillis()
        patches.values.removeAll { now - it.at > PATCH_MAX_AGE_MS }
        val pkg = src.packageName?.toString().orEmpty().ifBlank { ScreenIndex.snapshot.pkg }
        var budget = PATCH_MAX_NODES
        var added = false

        fun findClickableAncestor(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            var cur: AccessibilityNodeInfo? = n
            var depth = 0
            while (cur != null && depth++ < 5) {
                if (cur.isClickable || cur.isEditable) {
                    return if (cur == n || !cur.isScrollable) cur else null
                }
                cur = cur.parent
            }
            return null
        }

        fun go(info: AccessibilityNodeInfo) {
            if (budget-- <= 0) return
            if (info.isVisibleToUser && !info.isPassword) {
                val rn = RealNode(info, svc)
                if (info.isClickable || info.isEditable) {
                    val label = ScreenReader.labelOf(rn).first
                    if (label.isNotBlank()) {
                        indexNode(rn, label, pkg, now)
                        added = true
                    }
                } else {
                    val ownLabel = (info.text?.toString()?.trim().orEmpty().ifEmpty { info.contentDescription?.toString()?.trim().orEmpty() }).take(80)
                    if (ownLabel.length >= 2) {
                        findClickableAncestor(info)?.let { anc ->
                            if (anc.isVisibleToUser && anc.isEnabled) {
                                indexNode(RealNode(anc, svc), ownLabel, pkg, now)
                                added = true
                            }
                        }
                    }
                }
            }
            val count = info.childCount
            for (i in 0 until count) {
                if (budget <= 0) return
                info.getChild(i)?.let { child -> go(child) }
            }
        }
        runCatching { go(src) }
        if (added) ScreenIndex.bumpVersion()
        return added
    }

    private fun indexNode(n: UiNode, label: String, pkg: String, now: Long) {
        (ElementNames.of(n.viewId, n.hint, n.editable, label) + label)
            .map { NameKey.of(it) }
            .flatMap { listOf(it, NameKey.squash(it)) }
            .filter { it.length >= 2 }
            .forEach { patches[it] = Patch(n, label, pkg, now) }
    }

    fun clearPatches() = patches.clear()

    /** Snapshot is structurally current (not scrolled or switched window) and holds indexed elements. */
    private fun usable(snap: HotSnapshot) = snap.nodes.isNotEmpty() && !ScreenIndex.stamp.moved(snap.mark)

    private fun patched(name: String, pkgNow: String?): Patch? {
        val key = NameKey.of(name)
        val hit = patches[key] ?: patches[NameKey.squash(key)] ?: ElementNames.withoutKind(key)?.let { patches[it] }
        return hit?.takeIf {
            System.currentTimeMillis() - it.at <= PATCH_MAX_AGE_MS &&
                (pkgNow.isNullOrBlank() || it.pkg.isBlank() || it.pkg == pkgNow)
        }
    }

    private fun liveWithLabel(svc: TarxAccessibilityService, name: String): Pair<UiNode, String>? = runCatching {
        if (LabelMatch.risky(name)) return null
        val snap = ScreenIndex.snapshot
        val unmoved = usable(snap)
        val exactClean = unmoved && !ScreenIndex.stamp.dirty(snap.mark)
        if (!unmoved && snap.names.isNumbered(name)) return null

        val frontPkg = if (exactClean) snap.pkg else svc.rootInActiveWindow?.packageName?.toString()
        val sameApp = snap.nodes.isNotEmpty() && (exactClean || frontPkg == null || frontPkg == snap.pkg)
        val at = if (sameApp) snap.names.find(name, sameNameOnly = !unmoved) else ElementIndex.NONE
        if (at == ElementIndex.AMBIGUOUS) return null

        val cached = snap.nodes.getOrNull(at)?.takeIf { it.clickable || it.editable }
        if (!unmoved && cached?.seen != null) return null   // its words came from an older picture
        val patch = if (cached != null) null else patched(name, frontPkg)
        val label = cached?.label ?: patch?.label ?: return null
        if (LabelMatch.risky(label)) return null

        // Only pay for Binder ambiguity check when the hit came from a partial patch (not the RAM ElementIndex).
        if (cached == null && LiveTap.ambiguous(svc, name)) return null

        val rawNode = (cached?.handle ?: patch?.node)?.fresh()
        val valid = rawNode?.takeIf {
            val nowLabel = if (it.password) label else ScreenReader.labelOf(it).first
            val kNow = NameKey.of(nowLabel)
            val kLbl = NameKey.of(label)
            val sameLabel = nowLabel == label ||
                (kNow.isNotBlank() && kLbl.isNotBlank() && ("$kNow ".startsWith("$kLbl ") || "$kLbl ".startsWith("$kNow ")))
            it.visible && it.enabled && sameLabel &&
                (cached == null || cached.target.viewId == null || it.viewId == cached.target.viewId)
        }
        if (valid != null) return valid to label

        // Android 14-16 often invalidates cached AccessibilityNodeInfo handles after tiny redraws:
        // recover directly via LiveTap.findNode() in one Binder call instead of stalling in StepExecutor polling.
        val recovered = LiveTap.findNode(svc, label)?.takeIf { it.visible && it.enabled }
            ?: LiveTap.findNode(svc, name)?.takeIf { it.visible && it.enabled }
            ?: return null
        recovered to label
    }.getOrNull()

    private fun live(svc: TarxAccessibilityService, name: String): UiNode? = liveWithLabel(svc, name)?.first

    /** Verified live UiNode + label straight from RAM HotCache (0 tree walks). Used by multi-step tasks. */
    fun findLive(svc: TarxAccessibilityService, name: String): Pair<UiNode, String>? = liveWithLabel(svc, name)

    fun has(svc: TarxAccessibilityService, name: String): Boolean = live(svc, name) != null

    fun click(svc: TarxAccessibilityService, name: String): Boolean = live(svc, name)?.click() == true

    fun longClick(svc: TarxAccessibilityService, name: String): Boolean = live(svc, name)?.longClick() == true

    /** One tap by name: check RAM HotCache first while structurally unmoved, otherwise LiveTap first. */
    fun tap(svc: TarxAccessibilityService, name: String): Boolean =
        if (usable(ScreenIndex.snapshot)) click(svc, name) || LiveTap.click(svc, name)
        else LiveTap.click(svc, name) || click(svc, name)
}
