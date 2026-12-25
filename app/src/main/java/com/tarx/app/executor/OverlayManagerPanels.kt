package com.tarx.app.executor

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.InputType
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.PathParser
import com.tarx.app.TarxApp
import com.tarx.app.data.Prefs
import org.json.JSONObject

// Split out of OverlayManager.kt.

/** Repaints whatever is on screen after the theme setting changes. */
fun OverlayManager.themeChanged() = main.post {
    applyPrefs(TarxApp.get(ctx).latestPrefs)
    LiveStatus.text.value.takeIf { it.isNotBlank() && card != null }?.let { drawLive(it) }   // speaker label colour
    if (floatBtn != null) showFloatingButton(true)
    if (pill != null) { pillAccent = ""; showPill(pillText) }
    recorderArgs?.let { (stop, count) -> if (bubble != null) showRecorder(stop, count) }
    closeTypeBox()
}

/**
 * Pass null to hide. Shows what Tarx is doing and a Stop control that aborts the running action immediately.
 * While the pill is up, a new status only changes its text, so it does not flash in again on every step.
 */
fun OverlayManager.showPill(text: String?) = main.post {
    pillText = text
    if (text == null || !canDraw()) { val prev = pill; pill = null; fadeRemove(prev); return@post }
    val running = text.startsWith("Running: ")
    val title = if (running) text.removePrefix("Running: ") else text.removeSuffix("…")
    val state = if (running) "Working" else ""
    val hex = TarxApp.get(ctx).latestPrefs.accent
    if (pill != null && hex == pillAccent) { fillPill(title, state, text); return@post }
    pill?.let { it.animate().cancel(); runCatching { wm()?.removeView(it) } }; pill = null
    pillAccent = hex
    val accent = runCatching { Color.parseColor(hex) }.getOrDefault(Color.parseColor("#6C72F5"))
    val c = svc ?: ctx
    val dark = isDarkThemeNow()
    val orb = OrbView(c).apply { this.accent = accent; liveActive = true; onLight = !dark }
    val titleView = TextView(c).apply {
        setTextColor(Color.parseColor(if (dark) "#F4F6FB" else "#121624")); textSize = 12f; typeface = uiFont(c, true)
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(160); includeFontPadding = false
    }
    val stateView = TextView(c).apply {
        setTextColor(Color.parseColor(if (dark) "#9AA3B5" else "#5A6278")); textSize = 9.5f; typeface = uiFont(c, false)
        maxLines = 1; includeFontPadding = false; setPadding(0, 0, 0, dp(1))
    }
    val labels = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL; minimumWidth = dp(48)
        addView(stateView); addView(titleView)
    }
    val stop = FrameLayout(c).apply {
        contentDescription = "Stop"; isClickable = true
        val dot = FrameLayout(c).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0x33EF4444) }
            addView(SvgIconView(c, "M8,6.5 H16 A1.5,1.5 0 0 1 17.5,8 V16 A1.5,1.5 0 0 1 16,17.5 H8 A1.5,1.5 0 0 1 6.5,16 V8 A1.5,1.5 0 0 1 8,6.5 Z", filled = true),
                FrameLayout.LayoutParams(dp(11), dp(11), Gravity.CENTER))
            if (!dark) (getChildAt(0) as SvgIconView).setColor(Color.parseColor("#C92443"))
        }
        addView(dot, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        setOnClickListener { TarxApp.get(ctx).controller.stop() }
    }
    val row = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        clipChildren = false; clipToPadding = false
        background = GradientDrawable().apply {
            cornerRadius = dp(999).toFloat(); setColor(if (dark) 0xFF131722.toInt() else 0xFFFFFFFF.toInt()); setStroke(dp(1), if (dark) 0x1FFFFFFF else 0x1F121624)
        }
        setPadding(dp(8), dp(1), dp(1), dp(1))
        addView(orb, LinearLayout.LayoutParams(dp(18), dp(18)))
        addView(labels, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(7); marginEnd = dp(2) })
        addView(stop, LinearLayout.LayoutParams(dp(40), dp(40)))
    }
    if (!dark) applyShadow(row, 9)
    pillTitle = titleView; pillState = stateView; pillOrb = orb
    fillPill(title, state, text)
    val wrap = shadowWrap(row)
    val d = dur(500L)
    if (d > 0L) { wrap.alpha = 0f; wrap.scaleX = 0.95f; wrap.scaleY = 0.95f; wrap.translationY = -dp(12).toFloat() }
    val params = lp(Gravity.TOP or Gravity.CENTER_HORIZONTAL, dp(38))
    // A pill that appears during a gesture or a screenshot must not catch the tap or show in the picture.
    if (passCount.get() > 0) params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
    if (hideCount.get() > 0) { savedVis[wrap] = View.VISIBLE; wrap.visibility = View.INVISIBLE }
    if (runCatching { wm()?.addView(wrap, params) }.isSuccess) {
        pill = wrap
        if (d > 0L) wrap.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(d).setInterpolator(OverlayManager.EASE_OUT).start()
    }
}

