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
    private const val PATCH_MAX_NODES = 60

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
                    .map { ScreenIndex.normalizeKey(it) }.filter { it.length >= 2 }
                    .forEach { patches[it] = Patch(n, label, now); added = true }
            }
            for (c in n.children) { if (budget <= 0) return; go(c) }
        }
        runCatching { go(root) }
        return added
    }

    fun clearPatches() = patches.clear()

    private fun live(svc: TarxAccessibilityService, name: String): UiNode? = runCatching {
        if (LabelMatch.risky(name)) return null
        val key = ScreenIndex.normalizeKey(name)
        val short = ElementNames.withoutKind(key)
        val snap = ScreenIndex.snapshot
        val cached = if (svc.rootInActiveWindow?.packageName?.toString() != snap.pkg) null
            else (snap.byLabel[key] ?: short?.let { snap.byLabel[it] })?.filter { it.clickable || it.editable }?.singleOrNull()
        val patch = if (cached != null) null
            else (patches[key] ?: short?.let { patches[it] })?.takeIf { System.currentTimeMillis() - it.at <= PATCH_MAX_AGE_MS }
        val label = cached?.label ?: patch?.label ?: return null
        if (LabelMatch.risky(label) || LiveTap.ambiguous(svc, name)) return null
        val node = (cached?.handle ?: patch?.node)?.fresh() ?: return null
        node.takeIf { it.visible && it.enabled && (it.password || ScreenReader.labelOf(it).first == label) }
    }.getOrNull()

    fun has(svc: TarxAccessibilityService, name: String): Boolean = live(svc, name) != null

    fun click(svc: TarxAccessibilityService, name: String): Boolean = live(svc, name)?.click() == true
}
