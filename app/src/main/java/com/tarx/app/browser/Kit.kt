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

/** Solid icons (24x24, filled even-odd). */
internal object Solid {
    const val CLOSE = "M19,6.41L17.59,5 12,10.59 6.41,5 5,6.41 10.59,12 5,17.59 6.41,19 12,13.41 17.59,19 19,17.59 13.41,12z"
    const val CHECK = "M9,16.17L4.83,12l-1.42,1.41L9,19 21,7l-1.41,-1.41z"
    const val COPY = "M16,1H4C2.9,1 2,1.9 2,3v14h2V3h12V1zM19,5H8C6.9,5 6,5.9 6,7v14c0,1.1 0.9,2 2,2h11c1.1,0 2,-0.9 2,-2V7C21,5.9 20.1,5 19,5z"
    const val OUT = "M19,19H5V5h7V3H5C3.89,3 3,3.9 3,5v14c0,1.1 0.89,2 2,2h14c1.1,0 2,-0.9 2,-2v-7h-2zM14,3v2h3.59l-9.83,9.83 1.41,1.41L19,6.41V10h2V3z"
    const val SEARCH = "M15.5,14h-0.79l-0.28,-0.27C15.41,12.59 16,11.11 16,9.5 16,5.91 13.09,3 9.5,3S3,5.91 3,9.5 5.91,16 9.5,16c1.61,0 3.09,-0.59 4.23,-1.57l0.27,0.28v0.79l5,4.99L20.49,19zM9.5,14C7.01,14 5,11.99 5,9.5S7.01,5 9.5,5 14,7.01 14,9.5 11.99,14 9.5,14z"
    const val ARTICLE = "M19,3H5C3.9,3 3,3.9 3,5v14c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2V5C21,3.9 20.1,3 19,3zM14,17H7v-2h7zM17,13H7v-2h10zM17,9H7V7h10z"
    const val CHART = "M4,9h4v11H4z M10,4h4v16h-4z M16,13h4v7h-4z"
    const val CLOCK = "M12,2C6.5,2 2,6.5 2,12s4.5,10 10,10 10,-4.5 10,-10S17.5,2 12,2zM16.2,16.2L11,13V7h1.5v5.2l4.5,2.7z"
    const val LINK = "M3.9,12c0,-1.71 1.39,-3.1 3.1,-3.1h4V7H7c-2.76,0 -5,2.24 -5,5s2.24,5 5,5h4v-1.9H7c-1.71,0 -3.1,-1.39 -3.1,-3.1zM8,13h8v-2H8zM17,7h-4v1.9h4c1.71,0 3.1,1.39 3.1,3.1s-1.39,3.1 -3.1,3.1h-4V17h4c2.76,0 5,-2.24 5,-5s-2.24,-5 -5,-5z"
    const val PHOTO = "M21,19V5c0,-1.1 -0.9,-2 -2,-2H5C3.9,3 3,3.9 3,5v14c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2zM8.5,13.5l2.5,3.01L14.5,12l4.5,6H5z"
    const val NEWS = "M4,4h13v4h3v10c0,1.1 -0.9,2 -2,2H6c-1.1,0 -2,-0.9 -2,-2z M7,7v4h7V7z M7,13v2h7v-2z"
    const val VIDEO = "M17,10.5V7c0,-0.55 -0.45,-1 -1,-1H4C3.45,6 3,6.45 3,7v10c0,0.55 0.45,1 1,1h12c0.55,0 1,-0.45 1,-1v-3.5l4,4v-11z"
    const val PIN = "M12,2C8.13,2 5,5.13 5,9c0,5.25 7,13 7,13s7,-7.75 7,-13c0,-3.87 -3.13,-7 -7,-7zM12,11.5c-1.38,0 -2.5,-1.12 -2.5,-2.5s1.12,-2.5 2.5,-2.5 2.5,1.12 2.5,2.5 -1.12,2.5 -2.5,2.5z"
    const val INFO = "M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2zM13,17h-2v-6h2zM13,9h-2V7h2z"
    const val CALC = "M19,3H5C3.9,3 3,3.9 3,5v14c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2V5C21,3.9 20.1,3 19,3z M7,7h10v3H7z M7,13h3v3H7z M14,13h3v3h-3z"
    const val SWAP = "M6.99,11L3,15l3.99,4v-3H14v-2H6.99zM21,9l-3.99,-4v3H10v2h7.01v3z"
    const val PRICE = "M21.41,11.58l-9,-9C12.05,2.22 11.55,2 11,2H4C2.9,2 2,2.9 2,4v7c0,0.55 0.22,1.05 0.59,1.42l9,9c0.36,0.36 0.86,0.58 1.41,0.58s1.05,-0.22 1.41,-0.59l7,-7c0.37,-0.36 0.59,-0.86 0.59,-1.41s-0.23,-1.06 -0.59,-1.42zM5.5,7C4.67,7 4,6.33 4,5.5S4.67,4 5.5,4 7,4.67 7,5.5 6.33,7 5.5,7z"
    const val LIST = "M3,5h3v3H3z M8,5h13v3H8z M3,10.5h3v3H3z M8,10.5h13v3H8z M3,16h3v3H3z M8,16h13v3H8z"
    const val COMPARE = "M3,4h8v16H3z M13,4h8v16h-8z"
    const val TRAIN = "M12,2c-4,0 -8,0.5 -8,4v9.5C4,17.43 5.57,19 7.5,19L6,20.5V21h2l2,-2h4l2,2h2v-0.5L16.5,19c1.93,0 3.5,-1.57 3.5,-3.5V6c0,-3.5 -3.58,-4 -8,-4zM7.5,17C6.67,17 6,16.33 6,15.5S6.67,14 7.5,14 9,14.67 9,15.5 8.33,17 7.5,17zM11,10H6V6h5zM16.5,17c-0.83,0 -1.5,-0.67 -1.5,-1.5s0.67,-1.5 1.5,-1.5 1.5,0.67 1.5,1.5 -0.67,1.5 -1.5,1.5zM18,10h-5V6h5z"
    const val DROP = "M12,3C9,7 6,11 6,14.5a6,6 0 0 0 12,0C18,11 15,7 12,3z"
    const val SHAPES = "M12,2l-5.5,9h11L12,2zM17.5,17.5m-4.5,0a4.5,4.5 0 1,0 9,0a4.5,4.5 0 1,0 -9,0M3,13.5h8v8H3z"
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
    fun panel(): GradientDrawable = round(androidx.core.graphics.ColorUtils.setAlphaComponent(surface, prefs.overlayOpacity.toInt().coerceIn(0, 100) * 255 / 100), 20)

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
    /** Tap: [target] grows a bit; tap again: back to its size. [small] and [big] are heights in dp. */
    fun grow(tapped: View, target: View, small: Int, big: Int, after: () -> Unit = {}) = tapped.setOnClickListener {
        val lp = target.layoutParams ?: return@setOnClickListener
        lp.height = if (lp.height >= dp(big)) dp(small) else dp(big)
        target.layoutParams = lp
        after()
    }

