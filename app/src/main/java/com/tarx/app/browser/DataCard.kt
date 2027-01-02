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
    private var mini: MiniPage? = null
    private val dismiss = Runnable { onClose() }

    /** Full screen and see-through: whatever is tapped outside the card closes it. */
    val view: FrameLayout = object : FrameLayout(a) {
        override fun dispatchTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) pause()
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) arm()
            return super.dispatchTouchEvent(e)
        }
    }.apply {
        visibility = View.GONE
        isClickable = true
        setOnClickListener { if (mini == null) onClose() }
    }

    fun layoutParams() = FrameLayout.LayoutParams(-1, -1)

    private var until = 0L
    private val tick: Runnable = object : Runnable {
        override fun run() {
            val now = android.os.SystemClock.uptimeMillis()
            val mode = com.tarx.app.executor.LiveStatus.mode.value
            if (mode == 2 || mode == 3) until = maxOf(until, now + 6_000L)
            if (now >= until) dismiss.run() else view.postDelayed(this, 300L)
        }
    }
    private fun pause() { view.removeCallbacks(tick) }
    private fun arm(ms: Long = 7_000L) {
        view.removeCallbacks(tick)
        if (mini != null) return
        until = maxOf(until, android.os.SystemClock.uptimeMillis() + ms)
        if (view.visibility == View.VISIBLE) view.postDelayed(tick, 300L)
    }

    private fun put(idle: Long) {
        if (heading.isEmpty()) return
        val k = Kit(a)
        closeMini()
        val ui = CardUi(k, { link -> browse(k, link) }, onClose, { seconds -> arm(maxOf(7_000L, seconds * 1000L)) }, onFull)
        val dm = a.resources.displayMetrics
        val overlay = com.tarx.app.TarxApp.get(a).overlay.surfaceBounds()
        val at = IntArray(2); (view.parent as? View)?.getLocationOnScreen(at)
        val top = overlay?.let { it.bottom - at[1] + k.dp(6) }?.takeIf { it < dm.heightPixels / 2 } ?: k.dp(72)
        val limit = (dm.heightPixels - top - k.dp(180)).coerceIn(k.dp(120), maxOf(k.dp(120), (dm.heightPixels * 0.45f).toInt()))
        until = 0L   // a new card starts its own time; what it asks to keep is added while it is built
        val card = data?.let { ui.build(heading, it, limit) } ?: ui.loading(heading, "")
        view.removeAllViews()
        view.addView(card, FrameLayout.LayoutParams(minOf(k.dp(340), dm.widthPixels - k.dp(24)), -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = top })
        view.visibility = View.VISIBLE
        arm(idle)
    }

    /** A tapped link loads inside the card, at the size the card already has. */
    private fun browse(k: Kit, link: String) {
        val card = view.getChildAt(0) ?: return
        if (!link.startsWith("http")) { onFull(link); return }
        val at = card.layoutParams as FrameLayout.LayoutParams
        val height = maxOf(card.height, k.dp(300))
        closeMini()
        val box = object : MiniBox {
            private var left = 0
            private var top = 0
            private val page get() = mini?.view
            override fun size() = intArrayOf(page?.width ?: 0, page?.height ?: 0)
            override fun max() = intArrayOf(view.width, view.height)
            override fun begin() { left = page?.left ?: 0; top = page?.top ?: 0 }
            override fun resize(width: Int, height: Int, full: Boolean) {
                val shown = page ?: return
                shown.layoutParams = FrameLayout.LayoutParams(width, height, Gravity.TOP or Gravity.LEFT).apply {
                    leftMargin = if (full) 0 else left.coerceAtMost(view.width - width).coerceAtLeast(0)
                    topMargin = if (full) 0 else top.coerceAtMost(view.height - height).coerceAtLeast(0)
                }
            }
        }
        val page = MiniPage(k, link, { closeMini(); onFull(it) }, onClose, box)
        mini = page
        pause()
        view.removeAllViews()
        view.addView(page.view, FrameLayout.LayoutParams(at.width, height, at.gravity).apply { topMargin = at.topMargin })
    }

    private fun closeMini() { mini?.destroy(); mini = null }

    fun retheme() { if (view.visibility == View.VISIBLE) put(7_000L) }

    fun loading(heading: String) { this.heading = heading; data = null; put(30_000L) }

    fun show(heading: String, data: JSONObject) { this.heading = heading; this.data = data; put(7_000L) }

    /** Brings the card back after the full page is minimised. */
    fun restore() = put(7_000L)

    fun hide() { closeMini(); view.removeCallbacks(tick); view.visibility = View.GONE; CardCommands.clear() }
}
