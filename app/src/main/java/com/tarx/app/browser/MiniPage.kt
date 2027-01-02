package com.tarx.app.browser

import android.graphics.Outline
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout

/** Whoever holds the mini page and can change its size. Sizes are {width, height} in pixels. */
internal interface MiniBox {
    fun size(): IntArray
    fun max(): IntArray
    fun begin()
    fun resize(width: Int, height: Int, full: Boolean)
}

/** A link opened inside the card: a thin top bar and a page with small text, in the card's own size. */
internal class MiniPage(k: Kit, link: String, full: (String) -> Unit, close: () -> Unit, private val box: MiniBox) {
    private val web = WebView(k.c).apply { overScrollMode = android.view.View.OVER_SCROLL_NEVER }
    private var url = link
    private val name = k.text(short(link), 10.5f, k.mute, lines = 1)

    private var radius = k.dp(20).toFloat()

    private val column: LinearLayout = k.column().apply {
        background = k.panel()
        isClickable = true
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, radius)
        }
        val bar = k.row().apply { setPadding(k.dp(6), 0, k.dp(4), 0) }
        bar.addView(k.text("\u2039", 18f, k.ink).apply {
            gravity = Gravity.CENTER; contentDescription = "Back"
            setOnClickListener { if (web.canGoBack()) web.goBack() else close() }
        }, LinearLayout.LayoutParams(k.dp(26), -1))
        bar.addView(name, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = k.dp(4) })
        bar.addView(k.button(Solid.OUT, "Open in full browser", size = 12, filled = true) { full(url) }, LinearLayout.LayoutParams(k.dp(28), -1))
        bar.addView(k.button(Solid.CLOSE, "Close", size = 13, filled = true) { close() }, LinearLayout.LayoutParams(k.dp(28), -1))
        addView(bar, LinearLayout.LayoutParams(-1, k.dp(30)))
        addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    /** Bottom-right corner: drag to resize. Let go near full height and it fills the screen. */
    private val handle: View = object : View(k.c) {
        private val line = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = k.ink; strokeWidth = k.dp(2).toFloat(); strokeCap = android.graphics.Paint.Cap.ROUND
        }
        private val back = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0x66000000 }
        private var x0 = 0f
        private var y0 = 0f
        private var from = intArrayOf(0, 0)
        private var to = intArrayOf(0, 0)

        override fun onDraw(c: android.graphics.Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            c.drawCircle(w / 2, h / 2, w * 0.4f, back)
            c.drawLine(w * 0.68f, h * 0.36f, w * 0.36f, h * 0.68f, line)
            c.drawLine(w * 0.68f, h * 0.54f, w * 0.54f, h * 0.68f, line)
        }

        override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    parent.requestDisallowInterceptTouchEvent(true)
                    box.begin()
                    x0 = e.rawX; y0 = e.rawY; from = box.size(); to = from.copyOf()
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val max = box.max()
                    to[0] = (from[0] + e.rawX - x0).toInt().coerceIn(minOf(k.dp(220), max[0]), max[0])
                    to[1] = (from[1] + e.rawY - y0).toInt().coerceIn(minOf(k.dp(200), max[1]), max[1])
                    round(20)
                    box.resize(to[0], to[1], false)
                }
                android.view.MotionEvent.ACTION_UP -> {
                    val max = box.max()
                    if (to[1] >= max[1] * 0.78f) { round(0); box.resize(max[0], max[1], true) }
                }
            }
            return true
        }
    }.apply { contentDescription = "Resize" }

    private fun round(dp: Int) {
        radius = dp * column.resources.displayMetrics.density
        column.invalidateOutline()
    }

    val view: FrameLayout = FrameLayout(k.c).apply {
        addView(column, FrameLayout.LayoutParams(-1, -1))
        addView(handle, FrameLayout.LayoutParams(k.dp(34), k.dp(34), Gravity.BOTTOM or Gravity.END))
    }

    init {
        val client = object : LoginWebView.Client() {
            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                this@MiniPage.url = url; name.text = short(url)
            }
        }
        AdBlock.install(web)
        LoginWebView.setup(web, client, object : WebChromeClient() {
            // The small window cannot show a question: only Google's own pages (Maps) get the location there.
            override fun onGeolocationPermissionsShowPrompt(origin: String, callback: android.webkit.GeolocationPermissions.Callback) =
                callback.invoke(origin, Geo.isGoogle(origin), false)
        })
        web.settings.textZoom = 75
        web.settings.builtInZoomControls = true
        web.settings.displayZoomControls = false
        web.loadUrl(link)
    }

    private fun short(u: String) = Uri.parse(u).host?.removePrefix("www.") ?: u

    fun back(): Boolean = web.canGoBack().also { if (it) web.goBack() }

    fun destroy() {
        LoginWebView.flush(web)
        column.removeView(web)
        web.destroy()
    }
}