    fun picture(src: String, radius: Int = 10, gone: (View) -> Unit = { it.visibility = View.GONE }): ImageView {
        val view = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = round(soft, radius); clipToOutline = true }
        cache.get(src)?.let { view.setImageBitmap(it); return view }
        if (!src.startsWith("https://") && !src.startsWith("data:image/")) { gone(view); return view }
        val show: (Bitmap?) -> Unit = { bmp ->
            view.post { if (bmp != null) { view.setImageBitmap(bmp); Motion.arrive(view) } else gone(view) }
        }
        // the big picture and its thumbnail share one download
        synchronized(waiting) {
            waiting[src]?.let { it += show; return view }
            waiting[src] = mutableListOf(show)
        }
        loaders.execute {
            val bmp = runCatching { load(src) }.getOrNull()
            if (bmp != null) cache.put(src, bmp)
            synchronized(waiting) { waiting.remove(src) }?.forEach { it(bmp) }
        }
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
        private val cache = LruCache<String, Bitmap>(48)
        private val loaders = java.util.concurrent.Executors.newFixedThreadPool(6)
        private val waiting = HashMap<String, MutableList<(Bitmap?) -> Unit>>()
    }
}

/** A scroll view that is only as tall as its content, up to [limit] pixels. */
internal class CapScroll(c: Context, var limit: Int) : ScrollView(c) {
    init { isVerticalScrollBarEnabled = false; isVerticalFadingEdgeEnabled = true; setFadingEdgeLength((16 * c.resources.displayMetrics.density).toInt()) }
    override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
}
