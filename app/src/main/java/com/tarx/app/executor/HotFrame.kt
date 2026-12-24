package com.tarx.app.executor

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock

/**
 * The latest screenshot and its text, in RAM only. Tarx's overlays are not hidden for it (that would make them blink),
 * so text under them is dropped.
 */
object HotFrame {
    private class Frame(val bmp: Bitmap, val mark: ScreenStamp.Mark, val at: Long, val covered: Float)
    @Volatile private var frame: Frame? = null
    @Volatile private var lastTry = 0L
    private val MIN_GAP_MS = if (android.os.Build.VERSION.SDK_INT >= 34) 500L else 1_100L   // Android rate-limits screenshots

    fun clear() { frame = null; ScreenIndex.ocr = OcrLayer() }

    suspend fun capture(svc: TarxAccessibilityService) {
        val now = SystemClock.uptimeMillis()
        if (now - lastTry < MIN_GAP_MS) return
        lastTry = now
        val pkg = runCatching { svc.rootInActiveWindow?.packageName?.toString() }.getOrNull().orEmpty()
        if ("[password]" in ScreenIndex.snapshot.description || VisionState.known(pkg) == true) { clear(); return }
        val own = runCatching {
            svc.windows.filter { it.root?.packageName?.toString() == svc.packageName }.map { w -> Rect().also { w.getBoundsInScreen(it) } }
        }.getOrDefault(emptyList())
        val mark = ScreenIndex.stamp.mark()
        val bmp = ScreenOcr.quietShot(svc) ?: return
        val lines = ScreenOcr.lines(bmp).filter { l -> own.none { it.contains(l.cx, l.cy) } }
        // the tree is read alongside the picture: if it turned out to be a password screen, keep nothing
        if ("[password]" in ScreenIndex.snapshot.description) { clear(); return }
        val area = own.sumOf { it.width().toLong() * it.height() }.toFloat() / (bmp.width.toLong() * bmp.height).coerceAtLeast(1)
        frame = Frame(bmp, mark, SystemClock.uptimeMillis(), area)
        ScreenIndex.ocr = OcrLayer(lines.map { OcrHit(it.text, it.cx, it.cy) }, mark, System.currentTimeMillis())
    }

    /** A screenshot at most [maxAgeMs] old of an unchanged screen, barely covered by Tarx; else null. */
    fun fresh(maxAgeMs: Long = 1_000L): Bitmap? = frame?.takeIf {
        !ScreenIndex.stamp.dirty(it.mark) && SystemClock.uptimeMillis() - it.at <= maxAgeMs && it.covered < 0.08f
    }?.bmp
}
