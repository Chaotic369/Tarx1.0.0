package com.tarx.app.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.Base64
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.tarx.app.executor.SvgIconView
import com.tarx.app.executor.cornerFor
import com.tarx.app.executor.uiFont
import java.net.URL

/** 24x24 stroke icons drawn for the cards. */
internal object Icons {
    const val CLOSE = "M7,7 L17,17 M17,7 L7,17"
    const val OUT = "M13,5 H19 V11 M19,5 L11,13 M17,14 V18 A1,1 0 0 1 16,19 H6 A1,1 0 0 1 5,18 V8 A1,1 0 0 1 6,7 H10"
    const val COPY = "M9,9 H18 A1,1 0 0 1 19,10 V19 A1,1 0 0 1 18,20 H9 A1,1 0 0 1 8,19 V10 A1,1 0 0 1 9,9 Z M5,15 V5 A1,1 0 0 1 6,4 H15"
    const val CHECK = "M5,12.5 L10,17.5 L19,7.5"
    const val SEARCH = "M11,4.5 A6.5,6.5 0 1 1 10.9,4.5 M16,16 L20,20"
    const val PIN = "M12,21 C8,16.5 5.5,13.2 5.5,9.8 A6.5,6.5 0 0 1 18.5,9.8 C18.5,13.2 16,16.5 12,21 Z M12,7.6 A2.3,2.3 0 1 1 11.9,7.6"
    const val NEWS = "M4,5 H17 V18 A2,2 0 0 0 19,20 H6 A2,2 0 0 1 4,18 Z M17,9 H20 V18 A1.5,1.5 0 0 1 17,18 M7,9 H14 M7,12.5 H14 M7,16 H11"
    const val PRICE = "M4,4 H11.5 L20,12.5 L12.5,20 L4,11.5 Z M8,8 L8.1,8"
    const val COMPARE = "M12,4 V20 M5,8 H9 M5,12 H9 M15,12 H19 M15,16 H19"
    const val STEPS = "M4,6 L5.5,7.5 L8,5 M4,12 L5.5,13.5 L8,11 M4,18 L5.5,19.5 L8,17 M11,6.5 H20 M11,12.5 H20 M11,18.5 H20"
    const val PLAY = "M8,5.5 L18.5,12 L8,18.5 Z"
    const val PAUSE = "M7,5.5 H10 V18.5 H7 Z M14,5.5 H17 V18.5 H14 Z"
    const val PREV = "M6,6 H8 V18 H6 Z M19,6 L9.5,12 L19,18 Z"
    const val NEXT = "M16,6 H18 V18 H16 Z M5,6 L14.5,12 L5,18 Z"
    const val CALC = "M6,4 H18 A1,1 0 0 1 19,5 V19 A1,1 0 0 1 18,20 H6 A1,1 0 0 1 5,19 V5 A1,1 0 0 1 6,4 Z M8,8 H16 M8.5,12.5 L8.6,12.5 M12,12.5 L12.1,12.5 M15.5,12.5 L15.6,12.5 M8.5,16 L8.6,16 M12,16 L12.1,16 M15.5,16 L15.6,16"
    const val SWAP = "M5,9 H18 L14.5,5.5 M19,15 H6 L9.5,18.5"
    const val INFO = "M12,3.5 A8.5,8.5 0 1 1 11.9,3.5 M12,11 V16.5 M12,7.8 L12,7.9"
    const val TRAIN = "M8,4 H16 A2,2 0 0 1 18,6 V15 A2,2 0 0 1 16,17 H8 A2,2 0 0 1 6,15 V6 A2,2 0 0 1 8,4 Z M6,11 H18 M9,14 L9.1,14 M15,14 L15.1,14 M9,17 L7,20 M15,17 L17,20"
    const val NOTE = "M9,17.5 V6 L19,4 V15.5 M9,17.5 A2.5,2.3 0 1 1 8.9,17.4 M19,15.5 A2.5,2.3 0 1 1 18.9,15.4"
    const val LYRICS = "M4,6 H15 M4,10 H13 M4,14 H9 M4,18 H9 M17,17.5 V9 L21,10.5 M17,17.5 A2,1.8 0 1 1 16.9,17.4"
    const val DROP = "M12,4 C9,8 6.5,11 6.5,14 A5.5,5.5 0 0 0 17.5,14 C17.5,11 15,8 12,4 Z"
    const val WIND = "M3,9 H13 A2.5,2.5 0 1 0 10.5,6.5 M3,13 H18 A2.5,2.5 0 1 1 15.5,15.5 M3,17 H9"

    const val SUN = "M12,8 A4,4 0 1 1 11.9,8 M12,2.5 V4.5 M12,19.5 V21.5 M2.5,12 H4.5 M19.5,12 H21.5 M5.3,5.3 L6.7,6.7 M17.3,17.3 L18.7,18.7 M5.3,18.7 L6.7,17.3 M17.3,6.7 L18.7,5.3"
    const val MOON = "M19,14.5 A7.8,7.8 0 0 1 9.5,5 A7.8,7.8 0 1 0 19,14.5 Z"
    const val SMALL_SUN = "M8,5.5 A3,3 0 1 1 7.9,5.5 M8,1.8 V3 M2.3,8.5 H3.5 M4,4.5 L4.9,5.4 M12,4.5 L11.1,5.4"
    const val CLOUD = "M7.5,19 A4,4 0 0 1 7.3,11 A5,5 0 0 1 17,11.2 A3.9,3.9 0 0 1 16.8,19 Z"
    const val HIGH_CLOUD = "M7.5,15 A4,4 0 0 1 7.3,7 A5,5 0 0 1 17,7.2 A3.9,3.9 0 0 1 16.8,15 Z"
    const val RAIN = "M8,17.5 L7,20.5 M12.5,17.5 L11.5,20.5 M17,17.5 L16,20.5"
    const val SNOW = "M8,18.5 L8.1,18.5 M12,20.5 L12.1,20.5 M16,18.5 L16.1,18.5"
    const val BOLT = "M12.5,15 L10,19 H13 L11,22.5"
    const val FOG = "M5,18 H19 M7,21 H17"
}

