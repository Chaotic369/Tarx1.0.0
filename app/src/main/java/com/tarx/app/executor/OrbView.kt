package com.tarx.app.executor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.view.View
import androidx.core.graphics.ColorUtils
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * The floating Live orb: a seamless loop of rendered frames (assets/orb), so it looks exactly like the artwork.
 * Idle, listening, speaking and working change its speed and size; voice level makes it swell.
 */
class OrbView(ctx: Context) : View(ctx) {
    private companion object {
        const val SPILL = 1.3f   // the glow reaches past the view; parents don't clip it
        @Volatile var frames: List<Bitmap>? = null
        private var loading = false

        /** Decodes once, off the main thread; every orb shares the result. */
        @Synchronized fun load(ctx: Context) {
            if (frames != null || loading) return
            loading = true
            val assets = ctx.applicationContext.assets
            Thread {
                frames = runCatching {
                    assets.list("orb")!!.sorted().map { n -> assets.open("orb/$n").use { BitmapFactory.decodeStream(it)!!.apply { setHasMipMap(true) } } }
                }.getOrNull()?.takeIf { it.isNotEmpty() }
                synchronized(this) { loading = false }
            }.start()
        }
    }

    var accent = 0xFF18181B.toInt()
        set(v) { if (field != v) { field = v; recolor(); postInvalidate() } }
    var onLight = true
    var deepBlack = false

    /** 0 idle, 1 listening, 2 speaking, 3 working. */
    @Volatile var mode = 0
        set(v) { if (field != v) { field = v; postInvalidate() } }

    @Volatile var liveActive = false
    @Volatile var strokeMul = 1f
    @Volatile private var level = 0f
    private var swell = 0f   // the voice level, eased, so the orb breathes instead of jumping
    fun push(l: Float) { if (boost(l) > level) level = boost(l) }
    /** The main overlay's orb also listens to the music that is playing and ripples its own lines, like the in-app orb. */
    var musicViz = false
    private var music = 0f
    private var wave = 0f
    private var polledAt = 0L

    private fun listen(now: Long, dt: Float) {
        if (now - polledAt > 30_000_000L) {
            polledAt = now
            val l = com.tarx.app.assistant.OrbAudio.read(context)
            // Idle or listening (Live mode stays in "listening" while a song plays); Tarx's own speech and work keep their motion.
            music = if (mode <= 1 && com.tarx.app.assistant.OrbAudio.audible()) maxOf(boost(l), com.tarx.app.assistant.OrbAudio.kick) else 0f
        }
        if (music > level) level = music
        val fine = if (music > 0f) com.tarx.app.assistant.OrbAudio.detail else 0f
        wave += (fine - wave) * min(1f, dt * if (fine > wave) 30f else 12f)
    }

    private fun boost(l: Float) = (kotlin.math.sqrt(l.coerceIn(0f, 1f)) * 1.35f).coerceAtMost(1f)