/** Recorder bubble: draggable, tap to finish recording. */
fun OverlayManager.showRecorder(onStop: () -> Unit, countText: () -> String) = main.post {
    bubble?.let { it.animate().cancel(); runCatching { wm()?.removeView(it) } }; bubble = null; bubbleText = null
    if (!canDraw()) return@post
    recorderArgs = onStop to countText
    val dark = isDarkThemeNow()
    val tv = chip("● ${countText()} · Tap to stop", bg = if (dark) Color.BLACK else Color.WHITE, fg = if (dark) Color.parseColor("#F2F4F8") else Color.parseColor("#111827")).apply {
        if (!dark) applyShadow(this, 9)
    }
    val wrap = shadowWrap(tv)
    val p = lp(Gravity.TOP or Gravity.END, dp(112)).apply { x = dp(4) }
    var sx = 0f; var sy = 0f; var ox = 0; var oy = 0; var moved = false
    wrap.setOnTouchListener { _, e ->
        when (e.action) {
            MotionEvent.ACTION_DOWN -> { sx = e.rawX; sy = e.rawY; ox = p.x; oy = p.y; moved = false }
            MotionEvent.ACTION_MOVE -> {
                val dx = (e.rawX - sx).toInt(); val dy = (e.rawY - sy).toInt()
                if (kotlin.math.abs(dx) + kotlin.math.abs(dy) > 12) moved = true
                val nx = ox - dx; val ny = oy + dy
                if (nx != p.x || ny != p.y) { p.x = nx; p.y = ny; runCatching { wm()?.updateViewLayout(wrap, p) } }
            }
            MotionEvent.ACTION_UP -> if (!moved) onStop()
        }; true
    }
    val d = dur(480L)
    if (d > 0L) { wrap.alpha = 0f; wrap.scaleX = 0.92f; wrap.scaleY = 0.92f }
    if (runCatching { wm()?.addView(wrap, p) }.isSuccess) {
        bubble = wrap; bubbleText = tv
        if (d > 0L) wrap.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(d).setInterpolator(OverlayManager.EASE_OUT).start()
    }
}

/** Persistent floating mic button trigger. */
fun OverlayManager.showFloatingButton(on: Boolean) = main.post {
    val prev = floatBtn; floatBtn = null
    if (!on || !canDraw()) { fadeRemove(prev); return@post }
    prev?.let { it.animate().cancel(); runCatching { wm()?.removeView(it) } }
    val c = svc ?: ctx
    val dark = isDarkThemeNow()
    val btn = FrameLayout(c).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (dark) Color.BLACK else Color.WHITE) }
        if (!dark) applyShadow(this, 9)
        addView(SvgIconView(c, OverlayManager.SVG_MIC).apply {
            setColor(if (dark) Color.WHITE else Color.parseColor("#111827"))
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }, FrameLayout.LayoutParams(dp(48), dp(48)))
        setOnClickListener { TarxApp.get(ctx).live.trigger("Floating button") }
    }
    val wrap = shadowWrap(btn, 10, 10, 12)
    val p = lp(Gravity.CENTER_VERTICAL or Gravity.END, 0).apply { x = dp(4) }
    val d = dur(500L)
    if (d > 0L) { wrap.alpha = 0f; wrap.scaleX = 0.88f; wrap.scaleY = 0.88f }
    if (runCatching { wm()?.addView(wrap, p) }.isSuccess) {
        floatBtn = wrap
        if (d > 0L) wrap.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(d).setInterpolator(OverlayManager.EASE_OUT).start()
    }
}

