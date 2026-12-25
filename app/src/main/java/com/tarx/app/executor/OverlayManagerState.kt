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
    LiveStatus.text.value = text; drawLive(text); BlackoutOverlay.ai(text)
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
            v.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(d).setInterpolator(OverlayManager.EASE_OUT).start()
        }
    }
}

internal fun OverlayManager.drawLive(text: String) = main.post {
    com.tarx.app.browser.FloatingBrowser.transcript(text)
    val c = card ?: return@post
    c.refreshTray()
    val tv = c.tv
    val you = text.startsWith("You:"); val tarx = text.startsWith("Tarx:")
    var line = if (you) text.substring(4).trim() else if (tarx) text.substring(5).trim() else text
    // Two lines at most, so keep the newest words.
    if (line.length > 56) line = "…" + line.takeLast(56).substringAfter(' ')
    val who = if (you) 1 else if (tarx) 2 else 0
    // A small coloured name says who is speaking; your own words are slightly softer.
    tv.alpha = if (you) 0.82f else 1f
    tv.maxLines = if (who == 0) 2 else 3
    tv.text = if (who == 0) line else SpannableString((if (you) "YOU" else "TARX") + "\n" + line).apply {
        val end = if (you) 3 else 4
        val tag = if (you) Color.parseColor(if (c.isLightSurface) "#08727E" else "#45CFDB") else if (c.isLightSurface) liveAccent else accentLight
        setSpan(ForegroundColorSpan(tag), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(android.text.style.RelativeSizeSpan(0.72f), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(android.text.style.StyleSpan(Typeface.BOLD), 0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    val quiet = listOf("Listening", "Connecting", "Live ·", "Local ·").any { text.startsWith(it) }
    val step = listOf("▶", "⚡", "✓").any { text.startsWith(it) }   // progress marks leave the shape as it is
    if (lastLiveMode != OverlayManager.ORB_SPEAKING && (you || quiet)) { main.removeCallbacks(collapsePill); c.setReply(false) }
    else if (!you && !quiet && !step && line.isNotBlank()) { c.setReply(true); closePillIn(maxOf(2500L, line.length * 60L)) }
    if (who != c.lastWho) {   // fade only on a change of speaker, not on every streamed word
        c.lastWho = who
        val to = tv.alpha
        tv.alpha = 0f
        tv.animate().alpha(to).setDuration(220L).setInterpolator(OverlayManager.EASE_OUT).start()
    }
}

/** 0 connecting / idle, 1 listening, 2 speaking, 3 working. */
fun OverlayManager.setLiveMode(m: Int) {
    val spoke = lastLiveMode == OverlayManager.ORB_SPEAKING
    LiveStatus.mode.value = m; lastLiveMode = m
    card?.orb?.mode = m; BlackoutOverlay.mode(m); BlackoutOverlay.speaking(m == OverlayManager.ORB_SPEAKING)
    main.post {
        if (!timerModeOn || forceOrbOverTimer) {
            if (m == OverlayManager.ORB_SPEAKING || m == OverlayManager.ORB_WORKING) {
                liveTalking = true; main.removeCallbacks(idleToTimer); syncSlot()
            } else if (timerModeOn) {
                main.removeCallbacks(idleToTimer); main.postDelayed(idleToTimer, 2200L)
            }
        }
        card?.refreshTray()
        if (spoke && m != OverlayManager.ORB_SPEAKING) closePillIn(1500L)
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

internal fun OverlayManager.applyPassThrough(active: Boolean): Boolean {
    var changed = false
    listOfNotNull<View>(card, pill, bubble, floatBtn, floating, typeBox, extraWindow, BlackoutOverlay.view).forEach { v ->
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
        val views = listOfNotNull<View>(card, edgeGlow, pill, bubble, floatBtn, extraWindow, BlackoutOverlay.view)
        if (active) {
            views.forEach { v -> if (v !in savedVis) savedVis[v] = v.visibility; v.visibility = View.INVISIBLE }
        } else {
            views.forEach { v -> v.visibility = savedVis.remove(v) ?: View.VISIBLE }
            savedVis.clear()
        }
    }
}
