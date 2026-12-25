package com.tarx.app.browser

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.Drawable

/** What the overlay wears while a song plays. The blur is made once per song, so it costs nothing to draw. */
class SongLook(val art: Bitmap, val blur: Bitmap, val thumb: Bitmap, val title: String, val artist: String) {
    /** A bright version of the thumbnail's colour, for the orb and the sound bars. */
    val accent: Int = FloatArray(3).let { hsl ->
        androidx.core.graphics.ColorUtils.colorToHSL(Bitmap.createScaledBitmap(thumb, 1, 1, true).getPixel(0, 0), hsl)
        if (hsl[1] > 0.08f) hsl[1] = hsl[1].coerceAtLeast(0.7f)
        hsl[2] = 0.68f
        androidx.core.graphics.ColorUtils.HSLToColor(hsl)
    }

    /** The deep colour a card takes while this song plays. */
    val base: Int = LyricsCard.tint(thumb)

    fun named(t: String, a: String) = if (t == title && a == artist) this else SongLook(art, blur, thumb, t, a)

    /** The blurred picture, stretched smoothly into the overlay's shape and dimmed so white text reads. */
    fun backdrop(radius: Float, border: Float): Drawable = object : Drawable() {
        private val shader = BitmapShader(blur, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        private val picture = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).also { it.shader = shader }
        private val dim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x73000000 }
        private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = border; color = accent }
        private val matrix = Matrix()
        override fun draw(c: Canvas) {
            val w = bounds.width().toFloat(); val h = bounds.height().toFloat()
            matrix.setScale(w / blur.width, h / blur.height); shader.setLocalMatrix(matrix)
            c.drawRoundRect(0f, 0f, w, h, radius, radius, picture)
            c.drawRoundRect(0f, 0f, w, h, radius, radius, dim)
            if (border > 0f) c.drawRoundRect(border / 2, border / 2, w - border / 2, h - border / 2, radius, radius, rim)
        }
        override fun getOutline(o: Outline) { o.setRoundRect(bounds, radius) }
        override fun setAlpha(alpha: Int) { picture.alpha = alpha }
        override fun setColorFilter(filter: ColorFilter?) { picture.colorFilter = filter }
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    companion object {
        fun of(art: Bitmap, title: String, artist: String): SongLook {
            val side = minOf(art.width, art.height)
            val square = Bitmap.createBitmap(art, (art.width - side) / 2, (art.height - side) / 2, side, side)
            return SongLook(art, blurred(square), Bitmap.createScaledBitmap(square, 160, 160, true), title, artist)
        }

        private fun blurred(source: Bitmap): Bitmap {
            val n = 40
            val small = Bitmap.createScaledBitmap(source, n, n, true)
            var from = IntArray(n * n).also { small.getPixels(it, 0, n, 0, 0, n, n) }
            // three passes across and down give a very soft blur
            repeat(6) { pass ->
                val to = IntArray(n * n)
                for (y in 0 until n) for (x in 0 until n) {
                    var r = 0; var g = 0; var b = 0
                    for (k in -5..5) {
                        val p = if (pass % 2 == 0) from[y * n + (x + k).coerceIn(0, n - 1)] else from[(y + k).coerceIn(0, n - 1) * n + x]
                        r += p shr 16 and 255; g += p shr 8 and 255; b += p and 255
                    }
                    to[y * n + x] = (255 shl 24) or (r / 11 shl 16) or (g / 11 shl 8) or (b / 11)
                }
                from = to
            }
            return Bitmap.createBitmap(from, n, n, Bitmap.Config.ARGB_8888)
        }
    }
}
