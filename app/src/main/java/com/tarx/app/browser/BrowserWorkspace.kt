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

/**
 * Lays out one or two browser panes above the Tarx UI. Modes: hidden, half, dual, full.
 * Separately, the [fetch] pane loads pages behind the UI: only their data is shown in a floating card,
 * and it comes to the front full screen when the user has to see or use the page.
 */
class BrowserWorkspace(val activity: ComponentActivity, val top: AiPane, private val bottom: AiPane, val fetch: AiPane, val player: AiPane, private val tarx: View) {
    private val prefs = activity.getSharedPreferences("tarx_workspace", 0)
    private var pct = prefs.getInt("split", 55)
    var mode = "hidden"; private set
    /** The hidden pane (fetch or player) that is on screen, full; null when both stay behind the UI. */
    private var shown: AiPane? = null
    val webFull get() = shown != null
    private var beforeFull = "hidden"
    private val card: DataCard = DataCard(activity, { url -> openWeb(url) }, { closePeek() })
    val peeking get() = card.view.visibility == View.VISIBLE
    val isOpen get() = mode != "hidden" || webFull || peeking
    private val handle = View(activity)
    private fun paintHandle() {
        val d = activity.resources.displayMetrics.density
        val k = Skin(activity)
        val grip = GradientDrawable().apply { setColor(k.grip); cornerRadius = 999f }
        handle.background = LayerDrawable(arrayOf(ColorDrawable(android.graphics.Color.parseColor(k.bg)), grip)).apply {
            setLayerSize(1, (36 * d).toInt(), (4 * d).toInt())
            setLayerGravity(1, Gravity.CENTER)
        }
    }
    fun retheme() { paintHandle(); top.retheme(); bottom.retheme(); fetch.retheme(); player.retheme(); card.retheme() }

    private val panes = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        addView(this@BrowserWorkspace.top.view, LinearLayout.LayoutParams(-1, 0, 1f))
        addView(this@BrowserWorkspace.bottom.view, LinearLayout.LayoutParams(-1, 0, 1f))
        addView(handle, LinearLayout.LayoutParams(-1, (12 * activity.resources.displayMetrics.density).toInt()))
        addView(tarx, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    /** What the activity shows: the fetch pane at the back, the panes and Tarx over it, the data card on top. */
    val view = android.widget.FrameLayout(activity).apply {
        addView(this@BrowserWorkspace.player.view, android.widget.FrameLayout.LayoutParams(-1, -1))
        addView(this@BrowserWorkspace.fetch.view, android.widget.FrameLayout.LayoutParams(-1, -1))
        addView(panes, android.widget.FrameLayout.LayoutParams(-1, -1))
        addView(card.view, card.layoutParams())
    }

    init {
        fetch.view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        fetch.onHide = { closeWeb() }
        fetch.onFull = { closeWeb(); card.restore() }
        player.view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        // closing the player only puts it behind again: it must stay visible to keep playing
        player.onHide = { player.view.visibility = View.VISIBLE; closeWeb() }
        player.onFull = { closeWeb() }
        paintHandle()
        // drag to resize, tap to step through sizes, double tap to swap sides, hold for full screen
        val taps = android.view.GestureDetector(activity, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean { split(if (pct < 45) 55 else if (pct < 70) 75 else 35); return true }
            override fun onDoubleTap(e: MotionEvent): Boolean { swapSides(); return true }
            override fun onLongPress(e: MotionEvent) { set("full") }
            override fun onScroll(a: MotionEvent?, b: MotionEvent, dx: Float, dy: Float): Boolean {
                val at = IntArray(2).also { panes.getLocationOnScreen(it) }
                val p = ((b.rawY - at[1]) * 100 / panes.height).toInt()
                split(if (panes.indexOfChild(tarx) == 0) 100 - p else p)
                return true
            }
        })
        handle.setOnTouchListener { _, e -> taps.onTouchEvent(e); true }
        top.onHide = { set("hidden") }
        top.onFull = { set(if (mode == "full") beforeFull else "full") }
        bottom.onHide = { set("half") }
        set("hidden")
    }

