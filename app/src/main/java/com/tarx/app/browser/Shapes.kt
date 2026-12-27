package com.tarx.app.browser

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.ColorUtils
import com.tarx.app.executor.uiFont
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A solid shape that turns slowly and can be turned by hand. Every solid here is convex and centred on the origin,
 * so hiding the faces that look away and shading the rest by one light is enough: no libraries, no textures.
 */
internal class SolidView(private val k: Kit, kind: String, private val tint: Int, private val touched: () -> Unit = {}) : View(k.c) {
    private class Face(val ids: IntArray, val smooth: Boolean)

    private val verts = ArrayList<FloatArray>()
    private val faces = ArrayList<Face>()
    private var moved = FloatArray(0)
    private var yaw = 0.7f
    private var pitch = 0.5f
    private var spinning = true
    private var last = 0L
    private var px = 0f
    private var py = 0f
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
    private val ground = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(46, 0, 0, 0) }
    private val shape = Path()
    private val oval = RectF()
    private val light: FloatArray = run { val x = -0.4f; val y = 0.55f; val z = 0.75f; val n = sqrt(x * x + y * y + z * z); floatArrayOf(x / n, y / n, z / n) }
    private val resume = Runnable { spinning = true; last = 0L; invalidate() }

    init { build(kind); moved = FloatArray(verts.size * 3) }

    private fun v(x: Float, y: Float, z: Float): Int { verts += floatArrayOf(x, y, z); return verts.size - 1 }
    private fun face(smooth: Boolean, vararg ids: Int) { faces += Face(ids, smooth) }
    private fun ring(n: Int, r: Float, y: Float) = IntArray(n) { i -> val a = (2 * PI * i / n).toFloat(); v(r * cos(a), y, r * sin(a)) }

    private fun box(hx: Float, hy: Float, hz: Float) {
        val a = v(-hx, -hy, -hz); val b = v(hx, -hy, -hz); val c = v(hx, hy, -hz); val d = v(-hx, hy, -hz)
        val e = v(-hx, -hy, hz); val f = v(hx, -hy, hz); val g = v(hx, hy, hz); val h = v(-hx, hy, hz)
        face(false, e, f, g, h); face(false, a, b, c, d); face(false, a, d, h, e); face(false, b, c, g, f); face(false, d, c, g, h); face(false, a, b, f, e)
    }

    private fun build(kind: String) {
        when (kind) {
            "cube" -> box(0.7f, 0.7f, 0.7f)
            "cuboid" -> box(1.0f, 0.55f, 0.6f)
            "cylinder" -> {
                val n = 36; val top = ring(n, 0.75f, 0.75f); val bottom = ring(n, 0.75f, -0.75f)
                for (i in 0 until n) { val j = (i + 1) % n; face(true, top[i], top[j], bottom[j], bottom[i]) }
                face(false, *top); face(false, *bottom)
            }
            "cone" -> {
                val n = 36; val base = ring(n, 0.8f, -0.6f); val apex = v(0f, 0.9f, 0f)
                for (i in 0 until n) face(true, base[i], base[(i + 1) % n], apex)
                face(false, *base)
            }
            "pyramid" -> {
                val a = v(-0.85f, -0.6f, -0.85f); val b = v(0.85f, -0.6f, -0.85f); val c = v(0.85f, -0.6f, 0.85f); val d = v(-0.85f, -0.6f, 0.85f); val t = v(0f, 0.95f, 0f)
                face(false, a, b, c, d); face(false, a, b, t); face(false, b, c, t); face(false, c, d, t); face(false, d, a, t)
            }
            "prism" -> {
                val f0 = v(-0.85f, -0.5f, 0.8f); val f1 = v(0.85f, -0.5f, 0.8f); val f2 = v(0f, 0.75f, 0.8f)
                val b0 = v(-0.85f, -0.5f, -0.8f); val b1 = v(0.85f, -0.5f, -0.8f); val b2 = v(0f, 0.75f, -0.8f)
                face(false, f0, f1, f2); face(false, b0, b1, b2); face(false, f0, f1, b1, b0); face(false, f0, f2, b2, b0); face(false, f1, f2, b2, b1)
            }
            else -> { // sphere
                val rings = 12; val seg = 24; val r = 0.9f
                val top = v(0f, r, 0f); val bottom = v(0f, -r, 0f)
                val band = (1 until rings).map { j -> val phi = (PI * j / rings).toFloat(); ring(seg, r * sin(phi), r * cos(phi)) }
                for (i in 0 until seg) {
                    val j = (i + 1) % seg
                    face(true, top, band.first()[j], band.first()[i])
                    for (b in 0 until band.size - 1) face(true, band[b][i], band[b][j], band[b + 1][j], band[b + 1][i])
                    face(true, bottom, band.last()[i], band.last()[j])
                }
            }
        }
    }

    private fun animated() = android.os.Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled()

    private fun shade(f: Float): Int {
        val base = ColorUtils.blendARGB(Color.BLACK, tint, f.coerceAtMost(1f))
        return if (f > 0.92f) ColorUtils.blendARGB(base, Color.WHITE, (f - 0.92f) * 1.6f) else base
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); last = 0L; invalidate() }
    override fun onDetachedFromWindow() { removeCallbacks(resume); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val now = SystemClock.uptimeMillis()
        if (spinning && last != 0L && animated()) yaw += (now - last) * 0.0005f
        last = now
        val cy = cos(yaw); val sy = sin(yaw); val cp = cos(pitch); val sp = sin(pitch)
        val scale = min(width, height) * 0.33f
        val ox = width / 2f; val oy = height / 2f
        for (i in verts.indices) {
            val p = verts[i]
            val x1 = p[0] * cy + p[2] * sy
            val z1 = -p[0] * sy + p[2] * cy
            moved[i * 3] = x1
            moved[i * 3 + 1] = p[1] * cp - z1 * sp
            moved[i * 3 + 2] = p[1] * sp + z1 * cp
        }
        oval.set(ox - scale * 0.95f, oy + scale * 0.95f, ox + scale * 0.95f, oy + scale * 1.25f)
        canvas.drawOval(oval, ground)
        edge.strokeWidth = k.dp(1).toFloat() * 0.8f
        for (f in faces) {
            val ids = f.ids
            val a = ids[0] * 3; val b = ids[1] * 3; val c = ids[2] * 3
            val ux = moved[b] - moved[a]; val uy = moved[b + 1] - moved[a + 1]; val uz = moved[b + 2] - moved[a + 2]
            val wx = moved[c] - moved[a]; val wy = moved[c + 1] - moved[a + 1]; val wz = moved[c + 2] - moved[a + 2]
            var nx = uy * wz - uz * wy; var ny = uz * wx - ux * wz; var nz = ux * wy - uy * wx
            // the solid is centred on the origin, so the outward side is the side the face's own centre lies on
            var mx = 0f; var my = 0f; var mz = 0f
            for (id in ids) { mx += moved[id * 3]; my += moved[id * 3 + 1]; mz += moved[id * 3 + 2] }
            if (nx * mx + ny * my + nz * mz < 0) { nx = -nx; ny = -ny; nz = -nz }
            if (nz <= 0f) continue   // faces turned away from us
            val len = sqrt(nx * nx + ny * ny + nz * nz)
            if (len < 1e-6f) continue
            val lit = max(0f, (nx * light[0] + ny * light[1] + nz * light[2]) / len)
            fill.color = shade(0.38f + 0.62f * lit)
            shape.reset()
            ids.forEachIndexed { n, id ->
                val x = ox + moved[id * 3] * scale; val y = oy - moved[id * 3 + 1] * scale
                if (n == 0) shape.moveTo(x, y) else shape.lineTo(x, y)
            }
            shape.close()
            fill.style = Paint.Style.FILL
            canvas.drawPath(shape, fill)
            // smooth surfaces hide their seams; flat faces show their edges
            edge.color = if (f.smooth) fill.color else ColorUtils.setAlphaComponent(k.ink, 80)
            canvas.drawPath(shape, edge)
        }
        if (spinning && animated()) postInvalidateOnAnimation()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); spinning = false; removeCallbacks(resume); px = e.x; py = e.y; touched() }
            MotionEvent.ACTION_MOVE -> {
                yaw += (e.x - px) * 0.012f
                pitch = (pitch + (e.y - py) * 0.012f).coerceIn(-1.2f, 1.2f)
                px = e.x; py = e.y; invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { parent?.requestDisallowInterceptTouchEvent(false); postDelayed(resume, 1800L) }
        }
        return true
    }
}

