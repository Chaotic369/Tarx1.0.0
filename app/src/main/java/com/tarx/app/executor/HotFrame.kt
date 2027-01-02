package com.tarx.app.executor

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import com.tarx.app.assistant.ScreenStream
import kotlinx.coroutines.delay

/**
 * The latest screenshot and its text, in RAM only. Tarx's overlays are not hidden for it (that would make them blink),
 * so text under them is dropped.
 */
object HotFrame {
    private class Frame(val bmp: Bitmap, val mark: ScreenStamp.Mark, val at: Long, val covered: Float, val own: List<Rect>, val w: Int = bmp.width, val h: Int = bmp.height)
    @Volatile private var frame: Frame? = null
    @Volatile private var lastTry = 0L
    val MIN_GAP_MS = if (android.os.Build.VERSION.SDK_INT >= 34) 360L else 1_100L   // Android rate-limits screenshots

    /** How long until a screenshot may be taken again, [gap] apart. A change waits this out instead of being dropped. */
    fun waitMs(gap: Long): Long = (lastTry + gap - SystemClock.uptimeMillis()).coerceAtLeast(0L)

    fun clear() { frame = null; rows = null; streamLayer = null; ScreenIndex.ocr = OcrLayer() }

    @Volatile var onStreamFrame: (() -> Unit)? = null
    private var rows: IntArray? = null
    private var streamLayer: OcrLayer? = null

    private fun rowHashes(px: IntArray, w: Int, h: Int): IntArray = IntArray(h) { y ->
        val base = y * w
        var hash = 17
        var x = 0
        while (x < w) { hash = hash * 31 + px[base + x]; x += 4 }
        hash
    }

    /** Black apart from Tarx's own windows and the system bars. */
    private fun blank(px: IntArray, w: Int, h: Int, own: List<Rect>, sx: Float, sy: Float): Boolean {
        val samples = ArrayList<Int>(512)
        var y = h / 12
        val yEnd = h * 11 / 12
        while (y < yEnd) {
            val base = y * w
            var x = 0
            while (x < w) {
                if (own.none { it.contains((x * sx).toInt(), (y * sy).toInt()) }) samples.add(px[base + x])
                x += 16
            }
            y += 16
        }
        return SecureScreen.blocked(SecureScreen.uniform(samples.toIntArray()), px[(h / 2) * w + (w / 2)])
    }

