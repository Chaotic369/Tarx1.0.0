package com.tarx.app.browser

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject

/** Small floating card over the Tarx screen that shows only the data read from a web page. Drag the title to move it. */
class DataCard(private val a: Activity, private val onFull: (String) -> Unit, private val onClose: () -> Unit) {
    private var pageUrl = ""
    private fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()

    // The same Inter as the home screen.
    private val regular by lazy { runCatching { Typeface.createFromAsset(a.assets, "fonts/inter_regular.ttf") }.getOrDefault(Typeface.DEFAULT) }
    private val medium by lazy { runCatching { Typeface.createFromAsset(a.assets, "fonts/inter_medium.ttf") }.getOrDefault(Typeface.DEFAULT_BOLD) }

    private fun label(size: Float, color: String, bold: Boolean = false) = TextView(a).apply {
        textSize = size
        setTextColor(Color.parseColor(color))
        typeface = if (bold) medium else regular
    }

    private val title = label(13f, "#EEF1F7", true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(14), dp(12)) }
    private val scroll = ScrollView(a).apply { addView(body) }

    private fun action(name: String, tap: () -> Unit) = label(12f, "#4A9BF5", true).apply {
        text = name
        setPadding(dp(10), dp(10), dp(10), dp(10))
        setOnClickListener { tap() }
    }

    val view: LinearLayout = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        isClickable = true
        elevation = dp(12).toFloat()
        background = GradientDrawable().apply { colors = intArrayOf(Color.parseColor("#FF141824"), Color.parseColor("#FF10131C")); cornerRadius = dp(18).toFloat(); setStroke(dp(1), Color.parseColor("#1AFFFFFF")) }
        val head = LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(4), dp(4), dp(4))
            addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            addView(action("Open full") { onFull(pageUrl) })
            addView(action("Close") { onClose() })
        }
        var fromY = 0f
        var start = 0f
        head.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) { fromY = e.rawY; start = translationY }
            if (e.action == MotionEvent.ACTION_MOVE) translationY = (start + e.rawY - fromY).coerceIn(-((parent as View).height - height - dp(24)).coerceAtLeast(0).toFloat(), 0f)
            true
        }
        addView(head, LinearLayout.LayoutParams(-1, -2))
        addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    fun layoutParams() = FrameLayout.LayoutParams(-1, (a.resources.displayMetrics.heightPixels * 0.38f).toInt(), Gravity.BOTTOM)
        .apply { setMargins(dp(14), dp(12), dp(14), dp(150)) }

    private fun line(text: String, size: Float, color: String, bold: Boolean = false, tap: (() -> Unit)? = null) {
        if (text.isBlank()) return
        body.addView(label(size, color, bold).apply {
            this.text = text
            setPadding(0, dp(4), 0, dp(4))
            if (tap != null) setOnClickListener { tap() }
        })
    }

    fun loading(heading: String) {
        pageUrl = ""
        title.text = heading
        body.removeAllViews()
        line("Fetching\u2026", 13f, "#C3CCD6")
        view.visibility = View.VISIBLE
    }

    fun show(heading: String, data: JSONObject) {
        pageUrl = data.optString("url")
        title.text = heading
        body.removeAllViews()
        line(data.optString("answer"), 17f, "#FFFFFF", true)
        val results = data.optJSONArray("results")
        if (results != null && results.length() > 0) {
            for (i in 0 until minOf(results.length(), 6)) {
                val r = results.getJSONObject(i)
                val link = r.optString("url")
                line(r.optString("title"), 13.5f, "#EEF1F7", true) { onFull(link) }
                line(r.optString("snippet"), 12.5f, "#C3CCD6")
            }
        } else line(data.optString("text").take(2500), 13f, "#D7DDE6")
        if (body.childCount == 0) line("No readable data on this page. Tap Open full.", 13f, "#C3CCD6")
        scroll.scrollTo(0, 0)
        view.visibility = View.VISIBLE
    }

    fun hide() { view.visibility = View.GONE }
}