/** Parts of a whole as a ring that draws itself in. */
internal class Donut(k: Kit, private val values: List<Double>, private val colors: List<Int>, private val center: String) : ChartView(k) {
    private val box = RectF()

    override fun onDraw(canvas: Canvas) {
        val total = values.sum()
        if (total <= 0.0) return
        val size = min(width, height).toFloat()
        val stroke = size * 0.2f
        val left = (width - size) / 2f + stroke / 2f
        val top = (height - size) / 2f + stroke / 2f
        box.set(left, top, left + size - stroke, top + size - stroke)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = stroke; paint.strokeCap = Paint.Cap.BUTT
        var start = -90f
        values.forEachIndexed { i, v ->
            val full = (v / total * 360.0).toFloat()
            paint.color = colors[i % colors.size]
            canvas.drawArc(box, start, max(0f, full * shown - 1.5f), false, paint)
            start += full * shown
        }
        words(canvas, center, width / 2f, height / 2f + px(4f), k.ink, 11f, Paint.Align.CENTER)
    }
}

/** A subject with the parts it is made of, drawn as a trunk and branches. */
internal class TreeView(private val k: Kit, private val root: String, private val kids: List<String>) : View(k.c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pill = RectF()

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), k.dp(36) + kids.size * k.dp(30))

    private fun drawPill(canvas: Canvas, text: String, x: Float, top: Float, maxWidth: Float, bg: Int, fg: Int) {
        val pad = k.dp(10).toFloat()
        p.textSize = 11.5f * resources.displayMetrics.density
        p.typeface = uiFont(k.c, true)
        val fit = p.breakText(text, true, maxWidth - 2 * pad, null)
        val shown = if (fit < text.length) text.take(max(1, fit - 1)) + "\u2026" else text
        val w = p.measureText(shown) + 2 * pad
        val h = k.dp(24).toFloat()
        pill.set(x, top, x + w, top + h)
        p.style = Paint.Style.FILL; p.color = bg
        canvas.drawRoundRect(pill, h / 2, h / 2, p)
        p.color = fg
        canvas.drawText(shown, x + pad, top + h / 2 - (p.ascent() + p.descent()) / 2, p)
    }

    override fun onDraw(canvas: Canvas) {
        val trunk = k.dp(14).toFloat()
        val line = ColorUtils.setAlphaComponent(k.mute, 110)
        drawPill(canvas, root, 0f, 0f, width.toFloat(), k.accent, k.surface)
        if (kids.isEmpty()) return
        p.style = Paint.Style.STROKE; p.strokeWidth = k.dp(1) * 1.5f; p.color = line
        val firstY = k.dp(36) + k.dp(12).toFloat()
        val lastY = k.dp(36) + (kids.size - 1) * k.dp(30) + k.dp(12).toFloat()
        canvas.drawLine(trunk, k.dp(24).toFloat(), trunk, lastY, p)
        kids.forEachIndexed { i, text ->
            val cy = firstY + i * k.dp(30)
            p.style = Paint.Style.STROKE; p.strokeWidth = k.dp(1) * 1.5f; p.color = line
            canvas.drawLine(trunk, cy, k.dp(30).toFloat(), cy, p)
            drawPill(canvas, text, k.dp(30).toFloat(), cy - k.dp(12), width - k.dp(30).toFloat(), k.soft, k.ink)
        }
    }
}