    /** Reads only the rows that changed since the last stream frame. False: use a screenshot instead. */
    private suspend fun fromStream(svc: TarxAccessibilityService, own: List<Rect>): Boolean {
        val started = SystemClock.uptimeMillis()
        val mark = ScreenIndex.stamp.mark()
        val (bmp, at) = ScreenStream.latest() ?: return false
        if (at + 150L < ScreenIndex.movedAt) return false
        val wm = svc.getSystemService(android.view.WindowManager::class.java)
        val (physW, physH) = if (android.os.Build.VERSION.SDK_INT >= 30 && wm != null) {
            wm.maximumWindowMetrics.bounds.let { it.width() to it.height() }
        } else {
            android.util.DisplayMetrics().also { @Suppress("DEPRECATION") wm?.defaultDisplay?.getRealMetrics(it) }
                .let { it.widthPixels to it.heightPixels }
        }
        val sx = physW.toFloat() / bmp.width
        val sy = physH.toFloat() / bmp.height
        // A blocked (FLAG_SECURE) screen streams as black: there is nothing to OCR, and old text must not be kept.
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        if (blank(px, bmp.width, bmp.height, own, sx, sy)) { clear(); return true }
        val now = rowHashes(px, bmp.width, bmp.height)
        val old = rows
        val before = ScreenIndex.ocr
        // same pixels: keep what is known, including a sharper full-size reading
        val partial = old != null && old.size == now.size && (before === streamLayer || old.contentEquals(now)) && !ScreenIndex.stamp.moved(before.mark)
        var top = 0
        var bottom = bmp.height
        if (partial) {
            val first = now.indices.firstOrNull { now[it] != old!![it] }
            if (first == null) { top = 0; bottom = 0 } else {
                top = (first - 64).coerceAtLeast(0)
                bottom = (now.indices.last { now[it] != old!![it] } + 65).coerceAtMost(bmp.height)
            }
        }
        // lines near a cut edge keep their earlier reading
        val from = if (top == 0) 0 else top + 24
        val to = if (bottom == bmp.height) bmp.height else bottom - 24
        val crop = if (bottom > top) Bitmap.createBitmap(bmp, 0, top, bmp.width, bottom - top) else null
        fun place(found: List<OcrLine>) = found.filter { it.cy + top >= from && it.cy + top < to }
            .map { OcrHit(it.text, (it.cx * sx).toInt(), ((it.cy + top) * sy).toInt()) }
            .filter { h -> own.none { it.contains(h.cx, h.cy) } }
        val fresh = if (crop == null) emptyList() else place(ScreenOcr.items(crop, 200))
        if ("[password]" in ScreenIndex.snapshot.description) { clear(); return true }
        val kept = if (ScreenIndex.stamp.moved(before.mark)) emptyList() else before.lines.filter { h ->
            (partial && (crop == null || h.cy < from * sy || h.cy >= to * sy)) || own.any { it.contains(h.cx, h.cy) }
        }
        val layer = OcrLayer((fresh + kept).distinct(), mark, System.currentTimeMillis())
        rows = now; streamLayer = layer; ScreenIndex.ocr = layer
        frame = Frame(bmp, mark, SystemClock.uptimeMillis(), covered(own, physW, physH), own, physW, physH)
        com.tarx.app.assistant.Perf.log("hotcache.ocr", SystemClock.uptimeMillis() - started, "${fresh.size} new, ${kept.size} kept, stream")
        ScreenIndex.onCache?.invoke()
        return true
    }

    private fun covered(own: List<Rect>, w: Int, h: Int) =
        own.sumOf { it.width().toLong() * it.height() }.toFloat() / (w.toLong() * h).coerceAtLeast(1)

    /** [sharp]: a full-size screenshot instead of the small stream frame, for small text a first pass missed. */
    suspend fun capture(svc: TarxAccessibilityService, sharp: Boolean = false) {
        if (sharp) delay(waitMs(MIN_GAP_MS))
        val now = SystemClock.uptimeMillis()
        val streaming = ScreenStream.active
        if (!streaming && now - lastTry < MIN_GAP_MS) return
        val started = now
        val pkg = runCatching { svc.rootInActiveWindow?.packageName?.toString() }.getOrNull().orEmpty()
        if ("[password]" in ScreenIndex.snapshot.description || VisionState.known(pkg) == true) { clear(); return }
        var own = runCatching {
            svc.windows.filter { it.root?.packageName?.toString() == svc.packageName }.map { w -> Rect().also { w.getBoundsInScreen(it) } }
        }.getOrDefault(emptyList())
        if (streaming && !sharp && fromStream(svc, own)) return
        if (now - lastTry < MIN_GAP_MS) return
        lastTry = now
        val mark = ScreenIndex.stamp.mark()
        val window = ScreenOcr.windowShotId(svc)
        val bmp = if (window != null && android.os.Build.VERSION.SDK_INT >= 34) {
            own = emptyList()   // the card is not in this picture, so nothing is hidden
            ScreenOcr.windowShot(svc, window) ?: return
        } else ScreenOcr.quietShot(svc) ?: return
        val lines = ScreenOcr.items(bmp, 200).filter { l -> own.none { it.contains(l.cx, l.cy) } }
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
    }?.let { if (it.bmp.width == it.w) it.bmp else Bitmap.createScaledBitmap(it.bmp, it.w, it.h, true) }   // callers expect screen pixels
}
