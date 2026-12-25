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

/**
 * Floating overlays: status pill (with Stop), recorder bubble, floating mic button and the main Live card.
 *
 * The Live card is ONE window. It holds two interchangeable faces in the same spot:
 *  - talk face : orb + live YOU / TARX caption (shown while Tarx listens, speaks or works)
 *  - timer face: compact timer / stopwatch with thin-stroke SVG controls (shown when idle and a timer exists)
 * Uses TYPE_ACCESSIBILITY_OVERLAY while the accessibility service is connected (no overlay permission needed);
 * otherwise TYPE_APPLICATION_OVERLAY if "Display over other apps" is granted.
 */

/** Look of the Live-mode card; set in Settings > Overlay. */
data class OverlayStyle(
    val opacity: Int = 96, val bg: String = "#000000", val text: Float = 14.5f,
    val radius: Int = 20, val orb: Int = 60, val outline: Boolean = false,
) {
    companion object {
        fun from(p: Prefs) = OverlayStyle(p.overlayOpacity, p.overlayBg, p.overlayText, p.overlayRadius, p.overlayOrb, p.overlayOutline)
    }
}

/** Timer / caption look from Settings > Widgets (the `widgets` JSON), shared with blackout.html. */
private data class WidgetLook(val time: Int, val label: Int, val size: Float, val cap: Int, val dark: Boolean = false) {
    companion object {
        const val DEFAULT_SIZE = 32f
        fun from(json: String): WidgetLook {
            val o = runCatching { JSONObject(json) }.getOrNull()
            val dark = true
            fun col(k: String, d: String) = runCatching { Color.parseColor(o?.optString(k, d) ?: d) }.getOrDefault(Color.parseColor(d))
            val size = (o?.optDouble("size", DEFAULT_SIZE.toDouble()) ?: DEFAULT_SIZE.toDouble()).toFloat().coerceIn(18f, 56f)
            return WidgetLook(col("time", if (dark) "#FFFFFF" else "#111827"), col("label", if (dark) "#787E8A" else "#64748B"), size, col("cap", if (dark) "#F2F4F8" else "#111827"), dark)
        }
    }
}

/** Soft accent glow along all four screen edges; caches shaders on bounds change for zero per-frame allocations. */
private class EdgeGlowDrawable(color: Int, private val depth: Float) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pos = floatArrayOf(0f, 0.2f, 0.4f, 0.6f, 0.8f, 1f)
    private val cols = IntArray(6) {
        val fall = floatArrayOf(1f, 0.5f, 0.22f, 0.08f, 0.02f, 0f)
        ColorUtils.setAlphaComponent(color, (0x2A * fall[it]).toInt())
    }
    private var topShader: LinearGradient? = null
    private var bottomShader: LinearGradient? = null
    private var leftShader: LinearGradient? = null
    private var rightShader: LinearGradient? = null
    private var lastW = -1
    private var lastH = -1

    private fun ensureShaders(b: Rect) {
        if (b.width() == lastW && b.height() == lastH && topShader != null) return
        lastW = b.width(); lastH = b.height()
        val l = b.left.toFloat(); val t = b.top.toFloat(); val r = b.right.toFloat(); val bt = b.bottom.toFloat()
        val clamp = Shader.TileMode.CLAMP
        topShader = LinearGradient(0f, t, 0f, t + depth, cols, pos, clamp)
        bottomShader = LinearGradient(0f, bt, 0f, bt - depth, cols, pos, clamp)
        leftShader = LinearGradient(l, 0f, l + depth, 0f, cols, pos, clamp)
        rightShader = LinearGradient(r, 0f, r - depth, 0f, cols, pos, clamp)
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        if (!bounds.isEmpty) ensureShaders(bounds)
    }

    override fun draw(c: Canvas) {
        val b = bounds; if (b.isEmpty) return
        ensureShaders(b)
        val l = b.left.toFloat(); val t = b.top.toFloat(); val r = b.right.toFloat(); val bt = b.bottom.toFloat()
        p.shader = topShader; c.drawRect(l, t, r, t + depth, p)
        p.shader = bottomShader; c.drawRect(l, bt - depth, r, bt, p)
        p.shader = leftShader; c.drawRect(l, t, l + depth, bt, p)
        p.shader = rightShader; c.drawRect(r - depth, t, r, bt, p)
    }

    override fun setAlpha(alpha: Int) { p.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(cf: ColorFilter?) { p.colorFilter = cf; invalidateSelf() }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

private var fontRegular: Typeface? = null
private var fontMedium: Typeface? = null

/** Inter, bundled in assets/fonts; falls back to the system face. */
internal fun uiFont(c: Context, medium: Boolean): Typeface {
    (if (medium) fontMedium else fontRegular)?.let { return it }
    val name = if (medium) "inter_medium" else "inter_regular"
    val face = runCatching { Typeface.createFromAsset(c.assets, "fonts/$name.ttf") }.getOrDefault(Typeface.DEFAULT)
    if (medium) fontMedium = face else fontRegular = face
    return face
}

/** 24x24 vector icon (solid or stroke); caches scaled Path outside onDraw. */
internal class SvgIconView(c: Context, d: String, private val filled: Boolean = false) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = if (filled) Paint.Style.FILL else Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    var tint: Int
        get() = paint.color
        set(v) { paint.color = v; invalidate() }
    private var currentData = d
    private var rawPath: Path = (PathParser.createPathFromPathData(d) ?: Path()).apply {
        if (filled) fillType = Path.FillType.EVEN_ODD
    }
    private val mtx = Matrix()
    private val scaled = Path()
    private var ready = false

    fun setColor(c: Int) {
        if (paint.color != c) {
            paint.color = c
            invalidate()
        }
    }

    fun setPath(d: String) {
        if (d == currentData) return
        currentData = d
        rawPath = (PathParser.createPathFromPathData(d) ?: Path()).apply {
            if (filled) fillType = Path.FillType.EVEN_ODD
        }
        rebuildPath()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildPath()
    }

    override fun setPadding(left: Int, top: Int, right: Int, bottom: Int) {
        super.setPadding(left, top, right, bottom)
        rebuildPath()
    }

    private fun rebuildPath() {
        val w = (width - paddingLeft - paddingRight).coerceAtLeast(0).toFloat()
        val h = (height - paddingTop - paddingBottom).coerceAtLeast(0).toFloat()
        if (w <= 0f || h <= 0f) { ready = false; return }
        val sz = minOf(w, h)
        val s = sz / 24f
        mtx.reset()
        mtx.setScale(s, s)
        mtx.postTranslate(paddingLeft + (w - sz) / 2f, paddingTop + (h - sz) / 2f)
        rawPath.transform(mtx, scaled)
        if (filled) scaled.fillType = Path.FillType.EVEN_ODD
        else paint.strokeWidth = (1.85f * s).coerceAtLeast(1.4f)
        ready = true
    }

    override fun onDraw(canvas: Canvas) {
        if (ready) canvas.drawPath(scaled, paint)
    }
}

