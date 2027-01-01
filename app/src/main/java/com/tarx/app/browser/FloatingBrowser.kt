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
    private var mini: MiniPage? = null
    private var params: WindowManager.LayoutParams? = null
    /** The card window's place before a mini page resized it: width, x, y, gravity, padding. */
    private var home: IntArray? = null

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
        if (mini != null) return   // a page being read stays until it is closed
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

    /** The music card for the song that is playing. Opens right where the overlay sits; tapping outside or empty space closes it back to the pill. */
    fun music(ctx: Context) {
        if (music && root != null) { hide(); return }
        // the tap on the song name already closed it, as a tap outside
        if (SystemClock.uptimeMillis() - musicClosedAt < 600L) return
        if (NowPlaying.read(ctx) == null) return
        // capture the overlay's exact on-screen rectangle before opening the music card right on top of it
        val anchor = TarxApp.get(ctx).overlay.surfaceBounds()
        hide()
        if (!ensure(ctx, atPill = true, anchor = anchor)) return
        music = true; ready = true; keepUntil = 0L
        val k = kit ?: return
        val view = MusicCard.view(k) { hide() }
        put(view)
        // the pill hides right after the card draws over the exact same spot, so there is no jump or blink
        root?.postDelayed({ if (music && root != null) TarxApp.get(ctx).overlay.standAside(true) }, 32L)
        arm()
    }

    private fun ensure(ctx: Context, atPill: Boolean = false, anchor: Rect? = null): Boolean {
        if (root != null) return true
        val (c, type) = TarxApp.get(ctx).overlay.floatingHost() ?: return false
        com.tarx.app.executor.FileManagerOverlay.close()
        return build(c, type, atPill, anchor)
    }

    private fun ui() = CardUi(kit!!, { link -> browse(link) }, { hide() }, { seconds -> hold(seconds) }, { link -> open(link) })

    /** A tapped link loads inside the card, at the size the card already has. */
    private fun browse(link: String) {
        val s = slot ?: return
        val k = kit ?: return
        if (!link.startsWith("http")) { open(link); return }
        val height = maxOf(s.height, k.dp(300))
        closeMini()
        home = params?.let { intArrayOf(it.width, it.x, it.y, it.gravity, root?.paddingLeft ?: 0) }
        val page = MiniPage(k, link, { open(it) }, { hide() }, sizer(k))
        mini = page
        s.removeAllViews()
        s.addView(page.view, FrameLayout.LayoutParams(-1, height))
        root?.removeCallbacks(dismiss)
        focusable(true)   // so that search boxes on the page can be typed in
    }

    private fun sizer(k: Kit) = object : MiniBox {
        private val metrics = k.c.resources.displayMetrics
        private val bar = k.c.resources.getIdentifier("status_bar_height", "dimen", "android")
            .let { if (it != 0) k.c.resources.getDimensionPixelSize(it) else k.dp(32) }
        private var startWidth = 0
        private var startX = 0
        private var startY = 0

        override fun size() = intArrayOf(slot?.width ?: 0, slot?.height ?: 0)
        override fun max() = intArrayOf(metrics.widthPixels, metrics.heightPixels - bar)

        override fun begin() {
            val p = params ?: return
            val r = root ?: return
            val at = IntArray(2); r.getLocationOnScreen(at)
            // held from the top, so that dragging down always makes it taller
            p.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            p.y = at[1]
            startWidth = slot?.width ?: 0; startX = p.x; startY = at[1]
        }

        override fun resize(width: Int, height: Int, full: Boolean) {
            val p = params ?: return
            val r = root ?: return
            val page = mini ?: return
            val pad = if (full) 0 else k.dp(8)
            r.setPadding(pad, pad, pad, pad)
            p.width = width + pad * 2
            p.x = if (full) 0 else startX + (width - startWidth) / 2   // the left edge stays put
            p.y = if (full) bar else startY.coerceAtMost(metrics.heightPixels - height - pad * 2).coerceAtLeast(0)
            page.view.layoutParams = FrameLayout.LayoutParams(-1, height)
            runCatching { wm?.updateViewLayout(r, p) }
        }
    }

    private fun closeMini() {
        val page = mini ?: return
        mini = null
        page.destroy()
        val h = home; val p = params
        if (h != null && p != null) {
            p.width = h[0]; p.x = h[1]; p.y = h[2]; p.gravity = h[3]
            root?.setPadding(h[4], h[4], h[4], h[4])
        }
        focusable(false)
    }

    private fun focusable(on: Boolean) {
        val p = params ?: return
        val r = root ?: return
        p.flags = if (on) p.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv() else p.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        @Suppress("DEPRECATION")
        p.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        runCatching { wm?.updateViewLayout(r, p) }
    }

    private fun open(link: String) {
        val c = root?.context?.applicationContext ?: return
        hide()
        BrowserVoice.openFull(c, link)
    }

    private fun put(card: View) {
        val s = slot ?: return
        closeMini()
        s.removeAllViews()
        card.elevation = 0f   // soft shadow; it spills into the window's padding
        s.clipChildren = false; s.clipToPadding = false
        (s.parent as? android.view.ViewGroup)?.let { it.clipChildren = false; it.clipToPadding = false }
        s.addView(card, FrameLayout.LayoutParams(-1, -2))
    }

    private fun build(c: Context, type: Int, atPill: Boolean, anchor: Rect? = null): Boolean = runCatching {
        val k = Kit(c)
        val manager = c.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = c.resources.displayMetrics
        val pad = k.dp(8)
        val scale = (TarxApp.get(c).latestPrefs.overlayOrb.coerceIn(40, 100) / 48f).coerceIn(0.88f, 1.45f)
        val width = minOf(k.dp(if (atPill) (176f * scale).toInt() else 340), dm.widthPixels - k.dp(16))
        val screen = if (android.os.Build.VERSION.SDK_INT >= 30) manager.maximumWindowMetrics.bounds.height() else dm.heightPixels
        // below the main overlay for search cards; right on top of the overlay for the music card
        val overlay: Rect? = anchor ?: TarxApp.get(c).overlay.surfaceBounds()
        val id = c.resources.getIdentifier("status_bar_height", "dimen", "android")
        val bar = if (id != 0) c.resources.getDimensionPixelSize(id) else k.dp(32)
        val top = maxOf(bar, overlay?.let { it.bottom + k.dp(6) - pad } ?: k.dp(72))
        val above = !atPill && overlay != null && overlay.top > screen / 2   // a card in the pill's place grows downwards from it
        val room = if (atPill && overlay != null) (if (above) overlay.bottom - k.dp(48) else screen - overlay.top - k.dp(64))
            else if (above) overlay!!.top - k.dp(48) else screen - top - k.dp(64)
        limit = (room - k.dp(64)).coerceIn(k.dp(120), maxOf(k.dp(120), (screen * 0.45f).toInt()))

        val w = WebView(c).apply {
            overScrollMode = android.view.View.OVER_SCROLL_NEVER
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            alpha = 0.01f
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        AdBlock.install(w)
        val a = DomAgent(w)
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, u: String) { url = u; a.onPageFinished() }
            override fun shouldInterceptRequest(view: WebView, request: android.webkit.WebResourceRequest): android.webkit.WebResourceResponse? =
                AdBlock.intercept(view.context, request) ?: super.shouldInterceptRequest(view, request)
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
                    dragging = false; fromHead = e.y <= pad + k.dp(if (mini != null) 30 else 52)
                    downX = e.rawX; downY = e.rawY; startX = p.x; startY = p.y
                }
                val dragSlop = if (music) slop * 2.2 else slop.toDouble()
                if (e.actionMasked == MotionEvent.ACTION_MOVE && fromHead && Math.hypot((e.rawX - downX).toDouble(), (e.rawY - downY).toDouble()) > dragSlop) dragging = true
                return dragging
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                val p = lp ?: return super.onTouchEvent(e)
                if (e.actionMasked == MotionEvent.ACTION_MOVE && (dragging || (fromHead && Math.hypot((e.rawX - downX).toDouble(), (e.rawY - downY).toDouble()) > slop))) {
                    dragging = true
                    val hGrav = p.gravity and Gravity.HORIZONTAL_GRAVITY_MASK
                    val isStart = hGrav == Gravity.START || hGrav == Gravity.LEFT
                    val side = maxOf(0, (dm.widthPixels - p.width) / 2)
                    val up = if (p.gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.BOTTOM) -1 else 1
                    p.x = if (isStart) (startX + e.rawX - downX).toInt().coerceIn(-pad, maxOf(0, dm.widthPixels - p.width + pad))
                        else (startX + e.rawX - downX).toInt().coerceIn(-side, side)
                    p.y = (startY + up * (e.rawY - downY)).toInt().coerceIn(if (up > 0) bar - pad else 0, maxOf(0, screen - k.dp(84)))
                    runCatching { manager.updateViewLayout(this, p) }
                }
                return true
            }
            private fun inside(e: MotionEvent) = e.x >= s.left && e.x <= s.right && e.y >= s.top && e.y <= s.bottom
            override fun dispatchTouchEvent(e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_OUTSIDE -> { if (mini == null && (ready || music)) this@FloatingBrowser.hide(); return true }
                    MotionEvent.ACTION_DOWN -> if (!inside(e)) { if (mini == null && (ready || music)) this@FloatingBrowser.hide(); return true } else removeCallbacks(dismiss)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> this@FloatingBrowser.arm()
                }
                return super.dispatchTouchEvent(e)
            }
            override fun dispatchKeyEvent(e: android.view.KeyEvent): Boolean {
                if (e.keyCode != android.view.KeyEvent.KEYCODE_BACK || mini == null) return super.dispatchKeyEvent(e)
                if (e.action == android.view.KeyEvent.ACTION_UP && mini?.back() != true) this@FloatingBrowser.hide()
                return true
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
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
            PixelFormat.TRANSLUCENT).apply {
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (atPill && overlay != null) {
                val margin = k.dp(6)
                val estCardH = k.dp((92f * scale).toInt())
                val desiredLeft = if (overlay.left + width <= dm.widthPixels - margin) overlay.left else overlay.right - width
                val clampedLeft = desiredLeft.coerceIn(margin, maxOf(margin, dm.widthPixels - width - margin))
                val fitsDown = overlay.top + estCardH <= screen - k.dp(12)
                if (fitsDown) {
                    gravity = Gravity.TOP or Gravity.START
                    y = (overlay.top - pad).coerceIn(bar - pad, maxOf(bar - pad, screen - estCardH - pad))
                } else {
                    gravity = Gravity.BOTTOM or Gravity.START
                    y = (screen - overlay.bottom - pad).coerceIn(k.dp(6) - pad, maxOf(k.dp(6), screen - estCardH - pad))
                }
                x = clampedLeft - pad
            } else {
                gravity = (if (above) Gravity.BOTTOM else Gravity.TOP) or Gravity.CENTER_HORIZONTAL
                y = if (above) screen - overlay!!.top else top
                if (overlay != null) {
                    val free = maxOf(0, (dm.widthPixels - width - pad * 2) / 2)
                    x = (overlay.centerX() - dm.widthPixels / 2).coerceIn(-free, free)
                }
            }
        }
        if (android.os.Build.VERSION.SDK_INT >= 34) runCatching {
            WindowManager.LayoutParams::class.java.getMethod("setCanPlayMoveAnimation", Boolean::class.javaPrimitiveType).invoke(p, false)
        }
        manager.addView(frame, p)
        lp = p; params = p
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
        mini?.destroy(); mini = null; params = null
        root = null
        CardCommands.clear()
        r.removeCallbacks(dismiss); r.removeCallbacks(watch); lastBusy = 0L
        val w = web; val manager = wm
        web = null; agent = null; slot = null; kit = null; music = false
        runCatching { TarxApp.get(r.context).overlay.extraWindow = null }
        r.animate().alpha(0f).setDuration(0L).withEndAction {
            runCatching { manager?.removeView(r) }
            runCatching { w?.destroy() }
        }.start()
    }
}
