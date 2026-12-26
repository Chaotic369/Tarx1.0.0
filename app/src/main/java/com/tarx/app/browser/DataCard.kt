package com.tarx.app.browser

import android.app.Activity
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import org.json.JSONObject

/** The same small card inside the Tarx screen, used without the overlay permission. A tap outside or 7 idle seconds closes it. */
class DataCard(private val a: Activity, private val onFull: (String) -> Unit, private val onClose: () -> Unit) {
    companion object {
        /** Readable lines from the page itself, without menus, addresses or repeats. */
        fun excerpt(d: JSONObject, max: Int): String = d.optString("text").split('\n').map { it.trim() }
            .filter { it.length >= 40 && !it.startsWith("http") }.distinct().joinToString("\n\n").take(max)
    }

    private var heading = ""
    private var data: JSONObject? = null
    private val dismiss = Runnable { onClose() }

    /** Full screen and see-through: whatever is tapped outside the card closes it. */
    val view: FrameLayout = object : FrameLayout(a) {
        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) removeCallbacks(dismiss)
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) arm()
            return super.dispatchTouchEvent(e)
        }
    }.apply {
        visibility = View.GONE
        isClickable = true
        setOnClickListener { onClose() }
    }

    fun layoutParams() = FrameLayout.LayoutParams(-1, -1)

    private fun arm(ms: Long = 7_000L) { view.removeCallbacks(dismiss); if (view.visibility == View.VISIBLE) view.postDelayed(dismiss, ms) }

    private fun put(idle: Long) {
        if (heading.isEmpty()) return
        val k = Kit(a)
        val ui = CardUi(k, onFull, onClose)
        val card = data?.let { ui.build(heading, it, k.dp(250)) } ?: ui.loading(heading, "")
        view.removeAllViews()
        view.addView(card, FrameLayout.LayoutParams(k.dp(256), -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = k.dp(120) })
        view.visibility = View.VISIBLE
        arm(idle)
    }

    fun retheme() { if (view.visibility == View.VISIBLE) put(7_000L) }

    fun loading(heading: String) { this.heading = heading; data = null; put(30_000L) }

    fun show(heading: String, data: JSONObject) { this.heading = heading; this.data = data; put(7_000L) }

    /** Brings the card back after the full page is minimised. */
    fun restore() = put(7_000L)

    fun hide() { view.removeCallbacks(dismiss); view.visibility = View.GONE }
}