    private val base = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val next = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private val dst = RectF()
    // Android 13+: the orb is computed per pixel on the GPU at full resolution. Older phones use the frames.
    private val shader: android.graphics.RuntimeShader? = if (android.os.Build.VERSION.SDK_INT >= 33) runCatching {
        val src = ctx.assets.open("shader/orb.js").bufferedReader().use { it.readText() }.substringAfter('`').substringBeforeLast('`')
        android.graphics.RuntimeShader("uniform float2 uC; uniform float uH; uniform float uT; uniform float uL; uniform float uF;\n" + src +
            "\nhalf4 main(float2 f){ return half4(orb((f-uC)/uH,uT,uL,uF)); }")
    }.onFailure { android.util.Log.e("OrbView", "shader", it) }.getOrNull() else null
    private val live = Paint(Paint.ANTI_ALIAS_FLAG)
    private var flow = 0f
    private val echo = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) }
    private var spin = 0f
    private var pos = 0f
    private var speed = 1f
    private var t = 0f
    private var last = 0L

    init {
        if (shader == null) load(ctx) else live.shader = shader
        recolor()
    }

    /** The artwork is blue. A coloured accent turns its hue; black, white and grey accents keep the blue. */
    private fun recolor() {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(accent, hsl)
        val filter = if (hsl[1] < 0.25f || hsl[2] < 0.15f || hsl[2] > 0.9f) null else {
            val from = FloatArray(3).also { ColorUtils.colorToHSL(Color.rgb(30, 136, 255), it) }
            ColorMatrixColorFilter(hueTurn(hsl[0] - from[0]))
        }
        base.colorFilter = filter; next.colorFilter = filter; echo.colorFilter = filter; live.colorFilter = filter
    }

    private fun hueTurn(deg: Float): ColorMatrix {
        val a = Math.toRadians(deg.toDouble())
        val c = kotlin.math.cos(a).toFloat(); val s = kotlin.math.sin(a).toFloat()
        val r = 0.213f; val g = 0.715f; val b = 0.072f
        return ColorMatrix(floatArrayOf(
            r + c * (1 - r) - s * r, g - c * g - s * g, b - c * b + s * (1 - b), 0f, 0f,
            r - c * r + s * 0.143f, g + c * (1 - g) + s * 0.140f, b - c * b - s * 0.283f, 0f, 0f,
            r - c * r - s * (1 - r), g - c * g + s * g, b + c * (1 - b) + s * b, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        ))
    }

    /** Only the foreground picture is shown: no orb, glow or ring around it. */
    var bare = false
        set(v) { if (field != v) { field = v; invalidate() } }

    override fun onDraw(c: Canvas) {
        if (bare) return
        val size = min(width, height).toFloat()
        if (size <= 0f) return
        val now = System.nanoTime()
        val dt = if (last == 0L) 0.016f else min(0.05f, (now - last) / 1_000_000_000f)
        last = now
        t += dt
        if (musicViz) listen(now, dt)
        level *= exp(-dt * 7f)
        swell += (level - swell) * min(1f, dt * if (level > swell) 22f else 9f)

        val gpu = shader
        // RuntimeShader crashes on a software canvas (some overlay windows draw that way): use the frames there.
        if (gpu != null && android.os.Build.VERSION.SDK_INT >= 33 && c.isHardwareAccelerated) {
            speed += ((when (mode) { 1 -> 1.3f; 2 -> 1.7f; 3 -> 3f; else -> 0.7f }) - speed) * min(1f, dt * 3f)
            flow = (flow + dt * speed) % 628.318f
            val h = size * SPILL / 2f
            gpu.setFloatUniform("uC", width / 2f, height / 2f)
            gpu.setFloatUniform("uH", h)
            gpu.setFloatUniform("uT", flow)
            gpu.setFloatUniform("uL", swell * 2.2f)
            gpu.setFloatUniform("uF", wave)
            c.drawRect(width / 2f - h, height / 2f - h, width / 2f + h, height / 2f + h, live)
            nextFrame()
            return
        }
        val all = frames
        if (all == null) { load(context); postInvalidateDelayed(50L); return }

        val target = when (mode) { 1 -> 1.2f; 2 -> 1.4f; 3 -> 3f; else -> 0.8f } + swell * 0.5f
        speed += (target - speed) * min(1f, dt * 3f)
        pos = (pos + dt * 12f * speed) % all.size   // the frames are 1/12 s apart

        val pulse = when (mode) {
            1 -> sin(t * 3.5f) * 0.03f
            2 -> sin(t * 3.2f) * 0.01f
            3 -> -0.04f + sin(t * 4.5f) * 0.015f
            else -> sin(t * 1.4f) * 0.02f
        }
        val grow = 1f + swell * 0.14f + pulse
        val half = size * SPILL * grow * 0.8f / 2f
        dst.set(width / 2f - half, height / 2f - half, width / 2f + half, height / 2f + half)

        // Blend neighbouring frames so the motion stays smooth at any speed.
        val i = pos.toInt() % all.size
        val f = ((pos - pos.toInt()) * 255).toInt()
        // Working swirls the artwork; other states settle back upright.
        spin = if (mode == 3) (spin + dt * 150f) % 360f else spin + ((if (spin > 180f) 360f else 0f) - spin) * min(1f, dt * 4f)
        val layer = c.saveLayer(dst, null)
        c.save()
        c.rotate(spin, width / 2f, height / 2f)
        base.alpha = 255 - f
        c.drawBitmap(all[i], null, dst, base)
        next.alpha = f
        c.drawBitmap(all[(i + 1) % all.size], null, dst, next)
        c.restore()
        if (mode == 2 || mode == 3) {   // a second copy of the animation, half a loop behind
            c.save()
            c.rotate(if (mode == 3) -spin * 0.7f else 0f, width / 2f, height / 2f)
            if (mode == 3) c.scale(0.82f, 0.82f, width / 2f, height / 2f)
            echo.alpha = if (mode == 3) 140 else 100
            c.drawBitmap(all[(i + all.size / 2) % all.size], null, dst, echo)
            c.restore()
        }
        c.restoreToCount(layer)

        nextFrame()
    }

    /** Every display frame only while something is happening; about 30 fps at rest, to leave the phone free. */
    private fun nextFrame() {
        if (!isAttachedToWindow || visibility != VISIBLE) return
        if (mode == 0 && swell < 0.02f && level < 0.02f) postInvalidateDelayed(33L) else postInvalidateOnAnimation()
    }
}
