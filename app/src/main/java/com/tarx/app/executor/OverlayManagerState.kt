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

/** Current live status line (what Tarx is doing now); the Chat tab shows it as a working or loading bar. */
fun OverlayManager.updateLive(text: String) {
    LiveStatus.text.value = text; drawLive(text)
    if (text.startsWith("You:") || text.startsWith("Tarx:") || text.startsWith("▶")) {
        main.post {
            if (!timerModeOn || forceOrbOverTimer) {
                liveTalking = true; syncSlot()
                main.removeCallbacks(idleToTimer)
                val holdMs = if (text.startsWith("Tarx:")) maxOf(2800L, text.length * 65L) else 3000L
                if (lastLiveMode != OverlayManager.ORB_SPEAKING) main.postDelayed(idleToTimer, holdMs)
            }
        }
    }
}

fun OverlayManager.blackoutChanged(on: Boolean) = main.post {
    if (on) hideEdgeGlow()
    val v = card ?: return@post
    v.animate().cancel()
    if (on) {
        v.visibility = View.INVISIBLE
    } else {
        val d = dur(500L)
        if (d == 0L) {
            v.alpha = 1f; v.scaleX = 1f; v.scaleY = 1f; v.translationY = 0f; v.visibility = View.VISIBLE
        } else {
            v.alpha = 0f; v.scaleX = 0.95f; v.scaleY = 0.95f; v.translationY = dp(6).toFloat(); v.visibility = View.VISIBLE
            v.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(0L).setInterpolator(OverlayManager.EASE_OUT).start()
        }
    }
}

internal fun OverlayManager.drawLive(text: String) = main.post {
    val c = card ?: return@post
    if (text.startsWith("You:") || text.startsWith("Tarx:")) c.talk()
    c.refreshTray()
    val tv = c.tv
    val you = text.startsWith("You:"); val tarx = text.startsWith("Tarx:")
    val status = if (you || tarx) null else statusOf(text)
    val line = cleanCaption(if (you) text.substring(4) else if (tarx) text.substring(5) else status?.body ?: text)
    if (line.isEmpty() && status == null) return@post
    val who = if (you) 1 else if (tarx) 2 else 0
    val light = c.isLightSurface
    fun hue(dark: String, deep: String) = Color.parseColor(if (light) deep else dark)
    // The box is a fixed size: one line showing the newest words.
    val room = c.capW - tv.paddingLeft - tv.paddingRight
    tv.alpha = if (you) 0.82f else 1f
    tv.maxLines = 1
    val face = captionBold(tv.context)
    tv.text = when {
        you || tarx -> tailFit(line, tv.paint, room, 1)
        status != null -> {
            val tag = when (status.mark) {
                Mark.DONE -> hue("#3DDC84", "#0F7A45")
                Mark.FAILED -> hue("#FF6B6B", "#C62828")
                Mark.WORKING -> hue("#6FA8FF", "#1F62D0")
                Mark.QUICK -> hue("#F9BD5E", "#985600")
            }
            tv.captionWith(line.ifEmpty { status.title }, tag, status.mark, "", face)
        }
        else -> line
    }
    if (who != c.lastWho) {   // fade only on a change of speaker, not on every streamed word
        c.lastWho = who
        val to = tv.alpha
        tv.alpha = 0f
        tv.animate().alpha(to).setDuration(0L).setInterpolator(OverlayManager.EASE_OUT).start()
    }
}

/** 0 connecting / idle, 1 listening, 2 speaking, 3 working. */
fun OverlayManager.setLiveMode(m: Int) {
    LiveStatus.mode.value = m; lastLiveMode = m
    if (m == OverlayManager.ORB_SPEAKING || m == OverlayManager.ORB_WORKING) main.post { card?.talk() }
    card?.orb?.mode = m
    main.post {
        card?.tv?.let { t ->
            if (m == OverlayManager.ORB_WORKING) t.text = "Working…"
            else if (m == OverlayManager.ORB_LISTENING && t.text.toString().let { it == "Working…" || it == "Connecting…" }) t.text = "Listening…"
        }
        if (!timerModeOn || forceOrbOverTimer) {
            if (m == OverlayManager.ORB_SPEAKING || m == OverlayManager.ORB_WORKING) {
                liveTalking = true; main.removeCallbacks(idleToTimer); syncSlot()
            } else if (timerModeOn) {
                main.removeCallbacks(idleToTimer); main.postDelayed(idleToTimer, 2200L)
            }
        }
        if (m != 0) card?.tv?.let { if (it.text.toString() == "Connecting…") it.text = "Listening…" }
        card?.refreshTray()
        hideEdgeGlow()
    }
}

/** Recolour a running Live overlay when the accent changes in Settings. */
fun OverlayManager.refreshAccent(hex: String) = main.post {
    val c = runCatching { Color.parseColor(hex) }.getOrNull() ?: return@post
    lastAccentHex = hex
    accentLight = ColorUtils.blendARGB(c, Color.WHITE, 0.25f)
    liveAccent = c
    card?.orb?.accent = c
    LiveStatus.text.value.takeIf { it.isNotBlank() }?.let { drawLive(it) }
}

internal fun OverlayManager.hideEdgeGlow() {
    val v = edgeGlow ?: return
    edgeGlow = null
    edgeGlowAnim?.cancel(); edgeGlowAnim = null
    v.animate().cancel()
    runCatching { wm()?.removeView(v) }
}

/** True when screen point (x, y) lies on or within [padPx] of any currently visible, touchable Tarx overlay window. */
fun OverlayManager.pointHitsOverlay(x: Int, y: Int, padPx: Int = 16): Boolean = runCatching {
    val views = listOfNotNull<View>(card, bubble, floatBtn, floating, typeBox, extraWindow)
    val loc = IntArray(2)
    for (v in views) {
        if (!v.isAttachedToWindow || v.visibility != View.VISIBLE || v.width <= 0 || v.height <= 0) continue
        val lp = v.layoutParams as? WindowManager.LayoutParams ?: continue
        if ((lp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0) continue
        v.getLocationOnScreen(loc)
        if (x >= loc[0] - padPx && x <= loc[0] + v.width + padPx &&
            y >= loc[1] - padPx && y <= loc[1] + v.height + padPx) {
            return@runCatching true
        }
    }
    false
}.getOrDefault(true)

internal fun OverlayManager.applyPassThrough(active: Boolean): Boolean {
    var changed = false
    listOfNotNull<View>(card, bubble, floatBtn, floating, typeBox, extraWindow).forEach { v ->
        val p = v.layoutParams as? WindowManager.LayoutParams ?: return@forEach
        val had = (p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0
        if (had == active) return@forEach
        p.flags = if (active) p.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else p.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        if (runCatching { wm()?.updateViewLayout(v, p) }.isSuccess) changed = true
    }
    return changed
}

fun OverlayManager.setHiddenForCaptureRaw(hide: Boolean) {
    val active = if (hide) hideCount.incrementAndGet() > 0 else hideCount.updateAndGet { maxOf(0, it - 1) } > 0
    runOnMainSync {
        val views = listOfNotNull<View>(card, edgeGlow, bubble, floatBtn, extraWindow)
        if (active) {
            views.forEach { v -> if (v !in savedVis) savedVis[v] = v.visibility; v.visibility = View.INVISIBLE }
        } else {
            views.forEach { v -> v.visibility = savedVis.remove(v) ?: View.VISIBLE }
            savedVis.clear()
        }
    }
}
