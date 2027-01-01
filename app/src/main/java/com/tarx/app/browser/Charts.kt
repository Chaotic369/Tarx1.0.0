package com.tarx.app.browser

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.graphics.ColorUtils
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** A chart that draws itself in. */
internal abstract class ChartView(protected val k: Kit) : View(k.c) {
    protected var shown = 0f
    protected val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = com.tarx.app.executor.uiFont(k.c, false) }
    private val grow = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 0L; interpolator = DecelerateInterpolator()
        addUpdateListener { shown = it.animatedValue as Float; invalidate() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (android.os.Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) shown = 1f else grow.start()
    }
    override fun onDetachedFromWindow() { grow.cancel(); super.onDetachedFromWindow() }

    protected fun px(v: Float): Float = v * resources.displayMetrics.density
    protected fun words(canvas: Canvas, s: String, x: Float, y: Float, color: Int = k.mute, size: Float = 8.5f, align: Paint.Align = Paint.Align.LEFT) {
        paint.style = Paint.Style.FILL; paint.color = color; paint.textSize = px(size); paint.textAlign = align
        canvas.drawText(s, x, y, paint)
    }
}

/** A line or bar chart; slide a finger along it to read any point. */
internal class Plot(
    k: Kit, private val values: List<Double>, private val labels: List<String>, private val bars: Boolean,
    private val format: (Double) -> String, private val floor: Double? = null, private val ceiling: Double? = null,
    private val tint: Int = k.accent, private val picked: (Int) -> Unit = {},
) : ChartView(k) {
    private var at = -1
    private val top = 16f
    private val foot = 14f

    override fun onDraw(canvas: Canvas) {
        if (values.isEmpty()) return
        val w = width.toFloat()
        val h = height - px(foot)
        val lo = floor ?: values.minOrNull()!!
        var hi = ceiling ?: values.maxOrNull()!!
        if (hi - lo < 1e-9) hi = lo + 1
        fun y(v: Double) = h - ((v - lo) / (hi - lo)).toFloat() * (h - px(top)) * shown
        val slot = w / values.size
        fun x(i: Int) = if (bars) slot * (i + 0.5f) else if (values.size == 1) w / 2 else px(3f) + i * (w - px(6f)) / (values.size - 1)

        paint.style = Paint.Style.STROKE; paint.strokeWidth = px(1f); paint.color = k.line
        canvas.drawLine(0f, h, w, h, paint)
        canvas.drawLine(0f, px(top), w, px(top), paint)

        if (bars) {
            paint.style = Paint.Style.FILL
            values.forEachIndexed { i, v ->
                paint.color = if (i == at || at < 0) tint else ColorUtils.setAlphaComponent(tint, 90)
                val half = min(slot * 0.34f, px(16f))
                canvas.drawRoundRect(RectF(x(i) - half, min(y(v), h - px(2f)), x(i) + half, h), px(3f), px(3f), paint)
            }
        } else {
            val line = Path()
            values.forEachIndexed { i, v -> if (i == 0) line.moveTo(x(i), y(v)) else line.lineTo(x(i), y(v)) }
            val area = Path(line).apply { lineTo(x(values.size - 1), h); lineTo(x(0), h); close() }
            paint.style = Paint.Style.FILL; paint.color = ColorUtils.setAlphaComponent(tint, 34)
            canvas.drawPath(area, paint)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = px(2f); paint.color = tint; paint.strokeJoin = Paint.Join.ROUND
            canvas.drawPath(line, paint)
        }

        words(canvas, format(hi), 0f, px(9f))
        words(canvas, format(lo), w, px(9f), align = Paint.Align.RIGHT)
        val last = labels.size - 1
        if (last >= 0) {
            val marks = if (bars && labels.size <= 7) labels.indices.toList() else listOf(0, last / 3, last * 2 / 3, last).distinct()
            for (i in marks) {
                val align = if (bars && labels.size <= 7) Paint.Align.CENTER else if (i == 0) Paint.Align.LEFT else if (i == last) Paint.Align.RIGHT else Paint.Align.CENTER
                val px0 = if (align == Paint.Align.LEFT) 0f else if (align == Paint.Align.RIGHT) w else x(i)
                words(canvas, labels[i], px0, height - px(2f), align = align)
            }
        }
        if (at in values.indices) {
            paint.style = Paint.Style.STROKE; paint.strokeWidth = px(1f); paint.color = k.mute
            canvas.drawLine(x(at), px(top), x(at), h, paint)
            paint.style = Paint.Style.FILL; paint.color = tint
            canvas.drawCircle(x(at), y(values[at]), px(4f), paint)
        }
    }

    private var downX = 0f
    private var downY = 0f
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (values.isEmpty()) return false
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { downX = e.x; downY = e.y }
        // a sideways slide reads the chart; up and down still scrolls the card
        if (e.actionMasked == MotionEvent.ACTION_MOVE && abs(e.x - downX) > abs(e.y - downY)) parent?.requestDisallowInterceptTouchEvent(true)
        if (e.actionMasked != MotionEvent.ACTION_CANCEL) select((e.x / width.coerceAtLeast(1) * values.size).toInt().coerceIn(0, values.size - 1))
        return true
    }

    fun select(i: Int) {
        if (i == at || i !in values.indices) return
        at = i; invalidate(); picked(i)
    }
}

