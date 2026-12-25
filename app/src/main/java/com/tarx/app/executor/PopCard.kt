package com.tarx.app.executor

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.tarx.app.TarxApp

/** A 4:3 card that grows out of the overlay orb and folds back into it. */
internal class PopCard(private val c: Context, private val type: Int, private val page: WebView, private val name: String, private val onClose: () -> Unit) {
    private fun dp(v: Int) = (v * c.resources.displayMetrics.density).toInt()
    private val dm get() = c.resources.displayMetrics
    private val overlay = TarxApp.get(c).overlay
    private val ease = DecelerateInterpolator(1.8f)
    private val pad = dp(16)
    private var width = minOf(dp(336), dm.widthPixels - dp(16))
    private var big = false
    private lateinit var p: WindowManager.LayoutParams
    private lateinit var card: LinearLayout
    private lateinit var mark: OrbView
    private lateinit var root: FrameLayout
    private var start = 1f

    fun show(wm: WindowManager) {
        val style = OverlayStyle.from(TarxApp.get(c).latestPrefs)
        val base = Color.parseColor(com.tarx.app.data.ThemeMode.surface(c, style.bg))
        val light = ColorUtils.calculateLuminance(base) > 0.35
        val ink = Color.parseColor(if (light) "#111827" else "#F2F4F8")
        val spot = overlay.orbSpot() ?: intArrayOf(dm.widthPixels / 2, dp(72), dp(40))
        val accent = overlay.orbAccent ?: runCatching { Color.parseColor(TarxApp.get(c).latestPrefs.accent) }.getOrDefault(Color.parseColor("#6C72F5"))
        val height = width * 3 / 4
        val margin = dp(8)
        fun inside(v: Int) = v.coerceIn(margin, maxOf(margin, dm.widthPixels - width - margin))
        val wanted = spot[0] - dp(21)
        val left = if (inside(wanted) == wanted) wanted else inside(spot[0] - width / 2)
        val top = (spot[1] - dp(16)).coerceIn(margin, maxOf(margin, dm.heightPixels - height - dp(48)))
        val orbX = (spot[0] - left - dp(9)).coerceIn(dp(12), width - dp(30))

        fun label(value: String) = TextView(c).apply {
            text = value; textSize = 11.5f; typeface = uiFont(c, true); setTextColor(ink); gravity = Gravity.CENTER
        }
        val head = FrameLayout(c)
        // title and buttons go wherever the orb is not
        val buttonsLeft = orbX > width - dp(96)
        val buttons = LinearLayout(c).apply {
            addView(label("\u2922").apply { contentDescription = "Resize"; setOnClickListener { resize(wm) } }, dp(32), dp(30))
            addView(label("\u2715").apply { contentDescription = "Close"; setOnClickListener { onClose() } }, dp(32), dp(30))
        }
        head.addView(buttons, FrameLayout.LayoutParams(dp(64), dp(30), if (buttonsLeft) Gravity.START else Gravity.END))
        head.addView(label(name), FrameLayout.LayoutParams(dp(48), dp(30)).apply {
            leftMargin = if (orbX < dp(80)) orbX + dp(24) else orbX - dp(56)
        })
        card = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(base); cornerRadius = dp(if (style.radius == 20) 28 else style.radius.coerceIn(0, 34)).toFloat()
            }
            clipToOutline = true; elevation = dp(8).toFloat()
            addView(head, -1, dp(30))
            addView(page, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        page.setInitialScale(0)
        mark = OrbView(c).apply { this.accent = accent; liveActive = false; onLight = light }
        root = FrameLayout(c).apply {
            setPadding(pad, pad, pad, pad); clipChildren = false; clipToPadding = false
            addView(card, -1, -1)
            addView(mark, FrameLayout.LayoutParams(dp(18), dp(18)).apply { leftMargin = orbX; topMargin = dp(6) })
        }
        @Suppress("DEPRECATION")
        val params = WindowManager.LayoutParams(width + pad * 2, height + pad * 2, type,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT)
        p = params.apply {
            gravity = Gravity.TOP or Gravity.START; x = left - pad; y = top - pad
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN or WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
        }
        var fx = 0f; var fy = 0f; var sx = 0; var sy = 0
        head.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) { fx = e.rawX; fy = e.rawY; sx = p.x; sy = p.y }
            if (e.actionMasked == MotionEvent.ACTION_MOVE) {
                p.x = (sx + e.rawX - fx).toInt().coerceIn(-pad, maxOf(-pad, dm.widthPixels - p.width + pad))
                p.y = (sy + e.rawY - fy).toInt().coerceIn(-pad, dm.heightPixels - dp(100))
                runCatching { wm.updateViewLayout(root, p) }
            }
            true
        }
        wm.addView(root, p)
        start = spot[2].toFloat() / dp(18)
        card.pivotX = (orbX + dp(9)).toFloat(); card.pivotY = dp(15).toFloat()
        card.alpha = 0f; card.scaleX = 0.2f; card.scaleY = 0.2f
        mark.scaleX = start; mark.scaleY = start
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(480L).setInterpolator(ease).start()
        mark.animate().scaleX(1f).scaleY(1f).setDuration(480L).setInterpolator(ease).start()
        overlay.standAside(true)
    }

    private fun resize(wm: WindowManager) {
        big = !big
        p.width = if (big) dm.widthPixels else width + pad * 2
        p.height = if (big) (dm.heightPixels * 0.75f).toInt() else width * 3 / 4 + pad * 2
        if (big) { p.x = 0; p.y = dp(24) }
        runCatching { wm.updateViewLayout(root, p) }
    }

    fun fold(wm: WindowManager?, done: () -> Unit) {
        val end = Runnable { runCatching { wm?.removeView(root) }; done() }
        overlay.standAside(false)
        root.postDelayed({
            val spot = overlay.orbSpot()
            if (spot == null) { root.animate().alpha(0f).setDuration(300L).withEndAction(end).start(); return@postDelayed }
            val at = IntArray(2); mark.getLocationOnScreen(at)
            val dx = spot[0] - (at[0] + mark.width / 2); val dy = spot[1] - (at[1] + mark.height / 2)
            val x = p.x; val y = p.y
            val size = spot[2].toFloat() / dp(18)
            card.animate().alpha(0f).scaleX(0.2f).scaleY(0.2f).setDuration(420L).setInterpolator(ease).start()
            mark.animate().scaleX(size).scaleY(size).setDuration(420L).setInterpolator(ease).start()
            ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 420L; interpolator = ease
                addUpdateListener {
                    val t = it.animatedValue as Float
                    p.x = x + (dx * t).toInt(); p.y = y + (dy * t).toInt()
                    runCatching { wm?.updateViewLayout(root, p) }
                }
            }.start()
            root.postDelayed(end, 460L)
        }, 48L)
    }
}