internal fun OverlayManager.showTypeBox() {
    closeTypeBox()
    val c = svc ?: ctx
    val glow = glowColorFor(liveAccent)
    val dark = isDarkThemeNow()
    val ink = Color.parseColor(if (dark) "#F4F6FB" else "#121624")
    val input = EditText(c).apply {
        hint = "Ask Tarx anything…"; setTextColor(ink); setHintTextColor(ColorUtils.setAlphaComponent(ink, 0x99))
        textSize = 15f; typeface = uiFont(c, false); maxLines = 4; background = null
        setPadding(dp(6), dp(10), dp(6), dp(10))
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        imeOptions = EditorInfo.IME_ACTION_SEND
        setRawInputType(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)   // wraps, and the keyboard still shows Send
    }
    fun send() {
        val t = input.text.toString().trim()
        closeTypeBox()   // close first, so Tarx acts on the app underneath
        if (t.isNotEmpty()) TarxApp.get(ctx).live.sendText(t)
    }
    input.setOnEditorActionListener { _, id, _ -> if (id == EditorInfo.IME_ACTION_SEND) { send(); true } else false }
    fun iconButton(path: String, desc: String, fill: Int, tint: Int, onClick: () -> Unit) = FrameLayout(c).apply {
        contentDescription = desc; isClickable = true
        addView(View(c).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(fill) } },
            FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER))
        addView(SvgIconView(c, path).apply { setColor(tint) }, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        setOnClickListener { onClick() }
    }
    val row = LinearLayout(c).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), dp(4), dp(4), dp(4))
        background = GradientDrawable().apply {
            cornerRadius = dp(28).toFloat(); setColor(if (dark) 0xF5131722.toInt() else 0xFAFFFFFF.toInt())
            setStroke(dp(1), if (dark) 0x1FFFFFFF else 0x1F121624)
        }
        addView(iconButton("M6 6L18 18 M18 6L6 18", "Close", ColorUtils.setAlphaComponent(ink, 0x1F), ink) { closeTypeBox() }, LinearLayout.LayoutParams(dp(44), dp(44)))
        addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(iconButton("M12 19V5 M6 11L12 5L18 11", "Send", glow, if (ColorUtils.calculateLuminance(glow) > 0.5) Color.parseColor("#121624") else Color.WHITE) { send() }, LinearLayout.LayoutParams(dp(44), dp(44)))
    }
    // As wide as the opened card, never wider than the screen, and high enough to stay clear of the keyboard.
    val dm = ctx.resources.displayMetrics
    val top = card?.surfaceRect()?.top ?: dp(48)
    val p = WindowManager.LayoutParams(
        minOf(dp(360), dm.widthPixels - dp(20)), WindowManager.LayoutParams.WRAP_CONTENT, overlayType(),
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = top.coerceIn(dp(40), dm.heightPixels * 3 / 10); softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE }
    if (runCatching { wm()?.addView(row, p) }.isSuccess) {
        typeBox = row
        card?.collapseTray()
        input.requestFocus()
        input.postDelayed({ (c.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(input, 0) }, 150L)
    }
}

// ---- drag-to-close target (a separate, never-touchable window) ----
internal fun OverlayManager.showDragTarget() {
    if (dragTarget != null) return
    val t = TextView(svc ?: ctx).apply {
        text = "✕"; gravity = Gravity.CENTER; setTextColor(Color.parseColor("#111827")); textSize = 20f
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
        }
        applyShadow(this, 10)
        layoutParams = FrameLayout.LayoutParams(dp(56), dp(56))
    }
    val wrap = FrameLayout(svc ?: ctx).apply {
        clipChildren = false; clipToPadding = false
        setPadding(dp(14), dp(12), dp(14), dp(16))
        addView(t)
    }
    val tp = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, overlayType(),
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or SHOW_LOCKED, PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = dp(42) }
    val d = dur(440L)
    if (d > 0L) { wrap.alpha = 0f; wrap.scaleX = 0.86f; wrap.scaleY = 0.86f; wrap.translationY = dp(18).toFloat() }
    if (runCatching { wm()?.addView(wrap, tp) }.isSuccess) {
        dragTarget = wrap
        dragBtn = t
        if (d > 0L) wrap.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(d).setInterpolator(OverlayManager.EASE_OUT).start()
    }
}

