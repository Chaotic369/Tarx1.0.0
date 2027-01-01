package com.tarx.app.executor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import kotlin.math.min

/** The floating Live mark: a dotted sphere, animated only while a session is busy. */
class OrbView(ctx: Context) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    var accent = 0
    var onLight = true
        set(v) { if (field != v) { field = v; postInvalidate() } }
    var deepBlack = false

    /** 0 idle, 1 listening, 2 speaking, 3 working. */
    @Volatile var mode = 0
        set(v) { if (field != v) { field = v; postInvalidate() } }

    @Volatile var liveActive = false
    @Volatile var strokeMul = 1f
    var musicViz = false
    var bare = false
        set(v) { if (field != v) { field = v; invalidate() } }

    /** Voice level is ignored: nothing moves. */
    fun push(@Suppress("UNUSED_PARAMETER") l: Float) {}

    override fun onAttachedToWindow() { super.onAttachedToWindow(); TapBolt.orbs.add(this) }
    override fun onDetachedFromWindow() { TapBolt.orbs.remove(this); super.onDetachedFromWindow() }

    private var phase = 0f

    /** A small dotted sphere. It turns only while Tarx is busy; idle it is drawn once. */
    override fun onDraw(c: Canvas) {
        if (bare) return
        val s = min(width, height).toFloat()
        val x = width / 2f; val y = height / 2f; val r = s * 0.42f
        paint.color = if (onLight) Color.BLACK else Color.WHITE
        for (i in 1..8) {
            val v = i / 9f * Math.PI.toFloat()
            val ring = kotlin.math.sin(v)
            val n = maxOf(4, (18 * ring).toInt())
            for (j in 0 until n) {
                val u = j * 6.2832f / n + phase
                val z = ring * kotlin.math.sin(u)
                // working: the dots scatter and gather
                val spread = if (mode == 3) 0.75f + 0.35f * kotlin.math.sin(phase * 2 + i * j) else 1f
                paint.alpha = (64 + 191 * (z + 1) / 2).toInt().coerceIn(0, 255)
                c.drawCircle(x + ring * kotlin.math.cos(u) * r * spread, y - kotlin.math.cos(v) * r * spread, s * if (z > 0) 0.028f else 0.018f, paint)
            }
        }
        paint.alpha = 255
        if (mode != 0) { phase += 0.09f; postInvalidateDelayed(80) }
    }
}
