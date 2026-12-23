package com.tarx.app.browser

import android.annotation.SuppressLint
import android.net.Uri
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.webkit.WebView
import android.widget.Toast

/** Zoom that reflows the page to the pane width, remembered per site. */
object PageFit {
    private fun prefs(w: WebView) = w.context.getSharedPreferences("tarx_zoom", 0)
    private fun host(w: WebView) = Uri.parse(w.url.orEmpty()).host.orEmpty()
    fun get(w: WebView) = prefs(w).getInt(host(w), 100)

    fun apply(w: WebView, pct: Int) {
        val p = pct.coerceIn(50, 250)
        prefs(w).edit().putInt(host(w), p).apply()
        render(w, p)
    }

    fun restore(w: WebView) { if (get(w) != 100) render(w, get(w)) }

    private fun render(w: WebView, p: Int) {
        val zoom = if (p == 100) "''" else "${p / 100.0}"
        val clip = if (p == 100) "''" else "'clip'"
        w.evaluateJavascript("(function(){var r=document.documentElement;r.style.zoom=$zoom;r.style.overflowX=$clip;window.scrollTo(0,window.scrollY);window.dispatchEvent(new Event('resize'))})()", null)
    }

    @SuppressLint("ClickableViewAccessibility")
    fun attach(w: WebView) {
        w.settings.setSupportZoom(false)   // no magnifier zoom: pinching refits instead
        var size = 100f
        var pinching = false
        val detector = ScaleGestureDetector(w.context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(d: ScaleGestureDetector): Boolean {
                size = get(w).toFloat()
                pinching = true
                val cancel = MotionEvent.obtain(0, 0, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
                w.onTouchEvent(cancel)
                cancel.recycle()
                return true
            }
            override fun onScale(d: ScaleGestureDetector): Boolean {
                size = (size * d.scaleFactor).coerceIn(50f, 250f)
                return true
            }
            override fun onScaleEnd(d: ScaleGestureDetector) {
                val p = if (size.toInt() in 95..105) 100 else size.toInt()
                apply(w, p)
                Toast.makeText(w.context, "Zoom $p%", Toast.LENGTH_SHORT).show()
            }
        })
        w.setOnTouchListener { _, e ->
            detector.onTouchEvent(e)
            val consume = pinching || e.pointerCount > 1
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) pinching = false
            consume
        }
    }
}