/** A ring showing one share of a whole. */
internal class Ring(k: Kit, private val share: Float) : ChartView(k) {
    override fun onDraw(canvas: Canvas) {
        val r = min(width, height) / 2f - px(7f)
        val box = RectF(width / 2f - r, height / 2f - r, width / 2f + r, height / 2f + r)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = px(10f); paint.strokeCap = Paint.Cap.ROUND
        paint.color = k.soft; canvas.drawArc(box, 0f, 360f, false, paint)
        paint.color = k.accent; canvas.drawArc(box, -90f, 360f * share.coerceIn(0f, 1f) * shown, false, paint)
        paint.strokeCap = Paint.Cap.BUTT
        words(canvas, "${Math.round(share * 100)}%", width / 2f, height / 2f + px(4f), k.ink, 13f, Paint.Align.CENTER)
    }
}

/** The path of the sun from rise to set, with where it is now. */
internal class SunArc(k: Kit, private val done: Float, private val rise: String, private val set: String) : ChartView(k) {
    override fun onDraw(canvas: Canvas) {
        val base = height - px(16f)
        val rx = width / 2f - px(24f)
        val ry = base - px(10f)
        val box = RectF(width / 2f - rx, base - ry, width / 2f + rx, base + ry)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = px(2f)
        paint.color = k.line; canvas.drawArc(box, 180f, 180f, false, paint)
        val part = done.coerceIn(0f, 1f) * shown
        paint.color = 0xFFF5B942.toInt(); canvas.drawArc(box, 180f, 180f * part, false, paint)
        canvas.drawLine(0f, base, width.toFloat(), base, paint.apply { color = k.line })
        if (done in 0f..1f) {
            val a = Math.PI * (1 + part)
            paint.style = Paint.Style.FILL; paint.color = 0xFFF5B942.toInt()
            canvas.drawCircle(width / 2f + rx * cos(a).toFloat(), base + ry * kotlin.math.sin(a).toFloat(), px(5f), paint)
        }
        words(canvas, rise, width / 2f - rx, height - px(3f), k.ink, 10f, Paint.Align.CENTER)
        words(canvas, set, width / 2f + rx, height - px(3f), k.ink, 10f, Paint.Align.CENTER)
    }
}

/** A radar-style map: you in the middle, numbered places by true direction and distance. Tap a dot. */
internal class Radar(
    k: Kit, private val centre: Pair<Double, Double>, private val spots: List<Pair<Double, Double>>, private val picked: (Int) -> Unit,
) : ChartView(k) {
    private var at = -1
    // kilometres east and north of the centre
    private val flat = spots.map { (lat, lon) ->
        ((lon - centre.second) * 111.32 * cos(Math.toRadians(centre.first))) to ((lat - centre.first) * 110.57)
    }
    private val reach = max(flat.maxOfOrNull { hypot(it.first, it.second) } ?: 1.0, 0.2)

    private fun place(i: Int): Pair<Float, Float> {
        val r = min(width, height) / 2f - px(14f)
        return (width / 2f + (flat[i].first / reach).toFloat() * r * shown) to (height / 2f - (flat[i].second / reach).toFloat() * r * shown)
    }

    override fun onDraw(canvas: Canvas) {
        val r = min(width, height) / 2f - px(14f)
        val cx = width / 2f
        val cy = height / 2f
        paint.style = Paint.Style.STROKE; paint.strokeWidth = px(1f); paint.color = k.line
        for (i in 1..3) canvas.drawCircle(cx, cy, r * i / 3f, paint)
        canvas.drawLine(cx - r, cy, cx + r, cy, paint)
        canvas.drawLine(cx, cy - r, cx, cy + r, paint)
        words(canvas, "N", cx, cy - r - px(3f), align = Paint.Align.CENTER)
        words(canvas, if (reach < 1) "${(reach * 1000).toInt()} m" else "%.1f km".format(reach), cx + r, cy - px(3f), align = Paint.Align.RIGHT)
        paint.style = Paint.Style.FILL; paint.color = k.ink
        canvas.drawCircle(cx, cy, px(4f), paint)
        for (i in flat.indices) {
            val (x, y) = place(i)
            paint.style = Paint.Style.FILL; paint.color = if (i == at) k.ink else k.accent
            canvas.drawCircle(x, y, px(if (i == at) 10f else 8f), paint)
            words(canvas, "${i + 1}", x, y + px(3f), k.surface, 8.5f, Paint.Align.CENTER)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            val near = flat.indices.minByOrNull { val (x, y) = place(it); hypot(e.x - x, e.y - y) }
            if (near != null) { val (x, y) = place(near); if (hypot(e.x - x, e.y - y) < px(28f)) select(near) }
        }
        return true
    }

    fun select(i: Int) { if (i in flat.indices) { at = i; invalidate(); picked(i) } }
}
