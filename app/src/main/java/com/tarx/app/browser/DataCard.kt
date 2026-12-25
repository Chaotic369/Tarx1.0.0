package com.tarx.app.browser

import android.app.Activity
import com.tarx.app.R
import androidx.core.graphics.ColorUtils
import android.widget.ProgressBar
import android.widget.ImageView
import android.text.TextUtils
import android.net.Uri
import android.content.res.ColorStateList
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
    companion object {
        /** Readable lines from the page itself, without menus, addresses or repeats. */
        fun excerpt(d: JSONObject, max: Int): String = d.optString("text").split('\n').map { it.trim() }
            .filter { it.length >= 40 && !it.startsWith("http") }.distinct().joinToString("\n\n").take(max)
    }

    private var pageUrl = ""
    private var heading = ""
    private var data: JSONObject? = null
    /** The same colours as the floating card: the overlay surface tinted with the person's accent. */
    private class Look(a: Activity) {
        private val prefs = com.tarx.app.TarxApp.get(a).latestPrefs
        private val base = Color.parseColor(com.tarx.app.data.ThemeMode.surface(a, com.tarx.app.executor.OverlayStyle.from(prefs).bg))
        private val tone = runCatching { Color.parseColor(prefs.accent) }.getOrDefault(Color.parseColor("#6C72F5"))
        private val light = ColorUtils.calculateLuminance(base) > 0.35
        private fun hex(v: Int) = String.format("#%08X", v)
        val accent = hex(tone)
        val panel = hex(ColorUtils.blendARGB(base, tone, 0.16f))
        val pill = hex(ColorUtils.blendARGB(ColorUtils.blendARGB(base, tone, 0.16f), if (light) Color.BLACK else Color.WHITE, 0.06f))
        val ink = if (light) "#111827" else "#F2F4F8"
        val mute = if (light) "#4B5263" else "#A7AFC2"
        val line = hex(tone)
        val grip = if (light) 0x42121624 else 0x42FFFFFF
    }
    private var k = Look(a)
    private fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()

    // The same Inter as the home screen.
    private val regular by lazy { runCatching { Typeface.createFromAsset(a.assets, "fonts/inter_regular.ttf") }.getOrDefault(Typeface.DEFAULT) }
    private val medium by lazy { runCatching { Typeface.createFromAsset(a.assets, "fonts/inter_medium.ttf") }.getOrDefault(Typeface.DEFAULT_BOLD) }

    private fun color(hex: String) = Color.parseColor(hex)
    private fun soft(hex: String, alpha: Int) = ColorUtils.setAlphaComponent(color(hex), alpha)
    private fun round(fill: Int, radius: Int) = GradientDrawable().apply { setColor(fill); cornerRadius = dp(com.tarx.app.executor.cornerFor(a, radius)).toFloat() }
    private fun host(url: String) = runCatching { Uri.parse(url).host.orEmpty().removePrefix("www.") }.getOrDefault("")

    private fun label(size: Float, hex: String, bold: Boolean = false) = TextView(a).apply {
        textSize = maxOf(8.5f, size * 0.85f)
        setTextColor(color(hex))
        typeface = if (bold) medium else regular
        setLineSpacing(0f, 1.18f)
    }

    private val grip = View(a)
    private val badge = View(a)
    private val title = label(14f, k.ink, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val source = label(11.5f, k.mute).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val full = label(12.5f, k.accent, true).apply {
        text = "Open"
        gravity = Gravity.CENTER
        setPadding(dp(14), 0, dp(14), 0)
        setOnClickListener { onFull(pageUrl) }
    }
    private val close = ImageView(a).apply {
        setImageResource(R.drawable.ic_br_close)
        contentDescription = "Close"
        setPadding(dp(12), dp(12), dp(12), dp(12))
        setOnClickListener { onClose() }
    }
    private val progress = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply { isIndeterminate = true }
    private val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(2), dp(14), dp(14)) }
    private val scroll = ScrollView(a).apply { addView(body); isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(dp(18)) }

    val view: LinearLayout = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        isClickable = true
        clipToOutline = true
        elevation = dp(14).toFloat()
        val names = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(title)
            addView(source)
        }
        val row = LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(6), dp(6), dp(6))
            addView(badge, LinearLayout.LayoutParams(dp(22), dp(22)))
            addView(names, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10); rightMargin = dp(8) })
            addView(full, LinearLayout.LayoutParams(-2, dp(32)))
            addView(close, LinearLayout.LayoutParams(dp(40), dp(40)))
        }
        val head = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(grip, LinearLayout.LayoutParams(dp(36), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(8) })
            addView(row)
        }
        var fromY = 0f
        var start = 0f
        head.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) { fromY = e.rawY; start = translationY }
            if (e.action == MotionEvent.ACTION_MOVE) translationY = (start + e.rawY - fromY).coerceIn(-((parent as View).height - height - dp(24)).coerceAtLeast(0).toFloat(), 0f)
            true
        }
        addView(head, LinearLayout.LayoutParams(-1, -2))
        addView(progress, LinearLayout.LayoutParams(-1, dp(3)).apply { leftMargin = dp(14); rightMargin = dp(14) })
        addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    init { paint() }

    fun layoutParams() = FrameLayout.LayoutParams(-1, (a.resources.displayMetrics.heightPixels * 0.42f).toInt(), Gravity.BOTTOM)
        .apply { setMargins(dp(12), dp(12), dp(12), dp(150)) }

    /** Repaints for the current theme, keeping whatever the card is showing. */
    fun retheme() { k = Look(a); paint(); if (heading.isNotEmpty()) render() }

    private fun paint() {
        view.background = round(color(k.panel), 28).apply { setStroke(dp(1), color(k.line)) }
        grip.background = round(k.grip, 2)
        badge.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL; gradientType = GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(0.35f, 0.3f); gradientRadius = dp(16).toFloat()
            colors = intArrayOf(Color.WHITE, color(k.accent), color("#2B2F7A"))
        }
        title.setTextColor(color(k.ink))
        source.setTextColor(color(k.mute))
        full.setTextColor(color(k.accent))
        full.background = round(soft(k.accent, 0x22), 16)
        close.setColorFilter(color(k.mute))
        progress.indeterminateTintList = ColorStateList.valueOf(color(k.accent))
    }

    private fun add(v: View, top: Int = 8) = body.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })

    private fun render() {
        val d = data
        title.text = heading
        source.text = if (d == null) "Reading the web\u2026" else host(pageUrl).ifEmpty { "From the web" }
        progress.visibility = if (d == null) View.VISIBLE else View.INVISIBLE
        full.visibility = if (d == null) View.GONE else View.VISIBLE
        body.removeAllViews()
        if (d == null) {
            // placeholder lines while the page loads
            for (height in intArrayOf(70, 12, 28)) body.addView(View(a).apply {
                background = round(color(k.pill), 20)
                animate().alpha(0.4f).setDuration(700L).withEndAction { animate().alpha(1f).setDuration(700L).start() }.start()
            }, LinearLayout.LayoutParams(-1, dp(height)).apply { topMargin = dp(10) })
            return
        }
        add(label(9.5f, k.accent, true).apply { text = "WEB"; letterSpacing = 0.1f }, 0)
        val answer = d.optString("answer")
        if (answer.isNotBlank()) add(label(17f, k.ink, true).apply {
            text = answer
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setTextColor(Color.WHITE)
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(color("#3B3F99"), color("#1D1F4D"))).apply { cornerRadius = dp(com.tarx.app.executor.cornerFor(a, 18)).toFloat() }
        })
        val images = d.optJSONArray("images")
        if (images != null && images.length() > 0) pictures((0 until minOf(images.length(), 3)).map { images.getString(it) })
        val facts = d.optJSONArray("facts")
        if (facts != null) for (i in 0 until minOf(facts.length(), 3)) add(label(13.5f, k.ink).apply {
            text = "\u2022 " + facts.getJSONObject(i).optString("text"); maxLines = 3; ellipsize = TextUtils.TruncateAt.END
        })
        val results = d.optJSONArray("results")
        if (results != null && results.length() > 0) {
            // short rows: the title and the site; a tap opens the page
            for (i in 0 until minOf(results.length(), 3)) {
                val r = results.getJSONObject(i)
                val link = r.optString("url")
                val item = LinearLayout(a).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(8), dp(14), dp(9))
                    background = round(color(k.pill), 16)
                    setOnClickListener { onFull(link) }
                }
                item.addView(label(13f, k.ink, true).apply { text = "${i + 1}.  " + r.optString("title") + "  \u203a"; maxLines = 2; ellipsize = TextUtils.TruncateAt.END })
                val site = host(link)
                if (site.isNotEmpty()) item.addView(label(11f, k.accent).apply { text = site; maxLines = 1 })
                add(item, 6)
            }
        } else {
            val words = d.optString("text").take(700)
            if (words.isNotBlank()) add(label(13.5f, k.ink).apply { text = words })
        }
        if (body.childCount == 1) add(label(13f, k.mute).apply { text = "No readable data on this page. Tap Open." })
        CardUi.stagger(body)
    }

    /** A row of pictures; one that cannot be loaded takes no space. */
    private fun pictures(sources: List<String>) {
        val row = LinearLayout(a)
        add(row)
        sources.forEach { src ->
            val view = android.widget.ImageView(a).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP; background = round(color(k.pill), 12); clipToOutline = true }
            row.addView(view, LinearLayout.LayoutParams(0, dp(92), 1f).apply { marginEnd = dp(4) })
            Thread {
                val bmp = runCatching {
                    val bytes = if (src.startsWith("data:")) android.util.Base64.decode(src.substringAfter(","), android.util.Base64.DEFAULT)
                        else java.net.URL(src).openConnection().apply { connectTimeout = 2500; readTimeout = 2500 }.getInputStream().use { it.readBytes() }
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }.getOrNull()
                view.post { if (bmp != null) view.setImageBitmap(bmp) else view.visibility = View.GONE }
            }.start()
        }
    }

    fun loading(heading: String) {
        pageUrl = ""
        data = null
        this.heading = heading
        render()
        view.visibility = View.VISIBLE
    }

    fun show(heading: String, data: JSONObject) {
        pageUrl = data.optString("url")
        this.data = data
        this.heading = heading
        render()
        scroll.scrollTo(0, 0)
        view.visibility = View.VISIBLE
    }

    fun hide() { view.visibility = View.GONE }
}