class OverlayManager(private val ctx: Context) {
    companion object {
        const val ORB_IDLE = 0; const val ORB_LISTENING = 1; const val ORB_SPEAKING = 2; const val ORB_WORKING = 3
        private const val SVG_PAUSE = "M7.5,4.5 H9.3 A1,1 0 0 1 10.3,5.5 V18.5 A1,1 0 0 1 9.3,19.5 H7.5 A1,1 0 0 1 6.5,18.5 V5.5 A1,1 0 0 1 7.5,4.5 Z M14.7,4.5 H16.5 A1,1 0 0 1 17.5,5.5 V18.5 A1,1 0 0 1 16.5,19.5 H14.7 A1,1 0 0 1 13.7,18.5 V5.5 A1,1 0 0 1 14.7,4.5 Z"
        private const val SVG_PLAY = "M8,4.6 L19.2,11.4 A0.7,0.7 0 0 1 19.2,12.6 L8,19.4 A0.7,0.7 0 0 1 7,18.8 V5.2 A0.7,0.7 0 0 1 8,4.6 Z"
        private const val SVG_RESTART = "M4,4 A1.1,1.1 0 0 1 5.1,5.1 V7.2 A8.5,8.5 0 1 1 3.7,13.8 A1.1,1.1 0 1 1 5.85,13.35 A6.3,6.3 0 1 0 6.8,8.7 H9 A1.1,1.1 0 1 1 9,10.9 H4 A1.1,1.1 0 0 1 2.9,9.8 V5.1 A1.1,1.1 0 0 1 4,4 Z"
        private const val SVG_STOP = "M6.3,6.3 A1.2,1.2 0 0 1 8,6.3 L12,10.3 L16,6.3 A1.2,1.2 0 1 1 17.7,8 L13.7,12 L17.7,16 A1.2,1.2 0 0 1 16,17.7 L12,13.7 L8,17.7 A1.2,1.2 0 0 1 6.3,16 L10.3,12 L6.3,8 A1.2,1.2 0 0 1 6.3,6.3 Z"
        private const val SVG_BLACKOUT = "M20.3,14.6 A8.6,8.6 0 0 1 9.4,3.7 A8.8,8.8 0 1 0 20.3,14.6 Z"
        private const val SVG_MIC = "M12 3a3 3 0 0 0-3 3v5a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3zM5.5 11.5a6.5 6.5 0 0 0 13 0M12 18v3M9 21h6"
        private const val TAP_WINDOW_MS = 600L
        private const val TAPS_FOR_BLACKOUT = 4
        private val EASE_OUT = PathInterpolator(0.16f, 1f, 0.3f, 1f)
    }

    private val main = Handler(Looper.getMainLooper())
    private var svc: TarxAccessibilityService? = null
    private var pill: View? = null
    private var pillTitle: TextView? = null
    private var pillState: TextView? = null
    private var pillOrb: OrbView? = null
    private var pillAccent = ""
    private var bubble: View? = null
    private var bubbleText: TextView? = null
    private var floatBtn: View? = null
    private var card: LiveCard? = null
    private var dragTarget: FrameLayout? = null
    private var dragBtn: TextView? = null

    // What the card should show. Kept here (not in the card) so a re-created card restores it at once.
    private var timerModeOn = false
    private var liveTalking = false
    private var lastLiveMode = ORB_IDLE
    private var lastTimer = TimerFace("", "", false, false)
    private data class TimerFace(val label: String, val clock: String, val paused: Boolean, val done: Boolean)

    @Volatile private var accentLight = Color.parseColor("#64748B")
    @Volatile private var liveAccent = Color.parseColor("#6C72F5")
    @Volatile private var lastAccentHex = ""

    private val idleToTimer = Runnable { liveTalking = false; syncSlot() }

    /** Closes the reply pill back to the big orb, once Tarx has stopped speaking. */
    private val collapsePill: Runnable = object : Runnable {
        override fun run() {
            if (lastLiveMode == ORB_SPEAKING) main.postDelayed(this, 500L) else card?.setReply(false)
        }
    }
    private fun closePillIn(ms: Long) { main.removeCallbacks(collapsePill); main.postDelayed(collapsePill, ms) }

    @Volatile var extraWindow: View? = null

    val orbAccent: Int? get() = card?.orb?.accent

    /** Centre and width of the overlay orb on screen, or null when no overlay is up. */
    fun orbSpot(): IntArray? {
        val o = card?.takeIf { it.isAttachedToWindow && it.visibility == View.VISIBLE }?.orb ?: return null
        val at = IntArray(2); o.getLocationOnScreen(at)
        val w = (o.width * o.scaleX).toInt()
        return intArrayOf(at[0] + w / 2, at[1] + (o.height * o.scaleY).toInt() / 2, w)
    }

    /** Fades the normal overlay out while the fetch card stands in for it, and back. It is never moved. */
    fun standAside(on: Boolean) {
        val v = card ?: return
        v.animate().cancel()
        if (on) v.animate().alpha(0f).setStartDelay(0L).setDuration(200L).withEndAction { v.visibility = View.INVISIBLE }.start()
        else { v.visibility = View.VISIBLE; v.animate().alpha(1f).setStartDelay(260L).setDuration(220L).withEndAction { v.animate().startDelay = 0L }.start() }
    }
    fun floatingHost(): Pair<Context, Int>? = if (canDraw()) (svc ?: ctx) to overlayType() else null

    fun attach(s: TarxAccessibilityService) { svc = s }
    fun detach() { BlackoutOverlay.close(); main.post { hideAll(); svc = null } }

    private fun wm(): WindowManager? = (svc ?: ctx).getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private fun canDraw() = svc != null || Settings.canDrawOverlays(ctx)
    private fun overlayType() = if (svc != null) WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY else WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    private fun dur(ms: Long) = ms * 7 / 10

    /** Lets the overlay draw above the lock screen (honoured by most devices for accessibility overlays). */
    @Suppress("DEPRECATION") private val SHOW_LOCKED = WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED

    private fun lp(gravity: Int, y: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, overlayType(),
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or SHOW_LOCKED, PixelFormat.TRANSLUCENT
    ).apply { this.gravity = gravity; this.y = y; preferredDisplayModeId = fastestModeId() }

    /** The highest refresh rate the screen offers at its current resolution (0 = leave it to the system). */
    @Suppress("DEPRECATION") private fun fastestModeId(): Int {
        val d = wm()?.defaultDisplay ?: return 0
        return d.supportedModes.filter { it.physicalWidth == d.mode.physicalWidth && it.physicalHeight == d.mode.physicalHeight }
            .maxByOrNull { it.refreshRate }?.modeId ?: 0
    }

