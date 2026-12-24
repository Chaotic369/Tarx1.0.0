package com.tarx.app.executor

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.tarx.app.TarxApp

/** The controls that open under the orb on a tap: mic, type, stop, quick asks, chat history. */
class OverlayTray(
    c: Context,
    private val onType: () -> Unit,
    private val onHideText: () -> Unit,
    private val onEnd: () -> Unit,
) : LinearLayout(c) {
    private val app get() = TarxApp.get(context)
    private val icons = ArrayList<SvgIconView>()
    private val labels = ArrayList<TextView>()
    private val tiles = ArrayList<View>()
    private val status = TextView(c).apply { textSize = 12f; typeface = uiFont(c, medium = true); gravity = Gravity.CENTER; setPadding(dp(6), dp(8), dp(6), dp(2)) }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private companion object {
        const val BROWSER = "M4 4h16a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1z M3 9h18 M6 6.5h0.1 M9 6.5h0.1"
        const val KEYBOARD = "M4 6h16a1.5 1.5 0 0 1 1.5 1.5v9A1.5 1.5 0 0 1 20 18H4a1.5 1.5 0 0 1-1.5-1.5v-9A1.5 1.5 0 0 1 4 6z M6 10h0.1 M10 10h0.1 M14 10h0.1 M18 10h0.1 M8 14h8"
        const val STOP = "M7 6h10a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1z"
    }

    private class Item(val icon: String, val label: String, val onClick: () -> Unit)

    init {
        orientation = VERTICAL
        addView(status)
        addView(row(listOf(
            Item(KEYBOARD, "Type") { unlocked { onType() } },
            Item(STOP, "Stop") { app.live.stopTask() },
            Item(BROWSER, "Browser") { unlocked {
                context.startActivity(android.content.Intent(context, com.tarx.app.ui.MainActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("browser", true))
            } },
        )))
    }

    /** A row of equal-width buttons: a round icon with its name underneath. */
    private fun row(items: List<Item>) = LinearLayout(context).apply {
        items.forEach { item ->
            val icon = SvgIconView(context, item.icon).also { icons += it }
            val tile = FrameLayout(context).apply {
                addView(icon, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            }.also { tiles += it }
            val name = TextView(context).apply {
                text = item.label; textSize = 11f; typeface = uiFont(context, medium = true); gravity = Gravity.CENTER; maxLines = 1
                setPadding(0, dp(4), 0, 0)
            }.also { labels += it }
            addView(LinearLayout(context).apply {
                orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; contentDescription = item.label; isClickable = true
                addView(tile, LayoutParams(dp(52), dp(52)))
                addView(name, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                setOnClickListener { item.onClick() }
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { topMargin = dp(8) })
        }
    }

    /** The card shows over the lock screen; private things wait until the phone is unlocked. */
    private fun unlocked(action: () -> Unit) {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (km.isKeyguardLocked) status.text = "Unlock your phone to use this" else action()
    }

    /** [color] is the caption colour: dark ink means the card is light, so deeper hues are used. */
    fun tint(color: Int) {
        val light = ColorUtils.calculateLuminance(color) < 0.4
        fun hue(dark: String, deep: String) = Color.parseColor(if (light) deep else dark)
        val fills = listOf(hue("#6FA8FF", "#1F62D0"), hue("#F9BD5E", "#985600"), hue("#45CFDB", "#08727E"))
        status.setTextColor(ColorUtils.setAlphaComponent(color, 0xCC))
        labels.forEach { it.setTextColor(ColorUtils.setAlphaComponent(color, 0xDD)) }
        icons.forEachIndexed { i, icon -> icon.setColor(fills[i]) }
        tiles.forEachIndexed { i, tile ->
            tile.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ColorUtils.setAlphaComponent(fills[i], 0x26)) }
        }
    }

    fun refresh(mode: Int) {
        if (visibility != VISIBLE) return
        status.text = when (mode) {
            OverlayManager.ORB_SPEAKING -> "Speaking"
            OverlayManager.ORB_WORKING -> "Working on it"
            else -> if (app.live.micOn.value) "Listening" else "Mic is off"
        }
    }
}
