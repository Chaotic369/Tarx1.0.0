package com.tarx.app.browser

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.tarx.app.TarxApp
import org.json.JSONObject

/**
 * The small card floating over any app. It sits clear of the main overlay, closes on a tap outside it
 * or after 7 seconds without a touch, and loads pages in a hidden view when search needs one. Main thread only.
 */
object FloatingBrowser {
    private const val IDLE = 7_000L
    private const val LOADING = 30_000L

    private var root: FrameLayout? = null
    private var slot: FrameLayout? = null
    private var web: WebView? = null
    private var kit: Kit? = null
    private var wm: WindowManager? = null
    private var limit = 0
    private var ready = false
    private var keepUntil = 0L
    private var music = false
    private var musicClosedAt = 0L
    private var heading = ""
    var agent: DomAgent? = null; private set
    var url = ""; private set

    val showing get() = root != null

    private var lastBusy = 0L
    private val dismiss: Runnable = Runnable { expire() }

    /** A card stays while Tarx is working or speaking, and for 6 s of quiet after. */
    private fun expire() {
        val now = SystemClock.uptimeMillis()
        val mode = com.tarx.app.executor.LiveStatus.mode.value
        if (!music && (mode == 2 || mode == 3)) lastBusy = now
        val wait = if (music) 0L else lastBusy + 6_000L - now
        if (wait > 0L) root?.postDelayed(dismiss, minOf(wait, 500L)) else hide()
    }

    private fun arm(ms: Long = if (ready) IDLE else LOADING) {
        val r = root ?: return
        r.removeCallbacks(dismiss)
        r.postDelayed(dismiss, maxOf(ms, keepUntil - SystemClock.uptimeMillis()))
        r.removeCallbacks(watch); r.post(watch)
    }

    /** Notes speech while the card is up, so the 6 s are counted from its end. */
    private val watch: Runnable = object : Runnable {
        override fun run() {
            val mode = com.tarx.app.executor.LiveStatus.mode.value
            if (mode == 2 || mode == 3) lastBusy = SystemClock.uptimeMillis()
            root?.postDelayed(this, 300L)
        }
    }

    /** "keep it for 30 seconds". */
    fun hold(seconds: Int) { keepUntil = SystemClock.uptimeMillis() + seconds * 1000L; arm() }

    /** False when Tarx has no permission to draw over other apps. */
    fun open(ctx: Context, title: String, keepPage: Boolean = false): Boolean {
        if (music) hide()   // the music card sits where the pill was: give the pill back first
        if (!keepPage) url = ""   // a new search must not reload the last one
        if (!ensure(ctx)) return false
        heading = title; music = false; ready = false; keepUntil = 0L
        put(ui().loading(title, ""))
        arm(LOADING)
        return true
    }

    /** The music card for the song that is playing. A second tap on the song name closes it. */
    fun music(ctx: Context) {
        if (music && root != null) { hide(); return }
        // the tap on the song name already closed it, as a tap outside
        if (SystemClock.uptimeMillis() - musicClosedAt < 600L) return
        if (NowPlaying.read(ctx) == null) return
        // the music card takes the pill's place, so it gets its own window there
        hide()
        if (!ensure(ctx, atPill = true)) return
        TarxApp.get(ctx).overlay.standAside(true)
        music = true; ready = true; keepUntil = 0L
        val k = kit ?: return
        put(MusicCard.view(k) { hide() })
        arm()
    }

    private fun ensure(ctx: Context, atPill: Boolean = false): Boolean {
        if (root != null) return true
        val (c, type) = TarxApp.get(ctx).overlay.floatingHost() ?: return false
        com.tarx.app.executor.FileManagerOverlay.close()
        return build(c, type, atPill)
    }

    private fun ui() = CardUi(kit!!, { link -> open(link) }, { hide() }, { seconds -> hold(seconds) })

    private fun open(link: String) {
        val c = root?.context?.applicationContext ?: return
        hide()
        BrowserVoice.openFull(c, link)
    }

    private fun put(card: View) {
        val s = slot ?: return
        s.removeAllViews()
        s.addView(card, FrameLayout.LayoutParams(-1, -2))
    }

