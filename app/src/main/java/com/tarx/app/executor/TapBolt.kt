package com.tarx.app.executor

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.*
import android.media.*
import android.os.*
import android.view.View
import android.view.WindowManager
import kotlin.math.*
import kotlin.random.Random

/** A thin lightning bolt from the floating orb to every spot Tarx touches. Never takes touches, never delays one. */
object TapBolt {
    private const val LIFE = 1600L
    private val main by lazy { Handler(Looper.getMainLooper()) }
    val orbs = LinkedHashSet<View>()
    private class Bolt(val trunk: Path, val twigs: Path, val born: Long)
    private val bolts = ArrayList<Bolt>()
    private var view: View? = null
    private var lastX = 0f
    private var lastY = 0f
    private var lastAt = 0L

    fun strike(x: Float, y: Float) {
        if (true) return   // tap effect removed
        val s = TarxAccessibilityService.instance ?: return
        if (!TouchViz.enabled(s)) return
        main.post { runCatching { add(s, x, y) } }
    }

    /** Removes bolts at once, so they never show in Tarx's own screenshots. */
    fun clear() {
        val run = Runnable {
            bolts.clear()
            view?.let { v -> runCatching { v.context.getSystemService(WindowManager::class.java).removeViewImmediate(v) } }
            view = null
        }
        if (Looper.myLooper() == Looper.getMainLooper()) run.run() else main.post(run)
    }

    private fun add(s: AccessibilityService, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        // One touch can be reported twice (tap marker and gesture): one bolt, one crack.
        if (now - lastAt < 250 && hypot(x - lastX, y - lastY) < 48f) return
        lastX = x; lastY = y; lastAt = now
        val m = s.resources.displayMetrics
        val from = PointF(m.widthPixels / 2f, m.heightPixels * 0.9f)
        orbs.firstOrNull { it.isShown && it.width > 0 }?.let {
            val at = IntArray(2); it.getLocationOnScreen(at)
            from.set(at[0] + it.width / 2f, at[1] + it.height / 2f)
        }
        val len = hypot(x - from.x, y - from.y)
        val line = jag(from, PointF(x, y), len * 0.19f, 6)
        val twigs = Path()
        repeat(4) {
            val i = Random.nextInt(3, line.size - 8)
            val a = line[i]; val q = line[i + 6]
            val angle = atan2(q.y - a.y, q.x - a.x) + (if (Random.nextBoolean()) 1 else -1) * (0.35f + Random.nextFloat() * 0.7f)
            val l = len * (0.05f + Random.nextFloat() * 0.13f) * (1f - i / 85f)
            trace(twigs, jag(a, PointF(a.x + cos(angle) * l, a.y + sin(angle) * l), l * 0.4f, 4))
        }
        bolts.add(Bolt(Path().also { trace(it, line) }, twigs, now))
        crack(s)
        if (view == null) show(s) else view?.invalidate()
    }

    private fun jag(a: PointF, b: PointF, d: Float, depth: Int): List<PointF> {
        if (depth == 0) return listOf(a, b)
        val dx = b.x - a.x; val dy = b.y - a.y
        val l = hypot(dx, dy).coerceAtLeast(1f); val o = (Random.nextFloat() - 0.5f) * d
        val mid = PointF((a.x + b.x) / 2f - dy / l * o, (a.y + b.y) / 2f + dx / l * o)
        return jag(a, mid, d * 0.54f, depth - 1) + jag(mid, b, d * 0.54f, depth - 1).drop(1)
    }

    private fun trace(p: Path, pts: List<PointF>) {
        p.moveTo(pts[0].x, pts[0].y)
        for (i in 1 until pts.size) p.lineTo(pts[i].x, pts[i].y)
    }

    private fun show(s: AccessibilityService) {
        val dp = s.resources.displayMetrics.density
        val v = object : View(s) {
            val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
            val at = IntArray(2)
            fun line(c: Canvas, p: Path, color: Int, alpha: Float, width: Float) {
                pen.color = color; pen.alpha = (alpha * 255).toInt(); pen.strokeWidth = width * dp
                c.drawPath(p, pen)
            }
            override fun onDraw(c: Canvas) {
                val t = SystemClock.uptimeMillis()
                getLocationOnScreen(at); c.translate(-at[0].toFloat(), -at[1].toFloat())
                bolts.removeAll { t - it.born >= LIFE }
                for (b in bolts) {
                    val a = (1f - (t - b.born).toFloat() / LIFE).pow(1.5f)
                    line(c, b.trunk, 0xFFE9A8F5.toInt(), a * 0.4f, 1.1f)
                    line(c, b.trunk, Color.WHITE, a * 0.85f, 0.5f)
                    line(c, b.twigs, 0xFFE9A8F5.toInt(), a * 0.6f, 0.4f)
                }
                if (bolts.isNotEmpty()) postInvalidateOnAnimation() else main.post { if (bolts.isEmpty()) clear() }
            }
        }
        val lp = WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT)
        if (Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        s.getSystemService(WindowManager::class.java).addView(v, lp)
        view = v
    }

    private var sound: AudioTrack? = null

    /** A quiet 0.2 s static crack. Silent and vibrate modes stay silent. */
    private fun crack(c: Context) = runCatching {
        if (c.getSystemService(AudioManager::class.java).ringerMode != AudioManager.RINGER_MODE_NORMAL) return@runCatching
        val track = sound ?: run {
            val rate = 22050
            var prev = 0f; var gate = 1f
            val data = ShortArray(rate / 5) { i ->
                if (i % 90 == 0) gate = if (Random.nextBoolean()) 0.15f else 1f
                val w = Random.nextFloat() * 2f - 1f
                val out = (w - prev * 0.7f) * gate * exp(-i * 14f / rate) * 0.25f
                prev = w
                (out * 32767).toInt().toShort()
            }
            AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(data.size * 2).build()
                .also { it.write(data, 0, data.size); sound = it }
        }
        track.stop(); track.reloadStaticData(); track.play()
    }
}
