package com.tarx.app.executor

/**
 * Fires a cached element even when the cache is "behind" (something scrolled, a toast or popup came).
 * Old coordinates are never used: the element is re-read from the app and must still carry the same name.
 */
object HotCache {
    /** Elements from the part of the screen that just changed, usable before the full re-read finishes. */
    private class Patch(val node: UiNode, val label: String, val at: Long)
    private val patches = java.util.concurrent.ConcurrentHashMap<String, Patch>()
    private const val PATCH_MAX_AGE_MS = 3_000L
    private const val PATCH_MAX_NODES = 200

    /** Indexes only the changed subtree [root]. Returns true when a tappable name was added. */
    fun patch(root: UiNode): Boolean {
        val now = System.currentTimeMillis()
        patches.values.removeAll { now - it.at > PATCH_MAX_AGE_MS }
        var budget = PATCH_MAX_NODES
        var added = false
        fun go(n: UiNode) {
            if (budget-- <= 0) return
            if (n.visible && !n.password && (n.clickable || n.editable)) {
                val label = ScreenReader.labelOf(n).first
                (ElementNames.of(n.viewId, n.hint, n.editable, label) + label)
                    .map { NameKey.of(it) }.flatMap { listOf(it, NameKey.squash(it)) }.filter { it.length >= 2 }
                    .forEach { patches[it] = Patch(n, label, now); added = true }
            }
            for (c in n.children) { if (budget <= 0) return; go(c) }
        }
        runCatching { go(root) }
        if (added) ScreenIndex.bumpVersion()
        return added
    }

    fun clearPatches() = patches.clear()

    /** Nothing at all has changed since the last full read, so what it says about names is still true. */
    private fun current(snap: HotSnapshot) = snap.complete && !ScreenIndex.stamp.dirty(snap.mark)

    private fun patched(name: String): Patch? {
        val key = NameKey.of(name)
        val hit = patches[key] ?: patches[NameKey.squash(key)] ?: ElementNames.withoutKind(key)?.let { patches[it] }
        return hit?.takeIf { System.currentTimeMillis() - it.at <= PATCH_MAX_AGE_MS }
    }

    private fun liveWithLabel(svc: TarxAccessibilityService, name: String): Pair<UiNode, String>? = runCatching {
        if (LabelMatch.risky(name)) return null
        val snap = ScreenIndex.snapshot
        val current = current(snap)
        val unmoved = !ScreenIndex.stamp.moved(snap.mark)
        if (!current && snap.names.isNumbered(name)) return null
        val sameApp = current || unmoved || svc.rootInActiveWindow?.packageName?.toString() == snap.pkg
        val at = if (sameApp) snap.names.find(name, sameNameOnly = !(current || unmoved)) else ElementIndex.NONE
        if (at == ElementIndex.AMBIGUOUS) return null
        val cached = snap.nodes.getOrNull(at)?.takeIf { it.clickable || it.editable }
        if (!current && cached?.seen != null) return null   // its words came from an older picture
        val patch = if (cached != null || current) null else patched(name)
        val label = cached?.label ?: patch?.label ?: return null
        if (LabelMatch.risky(label)) return null
        // Skip Binder ambiguity walk when snapshot is unmoved (ElementIndex already ruled out twins in RAM).
        val needLiveTwins = !current && (cached == null || !unmoved)
        if (needLiveTwins && LiveTap.ambiguous(svc, name)) return null
        val node = (cached?.handle ?: patch?.node)?.fresh() ?: return null
        val valid = node.takeIf {
            val nowLabel = if (it.password) label else ScreenReader.labelOf(it).first
            val sameLabel = nowLabel == label ||
                (nowLabel.isNotBlank() && label.isNotBlank() && NameKey.of(nowLabel).startsWith(NameKey.of(label)))
            it.visible && it.enabled && sameLabel &&
                (cached == null || it.viewId == cached.target.viewId)   // a recycled view is another element
        } ?: return null
        valid to label
    }.getOrNull()

    private fun live(svc: TarxAccessibilityService, name: String): UiNode? = liveWithLabel(svc, name)?.first

    /** Verified live UiNode + label straight from RAM HotCache (0 tree walks). Used by multi-step tasks. */
    fun findLive(svc: TarxAccessibilityService, name: String): Pair<UiNode, String>? = liveWithLabel(svc, name)

    fun has(svc: TarxAccessibilityService, name: String): Boolean = live(svc, name) != null

    fun click(svc: TarxAccessibilityService, name: String): Boolean = live(svc, name)?.click() == true

    fun longClick(svc: TarxAccessibilityService, name: String): Boolean = live(svc, name)?.longClick() == true

    /** One tap by name: from the cache alone while it is current, otherwise ask the app first. */
    fun tap(svc: TarxAccessibilityService, name: String): Boolean =
        if (current(ScreenIndex.snapshot)) click(svc, name) || LiveTap.click(svc, name)
        else LiveTap.click(svc, name) || click(svc, name)
}
