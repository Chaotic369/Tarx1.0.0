package com.tarx.app.executor

import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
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
    private val headings = ArrayList<TextView>()
    private var ink = Color.WHITE
    private val divider = View(c)
    private val status = TextView(c).apply { textSize = 12f; typeface = uiFont(c, medium = true); gravity = Gravity.CENTER; setPadding(dp(6), dp(8), dp(6), dp(2)) }
    private val history = LinearLayout(c).apply { orientation = VERTICAL }
    private val historyScroll = ScrollView(c).apply { addView(history); visibility = GONE }
    private var shown = ""
    private lateinit var micIcon: SvgIconView
    private lateinit var micLabel: TextView

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private companion object {
        const val MIC = "M12 3a3 3 0 0 0-3 3v5a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3z M5.5 11.5a6.5 6.5 0 0 0 13 0 M12 18v3"
        const val BROWSER = "M4 4h16a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1z M3 9h18 M6 6.5h0.1 M9 6.5h0.1"
        const val MIC_OFF = "$MIC M4 4L20 20"
        const val KEYBOARD = "M4 6h16a1.5 1.5 0 0 1 1.5 1.5v9A1.5 1.5 0 0 1 20 18H4a1.5 1.5 0 0 1-1.5-1.5v-9A1.5 1.5 0 0 1 4 6z M6 10h0.1 M10 10h0.1 M14 10h0.1 M18 10h0.1 M8 14h8"
        const val STOP = "M7 6h10a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1z"
        const val CAPTIONS = "M4 5h16a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1z M7 11h4 M14 11h3 M7 15h10"
        const val POWER = "M12 3v8 M6.5 6.5a8 8 0 1 0 11 0"
        const val EYE = "M2.5 12s3.500-6 9.500-6 9.500 6 9.500 6-3.500 6-9.500 6-9.500-6-9.500-6z M12 9.500a2.500 2.500 0 1 0 0 5 2.500 2.500 0 0 0 0-5z"
        const val LINES = "M5 7h14 M5 12h14 M5 17h8"
        const val SPEAKER = "M4 9.500h3.500L12 5.500v13l-4.500-4H4z M15.500 9a4.500 4.500 0 0 1 0 6 M18 6.500a8 8 0 0 1 0 11"
        const val GLOBE = "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18z M3 12h18 M12 3c3 3 3 15 0 18 M12 3c-3 3-3 15 0 18"
        const val REPLY = "M9 7l-5 5 5 5 M4 12h10a6 6 0 0 1 6 6"
        const val TIMER = "M12 6a7.500 7.500 0 1 0 0 15 7.500 7.500 0 0 0 0-15z M12 9.500v4l2.500 1.500 M9.500 3h5"
        const val COPY = "M9 9h10a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1H9a1 1 0 0 1-1-1v-9a1 1 0 0 1 1-1z M16 5H5a1 1 0 0 0-1 1v10"
        const val HISTORY = "M4 5v5h5 M4.500 10a8 8 0 1 1 0.500 5 M12 8v4.500l3 1.500"
    }

    private class Item(val icon: String, val label: String, val onClick: () -> Unit)

    init {
        orientation = VERTICAL
        addView(status)

        // main controls
        val top = row(listOf(
            Item(MIC, "Mute") { app.live.setMic(!app.live.micOn.value); postDelayed({ refresh(LiveStatus.mode.value) }, 300L) },
            Item(KEYBOARD, "Type") { unlocked { onType() } },
            Item(STOP, "Stop") { app.live.stopTask() },
            Item(POWER, "End") { onEnd() },
        ))
        val micButton = top.getChildAt(0) as LinearLayout
        micIcon = (micButton.getChildAt(0) as FrameLayout).getChildAt(0) as SvgIconView
        micLabel = micButton.getChildAt(1) as TextView
        addView(top)

        fun heading(value: String) = addView(TextView(context).apply {
            text = value.uppercase(); textSize = 9.5f; letterSpacing = 0.1f; typeface = uiFont(context, medium = true); setPadding(dp(8), dp(14), 0, 0)
        }.also { headings += it })
        fun ask(icon: String, label: String, text: String) = Item(icon, label) { unlocked { app.live.sendText(text) } }
        heading("On this screen")
        addView(row(listOf(
            ask(EYE, "Explain", "Tell me briefly what is on my screen."),
            ask(LINES, "Summary", "Summarise what is on my screen in three short points."),
            ask(SPEAKER, "Read", "Read the main text on my screen aloud."),
            ask(GLOBE, "Translate", "Translate the text on my screen into English."),
            ask(REPLY, "Reply", "Read the message on my screen and suggest a short reply. Do not send it."),
        )))
        heading("Tools")
        addView(row(listOf(
            Item(BROWSER, "Browser") { unlocked {
                context.startActivity(android.content.Intent(context, com.tarx.app.ui.MainActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("browser", true))
            } },
            Item(COPY, "Copy") { unlocked { copy(app.live.chat.value.lastOrNull { it.kind == "tarx" }?.text) } },
            Item(HISTORY, "History") { unlocked {
                historyScroll.visibility = if (historyScroll.visibility == VISIBLE) GONE else VISIBLE
                shown = ""; fillHistory()
            } },
            Item(CAPTIONS, "Captions") { onHideText() },
            ask(TIMER, "5 min", "Set a timer for 5 minutes."),
        )))
        addView(historyScroll, LayoutParams(LayoutParams.MATCH_PARENT, dp(150)).apply { topMargin = dp(8) })
    }

    /** A row of equal-width buttons: a round icon with its name underneath. */
    private fun row(items: List<Item>) = LinearLayout(context).apply {
        items.forEach { item ->
            val icon = SvgIconView(context, item.icon).also { icons += it }
            val tile = FrameLayout(context).apply {
                addView(icon, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
            }.also { tiles += it }
            val name = TextView(context).apply {
                text = item.label; textSize = 10f; typeface = uiFont(context, medium = true); gravity = Gravity.CENTER; maxLines = 1
                setPadding(0, dp(3), 0, 0)
            }.also { labels += it }
            addView(LinearLayout(context).apply {
                orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; contentDescription = item.label; isClickable = true
                addView(tile, LayoutParams(dp(40), dp(40)))
                addView(name, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                setOnClickListener { item.onClick() }
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { topMargin = dp(6) })
        }
    }

    /** The card shows over the lock screen; private things wait until the phone is unlocked. */
    private fun unlocked(action: () -> Unit) {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (km.isKeyguardLocked) status.text = "Unlock your phone to use this" else action()
    }

    private fun copy(text: String?) {
        if (text.isNullOrBlank()) { status.text = "Nothing to copy yet"; return }
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Tarx", text))
        status.text = "Copied"
    }

    private fun fillHistory() {
        if (historyScroll.visibility != VISIBLE) return
        val lines = app.live.chat.value.takeLast(12)
        val key = lines.joinToString("\n") { it.kind + it.text }
        if (key == shown && history.childCount > 0) return   // nothing new: do not rebuild the list
        shown = key
        history.removeAllViews()
        if (lines.isEmpty()) history.addView(TextView(context).apply { text = "No messages yet"; setTextColor(ink); setPadding(dp(8), dp(8), dp(8), dp(8)) })
        lines.forEach { e ->
            history.addView(TextView(context).apply {
                text = (if (e.kind == "you") "You: " else if (e.kind == "tarx") "Tarx: " else "") + e.text
                textSize = 13f; typeface = uiFont(context, medium = false); setTextColor(ink); alpha = if (e.kind == "you") 0.7f else 1f
                setPadding(dp(8), dp(6), dp(8), dp(6))
                setOnClickListener { copy(e.text) }
            })
        }
        historyScroll.post { historyScroll.fullScroll(FOCUS_DOWN) }
    }

    /** [color] is the caption colour: dark ink means the card is light, so deeper hues are used. */
    fun tint(color: Int) {
        ink = color
        val light = ColorUtils.calculateLuminance(color) < 0.4
        fun hue(dark: String, deep: String) = Color.parseColor(if (light) deep else dark)
        val blue = hue("#6FA8FF", "#1F62D0"); val amber = hue("#F9BD5E", "#985600"); val red = hue("#FF7183", "#C92443")
        val violet = hue("#C58BFF", "#8137CC"); val teal = hue("#45CFDB", "#08727E")
        status.setTextColor(ColorUtils.setAlphaComponent(color, 0xCC))
        labels.forEach { it.setTextColor(ColorUtils.setAlphaComponent(color, 0xDD)) }
        // order: mic, type, stop, end, five screen actions, five tools
        icons.forEachIndexed { i, icon ->
            icon.setColor(when (i) { 0 -> color; 1 -> blue; 2 -> amber; 3 -> red; in 4..8 -> violet; else -> teal })
        }
        tiles.forEachIndexed { i, tile ->
            val fill = when (i) { 0 -> color; 1 -> blue; 2 -> amber; 3 -> red; in 4..8 -> violet; else -> teal }
            tile.background = GradientDrawable().apply {
                // round for the live controls, soft squares for the shortcuts
                if (i < 4) shape = GradientDrawable.OVAL else cornerRadius = dp(14).toFloat()
                setColor(ColorUtils.setAlphaComponent(fill, if (i == 0) 0x1A else 0x26))
            }
        }
        headings.forEachIndexed { i, h -> h.setTextColor(if (i == 0) violet else teal) }
        historyScroll.background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(ColorUtils.setAlphaComponent(color, 0x0F)) }
        divider.setBackgroundColor(ColorUtils.setAlphaComponent(color, 0x1F))
    }

    fun refresh(mode: Int) {
        if (visibility != VISIBLE) return
        val on = app.live.micOn.value
        micLabel.text = if (on) "Mute" else "Talk"
        micIcon.setPath(if (on) MIC else MIC_OFF)
        status.text = when (mode) {
            OverlayManager.ORB_SPEAKING -> "Speaking"
            OverlayManager.ORB_WORKING -> "Working on it"
            else -> if (on) "Listening" else "Mic is off"
        }
        fillHistory()
    }
}
