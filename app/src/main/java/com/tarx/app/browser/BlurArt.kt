package com.tarx.app.browser

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import androidx.core.graphics.ColorUtils
import com.tarx.app.executor.ArtColor

/** The playing song's cover, blurred and darkened, as a rounded background; [accent] is the button colour that goes with it. */
internal class BlurArt(val art: Bitmap, private val radius: Float, private val opacity: Int = 255) : Drawable() {
    private val soft = blurred(art)
    private val base = (ArtColor.of(art) ?: Color.DKGRAY) or (0xFF shl 24)
    /** The cover's own colour, lifted until it reads clearly on the dark backdrop. */
    val accent: Int = base.let { from ->
        var c = from
        val back = ColorUtils.blendARGB(from, Color.BLACK, 0.7f)
        var steps = 0
        while (ColorUtils.calculateContrast(c, back) < 5.0 && steps++ < 10) c = ColorUtils.blendARGB(c, Color.WHITE, 0.15f)
        c
    }
    private val picture = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(base, Color.BLACK, 0.7f), 150) }
    private val path = Path()
    private val box = RectF()
    private val fit = Matrix()

    override fun draw(c: Canvas) {
        box.set(bounds)
        val r = minOf(radius, box.width() / 2f, box.height() / 2f)
        path.reset(); path.addRoundRect(box, r, r, Path.Direction.CW)
        val save = c.saveLayerAlpha(box, opacity)
        c.clipPath(path)
        c.drawColor(ColorUtils.blendARGB(base, Color.BLACK, 0.5f))
        soft?.let {
            val scale = maxOf(box.width() / it.width, box.height() / it.height)
            fit.setScale(scale, scale)
            fit.postTranslate(box.left + (box.width() - it.width * scale) / 2f, box.top + (box.height() - it.height * scale) / 2f)
            c.drawBitmap(it, fit, picture)
        }
        c.drawRect(box, shade)
        c.restoreToCount(save)
    }

    companion object {
        private val blurs = object : LinkedHashMap<Bitmap, Bitmap>(8, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Bitmap, Bitmap>?) = size > 6
        }
        fun blurred(art: Bitmap): Bitmap? = synchronized(blurs) { blurs[art] }
            ?: runCatching { LyricsPanel.blur(art) }.getOrNull()?.also { b -> synchronized(blurs) { blurs[art] = b } }
        /** The slow part (blur and colour) done off the main thread, so the card paints at once when the cover is shown. */
        fun prime(art: Bitmap) { blurred(art); ArtColor.of(art) }
    }

    override fun getOutline(outline: Outline) { outline.setRoundRect(bounds, minOf(radius, bounds.width() / 2f, bounds.height() / 2f)); outline.alpha = opacity / 255f }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
