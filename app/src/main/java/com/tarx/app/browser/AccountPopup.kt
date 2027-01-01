package com.tarx.app.browser

import android.app.Activity
import android.app.TimePickerDialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import com.tarx.app.R
import java.util.Calendar

/** The drop-down under the account button: three AI buttons with live countdowns, then every account. */
class AccountPopup(private val a: Activity, private val accounts: AccountProfiles) {
    private val prefs = a.getSharedPreferences("tarx_limits", 0)
    private val ai = listOf("Gemini" to R.drawable.ic_br_gemini, "ChatGPT" to R.drawable.ic_br_chatgpt, "Claude" to R.drawable.ic_br_claude)
    private var window: PopupWindow? = null

    private fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()
    private fun key(id: Int, site: String) = "${id}_$site"

    /** -1: no limit seen. 0: limited, time unknown. Else the reset time. */
    private fun until(id: Int, site: String): Long {
        val t = prefs.getLong(key(id, site), -1L)
        val seen = prefs.getLong(key(id, site) + "_seen", 0L)
        val now = System.currentTimeMillis()
        // An unknown time is forgotten after 5 hours.
        return if (t > now || (t == 0L && now - seen < 5 * 3_600_000L)) t else -1L
    }

    fun note(id: Int, site: String, at: Long) {
        // A notice without a time must not erase a known one.
        if (at == 0L && until(id, site) > 0L) return
        prefs.edit().putLong(key(id, site), at).putLong(key(id, site) + "_seen", System.currentTimeMillis()).apply()
    }

    fun show(anchor: View, open: (Int, String) -> Unit, add: () -> Unit, manage: () -> Unit) {
        window?.dismiss()
        val k = Skin(a)
        val ink = Color.parseColor(k.ink); val mute = Color.parseColor(k.mute)
        val ready = Color.parseColor("#22A06B"); val limited = Color.parseColor("#E5484D")
        fun shape(color: Int, r: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }
        fun text(value: String, size: Float, color: Int) = TextView(a).apply { text = value; textSize = size; setTextColor(color); maxLines = 1 }
        val pop = PopupWindow(a).apply { animationStyle = 0 }
        val body = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(10), dp(10), dp(8)) }
        val ticks = ArrayList<() -> Unit>()
        val active = accounts.active

        val top = LinearLayout(a)
        ai.forEach { (site, icon) ->
            val glyph = ImageView(a).apply { setImageResource(icon); setColorFilter(ink); setPadding(dp(8), dp(8), dp(8), dp(8)); background = shape(Color.parseColor(k.pill), 99) }
            val state = text("", 11f, ready).apply { gravity = Gravity.CENTER }
            val sub = text("", 10f, mute).apply { gravity = Gravity.CENTER }
            val cell = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                addView(glyph, LinearLayout.LayoutParams(dp(36), dp(36)))
                addView(state, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
                addView(sub, LinearLayout.LayoutParams(-1, -2))
                setOnClickListener { pop.dismiss(); open(active, site) }
                setOnLongClickListener { pop.dismiss(); setByHand(active, site); true }
            }
            ticks.add {
                val t = until(active, site)
                state.text = if (t < 0) "Available" else if (t == 0L) "Limit hit" else LimitWords.countdown(t - System.currentTimeMillis())
                state.setTextColor(if (t < 0) ready else limited)
                sub.text = if (t > 0) "till " + android.text.format.DateFormat.getTimeFormat(a).format(t) else if (t == 0L) "no time given" else site
                cell.contentDescription = "$site, ${state.text}"
            }
            top.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
        }
        body.addView(top)
        body.addView(View(a).apply { setBackgroundColor(Color.parseColor(k.line)) }, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(8); bottomMargin = dp(6) })

        accounts.all().forEach { (id, name) ->
            val row = LinearLayout(a).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), 0, dp(6), 0)
                if (id == active) background = shape(Color.parseColor(k.pill), 10)
                contentDescription = "Account $name"
                setOnClickListener { pop.dismiss(); open(id, "") }
            }
            row.addView(text(name, 13f, ink), LinearLayout.LayoutParams(0, -2, 1f))
            ai.forEach { (site, icon) ->
                val small = ImageView(a).apply { setImageResource(icon); setPadding(dp(3), dp(3), dp(3), dp(3)); contentDescription = site }
                ticks.add { small.setColorFilter(if (until(id, site) < 0) ready else limited) }
                row.addView(small, LinearLayout.LayoutParams(dp(22), dp(22)))
            }
            body.addView(row, LinearLayout.LayoutParams(-1, dp(36)))
        }

        val foot = LinearLayout(a)
        listOf("Add account" to add, "Manage" to manage).forEach { (label, tap) ->
            foot.addView(text(label, 12f, mute).apply { gravity = Gravity.CENTER; setOnClickListener { pop.dismiss(); tap() } },
                LinearLayout.LayoutParams(0, dp(36), 1f))
        }
        body.addView(foot)

        val tick = object : Runnable {
            override fun run() { ticks.forEach { it() }; body.postDelayed(this, 1000L) }
        }
        ticks.forEach { it() }
        body.postDelayed(tick, 1000L)
        pop.contentView = ScrollView(a).apply { overScrollMode = android.view.View.OVER_SCROLL_NEVER; addView(body) }
        pop.width = dp(272); pop.height = -2
        pop.isFocusable = true; pop.isOutsideTouchable = true
        pop.setBackgroundDrawable(shape(Color.parseColor(k.panel), 14).apply { setStroke(0, Color.parseColor(k.line)) })
        pop.setOnDismissListener { body.removeCallbacks(tick) }
        window = pop
        pop.showAsDropDown(anchor, 0, dp(2), Gravity.END)
    }

    /** Long press: type the reset time when the page did not show one, or cancel the picker's Clear to mark it free. */
    private fun setByHand(id: Int, site: String) {
        val now = Calendar.getInstance()
        TimePickerDialog(a, { _, h, m ->
            val at = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, h); set(Calendar.MINUTE, m); set(Calendar.SECOND, 0); if (timeInMillis <= System.currentTimeMillis()) add(Calendar.DAY_OF_MONTH, 1) }
            prefs.edit().putLong(key(id, site), at.timeInMillis).apply()
        }, now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE), false).apply {
            setTitle("$site resets at")
            setButton(android.content.DialogInterface.BUTTON_NEUTRAL, "Mark available") { _, _ -> prefs.edit().remove(key(id, site)).apply() }
            show()
            window?.setWindowAnimations(0)
        }
    }
}
