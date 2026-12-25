package com.tarx.app.executor

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock

/**
 * The latest screenshot and its text, in RAM only. Tarx's overlays are not hidden for it (that would make them blink),
 * so text under them is dropped.
 */
object HotFrame {
    private class Frame(val bmp: Bitmap, val mark: ScreenStamp.Mark, val at: Long, val covered: Float, val own: List<Rect>)
    @Volatile private var frame: Frame? = null
    @Volatile private var lastTry = 0L
    val MIN_GAP_MS = if (android.os.Build.VERSION.SDK_INT >= 34) 360L else 1_100L   // Android rate-limits screenshots

    /** How long until a screenshot may be taken again, [gap] apart. A change waits this out instead of being dropped. */
    fun waitMs(gap: Long): Long = (lastTry + gap - SystemClock.uptimeMillis()).coerceAtLeast(0L)

    fun clear() { frame = null; ScreenIndex.ocr = OcrLayer() }

    suspend fun capture(svc: TarxAccessibilityService) {
        val now = SystemClock.uptimeMillis()
        if (now - lastTry < MIN_GAP_MS) return
        lastTry = now
        val started = now
        val pkg = runCatching { svc.rootInActiveWindow?.packageName?.toString() }.getOrNull().orEmpty()
        if ("[password]" in ScreenIndex.snapshot.description || VisionState.known(pkg) == true) { clear(); return }
        var own = runCatching {
            svc.windows.filter { it.root?.packageName?.toString() == svc.packageName }.map { w -> Rect().also { w.getBoundsInScreen(it) } }
        }.getOrDefault(emptyList())
        val mark = ScreenIndex.stamp.mark()
        val window = ScreenOcr.windowShotId(svc)
        val bmp = if (window != null && android.os.Build.VERSION.SDK_INT >= 34) {
            own = emptyList()   // the card is not in this picture, so nothing is hidden
            ScreenOcr.windowShot(svc, window) ?: return
        } else ScreenOcr.quietShot(svc) ?: return
        val lines = ScreenOcr.items(bmp).filter { l -> own.none { it.contains(l.cx, l.cy) } }
        // the tree is read alongside the picture: if it turned out to be a password screen, keep nothing
        if ("[password]" in ScreenIndex.snapshot.description) { clear(); return }
        val area = own.sumOf { it.width().toLong() * it.height() }.toFloat() / (bmp.width.toLong() * bmp.height).coerceAtLeast(1)
        frame = Frame(bmp, mark, SystemClock.uptimeMillis(), area, own)
        // text now hidden under Tarx's card keeps what was read there before, as long as nothing has scrolled or switched
        val before = ScreenIndex.ocr
        val kept = if (ScreenIndex.stamp.moved(before.mark)) emptyList() else before.lines.filter { h -> own.any { it.contains(h.cx, h.cy) } }
        ScreenIndex.ocr = OcrLayer(lines.map { OcrHit(it.text, it.cx, it.cy) } + kept, mark, System.currentTimeMillis())
        com.tarx.app.assistant.Perf.log("hotcache.ocr", SystemClock.uptimeMillis() - started, "${lines.size} items")
        ScreenIndex.onCache?.invoke()
    }

    /** Whether Tarx's own window hid this point in the latest picture. */
    fun hidden(x: Int, y: Int): Boolean = frame?.own?.any { it.contains(x, y) } == true

    /** A screenshot of an unchanged screen (any age), or with [allowChanged] one at most [maxAgeMs] old; barely covered by Tarx. */
    fun fresh(maxAgeMs: Long = 1_000L, allowChanged: Boolean = false): Bitmap? = frame?.takeIf {
        (if (allowChanged) !ScreenIndex.stamp.moved(it.mark) else !ScreenIndex.stamp.dirty(it.mark)) && (!ScreenIndex.stamp.dirty(it.mark) || SystemClock.uptimeMillis() - it.at <= maxAgeMs) && it.covered < (if (allowChanged) 0.3f else 0.08f)   // screen naming puts up with Tarx's card; it skips what is under it
    }?.bmp
}