    private fun weight(v: View, w: Int) {
        (v.layoutParams as LinearLayout.LayoutParams).weight = w.toFloat()
        v.requestLayout()
    }

    /** Page above Tarx, or Tarx above the page. */
    private fun swapSides() {
        val tarxFirst = panes.indexOfChild(tarx) == 0
        panes.removeView(tarx)
        panes.addView(tarx, if (tarxFirst) panes.childCount else 0)
    }

    fun split(p: Int) {
        pct = p.coerceIn(20, 85)
        prefs.edit().putInt("split", pct).apply()
        if (mode == "half") { weight(top.view, pct); weight(tarx, 100 - pct) }
    }

    /** Shows the card while a page is fetched behind the UI. The split layout is left as it is. */
    fun peek(heading: String) {
        closeWeb()
        card.loading(heading)
    }

    fun showData(heading: String, data: org.json.JSONObject): Unit = card.show(heading, data)

    fun closePeek() { card.hide(); FloatingBrowser.hide() }

    /** The fetch pane full screen, on [url] or on the page it already holds. */
    fun openWeb(url: String = "") {
        card.hide()
        if (url.isNotBlank()) { fetch.show("Web"); fetch.go(url) } else fetch.show()
        bringUp(fetch)
    }

    fun openPlayer() {
        card.hide()
        player.show("Web")
        bringUp(player)
    }

    private fun bringUp(pane: AiPane) {
        closeWeb()
        shown = pane
        pane.view.outlineProvider = null   // raised for draw order only, no shadow
        pane.view.translationZ = 8f
        pane.view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        fullBars(true)
    }

    fun closeWeb() {
        val pane = shown ?: return
        shown = null
        pane.view.translationZ = 0f
        pane.view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        fullBars(mode == "full")
    }

    fun closeShownPlayer() { if (shown === player) closeWeb() }

    fun closeAll() {
        closeWeb()
        closePeek()
        set("hidden")
    }

    /** Full screen hides the navigation bar only: the browser head stays below the status bar. */
    private fun fullBars(full: Boolean) {
        val bars = androidx.core.view.WindowCompat.getInsetsController(activity.window, view)
        bars.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.show(androidx.core.view.WindowInsetsCompat.Type.statusBars())
        val nav = androidx.core.view.WindowInsetsCompat.Type.navigationBars()
        if (full) bars.hide(nav) else bars.show(nav)
        view.requestApplyInsets()
    }

    fun set(m: String) {
        closeWeb()
        if (m == "full" && mode != "full") beforeFull = if (mode == "half") "half" else "hidden"
        mode = m
        view.requestApplyInsets()
        if (m != "hidden" && top.view.visibility != View.VISIBLE) top.show()
        if (m == "dual") bottom.show(if (top.current == "Claude") "Gemini" else "Claude")
        top.view.visibility = if (m == "hidden") View.GONE else View.VISIBLE
        bottom.view.visibility = if (m == "dual") View.VISIBLE else View.GONE
        handle.visibility = if (m == "half") View.VISIBLE else View.GONE
        tarx.visibility = if (m == "hidden" || m == "half") View.VISIBLE else View.GONE
        weight(top.view, if (m == "half") pct else 1)
        weight(bottom.view, 1)
        weight(tarx, if (m == "half") 100 - pct else 1)
        fullBars(m == "full")
    }

    fun swap() {
        val first = panes.getChildAt(0)
        panes.removeViewAt(0)
        panes.addView(first, 1)
    }

    fun isOnScreen() = activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    fun paneFor(name: String) = when {
        name.isBlank() && shown != null -> shown!!
        name.isBlank() && peeking && mode == "hidden" -> fetch
        mode == "dual" && bottom.current.equals(name, true) -> bottom
        else -> top
    }

    fun nextAccount() {
        if (!top.nextAccount()) return
        if (mode == "dual") bottom.show()
    }

    fun back(): Boolean {
        if (shown === player) { closeWeb(); return true }
        if (shown === fetch) return fetch.back()
        if (peeking) { closePeek(); return true }
        if (mode == "dual" && bottom.back()) return true
        if (top.back()) return true
        if (mode == "full") { set(beforeFull); return true }
        return false
    }
}
