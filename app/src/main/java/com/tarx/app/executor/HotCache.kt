package com.tarx.app.executor

/**
 * Fires a cached element even when the cache is "behind" (something scrolled, a toast or popup came).
 * Old coordinates are never used: the element is re-read from the app and must still carry the same name.
 */
object HotCache {
    private fun live(svc: TarxAccessibilityService, name: String): UiNode? = runCatching {
        val snap = ScreenIndex.snapshot
        if (svc.rootInActiveWindow?.packageName?.toString() != snap.pkg || LabelMatch.risky(name)) return null
        val key = ScreenIndex.normalizeKey(name)
        val named = snap.byLabel[key] ?: ElementNames.withoutKind(key)?.let { snap.byLabel[it] } ?: return null
        val hit = named.filter { it.clickable || it.editable }.singleOrNull() ?: return null
        if (LabelMatch.risky(hit.label) || LiveTap.ambiguous(svc, name)) return null
        val node = hit.handle?.fresh() ?: return null
        node.takeIf { it.visible && it.enabled && (it.password || ScreenReader.labelOf(it).first == hit.label) }
    }.getOrNull()

    fun has(svc: TarxAccessibilityService, name: String): Boolean = live(svc, name) != null

    fun click(svc: TarxAccessibilityService, name: String): Boolean = live(svc, name)?.click() == true
}
