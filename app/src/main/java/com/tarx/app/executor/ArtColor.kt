package com.tarx.app.executor

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.ColorUtils

/** The main colour of a song cover, toned so white or dark text stays readable on it. Null if the cover cannot be read. */
object ArtColor {
    /** The last few covers' colours: asking again for the same cover costs nothing. */
    private val known = object : LinkedHashMap<Bitmap, Int>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Bitmap, Int>?) = size > 6
    }

    fun of(src: Bitmap): Int? = synchronized(known) { known[src] }
        ?: compute(src)?.also { c -> synchronized(known) { known[src] = c } }

    private fun compute(src: Bitmap): Int? = runCatching {
        val flat = if (src.config == Bitmap.Config.HARDWARE) src.copy(Bitmap.Config.ARGB_8888, false) ?: return null else src
        val small = Bitmap.createScaledBitmap(flat, 24, 24, true)
        var r = 0.0; var g = 0.0; var b = 0.0; var wSum = 0.0
        val hsl = FloatArray(3)
        for (y in 0 until small.height) for (x in 0 until small.width) {
            val px = small.getPixel(x, y)
            if (Color.alpha(px) < 200) continue
            ColorUtils.colorToHSL(px, hsl)
            // colourful pixels count more than grey, black and white ones
            val w = 0.15 + hsl[1] * (1.0 - Math.abs(hsl[2] * 2 - 1.0))
            r += Color.red(px) * w; g += Color.green(px) * w; b += Color.blue(px) * w; wSum += w
        }
        if (wSum <= 0.0) return null
        val avg = Color.rgb((r / wSum).toInt(), (g / wSum).toInt(), (b / wSum).toInt())
        ColorUtils.colorToHSL(avg, hsl)
        hsl[1] = hsl[1].coerceIn(0.18f, 0.85f)
        hsl[2] = hsl[2].coerceIn(0.22f, 0.50f)
        ColorUtils.HSLToColor(hsl)
    }.getOrNull()
}
