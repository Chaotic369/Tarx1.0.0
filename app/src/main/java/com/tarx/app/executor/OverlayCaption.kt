package com.tarx.app.executor

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.ReplacementSpan
import android.text.style.TypefaceSpan
import android.widget.TextView
import androidx.core.graphics.ColorUtils

/** Words and status marks for the fixed-size caption box on the main overlay. */
internal enum class Mark { WORKING, DONE, FAILED, QUICK }

internal data class Status(val mark: Mark, val title: String, val body: String)

private val SYMBOLS = Regex("[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{2B00}-\\x{2BFF}\\x{FE0F}\\x{200D}]")

internal fun cleanCaption(s: String) = s.replace(SYMBOLS, "").replace(Regex("\\s+"), " ").trim()

/** Turns the raw status line ("▶ open_app", "✓ …", "ERR: …") into a title and plain words; null for ordinary text. */
internal fun statusOf(text: String): Status? {
    val heads = listOf(
        "▶" to (Mark.WORKING to "Working"), "> " to (Mark.WORKING to "Working"),
        "✓" to (Mark.DONE to "Done"), "OK:" to (Mark.DONE to "Done"),
        "✕" to (Mark.FAILED to "Failed"), "ERR:" to (Mark.FAILED to "Failed"),
        "⚡" to (Mark.QUICK to "Quick action"),
    )
    val (prefix, kind) = heads.firstOrNull { text.startsWith(it.first) } ?: return null
    val body = cleanCaption(text.removePrefix(prefix).replace('_', ' ')).replaceFirstChar { it.uppercase() }
    return Status(kind.first, kind.second, body)
}

/** The newest words that fit in [lines] lines, so the box never needs to grow. */
internal fun tailFit(s: String, paint: TextPaint, width: Int, lines: Int): String {
    fun count(t: String) = StaticLayout.Builder.obtain(t, 0, t.length, paint, width.coerceAtLeast(1))
        .setIncludePad(false).setBreakStrategy(Layout.BREAK_STRATEGY_SIMPLE)
        .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE).build().lineCount
    if (count(s) <= lines) return s
    var rest = s
    while (rest.length > 1) {
        val space = rest.indexOf(' ')
        rest = if (space >= 0) rest.substring(space + 1) else rest.drop(4)
        if (count("\u2026$rest") <= lines) break
    }
    return "\u2026$rest"
}

/** A small tinted disc with a drawn mark, in place of emoji and tick characters. */
private class MarkSpan(private val mark: Mark, private val color: Int) : ReplacementSpan() {
    override fun getSize(p: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        if (fm != null) p.getFontMetricsInt(fm)
        return (p.textSize * 1.4f).toInt()
    }

    override fun draw(c: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, p: Paint) {
        val s = p.textSize
        val r = s * 0.52f
        val cx = x + r
        val cy = y - s * 0.36f
        val pen = Paint(Paint.ANTI_ALIAS_FLAG)
        pen.color = ColorUtils.setAlphaComponent(color, 0x33)
        c.drawCircle(cx, cy, r, pen)
        pen.color = color
        pen.style = Paint.Style.STROKE
        pen.strokeWidth = s * 0.13f
        pen.strokeCap = Paint.Cap.ROUND
        pen.strokeJoin = Paint.Join.ROUND
        val u = r * 0.5f
        val path = Path()
        when (mark) {
            Mark.DONE -> { path.moveTo(cx - u, cy); path.lineTo(cx - u * 0.25f, cy + u * 0.7f); path.lineTo(cx + u, cy - u * 0.65f) }
            Mark.FAILED -> { path.moveTo(cx - u * 0.75f, cy - u * 0.75f); path.lineTo(cx + u * 0.75f, cy + u * 0.75f); path.moveTo(cx + u * 0.75f, cy - u * 0.75f); path.lineTo(cx - u * 0.75f, cy + u * 0.75f) }
            Mark.WORKING -> { path.moveTo(cx - u * 0.4f, cy - u * 0.8f); path.lineTo(cx + u * 0.5f, cy); path.lineTo(cx - u * 0.4f, cy + u * 0.8f) }
            Mark.QUICK -> { path.moveTo(cx + u * 0.3f, cy - u); path.lineTo(cx - u * 0.6f, cy + u * 0.15f); path.lineTo(cx + u * 0.6f, cy - u * 0.15f); path.lineTo(cx - u * 0.3f, cy + u) }
        }
        c.drawPath(path, pen)
    }
}

/** A small bold title on the first line, the words under it. */
internal fun TextView.captionWith(title: String, color: Int, mark: Mark?, body: String, face: Typeface): CharSequence {
    val out = SpannableStringBuilder()
    if (mark != null) {
        out.append("\uFFFC ")
        out.setSpan(MarkSpan(mark, color), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    out.append(title)
    val end = out.length
    out.setSpan(ForegroundColorSpan(color), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    out.setSpan(RelativeSizeSpan(0.86f), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    if (android.os.Build.VERSION.SDK_INT >= 28) out.setSpan(TypefaceSpan(face), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    if (body.isNotEmpty()) out.append("\n").append(body)
    return out
}
