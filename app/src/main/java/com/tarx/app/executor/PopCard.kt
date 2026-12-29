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

/**
 * The floating-browser card layout for another page: the overlay grows into the card around its own orb, which only
 * gets smaller where it is. Title, minimise, resize and close share the orb's row. When a task ends and the card was
 * never touched, it folds back into the normal overlay.
 */
internal class PopCard(private val c: Context, private val type: Int, private val page: WebView, private val name: String,
                       private val onClose: () -> Unit, private val onIdle: () -> Unit) {
    private fun dp(v: Int) = (v * c.resources.displayMetrics.density).toInt()
    private val dm get() = c.resources.displayMetrics
    private val overlay = TarxApp.get(c).overlay
    private val ease = DecelerateInterpolator(1.8f)
    private val pad = dp(20)   // room around the card for its shadow
    private val width get() = minOf(dp(360), dm.widthPixels - dp(24))
    private val pageHeight get() = (dm.heightPixels * 0.5f).toInt().coerceAtMost(dp(460))
    private var big = false
    private var kept = false
    private var folded = false
    private lateinit var p: WindowManager.LayoutParams
    private lateinit var card: LinearLayout
    private lateinit var mark: OrbView
    private lateinit var root: FrameLayout
    private lateinit var heading: TextView

    private val leave = Runnable { if (!kept && !big && !folded) onIdle() }

    /** A task is working on the card. */
    fun busy() { root.post { root.removeCallbacks(leave) } }
    /** The task is done: go back to the normal overlay shortly, unless the person is using the card. */
    fun idle() { root.post { root.removeCallbacks(leave); if (!kept) root.postDelayed(leave, STAY_MS) } }
    /** Asked for by name, touched or editing: stays until closed. */
    fun keep() { kept = true; root.post { root.removeCallbacks(leave) } }

    /** The overlay card's own fill, opacity, corner and outline. */
    private fun skin() = GradientDrawable().apply {
        val style = OverlayStyle.from(TarxApp.get(c).latestPrefs)
        val surface = Color.parseColor(com.tarx.app.data.ThemeMode.surface(c, style.bg))
        setColor(ColorUtils.setAlphaComponent(surface, style.opacity.coerceIn(0, 100) * 255 / 100))
        cornerRadius = dp(if (style.radius == 20) 24 else style.radius.coerceIn(0, 34)).toFloat()
        if (style.outline) setStroke(dp(1), overlay.edgeColor())
    }

    /** Settings changed while the card is open. */
    fun restyle() { root.post { card.background = skin() } }

    fun show(wm: WindowManager) {
        val style = OverlayStyle.from(TarxApp.get(c).latestPrefs)
        val surface = Color.parseColor(com.tarx.app.data.ThemeMode.surface(c, style.bg))
        val light = ColorUtils.calculateLuminance(surface) > 0.35
        val ink = Color.parseColor(if (light) "#111827" else "#F2F4F8")
        val mute = Color.parseColor(if (light) "#4B5263" else "#A7AFC2")
        val accent = overlay.orbAccent ?: runCatching { Color.parseColor(TarxApp.get(c).latestPrefs.accent) }.getOrDefault(Color.parseColor("#EA580C"))

        // Lay the card out around the overlay orb, so the orb itself never moves.
        val spot = overlay.orbSpot() ?: intArrayOf(dm.widthPixels / 2, dp(72), dp(40))
        val margin = dp(8)
        fun inside(v: Int) = v.coerceIn(margin, maxOf(margin, dm.widthPixels - width - margin))
        val wanted = spot[0] - dp(26)
        val left = if (inside(wanted) == wanted) wanted else inside(spot[0] - width / 2)
        val orbX = (spot[0] - left - dp(ORB / 2)).coerceIn(dp(15), width - dp(37))
        val below = overlay.surfaceBounds()?.let { it.bottom + dp(6) }
        val top = (below ?: (spot[1] - dp(HEAD / 2))).coerceIn(margin, maxOf(margin, dm.heightPixels - pageHeight - dp(80)))

        heading = TextView(c).apply {
            text = name; textSize = 13f; typeface = uiFont(c, true); setTextColor(ink)
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; includeFontPadding = false; gravity = Gravity.CENTER_VERTICAL
        }
        fun button(path: String, label: String, tap: () -> Unit) = FrameLayout(c).apply {
            addView(SvgIconView(c, path, filled = false).apply { setColor(mute) }, FrameLayout.LayoutParams(dp(12), dp(12), Gravity.CENTER))
            contentDescription = label; setOnClickListener { tap() }
        }
        // plain icons close together, straight on the card: no fill of their own
        val buttons = LinearLayout(c).apply {
            addView(button("M6,12 H18", "Minimise") { keep(); page.visibility = if (page.visibility == View.VISIBLE) View.GONE else View.VISIBLE }, dp(28), dp(26))
            addView(button("M14,5 H19 V10 M19,5 L13,11 M10,19 H5 V14 M5,19 L11,13", "Resize") { keep(); resize(wm) }, dp(28), dp(26))
            addView(button("M7,7 L17,17 M17,7 L7,17", "Close") { onClose() }, dp(28), dp(26))
        }
        // title and buttons go wherever the orb is not
        fun slot(x: Int, w: Int) = FrameLayout.LayoutParams(maxOf(0, w), dp(HEAD)).apply { leftMargin = x }
        val buttonsLeft = orbX > width - dp(124)
        val head = FrameLayout(c)
        head.addView(heading, when {
            buttonsLeft -> slot(dp(104), orbX - dp(112))
            orbX < dp(60) -> slot(orbX + dp(ORB + 10), width - orbX - dp(ORB + 108))
            else -> slot(dp(16), orbX - dp(24))
        })
        // read the card width out here: inside LayoutParams.apply, "width" is the buttons' own width
        val buttonsX = if (buttonsLeft) dp(12) else width - dp(94)
        head.addView(buttons, FrameLayout.LayoutParams(dp(84), dp(26)).apply {
            leftMargin = buttonsX; topMargin = dp((HEAD - 26) / 2)
        })

        card = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            background = skin()
            clipToOutline = true; elevation = dp(14).toFloat()
            // the fill can be see-through, which would fade the shadow: give the outline its own strength
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    val r = OverlayStyle.from(TarxApp.get(c).latestPrefs).radius
                    outline.setRoundRect(0, 0, view.width, view.height, dp(if (r == 20) 24 else r.coerceIn(0, 34)).toFloat())
                    outline.alpha = 0.9f
                }
            }
            addView(head, -1, dp(HEAD))
            addView(page, LinearLayout.LayoutParams(-1, pageHeight))
        }
        page.setInitialScale(0)
        mark = OrbView(c).apply { this.accent = accent; liveActive = true; onLight = light }
        mark.elevation = dp(15).toFloat()   // above the card (14dp), or the card covers the orb
        root = object : FrameLayout(c) {
            override fun dispatchTouchEvent(e: MotionEvent): Boolean {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) keep()
                return super.dispatchTouchEvent(e)
            }
        }.apply {
            setPadding(pad, pad, pad, pad); clipChildren = false; clipToPadding = false
            addView(card, -1, -2)
            addView(mark, FrameLayout.LayoutParams(dp(ORB), dp(ORB)).apply { leftMargin = orbX; topMargin = dp((HEAD - ORB) / 2) })
        }
        @Suppress("DEPRECATION")
        val params = WindowManager.LayoutParams(width + pad * 2, -2, type,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT)
        p = params.apply {
            gravity = Gravity.TOP or Gravity.START; x = left - pad; y = top - pad
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN or WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN
        }
        var fx = 0f; var fy = 0f; var sx = 0; var sy = 0
        head.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) { fx = e.rawX; fy = e.rawY; sx = p.x; sy = p.y }
            if (e.actionMasked == MotionEvent.ACTION_MOVE && kotlin.math.abs(e.rawX - fx) + kotlin.math.abs(e.rawY - fy) >= dp(8)) {
                p.x = (sx + e.rawX - fx).toInt().coerceIn(-pad, maxOf(-pad, dm.widthPixels - p.width + pad))
                p.y = (sy + e.rawY - fy).toInt().coerceIn(-pad, dm.heightPixels - dp(100))
                runCatching { wm.updateViewLayout(root, p) }
            }
            true
        }
        wm.addView(root, p)
        // the card grows out of the orb while the orb shrinks in place: only scale and fade, no relayout
        val start = spot[2].toFloat() / dp(ORB)
        card.pivotX = (orbX + dp(ORB / 2)).toFloat(); card.pivotY = dp(HEAD / 2).toFloat()
        card.alpha = 0f; card.scaleX = 0.2f; card.scaleY = 0.2f
        mark.scaleX = start; mark.scaleY = start
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(480L).setInterpolator(ease).withLayer().start()
        mark.animate().scaleX(1f).scaleY(1f).setDuration(480L).setInterpolator(ease).start()
        overlay.standAside(true)
    }

    private fun resize(wm: WindowManager) {
        big = !big
        page.visibility = View.VISIBLE
        page.layoutParams.height = if (big) (dm.heightPixels * 0.7f).toInt() else pageHeight
        p.width = if (big) dm.widthPixels else width + pad * 2
        if (big) { p.x = 0; p.y = dp(24) }
        page.requestLayout()
        runCatching { wm.updateViewLayout(root, p) }
    }

    /** The card folds back into the orb and the normal overlay returns. */
    fun fold(wm: WindowManager?, done: () -> Unit) {
        folded = true
        root.removeCallbacks(leave)
        val end = Runnable { runCatching { wm?.removeView(root) }; done() }
        overlay.standAside(false)
        // read the orb again once the overlay is back: it may have folded or opened meanwhile
        root.postDelayed({
            val spot = overlay.orbSpot()
            if (spot == null) { root.animate().alpha(0f).setDuration(300L).withEndAction(end).start(); return@postDelayed }
            val at = IntArray(2); mark.getLocationOnScreen(at)
            val dx = spot[0] - (at[0] + mark.width / 2); val dy = spot[1] - (at[1] + mark.height / 2)
            val x = p.x; val y = p.y
            val size = spot[2].toFloat() / dp(ORB)
            card.animate().alpha(0f).scaleX(0.2f).scaleY(0.2f).setDuration(420L).setInterpolator(ease).withLayer().start()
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

    private companion object {
        const val STAY_MS = 4_000L
        const val ORB = 22    // dp: the orb in the card
        const val HEAD = 44   // dp: the title row
    }
}