    private fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
    private fun applyShadow(v: View, elevDp: Int = 9) {
        v.elevation = dp(elevDp).toFloat()
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            v.outlineAmbientShadowColor = 0x240F172A
            v.outlineSpotShadowColor = 0x360F172A
        }
    }
    private fun shadowWrap(child: View, padH: Int = 12, padTop: Int = 10, padBot: Int = 14): FrameLayout =
        FrameLayout(child.context).apply {
            clipChildren = false; clipToPadding = false
            setPadding(dp(padH), dp(padTop), dp(padH), dp(padBot))
            addView(child, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        }
    private fun chip(text: String, bg: Int = Color.parseColor("#111827"), fg: Int = Color.WHITE) = TextView(svc ?: ctx).apply {
        this.text = text; setTextColor(fg); textSize = 12.5f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setPadding(dp(14), dp(7), dp(14), dp(7))
        background = GradientDrawable().apply { cornerRadius = dp(999).toFloat(); setColor(bg) }
    }

    // ------------------------------------------------------------------ pill / recorder / floating button

    private fun fadeRemove(v: View?, ms: Long = 380L) {
        if (v == null) return
        v.animate().cancel()
        val d = dur(ms)
        if (d == 0L) { runCatching { wm()?.removeView(v) }; return }
        v.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).setDuration(d).setInterpolator(EASE_OUT)
            .withEndAction { runCatching { wm()?.removeView(v) } }.start()
    }

    private fun isDarkThemeNow(): Boolean = com.tarx.app.data.ThemeMode.isDark(ctx)

    /** Repaints whatever is on screen after the theme setting changes. */
    fun themeChanged() = main.post {
        applyPrefs(TarxApp.get(ctx).latestPrefs)
        LiveStatus.text.value.takeIf { it.isNotBlank() && card != null }?.let { drawLive(it) }   // speaker label colour
        if (floatBtn != null) showFloatingButton(true)
        if (pill != null) { pillAccent = ""; showPill(pillText) }
        recorderArgs?.let { (stop, count) -> if (bubble != null) showRecorder(stop, count) }
        closeTypeBox()
    }

    private var pillText: String? = null
    private var recorderArgs: Pair<() -> Unit, () -> String>? = null

    /**
     * Pass null to hide. Shows what Tarx is doing and a Stop control that aborts the running action immediately.
     * While the pill is up, a new status only changes its text, so it does not flash in again on every step.
     */
    fun showPill(text: String?) = main.post {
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
            if (d > 0L) wrap.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(d).setInterpolator(EASE_OUT).start()
        }
    }

    /** The overlay card's outline colour, for other cards that must match it. */
    fun edgeColor(): Int = glowColorFor(liveAccent)

    /** Same rule as the app: black, white and grey accents keep the blue glow. */
    private fun glowColorFor(accent: Int): Int {
        val hsl = FloatArray(3).also { ColorUtils.colorToHSL(accent, it) }
        return if (hsl[1] < 0.25f || hsl[2] < 0.15f || hsl[2] > 0.9f) Color.parseColor("#1E6BFF") else accent
    }

    private fun fillPill(title: String, state: String, full: String) {
        pillState?.apply { this.text = state; visibility = if (state.isEmpty()) View.GONE else View.VISIBLE }
        pillTitle?.text = title
        pillOrb?.mode = if (full.startsWith("Listening")) ORB_LISTENING else ORB_WORKING
    }

    /** Recorder bubble: draggable, tap to finish recording. */
    fun showRecorder(onStop: () -> Unit, countText: () -> String) = main.post {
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
            if (d > 0L) wrap.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(d).setInterpolator(EASE_OUT).start()
        }
    }
    fun updateRecorder(text: String) = main.post { bubbleText?.text = "● $text · Tap to stop" }
    fun hideRecorder() = main.post { recorderArgs = null; val prev = bubble; bubble = null; bubbleText = null; fadeRemove(prev) }

    /** Persistent floating mic button trigger. */
    fun showFloatingButton(on: Boolean) = main.post {
        val prev = floatBtn; floatBtn = null
        if (!on || !canDraw()) { fadeRemove(prev); return@post }
        prev?.let { it.animate().cancel(); runCatching { wm()?.removeView(it) } }
        val c = svc ?: ctx
        val dark = isDarkThemeNow()
        val btn = FrameLayout(c).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (dark) Color.BLACK else Color.WHITE) }
            if (!dark) applyShadow(this, 9)
            addView(SvgIconView(c, SVG_MIC).apply {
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
            if (d > 0L) wrap.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(d).setInterpolator(EASE_OUT).start()
        }
    }

    // ------------------------------------------------------------------ the Live card

    /**
     * One window, one touch handler, two faces. Dragging works from anywhere on the card (orb, caption, timer).
     * A single tap toggles the timer controls (timer face) or the action tray (talk face); four quick taps open blackout.
     * FLAG_NOT_TOUCHABLE is never set at creation; it is only added temporarily by [setGesturePassThrough].
     */
    private inner class LiveCard(
        c: Context,
        private val onEnd: () -> Unit,
        val timerOnly: Boolean,
    ) : FrameLayout(c) {
        private val pad = dp(6)
        private val shH = dp(12)
        private val shTop = dp(10)
        private val shBot = dp(14)
        private val surface = LinearLayout(c)
        val orb = OrbView(c).apply { liveActive = true }
        val tv = TextView(c)
        val cap = LinearLayout(c)
        private val talkRow = LinearLayout(c)
        private val tBox = LinearLayout(c)
        private val tDial = LinearLayout(c)
        private val tLabel = TextView(c)
        private val tClock = TextView(c)
        private val tBtns = LinearLayout(c)
        private val tIcons = ArrayList<SvgIconView>()
        private val tPauseIcon: SvgIconView
        private val tPauseWrap: FrameLayout
        private val tStopIcon: SvgIconView
        private val bg = GradientDrawable()
        /** The orb pill's real corner radius (px) and fill, so pop-up panels can match it exactly. */
        var surfRadius = 0; private set
        var surfColor = Color.BLACK; private set
        /** The visible pill on screen, without the shadow padding around it. */
        fun surfaceRect(): android.graphics.Rect {
            val l = IntArray(2); surface.getLocationOnScreen(l)
            return android.graphics.Rect(l[0], l[1], l[0] + surface.width, l[1] + surface.height)
        }
        private val tSweep = object : Drawable() {
            private val dotP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            private val headP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            private val haloP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            private val dotCount = 36
            private val amberLight = Color.parseColor("#D97706")
            private val amberDark = Color.parseColor("#FBBF24")
            var progress: Float = 0f
                set(v) {
                    val cl = v.coerceIn(0f, 1f)
                    if (kotlin.math.abs(cl - field) >= 0.002f) { field = cl; invalidateSelf() }
                }
            var onLight: Boolean = true
            override fun draw(c: Canvas) {
                val b = bounds; if (b.isEmpty) return
                val cx = b.exactCenterX(); val cy = b.exactCenterY()
                val radius = (minOf(b.width(), b.height()) * 0.44f).coerceAtLeast(1f)
                val baseR = (radius * 0.017f).coerceAtLeast(1.5f)
                val dimCol = if (onLight) 0x330F172A else 0x30FFFFFF
                val onCol = if (onLight) 0xA8111827.toInt() else 0xA8FFFFFF.toInt()
                val startCol = if (onLight) 0xCC111827.toInt() else 0xCCFFFFFF.toInt()
                val hiCol = if (onLight) amberLight else amberDark
                val act = (progress * dotCount).toInt().coerceIn(0, dotCount)
                val headIdx = if (act <= 0) 0 else (act - 1).coerceIn(0, dotCount - 1)
                val twoPi = 2.0 * kotlin.math.PI
                val halfPi = kotlin.math.PI * 0.5
                var hx = cx; var hy = cy - radius
                for (i in 0 until dotCount) {
                    val a = (i.toDouble() / dotCount) * twoPi - halfPi
                    val x = cx + (kotlin.math.cos(a) * radius).toFloat()
                    val y = cy + (kotlin.math.sin(a) * radius).toFloat()
                    if (i == headIdx) { hx = x; hy = y }
                    val isStart = i == 0
                    val isOn = i < act
                    dotP.color = when {
                        isStart -> startCol
                        isOn -> onCol
                        else -> dimCol
                    }
                    val r = when {
                        isStart -> baseR * 1.3f
                        isOn -> baseR * 1.15f
                        else -> baseR
                    }
                    c.drawCircle(x, y, r, dotP)
                }
                haloP.color = ColorUtils.setAlphaComponent(hiCol, if (onLight) 0x36 else 0x44)
                c.drawCircle(hx, hy, baseR * 4.4f, haloP)
                headP.color = hiCol
                c.drawCircle(hx, hy, baseR * 1.9f, headP)
            }
            override fun setAlpha(alpha: Int) { dotP.alpha = alpha; headP.alpha = alpha; haloP.alpha = alpha; invalidateSelf() }
            override fun setColorFilter(cf: ColorFilter?) { dotP.colorFilter = cf; headP.colorFilter = cf; haloP.colorFilter = cf; invalidateSelf() }
            @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
        }
        private val want = HashMap<View, Boolean>()
        private val tray = OverlayTray(c, onType = { showTypeBox() }, onHideText = { captionsOn = !captionsOn; relayout() }, onEnd = { onEnd() })
        var isLightSurface = true

        // Two shapes: a big orb on its own, or the pill (small orb + words) while there is a reply to show.
        private var reply = false
        private var captionsOn = true
        private var orbOnly = false
        private var expanded: Boolean? = null
        private var smallOrbPx = dp(32)
        private var lift = 0f
        

        private val collapseReply = Runnable { reply = false; relayout() }
        fun setReply(on: Boolean) {
            removeCallbacks(collapseReply)
            if (!on) { if (reply) postDelayed(collapseReply, 2500L) }
            else if (!reply) { reply = true; relayout() }
        }
        /** Allowed window x: an offset from the centre for the caption card, from the left for the timer. */
        private fun xRange(): IntRange {
            val free = (ctx.resources.displayMetrics.widthPixels - width.coerceAtLeast(dp(60))).coerceAtLeast(0)
            return if (timerOnly) 0..free else -(free / 2)..(free / 2)
        }

        private fun relayout() {
            val timer = want[tBox] == true
            val open = timerOnly || timer || (reply && !orbOnly) || extra != null || tray.visibility == VISIBLE
            val changed = expanded != null && expanded != open
            expanded = open
            val size = if (open) smallOrbPx else smallOrbPx * 3 / 2
            (orb.layoutParams as? LinearLayout.LayoutParams)?.let {
                if (it.width != size || it.height != size) {
                    val from = it.width
                    it.width = size; it.height = size; orb.layoutParams = it
                    if (changed && from > 0) {
                        orb.scaleX = from.toFloat() / size; orb.scaleY = orb.scaleX
                        orb.animate().scaleX(1f).scaleY(1f).setDuration(dur(360L)).setInterpolator(EASE_OUT).start()
                    }
                }
            }
            surface.background = if (open) bg else null
            surface.elevation = if (open) lift else 0f
            if (open) surface.setPadding(pad, pad, pad, pad) else surface.setPadding(0, 0, 0, 0)
            cap.animate().cancel()
            want[cap] = open && captionsOn
            cap.visibility = if (open && captionsOn) VISIBLE else GONE
            if (changed && open) { cap.alpha = 0f; cap.animate().alpha(1f).setDuration(dur(360L)).start() } else cap.alpha = 1f
        }
        val params: WindowManager.LayoutParams = lp(Gravity.TOP or if (timerOnly) Gravity.START else Gravity.CENTER_HORIZONTAL, 0).apply {
            // the island starts centred under the status bar; the timer keeps its corner
            x = if (timerOnly) dp(10) - shH else 0
            y = dp(44) - shTop
        }

        private var homeX = params.x   // where the person left it

        // touch state
        private var downX = 0f; private var downY = 0f; private var startX = 0; private var startY = 0
        private var dragging = false; private var targetHot = false
        private var tapCount = 0; private var lastTapMs = 0L

        init {
            clipChildren = false; clipToPadding = false
            setPadding(shH, shTop, shH, shBot)

            addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ ->
                if (r - l != or - ol && !dragging) post {
                    val x = homeX.coerceIn(xRange())
                    if (x != params.x && isAttachedToWindow) { params.x = x; runCatching { wm()?.updateViewLayout(this, params) } }
                }
            }
            surface.orientation = LinearLayout.HORIZONTAL; surface.gravity = Gravity.CENTER_VERTICAL
            surface.setPadding(pad, pad, pad, pad)
            surface.background = bg
            applyShadow(surface, 10)

            tv.apply {
                typeface = uiFont(c, medium = true)
                ellipsize = TextUtils.TruncateAt.END; maxLines = 2
                setLineSpacing(0f, 1.22f); letterSpacing = -0.006f; includeFontPadding = false
                setPadding(dp(10), dp(4), dp(12), dp(4))
            }
            cap.addView(tv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            want[cap] = true

            talkRow.orientation = LinearLayout.HORIZONTAL; talkRow.gravity = Gravity.CENTER_VERTICAL
            talkRow.clipChildren = false; talkRow.clipToPadding = false   // lets the orb's glow spread past its box
            surface.clipChildren = false; surface.clipToPadding = false
            talkRow.addView(orb, LinearLayout.LayoutParams(dp(40), dp(40)))
            talkRow.addView(cap, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(2) })


            tLabel.apply {
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END; visibility = GONE
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); includeFontPadding = false
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, 8.5f); letterSpacing = 0.03f; alpha = 0.78f
                maxWidth = dp(76)
            }
            tClock.apply { typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); fontFeatureSettings = "tnum"; includeFontPadding = false; letterSpacing = -0.025f; maxLines = 1 }
            tPauseIcon = SvgIconView(c, SVG_PAUSE, filled = true)
            tPauseWrap = FrameLayout(c).apply {
                contentDescription = "Pause"
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginStart = dp(2); marginEnd = dp(2) }
                addView(tPauseIcon, FrameLayout.LayoutParams(dp(13), dp(13), Gravity.CENTER))
                setOnClickListener { BlackoutOverlay.togglePause() }
            }
            fun circleIconBtn(path: String, desc: String, trackColor: Boolean = true, onClick: () -> Unit): Pair<FrameLayout, SvgIconView> {
                val iv = SvgIconView(c, path, filled = true)
                if (trackColor) tIcons.add(iv)
                val wrap = FrameLayout(c).apply {
                    contentDescription = desc
                    layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginStart = dp(2); marginEnd = dp(2) }
                    addView(iv, FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER))
                    setOnClickListener { onClick() }
                }
                return wrap to iv
            }
            val (resetBtn, _) = circleIconBtn(SVG_RESTART, "Reset") { BlackoutOverlay.restartTimer() }
            val (blkBtn, _) = circleIconBtn(SVG_BLACKOUT, "Blackout") { BlackoutOverlay.enterBlackoutFromMain() }
            val (stopBtn, stopIv) = circleIconBtn(SVG_STOP, "Cancel", trackColor = false) { BlackoutOverlay.close() }
            tStopIcon = stopIv

            tBtns.orientation = LinearLayout.HORIZONTAL; tBtns.gravity = Gravity.CENTER_VERTICAL; tBtns.visibility = GONE
            tBtns.addView(tPauseWrap)
            tBtns.addView(resetBtn)
            tBtns.addView(blkBtn)
            
            tBtns.addView(stopBtn)
            want[tBtns] = false

            tDial.orientation = LinearLayout.VERTICAL; tDial.gravity = Gravity.CENTER
            tDial.minimumWidth = dp(88); tDial.minimumHeight = dp(88)   // smaller on the overlay card; blackout and home-screen timers keep their own size
            tDial.setPadding(dp(12), dp(12), dp(12), dp(12))
            tDial.background = tSweep
            tDial.addView(tClock, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            tDial.addView(tLabel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(1) })

            tBox.orientation = LinearLayout.VERTICAL; tBox.gravity = Gravity.CENTER_HORIZONTAL; tBox.visibility = GONE
            tBox.setPadding(dp(3), dp(2), dp(3), dp(3))
            tBox.addView(tDial, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            tBox.addView(tBtns, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2) })

            val slot = FrameLayout(c)
            slot.clipChildren = false; slot.clipToPadding = false
            slot.addView(talkRow, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL or Gravity.START))
            slot.addView(tBox, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            surface.orientation = LinearLayout.VERTICAL; surface.gravity = Gravity.START
            surface.addView(slot, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            tray.visibility = GONE
            surface.addView(tray, LinearLayout.LayoutParams(dp(240), LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(surface, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        }

        /** One code path for first build and live Settings changes. */
        var lastWho = 0
        private var extra: View? = null

        fun refreshTray() {
            orb.alpha = if (TarxApp.get(ctx).live.micOn.value || lastLiveMode != ORB_IDLE) 1f else 0.5f   // dim = mic off
            tray.refresh(lastLiveMode)
        }

        fun collapseTray() { tray.animate().cancel(); tray.visibility = GONE; relayout() }

        private fun toggleTray() {
            tray.animate().cancel()
            if (tray.visibility == VISIBLE) tray.visibility = GONE
            else {
                tray.alpha = 0f; tray.translationY = -dp(8).toFloat(); tray.visibility = VISIBLE
                tray.animate().alpha(1f).translationY(0f).setDuration(240L).setInterpolator(EASE_OUT).start()
            }
            relayout()
            refreshTray()
            post { keepOnScreen() }
        }

        /** The open tray is much bigger than the pill, so pull the card back inside the screen. */
        fun keepOnScreen() {
            val dm = ctx.resources.displayMetrics
            val x = params.x.coerceIn(xRange())
            val y = params.y.coerceIn(0, (dm.heightPixels - height).coerceAtLeast(0))
            if (x != params.x || y != params.y) {
                params.x = x; params.y = y
                runCatching { wm()?.updateViewLayout(this, params) }
            }
        }

        fun setPanel(v: View?) {
            extra?.let { surface.removeView(it) }; extra = v
            if (v == null) { relayout(); return }
            surface.orientation = LinearLayout.VERTICAL
            surface.addView(v, LinearLayout.LayoutParams(dp(280), LinearLayout.LayoutParams.WRAP_CONTENT))
            relayout()
        }

        fun applyLook(style: OverlayStyle, look: WidgetLook) {
            val base = Color.parseColor(com.tarx.app.data.ThemeMode.surface(ctx, style.bg))
            val baseLum = ColorUtils.calculateLuminance(base)
            val isLight = baseLum > 0.35
            isLightSurface = isLight
            orb.onLight = isLight
            orb.deepBlack = false
            val a = style.opacity.coerceIn(0, 100) * 255 / 100
            bg.shape = GradientDrawable.RECTANGLE
            // A true capsule unless the corner radius was changed in Settings.
            val corner = dp(if (style.radius == 20) 28 else style.radius.coerceIn(0, 34))
            bg.cornerRadius = corner.toFloat()
            val fill = Color.argb(a, Color.red(base), Color.green(base), Color.blue(base))
            bg.setColor(fill)
            surfRadius = corner; surfColor = Color.argb(a, Color.red(base), Color.green(base), Color.blue(base))
            // a hairline edge; the accent outline only when it is switched on in Settings
            bg.setStroke(if (style.outline) dp(1) else 0, glowColorFor(liveAccent))
            lift = if (a > 24 && isLight) dp(10).toFloat() else 0f
            val orbPx = dp(style.orb.coerceIn(44, 100)) * 8 / 15
            smallOrbPx = orbPx
            val dm = ctx.resources.displayMetrics
            val islandW = minOf(dp(236), dm.widthPixels - pad * 2 - shH * 2)
            // fixed width: the island never jumps as words arrive
            tv.minWidth = islandW - orbPx - dp(2); tv.maxWidth = tv.minWidth
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, style.text.coerceIn(10f, 34f))
            val capLum = ColorUtils.calculateLuminance(look.cap)
            val lblLum = ColorUtils.calculateLuminance(look.label)
            val timeLum = ColorUtils.calculateLuminance(look.time)
            val capColor = when {
                isLight && capLum > 0.65 -> Color.parseColor("#111827")
                !isLight && capLum < 0.20 -> Color.parseColor("#F2F4F8")
                else -> look.cap
            }
            val lblColor = when {
                isLight && lblLum > 0.65 -> Color.parseColor("#64748B")
                !isLight && lblLum < 0.12 -> Color.parseColor("#787E8A")
                else -> look.label
            }
            val timeColor = when {
                isLight && timeLum > 0.65 -> Color.parseColor("#111827")
                !isLight && timeLum < 0.20 -> Color.WHITE
                else -> look.time
            }
            val iconColor = if (isLight) Color.parseColor("#111827") else Color.WHITE
            tv.setTextColor(capColor)
            tray.tint(capColor)
            refreshTray()
            tLabel.setTextColor(lblColor)
            tClock.setTextColor(timeColor)
            tClock.setTextSize(TypedValue.COMPLEX_UNIT_DIP, (look.size * 0.55f).coerceAtLeast(14f))   // overlay card only (blackout.html uses look.size as is)
            tPauseIcon.setColor(iconColor)
            tIcons.forEach { it.setColor(ColorUtils.setAlphaComponent(iconColor, 0xCC)) }
            tStopIcon.setColor(if (isLight) Color.parseColor("#DC2626") else Color.parseColor("#9A5B5B"))
            relayout()
            invalidate()
        }

        fun setTimerProgress(p: Float) {
            tSweep.onLight = isLightSurface
            tSweep.progress = p
        }

        fun setTimer(f: TimerFace) {
            val clean = f.label.trim()
            tLabel.text = clean
            tLabel.visibility = if (clean.isEmpty()) GONE else VISIBLE
            tClock.text = if (f.clock.length == 4 && f.clock[1] == ':') "0${f.clock}" else f.clock
            tPauseIcon.setPath(if (f.paused) SVG_PLAY else SVG_PAUSE)
            tPauseWrap.contentDescription = if (f.paused) "Resume" else "Pause"
            tPauseWrap.visibility = if (f.done) GONE else VISIBLE
            tSweep.onLight = isLightSurface
        }

        /** Cross-fade between talk and timer faces. Supports immediate setup before addView so there is no first-frame flash. */
        fun showFace(timerFace: Boolean, immediate: Boolean = false) {
            if (timerFace) tray.visibility = GONE
            animatePresence(tBox, timerFace, immediate = immediate, scale = true)
            animatePresence(talkRow, !timerFace, immediate = immediate, scale = true)
            relayout()
        }

        /** Intent-guarded GPU visibility transition so rapid toggles can never strand an invisible clickable view. */
        private fun animatePresence(v: View, show: Boolean, immediate: Boolean = false, scale: Boolean = false, slideY: Float = 0f) {
            if (!immediate && want[v] == show && ((v.visibility == VISIBLE) == show)) return
            want[v] = show
            v.animate().cancel()
            val d = if (immediate) 0L else dur(if (show) 520L else 420L)
            if (d == 0L) {
                settle(v)
                return
            }
            if (show) {
                if (v.visibility != VISIBLE) {
                    v.alpha = 0f
                    if (scale) { v.scaleX = 0.96f; v.scaleY = 0.96f }
                    if (slideY != 0f) v.translationY = slideY
                    v.visibility = VISIBLE
                }
                v.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                    .setDuration(d).setInterpolator(EASE_OUT)
                    .withEndAction { settle(v) }.start()
            } else if (v.visibility == VISIBLE) {
                val anim = v.animate().alpha(0f).setDuration(d).setInterpolator(EASE_OUT)
                if (scale) anim.scaleX(0.96f).scaleY(0.96f)
                if (slideY != 0f) anim.translationY(slideY)
                anim.withEndAction { settle(v) }.start()
            } else {
                settle(v)
            }
        }

        private fun settle(v: View) {
            v.scaleX = 1f; v.scaleY = 1f; v.translationY = 0f
            if (want[v] == true) { v.alpha = 1f; v.visibility = VISIBLE } else { v.visibility = GONE; v.alpha = 1f }
        }

        fun timerFaceShowing() = want[tBox] == true

        // ---- touch: one handler for the whole card ----
        private fun begin(e: MotionEvent) {
            downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y; dragging = false
        }
        private fun beyondSlop(e: MotionEvent) = kotlin.math.abs(e.rawX - downX) + kotlin.math.abs(e.rawY - downY) > dp(14)

        override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
            // Scrolls and taps inside the panel belong to the panel, not to card dragging.
            listOfNotNull(extra, tray.takeIf { it.visibility == VISIBLE }).forEach { x ->
                val at = IntArray(2); x.getLocationOnScreen(at)
                if (e.rawX >= at[0] && e.rawX <= at[0] + x.width && e.rawY >= at[1] && e.rawY <= at[1] + x.height) return false
            }
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> begin(e)
                MotionEvent.ACTION_MOVE -> if (!dragging && beyondSlop(e)) { startDrag(); return true }
            }
            return dragging
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { begin(e); return true }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && beyondSlop(e)) startDrag()
                    if (dragging) dragTo(e)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { endTouch(e.actionMasked); return true }
            }
            return super.onTouchEvent(e)
        }

        private fun startDrag() {
            dragging = true
            tapCount = 0
            showDragTarget()
        }

        private fun dragTo(e: MotionEvent) {
            val dm = ctx.resources.displayMetrics
            val maxX = (dm.widthPixels - width.coerceAtLeast(dp(60))).coerceAtLeast(0)
            val maxY = (dm.heightPixels - height.coerceAtLeast(dp(70))).coerceAtLeast(0)
            val nx = (startX + (e.rawX - downX).toInt()).coerceIn(xRange())
            val ny = (startY + (e.rawY - downY).toInt()).coerceIn(0, maxY)
            if (nx != params.x || ny != params.y) {
                params.x = nx; params.y = ny
                runCatching { wm()?.updateViewLayout(this, params) }
            }
            val tx = dm.widthPixels / 2f; val ty = (dm.heightPixels - dp(56) - dp(30)).toFloat()
            val hot = kotlin.math.hypot(e.rawX - tx, e.rawY - ty) < (if (targetHot) dp(64) else dp(52)).toFloat()
            if (hot != targetHot) { targetHot = hot; setTargetHot(hot); shrinkToTarget(hot) }
        }

        private fun shrinkToTarget(on: Boolean) {
            val left = if (timerOnly) startX else (ctx.resources.displayMetrics.widthPixels - width) / 2 + startX
            pivotX = (downX - left).coerceIn(0f, width.coerceAtLeast(1).toFloat())
            pivotY = (downY - startY).coerceIn(0f, height.coerceAtLeast(1).toFloat())
            val sc = if (on) (dp(48).toFloat() / maxOf(width, height).coerceAtLeast(dp(48))).coerceIn(0.24f, 0.55f) else 1f
            val al = if (on) 0.88f else 1f
            animate().cancel()
            val d = dur(420L)
            if (d > 0L) animate().scaleX(sc).scaleY(sc).alpha(al).setDuration(d).setInterpolator(EASE_OUT).start()
            else { scaleX = sc; scaleY = sc; alpha = al }
        }

        private fun endTouch(action: Int) {
            
            val wasDragging = dragging; val close = wasDragging && targetHot && action == MotionEvent.ACTION_UP
            if (wasDragging) homeX = params.x
            dragging = false; targetHot = false
            removeDragTarget()
            if (close) { onEnd(); return }
            if (scaleX != 1f || scaleY != 1f || alpha != 1f) shrinkToTarget(false)
            if (wasDragging || action != MotionEvent.ACTION_UP) return
            val now = SystemClock.uptimeMillis()
            tapCount = if (now - lastTapMs <= TAP_WINDOW_MS) tapCount + 1 else 1
            lastTapMs = now
            when {
                tapCount >= TAPS_FOR_BLACKOUT -> { tapCount = 0; BlackoutOverlay.enterBlackoutFromMain() }
                tapCount == 1 -> singleTap(onOrb())
            }
        }

        private fun onOrb(): Boolean {
            val l = IntArray(2); orb.getLocationOnScreen(l)   // same coordinates as the raw touch
            return downX >= l[0] && downX <= l[0] + orb.width && downY >= l[1] && downY <= l[1] + orb.height
        }

        private fun singleTap(onOrb: Boolean) {
            if (timerFaceShowing()) {
                animatePresence(tBtns, want[tBtns] != true, slideY = -dp(4).toFloat())
            } else if (onOrb && expanded == true) {
                orbOnly = true; tray.animate().cancel(); tray.visibility = GONE; relayout()
            } else {
                orbOnly = false
                relayout()   // no button panel: a tap only opens or folds the caption
            }
        }
    }

    // ---- type a command (its own focusable window, so the keyboard can open) ----
    private var typeBox: View? = null

    private fun closeTypeBox() { typeBox?.let { runCatching { wm()?.removeView(it) } }; typeBox = null }

    private fun showTypeBox() {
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
    private fun showDragTarget() {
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
            if (d > 0L) wrap.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(d).setInterpolator(EASE_OUT).start()
        }
    }
    private fun setTargetHot(on: Boolean) {
        val t = dragBtn ?: return
        (t.background as? GradientDrawable)?.setColor(if (on) Color.parseColor("#FEE2E2") else Color.WHITE)
        t.setTextColor(if (on) Color.parseColor("#DC2626") else Color.parseColor("#111827"))
        val d = dur(360L)
        val sc = if (on) 1.09f else 1f
        t.animate().cancel()
        if (d > 0L) t.animate().scaleX(sc).scaleY(sc).setDuration(d).setInterpolator(EASE_OUT).start() else { t.scaleX = sc; t.scaleY = sc }
    }
    private fun removeDragTarget() { val prev = dragTarget; dragTarget = null; dragBtn = null; fadeRemove(prev, 320L) }

    // ---- creating / removing the card ----
    private fun addCard(style: OverlayStyle, onEnd: () -> Unit, timerOnly: Boolean) {
        removeLiveNow()
        if (!canDraw()) return
        val prefs = TarxApp.get(ctx).latestPrefs
        val acc = runCatching { Color.parseColor(prefs.accent) }.getOrDefault(Color.parseColor("#6C72F5"))
        accentLight = ColorUtils.blendARGB(acc, Color.WHITE, 0.25f); liveAccent = acc; lastAccentHex = prefs.accent
        val v = LiveCard(svc ?: ctx, onEnd, timerOnly)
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
        else if (d > 0L) v.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(d).setInterpolator(EASE_OUT).start()
    }

    @Volatile private var forceOrbOverTimer = false

    /** Explicitly switch between orb overlay and timer overlay while a timer is active. */
    fun setOverlayFace(showOrb: Boolean) = main.post {
        forceOrbOverTimer = showOrb
        syncSlot()
    }

    fun updateTimerProgress(progress: Float) = main.post {
        card?.setTimerProgress(progress)
    }

    /** Timer / stopwatch with no Live session running: a timer-only card (same look, same place, same drag). */
    fun ensureMainOverlayForTimer(onEnd: () -> Unit) = main.post {
        if (card == null) addCard(OverlayStyle.from(TarxApp.get(ctx).latestPrefs), onEnd, timerOnly = true)
    }

    /** Live-mode card: orb + live caption, or pinned timer while a timer is active unless orb is explicitly requested. */
    fun showLive(style: OverlayStyle = OverlayStyle(), onEnd: () -> Unit) = main.post {
        liveTalking = false
        addCard(style, onEnd, timerOnly = false)
    }

    private var floating: View? = null

    /** Corner radius (px) and fill colour of the orb pill, or null when there is no card. */
    fun cardLook(): Pair<Int, Int>? = card?.let { it.surfRadius to it.surfColor }

    /** Puts a panel inside the orb card, or in the middle of the blackout screen. null removes it. */
    /** Pop-ups are their own window, placed directly under the main overlay card. With no card (or blackout) they sit mid-screen. */
    fun morph(panel: View?, wide: Boolean = false) {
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

    private fun syncSlot() {
        card?.showFace(timerModeOn && !forceOrbOverTimer)
    }

    fun updateMainTimer(visible: Boolean, label: String, clock: String, paused: Boolean, done: Boolean) = main.post {
        val next = TimerFace(label, clock, paused, done)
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

    /** Re-apply Settings (overlay look, widget colours, accent) to a card that is already on screen. */
    fun applyPrefs(p: Prefs) = main.post {
        if (p.accent != lastAccentHex) refreshAccent(p.accent)
        card?.applyLook(OverlayStyle.from(p), WidgetLook.from(p.widgets))
        FileManagerOverlay.retheme(ctx)
    }

    private fun removeLiveNow() {
        glowAnim?.cancel(); glowAnim = null; glowColor = 0; hideEdgeGlow(); removeDragTarget(); closeTypeBox()
        main.removeCallbacks(idleToTimer); main.removeCallbacks(collapsePill)
        card?.let { v -> v.animate().cancel(); runCatching { wm()?.removeView(v) } }
        card = null
    }

    private fun hideLiveView() = main.post {
        val v = card ?: return@post
        val d = dur(460L)
        if (d == 0L) { removeLiveNow(); return@post }
        v.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).translationY(dp(6).toFloat()).setDuration(d).setInterpolator(EASE_OUT)
            .withEndAction { if (card === v) removeLiveNow() else runCatching { wm()?.removeView(v) } }.start()
    }

    /** Live session ended. A running timer keeps its card; otherwise the card fades away. */
    fun hideLive() {
        LiveStatus.text.value = ""; LiveStatus.mode.value = 0; BlackoutOverlay.ai("")
        main.post {
            liveTalking = false; main.removeCallbacks(idleToTimer); hideEdgeGlow(); glowAnim?.cancel(); glowAnim = null; glowColor = 0
            if (BlackoutOverlay.hasTimer && !BlackoutOverlay.black) {
                addCard(OverlayStyle.from(TarxApp.get(ctx).latestPrefs), { BlackoutOverlay.close() }, timerOnly = true)
            } else hideLiveView()
        }
    }

    fun hideAll() {
        removeLiveNow()
        pill?.let { runCatching { wm()?.removeView(it) } }; bubble?.let { runCatching { wm()?.removeView(it) } }; floatBtn?.let { runCatching { wm()?.removeView(it) } }
        pill = null; bubble = null; bubbleText = null; floatBtn = null
    }

    // ------------------------------------------------------------------ live text / modes

    /** Current live status line (what Tarx is doing now); the Chat tab shows it as a working or loading bar. */
    fun updateLive(text: String) {
        LiveStatus.text.value = text; drawLive(text); BlackoutOverlay.ai(text)
        if (text.startsWith("You:") || text.startsWith("Tarx:") || text.startsWith("▶")) {
            main.post {
                if (!timerModeOn || forceOrbOverTimer) {
                    liveTalking = true; syncSlot()
                    main.removeCallbacks(idleToTimer)
                    val holdMs = if (text.startsWith("Tarx:")) maxOf(2800L, text.length * 65L) else 3000L
                    if (lastLiveMode != ORB_SPEAKING) main.postDelayed(idleToTimer, holdMs)
                }
            }
        }
    }

    fun blackoutChanged(on: Boolean) = main.post {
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
                v.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(d).setInterpolator(EASE_OUT).start()
            }
        }
    }

    private fun drawLive(text: String) = main.post {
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
        if (lastLiveMode != ORB_SPEAKING && (you || quiet)) { main.removeCallbacks(collapsePill); c.setReply(false) }
        else if (!you && !quiet && !step && line.isNotBlank()) { c.setReply(true); closePillIn(maxOf(2500L, line.length * 60L)) }
        if (who != c.lastWho) {   // fade only on a change of speaker, not on every streamed word
            c.lastWho = who
            val to = tv.alpha
            tv.alpha = 0f
            tv.animate().alpha(to).setDuration(220L).setInterpolator(EASE_OUT).start()
        }
    }

    /** 0 connecting / idle, 1 listening, 2 speaking, 3 working. */
    fun setLiveMode(m: Int) {
        val spoke = lastLiveMode == ORB_SPEAKING
        LiveStatus.mode.value = m; lastLiveMode = m
        card?.orb?.mode = m; BlackoutOverlay.mode(m); BlackoutOverlay.speaking(m == ORB_SPEAKING)
        main.post {
            if (!timerModeOn || forceOrbOverTimer) {
                if (m == ORB_SPEAKING || m == ORB_WORKING) {
                    liveTalking = true; main.removeCallbacks(idleToTimer); syncSlot()
                } else if (timerModeOn) {
                    main.removeCallbacks(idleToTimer); main.postDelayed(idleToTimer, 2200L)
                }
            }
            card?.refreshTray()
            if (spoke && m != ORB_SPEAKING) closePillIn(1500L)
            hideEdgeGlow()
        }
    }

    /** Audio level 0..1 from the microphone or Tarx's voice, any thread. */
    fun pushLiveLevel(l: Float) { com.tarx.app.assistant.OrbAudio.voice(l); card?.orb?.push(l); BlackoutOverlay.level(l) }

    /** Recolour a running Live overlay when the accent changes in Settings. */
    fun refreshAccent(hex: String) = main.post {
        val c = runCatching { Color.parseColor(hex) }.getOrNull() ?: return@post
        lastAccentHex = hex
        accentLight = ColorUtils.blendARGB(c, Color.WHITE, 0.25f)
        liveAccent = c
        card?.orb?.accent = c
        LiveStatus.text.value.takeIf { it.isNotBlank() }?.let { drawLive(it) }
    }

    // ------------------------------------------------------------------ glow disabled for static minimalist theme

    private var glowAnim: ValueAnimator? = null
    private var glowColor = 0

    private var edgeGlow: View? = null
    private var edgeGlowAnim: ObjectAnimator? = null

    private fun hideEdgeGlow() {
        val v = edgeGlow ?: return
        edgeGlow = null
        edgeGlowAnim?.cancel(); edgeGlowAnim = null
        v.animate().cancel()
        runCatching { wm()?.removeView(v) }
    }

    // ------------------------------------------------------------------ gestures / screenshots

    private val passCount = java.util.concurrent.atomic.AtomicInteger(0)
    private val hideCount = java.util.concurrent.atomic.AtomicInteger(0)
    private val savedVis = HashMap<View, Int>()
    private val passFailsafe = Runnable { passCount.set(0); applyPassThrough(false) }

    private fun runOnMainSync(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) { runCatching(block); return }
        val latch = java.util.concurrent.CountDownLatch(1)
        main.post { try { runCatching(block) } finally { latch.countDown() } }
        runCatching { latch.await(80, java.util.concurrent.TimeUnit.MILLISECONDS) }
    }

    private fun applyPassThrough(active: Boolean): Boolean {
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

    /**
     * Makes Tarx's overlays non-touchable while an accessibility gesture runs so taps/drags land underneath.
     * A failsafe releases it after 15 s, so an unbalanced caller can never leave the card untouchable.
     */
    fun setGesturePassThrough(pass: Boolean): Boolean {
        val active = if (pass) passCount.incrementAndGet() > 0 else passCount.updateAndGet { maxOf(0, it - 1) } > 0
        var changed = false
        runOnMainSync {
            main.removeCallbacks(passFailsafe)
            if (active) main.postDelayed(passFailsafe, 15_000L)
            if (active && card?.timerFaceShowing() == false) card?.collapseTray()
            changed = applyPassThrough(active)
        }
        return changed
    }

    /** Temporarily hides Tarx's own overlays during takeScreenshot() so the vision model sees an unobstructed app screen. */
    fun setHiddenForCapture(hide: Boolean) {
        val tH = System.nanoTime()
        setHiddenForCaptureRaw(hide)
        com.tarx.app.assistant.Perf.logUs(if (hide) "overlay.hide" else "overlay.show", (System.nanoTime() - tH) / 1000)
    }

    fun setHiddenForCaptureRaw(hide: Boolean) {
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
}

/** The live status line as a flow, so the page can show progress while Tarx works or loads (see MainActivity). */
object LiveStatus {
    val text = kotlinx.coroutines.flow.MutableStateFlow("")
    val mode = kotlinx.coroutines.flow.MutableStateFlow(0)
    /** "prev", "toggle" or "next": a media command just ran, so the music card should flash. */
    val musicFlash = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)
}