/** The one look every card shares: a flat surface, a hairline edge, no gradients and no boxes inside boxes. */
internal class Kit(val c: Context) {
    private val prefs: com.tarx.app.data.Prefs = com.tarx.app.TarxApp.get(c).latestPrefs
    // The same surface as the overlay pill (theme, black, white or a custom colour), so both always match.
    private val base: Int = Color.parseColor(com.tarx.app.data.ThemeMode.surface(c, prefs.overlayBg))
    val dark: Boolean = androidx.core.graphics.ColorUtils.calculateLuminance(base) <= 0.35
    val surface: Int = base
    val ink: Int = Color.parseColor(if (dark) "#F3F4F6" else "#111318")
    val mute: Int = Color.parseColor(if (dark) "#8B9098" else "#6B7079")
    val line: Int = Color.parseColor(if (dark) "#1FFFFFFF" else "#16000000")
    val soft: Int = Color.parseColor(if (dark) "#14FFFFFF" else "#0D000000")
    val accent: Int = androidx.core.graphics.ColorUtils.blendARGB(
        runCatching { Color.parseColor(prefs.accent) }.getOrDefault(Color.parseColor("#EA580C")),
        if (dark) Color.WHITE else Color.BLACK, 0.2f)

    fun dp(v: Int): Int = (v * c.resources.displayMetrics.density).toInt()

    fun round(color: Int, radius: Int): GradientDrawable = GradientDrawable().apply { setColor(color); cornerRadius = dp(cornerFor(c, radius)).toFloat() }
    fun panel(): GradientDrawable = round(surface, 20).apply { setStroke(maxOf(1, dp(1)), line) }

    fun text(s: CharSequence, size: Float, color: Int = ink, bold: Boolean = false, lines: Int = 0): TextView = TextView(c).apply {
        text = s; textSize = size; setTextColor(color); typeface = uiFont(c, bold); includeFontPadding = false
        setLineSpacing(0f, 1.2f)
        if (lines > 0) { maxLines = lines; ellipsize = TextUtils.TruncateAt.END }
    }

    fun column(): LinearLayout = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    fun row(): LinearLayout = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }

    fun put(parent: LinearLayout, v: View, top: Int = 8, height: Int = -2) =
        parent.addView(v, LinearLayout.LayoutParams(-1, height).apply { topMargin = if (parent.childCount == 0) 0 else dp(top) })

    fun divider(parent: LinearLayout) { put(parent, View(c).apply { setBackgroundColor(line) }, 8, maxOf(1, dp(1))) }

    fun icon(path: String, color: Int = ink, filled: Boolean = false): SvgIconView = SvgIconView(c, path, filled).apply { setColor(color) }

    /** An icon with a comfortable touch area around it. */
    fun button(path: String, label: String, color: Int = mute, size: Int = 14, filled: Boolean = false, tap: (SvgIconView) -> Unit): FrameLayout = FrameLayout(c).apply {
        val image = icon(path, color, filled)
        addView(image, FrameLayout.LayoutParams(dp(size), dp(size), Gravity.CENTER))
        contentDescription = label
        setOnClickListener { tap(image) }
    }

    /** A picture that takes no space when it cannot be loaded. [gone] runs then. */
    fun picture(src: String, radius: Int = 10, gone: (View) -> Unit = { it.visibility = View.GONE }): ImageView {
        val view = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = round(soft, radius); clipToOutline = true }
        cache.get(src)?.let { view.setImageBitmap(it); return view }
        if (!src.startsWith("https://") && !src.startsWith("data:image/")) { gone(view); return view }
        Thread {
            val bmp = runCatching { load(src) }.getOrNull()
            view.post { if (bmp != null) { cache.put(src, bmp); view.setImageBitmap(bmp); Motion.arrive(view) } else gone(view) }
        }.start()
        return view
    }

    private fun load(src: String): Bitmap? {
        val bytes = if (src.startsWith("data:")) Base64.decode(src.substringAfter(","), Base64.DEFAULT)
        else URL(src).openConnection().run {
            connectTimeout = 3500; readTimeout = 3500
            setRequestProperty("User-Agent", "Tarx/1.0 (Android)")
            getInputStream().use { input ->
                val out = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(16 * 1024)
                while (out.size() < 3_000_000) { val n = input.read(chunk); if (n < 0) break; out.write(chunk, 0, n) }
                out.toByteArray()
            }
        }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        o.inSampleSize = 1
        while (o.outWidth / (o.inSampleSize * 2) >= dp(240)) o.inSampleSize *= 2
        o.inJustDecodeBounds = false
        // tiny images are trackers and icons, not pictures of anything
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)?.takeIf { it.width >= 64 && it.height >= 64 }
    }

    companion object {
        private val cache = LruCache<String, Bitmap>(24)
    }
}

/** A scroll view that is only as tall as its content, up to [limit] pixels. */
internal class CapScroll(c: Context, var limit: Int) : ScrollView(c) {
    init { isVerticalScrollBarEnabled = false; isVerticalFadingEdgeEnabled = true; setFadingEdgeLength((16 * c.resources.displayMetrics.density).toInt()) }
    override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
}
