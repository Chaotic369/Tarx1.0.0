package com.tarx.app.browser

import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle

/** Lays out one or two browser panes above the Tarx UI. Modes: hidden, half, dual, full. */
class BrowserWorkspace(val activity: ComponentActivity, val top: AiPane, private val bottom: AiPane, private val tarx: View) {
    private val prefs = activity.getSharedPreferences("tarx_workspace", 0)
    private var pct = prefs.getInt("split", 55)
    var mode = "hidden"; private set
    private val handle = View(activity).apply {
        val d = activity.resources.displayMetrics.density
        val grip = GradientDrawable().apply { setColor(0x42FFFFFF); cornerRadius = 999f }
        background = LayerDrawable(arrayOf(ColorDrawable(0xFF000000.toInt()), grip)).apply {
            setLayerSize(1, (36 * d).toInt(), (4 * d).toInt())
            setLayerGravity(1, Gravity.CENTER)
        }
    }

    val view = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(this@BrowserWorkspace.top.view, LinearLayout.LayoutParams(-1, 0, 1f))
        addView(this@BrowserWorkspace.bottom.view, LinearLayout.LayoutParams(-1, 0, 1f))
        addView(handle, LinearLayout.LayoutParams(-1, (12 * activity.resources.displayMetrics.density).toInt()))
        addView(tarx, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    init {
        var lastTap = 0L
        var downX = 0f
        var downY = 0f
        var longFired = false
        val slop = 10f * activity.resources.displayMetrics.density
        val lp = Runnable {
            longFired = true
            handle.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            top.toggleFloatingBar()
        }
        handle.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    if (e.eventTime - lastTap < 300) split(50)
                    lastTap = e.eventTime
                    downX = e.rawX
                    downY = e.rawY
                    longFired = false
                    handle.removeCallbacks(lp)
                    handle.postDelayed(lp, 420L)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (Math.abs(e.rawY - downY) > slop || Math.abs(e.rawX - downX) > slop) {
                        handle.removeCallbacks(lp)
                    }
                    if (!longFired) {
                        val at = IntArray(2).also { view.getLocationOnScreen(it) }
                        split(((e.rawY - at[1]) * 100 / view.height).toInt())
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> handle.removeCallbacks(lp)
            }
            true
        }
        top.onHide = { set("hidden") }
        top.onFull = { set(if (mode == "full") "half" else "full") }
        bottom.onHide = { set("half") }
        set("hidden")
    }

    private fun weight(v: View, w: Int) {
        (v.layoutParams as LinearLayout.LayoutParams).weight = w.toFloat()
        v.requestLayout()
    }

    fun split(p: Int) {
        pct = p.coerceIn(20, 85)
        prefs.edit().putInt("split", pct).apply()
        if (mode == "half") { weight(top.view, pct); weight(tarx, 100 - pct) }
    }

    fun set(m: String) {
        mode = m
        if (m != "hidden" && top.view.visibility != View.VISIBLE) top.show()
        if (m == "dual") bottom.show(if (top.current == "Claude") "Gemini" else "Claude")
        top.view.visibility = if (m == "hidden") View.GONE else View.VISIBLE
        bottom.view.visibility = if (m == "dual") View.VISIBLE else View.GONE
        handle.visibility = if (m == "half") View.VISIBLE else View.GONE
        tarx.visibility = if (m == "hidden" || m == "half") View.VISIBLE else View.GONE
        weight(top.view, if (m == "half") pct else 1)
        weight(bottom.view, 1)
        weight(tarx, if (m == "half") 100 - pct else 1)
        // Full screen also hides the status and navigation bars; a swipe from the edge shows them for a moment.
        val bars = androidx.core.view.WindowCompat.getInsetsController(activity.window, view)
        bars.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        val types = androidx.core.view.WindowInsetsCompat.Type.systemBars()
        if (m == "full") bars.hide(types) else bars.show(types)
    }

    fun swap() {
        val first = view.getChildAt(0)
        view.removeViewAt(0)
        view.addView(first, 1)
    }

    fun isOnScreen() = activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    fun paneFor(name: String) = if (mode == "dual" && bottom.current.equals(name, true)) bottom else top

    fun nextAccount() {
        if (!top.nextAccount()) return
        if (mode == "dual") bottom.show()
    }

    fun back(): Boolean {
        if (mode == "dual" && bottom.back()) return true
        if (top.back()) return true
        if (mode == "full") { set("half"); return true }
        return false
    }
}
