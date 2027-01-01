package com.tarx.app.executor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import com.tarx.app.assistant.OrbAudio
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** The floating Live mark: the home screen's live dot ring (assets/ui/orb.js), with fewer, larger dots for its small size. */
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

    /** The level is read from [OrbAudio] while drawing; this only wakes the ring at once. */
    fun push(@Suppress("UNUSED_PARAMETER") l: Float) { postInvalidate() }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); TapBolt.orbs.add(this) }
    override fun onDetachedFromWindow() { TapBolt.orbs.remove(this); super.onDetachedFromWindow() }
    override fun onVisibilityAggregated(isVisible: Boolean) { super.onVisibilityAggregated(isVisible); if (isVisible) invalidate() }

    private var level = 0f
    private var target = 0f
    private var hit = 0f
    private var kickWas = 0f
    private var slow = 0f
    private var detail = 0f
    private var spin = 0f
    private var phase = 0f
    private var last = 0L
    private var polled = 0L
    private val waveAt = FloatArray(4)
    private val waveSize = FloatArray(4)

    private fun hear(now: Long) {
        if (now - polled < 40L) return
        polled = now
        val y = (sqrt(OrbAudio.read(context)) * 1.9f).coerceIn(0f, 1f)
        val kick = OrbAudio.kick
        detail = OrbAudio.detail
        val beat = max(if (kick > .15f) kick else 0f, ((y - slow - .12f) * 2.2f).coerceIn(0f, 1f))
        if (beat > .2f && beat > kickWas + .08f) {
            hit = max(hit, beat)
            val free = waveSize.indexOfFirst { it == 0f }
            if (free >= 0) { waveSize[free] = beat; waveAt[free] = 0f }
        }
        kickWas = beat; slow += (y - slow) * .18f; target = y
    }

    override fun onDraw(c: Canvas) {
        if (bare) return
        val now = SystemClock.uptimeMillis()
        val dt = if (last == 0L) .016f else min(.05f, (now - last) / 1000f)
        last = now
        hear(now)
        var want = target
        if (want < .02f && mode == OverlayManager.ORB_WORKING) want = .18f + .12f * sin(now % 100_000L / 160f)
        level += (want - level) * (1f - exp(-dt * if (want > level) 30f else 8f))
        hit *= exp(-dt * 6f)
        spin += dt * (.12f + level * .9f + if (mode == OverlayManager.ORB_WORKING) 1.2f else 0f)
        phase += dt * (2f + level * 9f)

        val big = min(width, height) > 80 * resources.displayMetrics.density
        val spokes = if (big) 72 else 36
        val rows = if (big) 11 else 5
        val dot = if (big) .019f else .055f
        val r = min(width, height) / 2f
        val cx = width / 2f
        val cy = height / 2f
        paint.color = if (onLight) Color.BLACK else Color.WHITE
        val breath = sin(now % 5_654_866L / 900f) * .018f
        val inner = r * (.44f + breath + level * .1f + hit * .1f)
        val band = r * (.52f + level * .22f + hit * .1f)
        val turn = (2 * PI).toFloat()
        for (i in 0 until spokes) {
            val a = i.toFloat() / spokes * turn + spin * .25f
            val wave = (sin(a * 3 + phase) + sin(a * 5 - phase * 1.3f) + sin(a * 8 + phase * .7f)) / 3f
            val push = 1f + wave * (.04f + level * .6f) + hit * .1f + detail * .16f * sin(i * 2.4f + phase * 3)
            val ca = cos(a)
            val sa = sin(a)
            for (j in 0 until rows) {
                val t = j.toFloat() / (rows - 1)
                val d = min(inner + t * band * push, r * 1.6f)   // stays inside the overlay window
                var lift = 0f
                for (w in waveSize.indices) if (waveSize[w] > 0f) lift = max(lift, waveSize[w] * max(0f, 1f - abs(t - waveAt[w]) * 5f))
                paint.alpha = (((1f - t * .68f) + level * .2f + lift * .35f).coerceIn(0f, 1f) * 255).toInt()
                c.drawCircle(cx + ca * d, cy + sa * d, r * dot * (1f - t * .55f) * (1f + level * .45f + hit * .3f + lift * .6f), paint)
            }
        }
        var waving = false
        for (w in waveSize.indices) if (waveSize[w] > 0f) { waveAt[w] += dt * 2.4f; if (waveAt[w] >= 1.2f) waveSize[w] = 0f else waving = true }
        // full speed while something is heard or happening, gentle breathing otherwise
        if (level > .03f || waving || mode != OverlayManager.ORB_IDLE) postInvalidateOnAnimation() else postInvalidateDelayed(50L)
    }
}
