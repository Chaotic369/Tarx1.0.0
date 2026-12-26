package com.tarx.app.executor

import kotlinx.coroutines.delay

/** Android side of [ScreenItems]: reads the hot cache, falls back to a fresh tree and OCR, then touches the item. */
object ScreenItemsRun {
    class Result(val ok: Boolean, val note: String)

    private const val HOLD_MEMORY_MS = 25_000L
    @Volatile private var before: Set<String>? = null
    @Volatile private var heldAt = 0L

    private fun elements(): List<ScreenItems.El> {
        val snap = ScreenIndex.snapshot
        val tree = if (ScreenIndex.stamp.moved(snap.mark)) emptyList() else snap.nodes.mapIndexed { i, n ->
            val h = n.handle
            val text = listOfNotNull(n.label, h?.contentDesc, h?.text).filter { it.isNotBlank() }.distinct().joinToString(" ")
            // a duration badge must stay alone so it can be recognised
            ScreenItems.El(text, n.bounds.l, n.bounds.t, n.bounds.r, n.bounds.b, n.clickable, i)
        }
        return tree + ScreenIndex.ocrNow().map { ScreenItems.El(it.text, it.cx, it.cy, it.cx, it.cy, true) }
    }

    /** Called just before any long press, from every path that makes one. */
    fun noteHold() {
        before = elements().map { ScreenItems.signature(it.text) }.toHashSet()
        heldAt = System.currentTimeMillis()
    }

    private fun menuBefore() = before?.takeIf { System.currentTimeMillis() - heldAt < HOLD_MEMORY_MS }

    private fun find(svc: TarxAccessibilityService, cmd: ScreenItems.Cmd): Pair<List<ScreenItems.El>, ScreenItems.El?> {
        val m = svc.resources.displayMetrics
        val all = elements()
        // the tree and the screenshot use real screen pixels, which can be taller than the app metrics
        val h = maxOf(m.heightPixels, all.maxOfOrNull { it.b } ?: 0)
        val list = ScreenItems.list(cmd.kind, all, m.widthPixels, h, menuBefore())
        return list to ScreenItems.pick(list, cmd.n)
    }

    suspend fun perform(svc: TarxAccessibilityService, cmd: ScreenItems.Cmd): Result {
        if (ScreenIndex.dirty || ScreenIndex.snapshot.nodes.isEmpty()) svc.refreshNow()
        var (list, item) = find(svc, cmd)
        if (item == null || cmd.n < 0) {
            svc.refreshNow()
            HotFrame.capture(svc)
            find(svc, cmd).let { list = it.first; item = it.second }
        }
        val e = item ?: return Result(false, if (list.isEmpty()) "I can't see any ${cmd.kind.word} on this screen." else "I only see ${list.size} ${cmd.kind.word}${if (list.size == 1) "" else "s"}.")
        val name = e.text.take(60)
        if (cmd.kind == ScreenItems.Kind.OPTION || cmd.kind == ScreenItems.Kind.ANY && menuBefore() != null) {
            if (LabelMatch.risky(e.text)) return Result(false, "That one says \"$name\". Say tap and its name to confirm.")
        }
        val node = ScreenIndex.snapshot.nodes.getOrNull(e.ref)
        val ok = when (cmd.act) {
            ScreenItems.Act.TAP -> (node?.takeIf { it.clickable }?.handle?.fresh()?.click() == true) || svc.tapHotPoint(e.cx, e.cy)
            ScreenItems.Act.DOUBLE -> svc.doubleTapHotPoint(e.cx, e.cy)
            ScreenItems.Act.HOLD -> svc.holdHotPoint(e.cx, e.cy)
            ScreenItems.Act.SWIPE_LEFT -> svc.swipeAcross(e.cy, false)
            ScreenItems.Act.SWIPE_RIGHT -> svc.swipeAcross(e.cy, true)
        }
        if (!ok) return Result(false, "The touch did not go through.")
        if (cmd.act != ScreenItems.Act.HOLD) { before = null; return Result(true, name) }
        return Result(true, options(svc))
    }

    /** Reads what the long press opened (tree and OCR), so it is cached before the next command. */
    suspend fun options(svc: TarxAccessibilityService): String {
        delay(350L)
        svc.refreshNow()
        HotFrame.capture(svc)
        val menu = find(svc, ScreenItems.Cmd(ScreenItems.Act.TAP, ScreenItems.Kind.OPTION, 1)).first
        return menu.take(8).mapIndexed { i, o -> "${i + 1} ${o.text.take(24)}" }.joinToString(" · ")
    }
}