// ---- creating / removing the card ----
internal fun OverlayManager.addCard(style: OverlayStyle, onEnd: () -> Unit, timerOnly: Boolean) {
    removeLiveNow()
    if (!canDraw()) return
    val prefs = TarxApp.get(ctx).latestPrefs
    val acc = runCatching { Color.parseColor(prefs.accent) }.getOrDefault(Color.parseColor("#6C72F5"))
    accentLight = ColorUtils.blendARGB(acc, Color.WHITE, 0.25f); liveAccent = acc; lastAccentHex = prefs.accent
    val v = this@addCard.LiveCard(svc ?: ctx, onEnd, timerOnly)
    v.orb.accent = acc
    v.tv.text = if (timerOnly) "" else "Connecting…"
    v.applyLook(style, WidgetLook.from(prefs.widgets))
    v.setTimer(lastTimer)
    v.showFace(timerOnly || (timerModeOn && !forceOrbOverTimer), immediate = true)
    val d = if (BlackoutOverlay.black) 0L else dur(540L)
    if (d > 0L) { v.alpha = 0f; v.scaleX = 0.94f; v.scaleY = 0.94f; v.translationY = dp(8).toFloat() }
    if (!runCatching { wm()?.addView(v, v.params) }.isSuccess) return
    card = v
    if (BlackoutOverlay.black) v.visibility = View.INVISIBLE
    else if (d > 0L) v.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(d).setInterpolator(OverlayManager.EASE_OUT).start()
}

/** Puts a panel inside the orb card, or in the middle of the blackout screen. null removes it. */
/** Pop-ups are their own window, placed directly under the main overlay card. With no card (or blackout) they sit mid-screen. */
fun OverlayManager.morph(panel: View?, wide: Boolean = false) {
    floating?.let { runCatching { wm()?.removeView(it) } }; floating = null
    card?.setPanel(null)
    if (!BlackoutOverlay.black) card?.visibility = View.VISIBLE
    if (panel == null || !canDraw()) return
    val dm = ctx.resources.displayMetrics
    val c = card
    val r = if (c != null && !BlackoutOverlay.black && c.height > 0) c.surfaceRect() else null
    val compact = panel.tag == "compact"
    val w = if (compact) (r?.width() ?: dp(200)).coerceIn(dp(184), dp(240)) else if (wide) dm.widthPixels - dp(24) else dp(300)
    val p = lp(Gravity.TOP or Gravity.START, 0).apply { width = w }
    if (r != null) {
        // Sits directly under the visible pill (not its shadow padding), 6dp apart.
        p.y = r.bottom + dp(6)
        p.x = if (compact) r.left.coerceIn(0, (dm.widthPixels - w).coerceAtLeast(0))
              else (r.centerX() - w / 2).coerceIn(dp(12), (dm.widthPixels - w - dp(12)).coerceAtLeast(dp(12)))
    } else { p.gravity = Gravity.CENTER; p.y = 0 }
    if (runCatching { wm()?.addView(panel, p) }.isSuccess) floating = panel
}

fun OverlayManager.updateMainTimer(visible: Boolean, label: String, clock: String, paused: Boolean, done: Boolean) = main.post {
    val next = OverlayManager.TimerFace(label, clock, paused, done)
    val c = card
    if (c != null && !visible && c.timerOnly) {
        timerModeOn = false; forceOrbOverTimer = false; lastTimer = next
        hideLiveView()
        return@post
    }
    if (visible == timerModeOn && next == lastTimer && c != null) return@post
    if (!visible) forceOrbOverTimer = false
    timerModeOn = visible
    lastTimer = next
    if (c == null) return@post
    c.setTimer(next)
    syncSlot()
}
