package com.tarx.app.executor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import kotlin.math.min

/** The floating Live mark: a still dot ring. */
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

    private val mark by lazy { android.graphics.BitmapFactory.decodeResource(resources, com.tarx.app.R.drawable.orb_ring) }
    private val box = android.graphics.RectF()

    /** The still ring, tinted for the background it sits on. */
    override fun onDraw(c: Canvas) {
        if (bare) return
        val s = min(width, height).toFloat()
        box.set((width - s) / 2f, (height - s) / 2f, (width + s) / 2f, (height + s) / 2f)
        paint.isFilterBitmap = true
        paint.colorFilter = android.graphics.PorterDuffColorFilter(
            if (onLight) Color.BLACK else Color.WHITE, android.graphics.PorterDuff.Mode.SRC_IN)
        c.drawBitmap(mark, null, box, paint)
    }
}