    private fun build(c: Context, type: Int, atPill: Boolean): Boolean = runCatching {
        val k = Kit(c)
        val manager = c.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = c.resources.displayMetrics
        val pad = k.dp(8)
        val width = minOf(k.dp(if (atPill) 224 else 340), dm.widthPixels - k.dp(24))
        val screen = if (android.os.Build.VERSION.SDK_INT >= 30) manager.maximumWindowMetrics.bounds.height() else dm.heightPixels
        // below the main overlay, or above it when the overlay sits low, so the two never cover each other
        val overlay: Rect? = TarxApp.get(c).overlay.surfaceBounds()
        val id = c.resources.getIdentifier("status_bar_height", "dimen", "android")
        val bar = if (id != 0) c.resources.getDimensionPixelSize(id) else k.dp(32)
        val top = maxOf(bar, overlay?.let { it.bottom + k.dp(6) - pad } ?: k.dp(72))
        val above = overlay != null && overlay.top > screen / 2
        val room = if (atPill && overlay != null) (if (above) overlay.bottom - k.dp(48) else screen - overlay.top - k.dp(64))
            else if (above) overlay!!.top - k.dp(48) else screen - top - k.dp(64)
        limit = (room - k.dp(64)).coerceIn(k.dp(120), maxOf(k.dp(120), (screen * 0.45f).toInt()))

        val w = WebView(c).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            alpha = 0.01f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        AdBlock.install(w)
        val a = DomAgent(w)
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, u: String) { url = u; a.onPageFinished() }
            override fun doUpdateVisitedHistory(view: WebView, u: String, reload: Boolean) { url = u }
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean { FloatingBrowser.hide(); return true }
        }
        val s = FrameLayout(c)
        var lp: WindowManager.LayoutParams? = null
        val slop = android.view.ViewConfiguration.get(c).scaledTouchSlop
        val frame = object : FrameLayout(c) {
            private var dragging = false
            private var fromHead = false
            private var downX = 0f
            private var downY = 0f
            private var startX = 0
            private var startY = 0
            /** A drag that starts on the card's title row moves the card; taps and scrolling are left alone. */
            override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
                val p = lp ?: return false
                if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                    dragging = false; fromHead = e.y <= pad + k.dp(52)
                    downX = e.rawX; downY = e.rawY; startX = p.x; startY = p.y
                }
                if (e.actionMasked == MotionEvent.ACTION_MOVE && fromHead && Math.hypot((e.rawX - downX).toDouble(), (e.rawY - downY).toDouble()) > slop) dragging = true
                return dragging
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                val p = lp ?: return super.onTouchEvent(e)
                if (e.actionMasked == MotionEvent.ACTION_MOVE && (dragging || (fromHead && Math.hypot((e.rawX - downX).toDouble(), (e.rawY - downY).toDouble()) > slop))) {
                    dragging = true
                    val side = maxOf(0, (dm.widthPixels - p.width) / 2)
                    val up = if (p.gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.BOTTOM) -1 else 1
                    p.x = (startX + e.rawX - downX).toInt().coerceIn(-side, side)
                    p.y = (startY + up * (e.rawY - downY)).toInt().coerceIn(if (up > 0) c.resources.getIdentifier("status_bar_height", "dimen", "android").let { if (it != 0) c.resources.getDimensionPixelSize(it) else k.dp(32) } else 0, screen - k.dp(96))
                    runCatching { manager.updateViewLayout(this, p) }
                }
                return true
            }
            private fun inside(e: MotionEvent) = e.x >= s.left && e.x <= s.right && e.y >= s.top && e.y <= s.bottom
            override fun dispatchTouchEvent(e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_OUTSIDE -> { if (ready || music) this@FloatingBrowser.hide(); return true }
                    MotionEvent.ACTION_DOWN -> if (!inside(e)) { if (ready || music) this@FloatingBrowser.hide(); return true } else removeCallbacks(dismiss)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> this@FloatingBrowser.arm()
                }
                return super.dispatchTouchEvent(e)
            }
        }.apply {
            setPadding(pad, pad, pad, pad)
            // the page keeps a phone-sized layout inside a single pixel, so it can be read but never seen
            addView(FrameLayout(c).apply { addView(w, FrameLayout.LayoutParams(k.dp(360), k.dp(640))) }, FrameLayout.LayoutParams(1, 1))
            addView(s, FrameLayout.LayoutParams(-1, -2))
        }
        @Suppress("DEPRECATION")
        val p = WindowManager.LayoutParams(width + pad * 2, -2, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply {
            gravity = (if (above) Gravity.BOTTOM else Gravity.TOP) or Gravity.CENTER_HORIZONTAL
            y = if (atPill && overlay != null) (if (above) screen - overlay.bottom else overlay.top) - pad
                else if (above) screen - overlay!!.top else top
            if (overlay != null) {
                val free = maxOf(0, (dm.widthPixels - width - pad * 2) / 2)
                x = (overlay.centerX() - dm.widthPixels / 2).coerceIn(-free, free)
            }
        }
        manager.addView(frame, p)
        lp = p
        s.alpha = 0f; s.translationY = -k.dp(8).toFloat()
        s.animate().alpha(1f).translationY(0f).setDuration(200L).start()
        root = frame; slot = s; kit = k; wm = manager; web = w; agent = a
        TarxApp.get(c).overlay.extraWindow = frame
        if (url.isNotEmpty()) w.loadUrl(url)
    }.isSuccess

    /** A page only the person can get past (sign-in, human check) opens in the full browser. */
    fun showPage() { val link = url; if (link.isNotEmpty()) open(link) else hide() }

    fun go(u: String) { web?.loadUrl(u) }

    /** The latest research step under the placeholders. */
    fun progress(lines: List<String>) {
        if (ready || music || root == null) return
        put(ui().loading(heading, lines))
    }

    fun show(data: JSONObject) {
        // a card the person has closed stays closed
        if (root == null || music) return
        ready = true
        put(ui().build(heading, data, limit))
        arm()
    }

    fun hide() {
        val r = root ?: return
        if (music) {
            musicClosedAt = SystemClock.uptimeMillis()
            runCatching { TarxApp.get(r.context).overlay.restorePill() }
        }
        root = null
        CardCommands.clear()
        r.removeCallbacks(dismiss); r.removeCallbacks(watch); lastBusy = 0L
        val w = web; val manager = wm
        web = null; agent = null; slot = null; kit = null; music = false
        runCatching { TarxApp.get(r.context).overlay.extraWindow = null }
        r.animate().alpha(0f).setDuration(120L).withEndAction {
            runCatching { manager?.removeView(r) }
            runCatching { w?.destroy() }
        }.start()
    }
}
