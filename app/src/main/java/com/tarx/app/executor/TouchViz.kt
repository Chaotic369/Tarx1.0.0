package com.tarx.app.executor

import android.accessibilityservice.GestureDescription.StrokeDescription
import android.content.Context
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.WindowManager

/** Draws every finger Tarx moves. Never takes touches. "hide touches" turns it off. */
object TouchViz {
    private val main = Handler(Looper.getMainLooper())
    private class Seg(val path: Path, val from: Long, val dur: Long)
    private val segs = mutableListOf<Seg>()
    private var view: View? = null
    private fun prefs(c: Context) = c.getSharedPreferences("touch_viz", Context.MODE_PRIVATE)
    fun enabled(c: Context) = false
    fun set(c: Context, on: Boolean) = prefs(c).edit().putBoolean("on", on).apply()

    fun show(strokes: List<StrokeDescription>) {
        if (true) return   // swipe trail removed
        val s = TarxAccessibilityService.instance ?: return
        if (!enabled(s)) return
        main.post {
            val now = SystemClock.uptimeMillis()
            strokes.forEach {
                val m = PathMeasure(it.path, false); val p = FloatArray(2)
                if (m.getPosTan(0f, p, null)) TapBolt.strike(p[0], p[1])
                // Swipes and drags also keep their trail; a tap is just the bolt.
                if (m.length > 30f) segs.add(Seg(Path(it.path), now + it.startTime, it.duration))
            }
            if (view != null || segs.isEmpty()) return@post
            val wm = s.getSystemService(WindowManager::class.java)
            val v = object : View(s) {
                val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xAA4F8CFF.toInt(); style = Paint.Style.STROKE; strokeWidth = 14f; strokeCap = Paint.Cap.ROUND }
                val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC4F8CFF.toInt() }
                override fun onDraw(c: Canvas) {
                    val t = SystemClock.uptimeMillis()
                    val o = IntArray(2); getLocationOnScreen(o); c.translate(-o[0].toFloat(), -o[1].toFloat())
                    segs.removeAll { t > it.from + it.dur + 500 }
                    for (g in segs) {
                        if (t < g.from) continue
                        val m = PathMeasure(g.path, false)
                        val d = m.length * ((t - g.from).toFloat() / g.dur).coerceIn(0f, 1f)
                        val part = Path(); m.getSegment(0f, d, part, true); c.drawPath(part, line)
                        val p = FloatArray(2); if (m.getPosTan(d, p, null)) c.drawCircle(p[0], p[1], 30f, dot)
                    }
                    if (segs.isNotEmpty()) postInvalidateOnAnimation()
                    else main.post { if (segs.isEmpty()) { runCatching { wm.removeView(this) }; view = null } }
                }
            }
            val lp = WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
            runCatching { wm.addView(v, lp); view = v }
        }
    }
}
