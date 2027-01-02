package com.tarx.app.browser

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.tarx.app.R

/** Bottom sheet in the Tarx style: titled groups of icon tiles, and list rows. Every tap closes the sheet first. */
class BrowserSheet(private val a: Activity) {
    private val dialog = Dialog(a)
    private val k = Skin(a)
    private val body = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(12), dp(8), dp(12), dp(16))
    }

    init {
        body.addView(android.view.View(a).apply { background = shape(k.grip, 999f) },
            LinearLayout.LayoutParams(dp(36), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(6) })
    }

    private fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()
    private fun shape(color: Int, radius: Float) = GradientDrawable().apply { setColor(color); cornerRadius = radius }

    private fun label(value: String, size: Float, color: String) = TextView(a).apply {
        text = value
        textSize = size
        setTextColor(Color.parseColor(color))
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun icon(res: Int, pad: Int) = ImageView(a).apply {
        setImageResource(res)
        setPadding(dp(pad), dp(pad), dp(pad), dp(pad))
        setColorFilter(Color.parseColor(k.ink))
    }

    fun title(value: String) = body.addView(label(value, 12f, k.mute).apply { setPadding(dp(4), dp(10), dp(4), dp(6)) })

    class Tile(val icon: Int, val name: String, val on: Boolean = false, val tap: () -> Unit)

    /** Four tiles to a row. */
    fun grid(vararg tiles: Tile) = tiles.toList().chunked(4).forEach { line ->
        val row = LinearLayout(a)
        line.forEach { t ->
            val cell = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, dp(6), 0, dp(6))
                contentDescription = t.name
                setOnClickListener { dialog.dismiss(); t.tap() }
            }
            val glyph = icon(t.icon, 11).apply {
                background = shape(Color.parseColor(if (t.on) k.ink else k.pill), 999f)
                if (t.on) setColorFilter(Color.parseColor(k.bg))
            }
            cell.addView(glyph, LinearLayout.LayoutParams(dp(40), dp(40)))
            cell.addView(label(t.name, 11f, k.mute).apply { gravity = Gravity.CENTER; setPadding(0, dp(4), 0, 0) })
            row.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
        }
        repeat(4 - line.size) { row.addView(android.view.View(a), LinearLayout.LayoutParams(0, 1, 1f)) }
        body.addView(row)
    }

    /** A list line with an optional second line and an optional button on the right. */
    fun row(name: String, detail: String = "", selected: Boolean = false, action: Int = 0, onAction: () -> Unit = {}, tap: () -> Unit) {
        val row = LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, dp(4), 0)
            background = shape(Color.parseColor(if (selected) k.pill else k.panel), dp(14).toFloat())
            setOnClickListener { dialog.dismiss(); tap() }
        }
        val words = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(name, 13f, k.ink))
            if (detail.isNotEmpty()) addView(label(detail, 11f, k.mute))
        }
        row.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        if (action != 0) row.addView(icon(action, 13).apply {
            contentDescription = "Remove"
            setOnClickListener { dialog.dismiss(); onAction() }
        }, LinearLayout.LayoutParams(dp(40), dp(44)))
        body.addView(row, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(4) })
    }

    fun show() {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val scroll = ScrollView(a).apply {
            overScrollMode = android.view.View.OVER_SCROLL_NEVER
            val r = dp(22).toFloat()
            background = GradientDrawable().apply {
                setColor(Color.parseColor(k.bg))
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            addView(body)
        }
        dialog.setContentView(scroll)
        dialog.show()
        dialog.window?.run {
            setWindowAnimations(0)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }
}
