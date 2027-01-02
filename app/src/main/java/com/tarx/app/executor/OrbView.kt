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
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** The floating Live mark: the home screen's particle vortex (assets/ui/orb.js): same fine dots and loose motes, only fewer of them. */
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
    private var vel = 0f
    private var target = 0f
    private var hit = 0f
    private var kickWas = 0f
    private var slow = 0f
    private var detail = 0f
    private var sharp = 0f
    private var spin = 0f
    private var flow = 0f
    private var p1 = 0f
    private var p2 = 0f
    private var p3 = 0f
    private var hf = 0f
    private var bp = 0f
    private val hist = FloatArray(32)
    private var last = 0L
    private var polled = 0L
    private val waveAt = FloatArray(4)
    private val waveSize = FloatArray(4)
    private var pts = FloatArray(0)
    // loose motes, as on the home orb: angle (turns), place in the flow, seed
    private val dust = java.util.Random(7).let { rnd -> FloatArray(150 * 3) { rnd.nextFloat() } }

    private fun hear(now: Long) {
        if (now - polled < 33L) return
        polled = now
        val y = (sqrt(OrbAudio.read(context)) * 1.9f).coerceIn(0f, 1f)
        val kick = OrbAudio.kick
        sharp = OrbAudio.detail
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
        val working = mode == OverlayManager.ORB_WORKING
        var want = target
        if (want < .02f && working) want = .18f + .12f * sin(now % 100_000L / 160f)
        val rising = want > level
        vel += ((want - level) * (if (rising) 260f else 90f) - vel * (if (rising) 23f else 15f)) * dt
        level = (level + vel * dt).coerceIn(0f, 1f)
        hit *= exp(-dt * 5f)
        detail += (sharp - detail) * (1f - exp(-dt * 12f))
        val turn = (2 * PI).toFloat()
        spin = (spin + dt * (.07f + level * .28f + if (working) .9f else 0f)) % (turn * 20)
        flow = (flow + dt * (.045f + level * .13f + hit * .08f + if (working) .08f else 0f)) % 1f
        bp = (bp + dt * (1.1f + level * 2.2f)) % (turn * 50)
        val sw = sin(bp * .4f) * .55f
        val q = dt * (1.1f + level * 6f)
        p1 = (p1 + q) % turn; p2 = (p2 + q * 1.3f) % turn; p3 = (p3 + q * .7f) % turn
        hf += dt * 30f
        while (hf >= 1f) { hf -= 1f; System.arraycopy(hist, 0, hist, 1, hist.size - 1); hist[0] = level }

        val big = min(width, height) > 80 * resources.displayMetrics.density
        val spokes = if (big) 88 else 56
        val rings = if (big) 18 else 14
        if (pts.size != spokes * 2) pts = FloatArray(spokes * 2)
        val r = min(width, height) / 2f
        val cx = width / 2f
        val cy = height / 2f
        paint.color = if (onLight) Color.BLACK else Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        val hole = .50f + sin(now % 5_654_866L / 900f) * .016f + level * .09f + hit * .06f
        for (j in 0 until rings) {
            val z = (j.toFloat() / rings + flow) % 1f
            val x = (z * 29f - hf).coerceIn(0f, 30f)
            val i0 = x.toInt()
            val e = hist[i0] + (hist[i0 + 1] - hist[i0]) * (x - i0)
            var lift = 0f
            for (w in waveSize.indices) if (waveSize[w] > 0f) lift = max(lift, waveSize[w] * max(0f, 1f - abs(z - waveAt[w]) * 7f))
            val base = hole + z.pow(1.35f) * (.82f + e * .22f) + lift * .075f + sin(z * 7f - bp) * (.02f + level * .03f) * (.6f + z) + hit * .04f * (1f - z)
            val give = min(1f, (z + .12f) / .45f)
            for (i in 0 until spokes) {
                val s = (i + (j % 2) * .5f) / spokes * turn
                val ang = s + spin * .4f + sw * (.3f + z * .7f) + z * .5f
                val wa = s + spin * .35f
                val wave = (sin(wa * 3 + p1 + z * 3) + sin(wa * 5 - p2 + z * 6) + sin(wa * 8 + p3 - z * 9)) / 3f
                val fine = sin(wa * 19 + p2 * 3 - z * 22) * detail
                val d = min(r * (base + (wave * (.042f + e * .26f) + fine * .035f) * give), r * 1.6f)   // stays inside the overlay window
                pts[i * 2] = cx + cos(ang) * d
                pts[i * 2 + 1] = cy + sin(ang) * d
            }
            val fade = min(1f, z / .07f) * (1f - ((z - .62f) / .38f).coerceIn(0f, 1f))
            paint.alpha = ((fade * (.65f + .3f * (1f - z) + e * .4f + lift * .6f)).coerceIn(0f, 1f) * 255).toInt()
            // the home orb's dot size; a small view needs a little more to stay visible
            paint.strokeWidth = max(1f, r * (.010f + .030f * z.pow(1.3f)) * (if (big) 1f else 1.6f) * (1f + e * .35f + lift * .7f + level * .15f))
            c.drawPoints(pts, paint)
        }
        val motes = if (big) 150 else 50
        for (k in 0 until motes) {
            val a = dust[k * 3]
            val seed = dust[k * 3 + 2]
            val z = (dust[k * 3 + 1] + flow * (1 + (seed * 3).toInt())) % 1f
            val ang = a * turn + spin * .4f + sw * (.3f + z * .7f) + z * .5f + sin(p1 + seed * 40f) * .06f
            val d = min(r * (hole + z.pow(1.35f) * .82f + (seed * 13.7f % 1f - .5f) * .16f), r * 1.6f)
            val fade = min(1f, z / .07f) * (1f - ((z - .62f) / .38f).coerceIn(0f, 1f))
            paint.alpha = (fade * .4f * 255).toInt()
            paint.strokeWidth = max(1f, r * (.010f + .030f * z.pow(1.3f)) * (if (big) 1f else 1.6f) * (.5f + seed * .9f))
            c.drawPoint(cx + cos(ang) * d, cy + sin(ang) * d, paint)
        }
        var waving = false
        for (w in waveSize.indices) if (waveSize[w] > 0f) { waveAt[w] += dt * 1.5f; if (waveAt[w] >= 1.15f) waveSize[w] = 0f else waving = true }
        // full speed while something is heard or happening, a calm flow otherwise
        if (level > .03f || waving || mode != OverlayManager.ORB_IDLE) postInvalidateOnAnimation() else postInvalidateDelayed(33L)
    }
}
