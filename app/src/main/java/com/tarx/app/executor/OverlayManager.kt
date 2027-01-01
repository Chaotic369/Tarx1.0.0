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
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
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

/** The one corner rule: the overlay and every card follow it. */
val OverlayStyle.corner: Int get() = if (radius == 20) 24 else radius.coerceIn(0, 34)

/** A card or tile never rounds more than the overlay does, so Sharp is sharp everywhere. */
internal fun cornerFor(c: Context, wanted: Int): Int = minOf(wanted, OverlayStyle.from(com.tarx.app.TarxApp.get(c).latestPrefs).corner)

/** Timer / caption look from Settings > Widgets (the `widgets` JSON), shared with blackout.html. */
internal data class WidgetLook(val time: Int, val label: Int, val size: Float, val cap: Int, val dark: Boolean = false) {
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

private var fontRegular: Typeface? = null
private var fontMedium: Typeface? = null

/** Inter, bundled in assets/fonts; falls back to the system face. */
internal fun uiFont(c: Context, medium: Boolean): Typeface {
    (if (medium) fontMedium else fontRegular)?.let { return it }
    val name = if (medium) "inter_medium" else "inter_regular"
    val face = runCatching { Typeface.createFromAsset(c.assets, "fonts/josefin_light.ttf") }.getOrDefault(Typeface.DEFAULT)
    if (medium) fontMedium = face else fontRegular = face
    return face
}

private var boldFace: Typeface? = null
/** Manrope bold for the caption's title line. */
internal fun captionBold(c: Context): Typeface = boldFace
    ?: runCatching { Typeface.createFromAsset(c.assets, "fonts/josefin_regular.ttf") }.getOrDefault(uiFont(c, true)).also { boldFace = it }

private var captionFace: Typeface? = null
/** Manrope for the You / Tarx captions. */
internal fun captionFont(c: Context): Typeface = captionFace
    ?: runCatching { Typeface.createFromAsset(c.assets, "fonts/josefin_light.ttf") }.getOrDefault(uiFont(c, true)).also { captionFace = it }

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

class OverlayManager(internal val ctx: Context) {
    private val CLOCK = "M12 4a8 8 0 1 0 0.01 0z M12 8v4l3 2"
    companion object {
        const val ORB_IDLE = 0; const val ORB_LISTENING = 1; const val ORB_SPEAKING = 2; const val ORB_WORKING = 3
        private const val SVG_PAUSE = "M7.5,4.5 H9.3 A1,1 0 0 1 10.3,5.5 V18.5 A1,1 0 0 1 9.3,19.5 H7.5 A1,1 0 0 1 6.5,18.5 V5.5 A1,1 0 0 1 7.5,4.5 Z M14.7,4.5 H16.5 A1,1 0 0 1 17.5,5.5 V18.5 A1,1 0 0 1 16.5,19.5 H14.7 A1,1 0 0 1 13.7,18.5 V5.5 A1,1 0 0 1 14.7,4.5 Z"
        private const val SVG_PLAY = "M8,4.6 L19.2,11.4 A0.7,0.7 0 0 1 19.2,12.6 L8,19.4 A0.7,0.7 0 0 1 7,18.8 V5.2 A0.7,0.7 0 0 1 8,4.6 Z"
        private const val SVG_RESTART = "M4,4 A1.1,1.1 0 0 1 5.1,5.1 V7.2 A8.5,8.5 0 1 1 3.7,13.8 A1.1,1.1 0 1 1 5.85,13.35 A6.3,6.3 0 1 0 6.8,8.7 H9 A1.1,1.1 0 1 1 9,10.9 H4 A1.1,1.1 0 0 1 2.9,9.8 V5.1 A1.1,1.1 0 0 1 4,4 Z"
        private const val SVG_STOP = "M6.3,6.3 A1.2,1.2 0 0 1 8,6.3 L12,10.3 L16,6.3 A1.2,1.2 0 1 1 17.7,8 L13.7,12 L17.7,16 A1.2,1.2 0 0 1 16,17.7 L12,13.7 L8,17.7 A1.2,1.2 0 0 1 6.3,16 L10.3,12 L6.3,8 A1.2,1.2 0 0 1 6.3,6.3 Z"
        private const val SVG_BLACKOUT = "M20.3,14.6 A8.6,8.6 0 0 1 9.4,3.7 A8.8,8.8 0 1 0 20.3,14.6 Z"
        internal const val SVG_MIC = "M12 3a3 3 0 0 0-3 3v5a3 3 0 0 0 6 0V6a3 3 0 0 0-3-3zM5.5 11.5a6.5 6.5 0 0 0 13 0M12 18v3M9 21h6"
        private const val TAP_WINDOW_MS = 600L
        private const val TAPS_FOR_BLACKOUT = 4
        private const val DOUBLE_TAP_MS = 320L
        internal val EASE_OUT = PathInterpolator(0.16f, 1f, 0.3f, 1f)
    }

    internal val main = Handler(Looper.getMainLooper())
    internal var svc: TarxAccessibilityService? = null
    internal var bubble: View? = null
    internal var bubbleText: TextView? = null
    internal var floatBtn: View? = null
    internal var card: LiveCard? = null
    internal var dragTarget: FrameLayout? = null
    internal var dragBtn: TextView? = null

    // What the card should show. Kept here (not in the card) so a re-created card restores it at once.
    internal var timerModeOn = false
    internal var liveTalking = false
    internal var lastLiveMode = ORB_IDLE
    internal var lastTimer = TimerFace("", "", false, false)
    internal data class TimerFace(val label: String, val clock: String, val paused: Boolean, val done: Boolean)

    @Volatile internal var accentLight = Color.parseColor("#64748B")
    @Volatile internal var liveAccent = Color.parseColor("#EA580C")
    @Volatile internal var lastAccentHex = ""

    internal val idleToTimer = Runnable { liveTalking = false; syncSlot() }

    @Volatile var extraWindow: View? = null

    val orbAccent: Int? get() = card?.orb?.accent

    /** Centre and width of the overlay orb on screen, or null when no overlay is up. */
    fun orbSpot(): IntArray? {
        val o = card?.takeIf { it.isAttachedToWindow && it.visibility == View.VISIBLE }?.orb ?: return null
        val at = IntArray(2); o.getLocationOnScreen(at)
        val w = (o.width * o.scaleX).toInt()
        return intArrayOf(at[0] + w / 2, at[1] + (o.height * o.scaleY).toInt() / 2, w)
    }

    /** The main overlay's rectangle on screen, so other cards can stay clear of it. */
    fun surfaceBounds(): android.graphics.Rect? = card?.takeIf { it.isAttachedToWindow && it.visibility == View.VISIBLE }?.surfaceRect()
    /** Fades the normal overlay out while the pop-up page stands in for it, and back. It is never moved. */
    fun standAside(on: Boolean) {
        val v = card ?: return
        v.animate().cancel()
        if (on) v.animate().alpha(0f).setStartDelay(0L).setDuration(0L).withEndAction { v.visibility = View.INVISIBLE }.start()
        else { v.visibility = View.VISIBLE; v.animate().alpha(1f).setStartDelay(0L).setDuration(0L).withEndAction { v.animate().startDelay = 0L }.start() }
    }
    /** The pill returns after a card that took its place has closed. */
    fun restorePill() { card?.openPill(); standAside(false) }
    fun floatingHost(): Pair<Context, Int>? = if (canDraw()) (svc ?: ctx) to overlayType() else null

    fun attach(s: TarxAccessibilityService) { svc = s }
    fun detach() { BlackoutOverlay.close(); main.post { hideAll(); svc = null } }

    internal fun wm(): WindowManager? = (svc ?: ctx).getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    internal fun canDraw() = svc != null || Settings.canDrawOverlays(ctx)
    internal fun overlayType() = if (svc != null) WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY else WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    internal fun dur(ms: Long) = 0L

    /** Lets the overlay draw above the lock screen (honoured by most devices for accessibility overlays). */
    @Suppress("DEPRECATION") internal val SHOW_LOCKED = WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED

    internal fun lp(gravity: Int, y: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, overlayType(),
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or SHOW_LOCKED, PixelFormat.TRANSLUCENT
    ).apply { this.gravity = gravity; this.y = y; preferredDisplayModeId = fastestModeId() }

    /** The highest refresh rate the screen offers at its current resolution (0 = leave it to the system). */
    @Suppress("DEPRECATION") private fun fastestModeId(): Int {
        val d = wm()?.defaultDisplay ?: return 0
        return d.supportedModes.filter { it.physicalWidth == d.mode.physicalWidth && it.physicalHeight == d.mode.physicalHeight }
            .maxByOrNull { it.refreshRate }?.modeId ?: 0
    }

    internal fun dp(v: Int) = (v * ctx.resources.displayMetrics.density).toInt()
    /** A soft shadow behind a floating shape. */
    internal fun applyShadow(v: View, elevDp: Int = 9) {
        v.elevation = 0f
        if (android.os.Build.VERSION.SDK_INT >= 28) { v.outlineAmbientShadowColor = 0x80000000.toInt(); v.outlineSpotShadowColor = 0x80000000.toInt() }
    }
    internal fun shadowWrap(child: View, padH: Int = 12, padTop: Int = 10, padBot: Int = 14): FrameLayout =
        FrameLayout(child.context).apply {
            clipChildren = false; clipToPadding = false
            setPadding(dp(padH), dp(padTop), dp(padH), dp(padBot))
            addView(child, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        }
    internal fun chip(text: String, bg: Int = Color.parseColor("#111827"), fg: Int = Color.WHITE) = TextView(svc ?: ctx).apply {
        this.text = text; setTextColor(fg); textSize = 12.5f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setPadding(dp(14), dp(7), dp(14), dp(7))
        background = GradientDrawable().apply { cornerRadius = dp(999).toFloat(); setColor(bg) }
    }

    // ------------------------------------------------------------------ pill / recorder / floating button

    internal fun fadeRemove(v: View?, ms: Long = 380L) {
        if (v == null) return
        v.animate().cancel()
        val d = dur(ms)
        if (d == 0L) { runCatching { wm()?.removeView(v) }; return }
        v.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).setDuration(0L).setInterpolator(EASE_OUT)
            .withEndAction { runCatching { wm()?.removeView(v) } }.start()
    }

    internal fun isDarkThemeNow(): Boolean = com.tarx.app.data.ThemeMode.isDark(ctx)

    internal var recorderArgs: Pair<() -> Unit, () -> String>? = null

    /** The overlay card's outline colour, for other cards that must match it. */
    fun edgeColor(): Int = glowColorFor(liveAccent)

    /** Same rule as the app: black, white and grey accents keep the blue glow. */
    internal fun glowColorFor(accent: Int): Int {
        val hsl = FloatArray(3).also { ColorUtils.colorToHSL(accent, it) }
        return if (hsl[1] < 0.25f || hsl[2] < 0.15f || hsl[2] > 0.9f) Color.parseColor("#1E6BFF") else accent
    }

    fun updateRecorder(text: String) = main.post { bubbleText?.text = "● $text · Tap to stop" }
    fun hideRecorder() = main.post { recorderArgs = null; val prev = bubble; bubble = null; bubbleText = null; fadeRemove(prev) }

    // ------------------------------------------------------------------ the Live card

    /**
     * One window, one touch handler, two faces. Dragging works from anywhere on the card (orb, caption, timer).
     * A single tap opens the music card when there is a song (otherwise timer controls or pill/orb); a long press holds Tarx;
     * four quick taps open blackout.
     * FLAG_NOT_TOUCHABLE is never set at creation; it is only added temporarily by [setGesturePassThrough].
     */
    internal inner class LiveCard(
        c: Context,
        internal val onEnd: () -> Unit,
        val timerOnly: Boolean,
    ) : FrameLayout(c) {
        private val pad = dp(6)
        private val shH = dp(12)
        private val shTop = dp(10)
        private val shBot = dp(14)
        private val surface = LinearLayout(c)
        val orb = OrbView(c).apply { liveActive = true; musicViz = true }
        val tv = TextView(c)
        /** Fixed caption box in px; words never change it. */
        var capW = 0; private set
        private var capH = 0
        private var wideW = 0
        private var wideH = 0
        val cap = LinearLayout(c)
        private val talkRow = LinearLayout(c)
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
        private val want = HashMap<View, Boolean>()
        private val tray = OverlayTray(c, onType = { showTypeBox() }, onHideText = { captionsOn = !captionsOn; relayout() }, onEnd = { onEnd() })
        var isLightSurface = true

        // Two shapes: the pill (small orb + words), kept open, or the big orb on its own after a tap on the orb.
        private var captionsOn = true
        private var orbOnly = false
        private var expanded: Boolean? = null
        private var smallOrbPx = dp(32)
        private var lift = 0f
        

        /** Allowed window x: an offset from the centre. */
        private fun xRange(): IntRange {
            val free = (ctx.resources.displayMetrics.widthPixels - width.coerceAtLeast(dp(60))).coerceAtLeast(0)
            return -(free / 2)..(free / 2)
        }

        /** Width already placed by [toggleOrbOnly], so the layout listener must not move the window again. */
        private var placedWidth = -1

        /** Swaps pill and orb-only with the left edge (where the icon is) pinned, moving and resizing in the same frame. */
        private fun toggleOrbOnly() {
            val before = width
            val screen = ctx.resources.displayMetrics.widthPixels
            val left = (screen - before) / 2 + params.x
            orbOnly = !orbOnly; tray.animate().cancel(); tray.visibility = GONE; relayout()
            val icon: View = if (thumb.visibility == VISIBLE) thumb else orb
            val full = icon.alpha
            icon.alpha = 0f; icon.animate().alpha(full).setDuration(0L).start()
            if (before <= 0 || !isAttachedToWindow) return
            val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            measure(free, free)
            val after = measuredWidth
            if (after == before) return
            val room = (screen - after).coerceAtLeast(0) / 2
            params.x = (left - (screen - after) / 2).coerceIn(-room, room)
            placedWidth = after
            runCatching { wm()?.updateViewLayout(this, params) }
        }

        private fun relayout() {
            val free = !talking && extra == null && tray.visibility != VISIBLE
            val timer = mini && free   // the timer wins the slot over the song name
            val song = songTitle?.takeIf { !mini && !orbOnly && free }
            val slotted = timer || song != null
            val open = mini || !orbOnly || extra != null || tray.visibility == VISIBLE
            val changed = expanded != null && expanded != open
            expanded = open
            // In the pill the orb sits a little small inside its slot, which keeps the pill's own size. Orb-only grows it
            // about that same spot, so it does not jump.
            val inset = if (open) smallOrbPx / 10 else 0
            val grow = smallOrbPx / 4
            val size = if (open) smallOrbPx - inset * 2 else smallOrbPx + grow * 2
            (orb.layoutParams as? LinearLayout.LayoutParams)?.let {
                if (it.width != size || it.height != size || it.leftMargin != inset) {
                    val from = it.width
                    it.setMargins(inset, inset, inset, inset)
                    it.width = size; it.height = size; orb.layoutParams = it
                    if (changed && from > 0) {
                        orb.scaleX = from.toFloat() / size; orb.scaleY = orb.scaleX
                        orb.animate().scaleX(1f).scaleY(1f).setDuration(0L).setInterpolator(EASE_OUT).start()
                    }
                }
            }
            // A song is playing and nobody is talking: its cover stands in for the orb, as a still circle of the same size.
            val showArt = song != null && songArt != null
            val art = if (open) smallOrbPx else size
            (thumb.layoutParams as? LinearLayout.LayoutParams)?.let { if (it.width != art || it.height != art) { it.width = art; it.height = art; thumb.layoutParams = it } }
            if (showArt) { if (thumb.tag !== songArt) { thumb.setImageBitmap(songArt); thumb.tag = songArt } }
            thumb.visibility = if (showArt) VISIBLE else GONE
            orb.visibility = if (showArt) GONE else VISIBLE
            // While a song is up, its blurred cover is the pill's background.
            val cover = songArt?.takeIf { songTitle != null && songTint != null }
            if (cover != null && (blurred?.art !== cover)) blurred = com.tarx.app.browser.BlurArt(cover, surfRadius.toFloat(), (lastStyle?.opacity ?: 100).coerceIn(0, 100) * 255 / 100)
            surface.background = if (!open) null else if (cover != null) blurred else bg
            surface.elevation = 0f
            val side = if (open) pad else pad - grow
            val edge = if (open) pad else pad + (maxOf(smallOrbPx, dp(28)) - smallOrbPx) / 2 - grow
            surface.setPadding(maxOf(side, 0), maxOf(edge, 0), maxOf(side, 0), maxOf(edge, 0))
            setPadding(shH + minOf(side, 0), shTop + minOf(edge, 0), shH, shBot)   // a large orb borrows from the outer margin
            cap.animate().cancel()
            want[cap] = open && (captionsOn || slotted)
            paintSlot()
            songRow.visibility = if (slotted) VISIBLE else GONE
            // The timer keeps the fixed caption box. A song is one line that sizes to its own name, so it can never be
            // squeezed down to a letter by a weighted zero-width text.
            val wrap = LinearLayout.LayoutParams.WRAP_CONTENT
            val boxW = if (timer) wideW else wrap
            val boxH = if (timer) wideH else maxOf(smallOrbPx, dp(28))
            songRow.layoutParams = songRow.layoutParams.apply { width = boxW; height = boxH }
            songName.layoutParams = (songName.layoutParams as LinearLayout.LayoutParams).also {
                it.width = if (timer) 0 else wrap
                it.weight = if (timer) 1f else 0f
            }
            songName.minWidth = if (timer) 0 else dp(64)
            songName.maxWidth = if (timer) Int.MAX_VALUE else (wideW - dp(30)).coerceAtLeast(dp(96))
            tv.layoutParams = tv.layoutParams.apply { width = capW; height = maxOf(smallOrbPx, dp(28)) }
            tv.visibility = if (slotted) GONE else VISIBLE
            cap.visibility = if (want[cap] == true) VISIBLE else GONE
            if (!mini) tBtns.visibility = GONE
            if (changed && open) { cap.alpha = 0f; cap.animate().alpha(1f).setDuration(0L).start() } else cap.alpha = 1f
        }
        val params: WindowManager.LayoutParams = lp(Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0).apply {
            // the island starts centred under the status bar
            val at = c.getSharedPreferences("pill_pos", Context.MODE_PRIVATE)
            x = at.getInt("x", 0)
            y = at.getInt("y", dp(44) - shTop)
        }.also { p ->
            // Android 14+ slides a window that moves, which shows as a wobble here.
            if (android.os.Build.VERSION.SDK_INT >= 34) runCatching {
                WindowManager.LayoutParams::class.java.getMethod("setCanPlayMoveAnimation", Boolean::class.javaPrimitiveType).invoke(p, false)
            }
        }

        private var homeX = params.x   // where the person left it

        // touch state
        private var downX = 0f; private var downY = 0f; private var startX = 0; private var startY = 0
        private var dragging = false; private var targetHot = false
        private var tapCount = 0; private var lastTapMs = 0L
        private var tappedOrb = false
        private var greyed = false
        /** Runs once no further tap has followed, so four quick taps do not open the card on the way. */
        private val tapAction = Runnable {
            if (tapCount == 1) singleTap(tappedOrb)
        }
        private var longPressed = false
        /** A finger resting on the card holds Tarx, or brings it back. */
        private val holdAction = Runnable {
            val live = TarxApp.get(ctx).live
            if (dragging || !live.active.value) return@Runnable
            longPressed = true; tapCount = 0
            removeCallbacks(tapAction)
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            live.setHold(!live.held); paintHold()
        }

        /** Grey while Tarx is held, its own colours otherwise. */
        private fun paintHold() {
            val held = TarxApp.get(ctx).live.held
            if (held == greyed) return
            greyed = held
            if (held) setLayerType(View.LAYER_TYPE_HARDWARE, android.graphics.Paint().apply {
                colorFilter = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(0f) })
                alpha = 140
            }) else { setLayerType(View.LAYER_TYPE_NONE, null); orb.push(1f); orb.invalidate() }
        }

        private var plainFill = Color.BLACK
        private var plainText = Color.WHITE
        private var songTitle: String? = null
        /** The playing song's cover, shown as a still circle in place of the orb. */
        private var songArt: android.graphics.Bitmap? = null
        private val thumb = ImageView(c).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; visibility = GONE
            outlineProvider = object : ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setOval(0, 0, v.width, v.height) } }
            clipToOutline = true
        }
        /** The card takes the colour of the playing song's cover; null = the normal Settings colour. */
        private var songTint: Int? = null
        private var blurred: com.tarx.app.browser.BlurArt? = null
        private var lastStyle: OverlayStyle? = null
        private var lastLook: WidgetLook? = null
        private fun setSongTint(c: Int?) {
            if (c == songTint) return
            songTint = c
            val st = lastStyle; val lk = lastLook
            if (st != null && lk != null) { applyLook(st, lk); relayout() }
        }
        private var talking = false
        private val quietAgain: Runnable = object : Runnable {
            override fun run() {
                if (lastLiveMode == ORB_SPEAKING) { postDelayed(this, 500L); return }
                talking = false; relayout()
            }
        }
        /** Someone is speaking: the song name steps aside and returns once it has been quiet. */
        fun talk() {
            removeCallbacks(quietAgain); postDelayed(quietAgain, 3000L)
            if (!talking) { talking = true; if (songTitle != null || mini) relayout() }
        }
        private val songName = TextView(c).apply { textSize = 10.5f; typeface = captionFont(c); maxLines = 2; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false }
        private val songIcon = SvgIconView(c, com.tarx.app.browser.Icons.NOTE)
        private val songRow = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL; visibility = GONE
            setPadding(dp(6), dp(2), dp(6), dp(2))
            addView(songIcon, LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(6) })
            addView(songName, LinearLayout.LayoutParams(0, -2, 1f))
        }
        private var mini = false            // a timer or stopwatch is running
        private var timerText = ""
        /** Writes the timer or the song into the shared slot. */
        private fun paintSlot() {
            songIcon.setPath(if (mini) CLOCK else com.tarx.app.browser.Icons.NOTE)
            val text = if (mini) timerText else songTitle.orEmpty()
            if (songName.text.toString() != text) songName.text = if (mini) android.text.SpannableString(text).apply {
                val cut = text.indexOf("  ").let { if (it < 0) text.length else it }
                setSpan(android.text.style.RelativeSizeSpan(0.62f), cut, text.length, 0)
            } else text
            songName.fontFeatureSettings = if (mini) "tnum" else null
            songName.textSize = if (mini) 18f else 12f
            songName.maxLines = 1
        }
        private var wornAt = 0L
        /** Follows the song that is playing. */
        private val wear: Runnable = object : Runnable {
            override fun run() {
                paintHold()
                val track = com.tarx.app.browser.NowPlaying.read(ctx)?.takeIf { it.playing }
                val now = track?.let { com.tarx.app.browser.LyricsMatch.display(it.title) }
                val changed = now != songTitle
                val art = track?.art
                if (changed) wornAt = android.os.SystemClock.elapsedRealtime()
                if (changed || (songArt == null && art != null)) { songTitle = now; songArt = art; relayout() }
                // New song, or its cover arrived late: colour the card from it. Nothing playing: back to the Settings colour.
                if (now == null) setSongTint(null)
                else if (changed || songTint == null) setSongTint(track?.art?.let { ArtColor.of(it) })
                // a new song's cover is usually a moment behind: look again soon, but only for a few seconds
                postDelayed(this, if (track != null && track.art == null && android.os.SystemClock.elapsedRealtime() - wornAt < 4_000L) 250L else 1000L)
            }
        }
        init {
            clipChildren = false; clipToPadding = false
            setPadding(shH, shTop, shH, shBot)

            addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ ->
                if (r - l == placedWidth) placedWidth = -1
                else if (r - l != or - ol && !dragging) post {
                    // One edge stays where it is and the card grows or shrinks on the other side only, so the words never make it jump about.
                    // Parked at the right edge: the right side stays put. Anywhere else: the left side stays put.
                    val dw = (r - l) - (or - ol)
                    val rightSide = homeX >= 100_000
                    val shift = if (or - ol <= 0) 0 else if (rightSide) -dw / 2 else dw / 2
                    val x = (params.x + shift).coerceIn(xRange())
                    if (x != params.x && isAttachedToWindow) { params.x = x; runCatching { wm()?.updateViewLayout(this, params) } }
                }
            }
            surface.orientation = LinearLayout.HORIZONTAL; surface.gravity = Gravity.CENTER_VERTICAL
            surface.setPadding(pad, pad, pad, pad)
            surface.background = bg
            applyShadow(surface, 10)

            tv.apply {
                text = ""
                typeface = captionFont(c)
                ellipsize = TextUtils.TruncateAt.END; maxLines = 1
                gravity = Gravity.CENTER_VERTICAL or Gravity.START; textAlignment = View.TEXT_ALIGNMENT_VIEW_START   // words stay put while more arrive
                breakStrategy = android.text.Layout.BREAK_STRATEGY_SIMPLE; hyphenationFrequency = android.text.Layout.HYPHENATION_FREQUENCY_NONE
                setLineSpacing(0f, 1.16f); letterSpacing = -0.006f; includeFontPadding = false
                setPadding(dp(6), dp(2), dp(8), dp(2))
            }
            cap.addView(tv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            cap.addView(songRow, LinearLayout.LayoutParams(dp(128), LinearLayout.LayoutParams.WRAP_CONTENT))
            want[cap] = true

            talkRow.orientation = LinearLayout.HORIZONTAL; talkRow.gravity = Gravity.CENTER_VERTICAL
            talkRow.clipChildren = false; talkRow.clipToPadding = false   // lets the orb's glow spread past its box
            surface.clipChildren = false; surface.clipToPadding = false
            talkRow.addView(orb, LinearLayout.LayoutParams(dp(40), dp(40)))
            talkRow.addView(thumb, LinearLayout.LayoutParams(dp(40), dp(40)))
            talkRow.addView(cap, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(2) })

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

            val slot = FrameLayout(c)
            slot.clipChildren = false; slot.clipToPadding = false
            slot.addView(talkRow, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL or Gravity.START))
            surface.orientation = LinearLayout.VERTICAL; surface.gravity = Gravity.START
            surface.addView(slot, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            surface.addView(tBtns, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.CENTER_HORIZONTAL })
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

        /** Back to the pill, for when a card that stood in for it closes. */
        fun openPill() { orbOnly = false; relayout() }

        fun collapseTray() { tray.animate().cancel(); tray.visibility = GONE; relayout() }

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

        override fun onAttachedToWindow() { super.onAttachedToWindow(); post(wear) }
        override fun onDetachedFromWindow() { removeCallbacks(tapAction); removeCallbacks(holdAction); removeCallbacks(wear); removeCallbacks(quietAgain); super.onDetachedFromWindow() }

        fun applyLook(style: OverlayStyle, look: WidgetLook) {
            lastStyle = style; lastLook = look
            blurred = null   // corner or opacity may have changed
            val base = songTint?.let { ColorUtils.blendARGB(it, Color.BLACK, 0.6f) } ?: Color.parseColor(com.tarx.app.data.ThemeMode.surface(ctx, style.bg))
            val baseLum = ColorUtils.calculateLuminance(base)
            val isLight = baseLum > 0.35
            isLightSurface = isLight
            orb.onLight = isLight
            orb.deepBlack = false
            val a = style.opacity.coerceIn(0, 100) * 255 / 100
            bg.shape = GradientDrawable.RECTANGLE
            // A true capsule unless the corner radius was changed in Settings.
            val corner = 0   // square corners
            bg.cornerRadius = corner.toFloat()
            val fill = Color.argb(a, Color.red(base), Color.green(base), Color.blue(base))
            bg.setColor(fill)
            surfRadius = corner; surfColor = Color.argb(a, Color.red(base), Color.green(base), Color.blue(base))
            // a hairline edge; the accent outline only when it is switched on in Settings
            bg.setStroke(if (style.outline) dp(1) else 0, liveAccent)
            lift = if (a > 24 && isLight) dp(10).toFloat() else 0f
            val orbPx = dp(style.orb.coerceIn(44, 100)) * 2 / 5
            smallOrbPx = orbPx
            val dm = ctx.resources.displayMetrics
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, (style.text * 0.76f).coerceIn(10f, 12f))
            // The timer and long song names keep the wide box.
            wideW = minOf(dp(172), dm.widthPixels - pad * 2 - shH * 2 - orbPx - dp(2))
            wideH = tv.lineHeight * 3 + dp(6)
            // Talk box: one line, as wide as the minimised song row.
            capW = dp(94)
            capH = maxOf(smallOrbPx, dp(28))
            tv.layoutParams = tv.layoutParams.apply { width = capW; height = capH }
            val capLum = ColorUtils.calculateLuminance(look.cap)
            val capColor = if (songTint != null) { if (isLight) Color.parseColor("#111827") else Color.parseColor("#F2F4F8") } else when {
                isLight && capLum > 0.65 -> Color.parseColor("#111827")
                !isLight && capLum < 0.20 -> Color.parseColor("#F2F4F8")
                else -> look.cap
            }
            val iconColor = if (isLight) Color.parseColor("#111827") else Color.WHITE
            tv.setTextColor(capColor)
            songName.setTextColor(tv.currentTextColor)
            songIcon.setColor(ColorUtils.setAlphaComponent(tv.currentTextColor, 0x99))
            tray.tint(capColor)
            refreshTray()
            tPauseIcon.setColor(iconColor)
            tIcons.forEach { it.setColor(ColorUtils.setAlphaComponent(iconColor, 0xCC)) }
            tStopIcon.setColor(ColorUtils.setAlphaComponent(iconColor, 0x80))
            relayout()
            invalidate()
        }

        fun setTimer(f: TimerFace) {
            val clean = f.label.trim()
            val state = if (f.done) "" else if (f.paused) "  Paused" else ""
            timerText = f.clock + state + if (clean.isEmpty()) "" else "  $clean"
            if (mini) paintSlot()
            tPauseIcon.setPath(if (f.paused) SVG_PLAY else SVG_PAUSE)
            tPauseWrap.contentDescription = if (f.paused) "Resume" else "Pause"
            tPauseWrap.visibility = if (f.done) GONE else VISIBLE
        }

        /** Turns the timer line on or off. */
        fun showFace(timerFace: Boolean) {
            if (mini != timerFace) { mini = timerFace; if (timerFace) tray.visibility = GONE }
            relayout()
        }

        fun timerFaceShowing() = mini

        // ---- touch: one handler for the whole card ----
        private fun begin(e: MotionEvent) {
            downX = e.rawX; downY = e.rawY; startX = params.x; startY = params.y; dragging = false; longPressed = false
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
                MotionEvent.ACTION_DOWN -> {
                    begin(e)
                    // only touches no child has taken get here, so the timer buttons never start a hold
                    removeCallbacks(holdAction)
                    postDelayed(holdAction, android.view.ViewConfiguration.getLongPressTimeout().toLong())
                    return true
                }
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
            removeCallbacks(holdAction)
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
            val left = (ctx.resources.displayMetrics.widthPixels - width) / 2 + startX
            pivotX = (downX - left).coerceIn(0f, width.coerceAtLeast(1).toFloat())
            pivotY = (downY - startY).coerceIn(0f, height.coerceAtLeast(1).toFloat())
            val sc = if (on) (dp(48).toFloat() / maxOf(width, height).coerceAtLeast(dp(48))).coerceIn(0.24f, 0.55f) else 1f
            val al = if (on) 0.88f else 1f
            animate().cancel()
            val d = dur(420L)
            if (d > 0L) animate().scaleX(sc).scaleY(sc).alpha(al).setDuration(0L).setInterpolator(EASE_OUT).start()
            else { scaleX = sc; scaleY = sc; alpha = al }
        }

        private fun endTouch(action: Int) {
            removeCallbacks(holdAction)
            val wasDragging = dragging; val close = wasDragging && targetHot && action == MotionEvent.ACTION_UP
            if (wasDragging && !close) {
                // Near an edge it sticks there; a far-off value stays flush even when the pill changes width.
                val r = xRange()
                homeX = when { params.x - r.first < dp(40) -> -100_000; r.last - params.x < dp(40) -> 100_000; else -> params.x }
                params.x = homeX.coerceIn(r)
                runCatching { wm()?.updateViewLayout(this, params) }
                ctx.getSharedPreferences("pill_pos", Context.MODE_PRIVATE).edit().putInt("x", homeX).putInt("y", params.y).apply()
            }
            dragging = false; targetHot = false
            removeDragTarget()
            if (close) { onEnd(); return }
            if (scaleX != 1f || scaleY != 1f || alpha != 1f) shrinkToTarget(false)
            if (wasDragging || longPressed || action != MotionEvent.ACTION_UP) return
            removeCallbacks(tapAction)
            val live = TarxApp.get(ctx).live
            if (live.held) { tapCount = 0; live.setHold(false); paintHold(); return }   // one tap: Tarx is back
            val now = SystemClock.uptimeMillis()
            tapCount = if (now - lastTapMs <= TAP_WINDOW_MS) tapCount + 1 else 1
            lastTapMs = now
            when {
                tapCount >= TAPS_FOR_BLACKOUT -> { tapCount = 0; BlackoutOverlay.enterBlackoutFromMain() }
                else -> {
                    tappedOrb = onOrb()
                    // With a song, a tap away from the cover opens the music card at once, with no double-tap wait.
                    if (tapCount == 1 && !tappedOrb && !timerFaceShowing() && com.tarx.app.browser.NowPlaying.read(ctx) != null) singleTap(false)
                    else postDelayed(tapAction, DOUBLE_TAP_MS)
                }
            }
        }

        private fun onOrb(): Boolean {
            val v: View = if (thumb.visibility == VISIBLE) thumb else orb   // a playing song's cover stands in for the orb
            val l = IntArray(2); v.getLocationOnScreen(l)   // same coordinates as the raw touch
            val slack = (v.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.leftMargin ?: 0   // the whole slot counts, not just the smaller orb
            return downX >= l[0] - slack && downX <= l[0] + v.width + slack && downY >= l[1] - slack && downY <= l[1] + v.height + slack
        }

        private fun singleTap(onOrb: Boolean) {
            // the cover or orb switches to orb-only and back; with a song, a tap elsewhere opens the music card
            if (!onOrb && !timerFaceShowing() && com.tarx.app.browser.NowPlaying.read(ctx) != null) {
                com.tarx.app.browser.FloatingBrowser.music(ctx)
                return
            }
            if (timerFaceShowing() && !onOrb) {
                tBtns.visibility = if (tBtns.visibility == VISIBLE) GONE else VISIBLE
            } else if (onOrb) {
                toggleOrbOnly()
            }
        }
    }

    // ---- type a command (its own focusable window, so the keyboard can open) ----
    internal var typeBox: View? = null

    internal fun closeTypeBox() { typeBox?.let { runCatching { wm()?.removeView(it) } }; typeBox = null }

    private fun setTargetHot(on: Boolean) {
        val t = dragBtn ?: return
        (t.background as? GradientDrawable)?.setColor(if (on) Color.parseColor("#FEE2E2") else Color.WHITE)
        t.setTextColor(if (on) Color.parseColor("#DC2626") else Color.parseColor("#111827"))
        val d = dur(360L)
        val sc = if (on) 1.09f else 1f
        t.animate().cancel()
        if (d > 0L) t.animate().scaleX(sc).scaleY(sc).setDuration(0L).setInterpolator(EASE_OUT).start() else { t.scaleX = sc; t.scaleY = sc }
    }
    private fun removeDragTarget() { val prev = dragTarget; dragTarget = null; dragBtn = null; fadeRemove(prev, 320L) }

    @Volatile internal var forceOrbOverTimer = false

    /** Explicitly switch between orb overlay and timer overlay while a timer is active. */
    fun setOverlayFace(showOrb: Boolean) = main.post {
        forceOrbOverTimer = showOrb
        syncSlot()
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

    internal var floating: View? = null

    /** Corner radius (px) and fill colour of the orb pill, or null when there is no card. */
    fun cardLook(): Pair<Int, Int>? = card?.let { it.surfRadius to it.surfColor }

    internal fun syncSlot() {
        card?.showFace(timerModeOn && !forceOrbOverTimer)
    }

    /** Re-apply Settings (overlay look, widget colours, accent) to a card that is already on screen. */
    fun applyPrefs(p: Prefs) = main.post {
        if (p.accent != lastAccentHex) refreshAccent(p.accent)
        card?.applyLook(OverlayStyle.from(p), WidgetLook.from(p.widgets))
        FileManagerOverlay.retheme(ctx)
    }

    internal fun removeLiveNow() {
        glowAnim?.cancel(); glowAnim = null; glowColor = 0; hideEdgeGlow(); removeDragTarget(); closeTypeBox()
        main.removeCallbacks(idleToTimer)
        card?.let { v -> v.animate().cancel(); runCatching { wm()?.removeView(v) } }
        card = null
    }

    internal fun hideLiveView() = main.post {
        val v = card ?: return@post
        val d = dur(460L)
        if (d == 0L) { removeLiveNow(); return@post }
        v.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f).translationY(dp(6).toFloat()).setDuration(0L).setInterpolator(EASE_OUT)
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
        bubble?.let { runCatching { wm()?.removeView(it) } }; floatBtn?.let { runCatching { wm()?.removeView(it) } }
        bubble = null; bubbleText = null; floatBtn = null
    }

    // ------------------------------------------------------------------ live text / modes

    /** Audio level 0..1 from the microphone or Tarx's voice, any thread. */
    fun pushLiveLevel(l: Float) { com.tarx.app.assistant.OrbAudio.voice(l); card?.orb?.push(l); BlackoutOverlay.level(l) }

    // ------------------------------------------------------------------ glow disabled for static minimalist theme

    private var glowAnim: ValueAnimator? = null
    private var glowColor = 0

    internal var edgeGlow: View? = null
    internal var edgeGlowAnim: ObjectAnimator? = null

    // ------------------------------------------------------------------ gestures / screenshots

    internal val passCount = java.util.concurrent.atomic.AtomicInteger(0)
    internal val hideCount = java.util.concurrent.atomic.AtomicInteger(0)
    internal val savedVis = HashMap<View, Int>()
    private val passFailsafe = Runnable { passCount.set(0); applyPassThrough(false) }

    /** False when the main thread had not run [block] within [waitMs]. */
    internal fun runOnMainSync(waitMs: Long = 80, block: () -> Unit): Boolean {
        if (Looper.myLooper() == Looper.getMainLooper()) { runCatching(block); return true }
        val latch = java.util.concurrent.CountDownLatch(1)
        main.post { try { runCatching(block) } finally { latch.countDown() } }
        return runCatching { latch.await(waitMs, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrDefault(false)
    }

    /**
     * Makes Tarx's overlays non-touchable while an accessibility gesture runs so taps/drags land underneath.
     * A failsafe releases it after 15 s, so an unbalanced caller can never leave the card untouchable.
     */
    fun setGesturePassThrough(pass: Boolean): Boolean {
        val active = if (pass) passCount.incrementAndGet() > 0 else passCount.updateAndGet { maxOf(0, it - 1) } > 0
        var changed = false
        // A tap sent before the overlay has let go lands on Tarx itself, so wait longer for a busy main thread.
        val ran = runOnMainSync(600) {
            main.removeCallbacks(passFailsafe)
            if (active) main.postDelayed(passFailsafe, 15_000L)
            if (active && card?.timerFaceShowing() == false) card?.collapseTray()
            changed = applyPassThrough(active)
        }
        return changed || !ran
    }

    /** Temporarily hides Tarx's own overlays during takeScreenshot() so the vision model sees an unobstructed app screen. */
    fun setHiddenForCapture(hide: Boolean) {
        val tH = System.nanoTime()
        if (hide) TapBolt.clear()
        setHiddenForCaptureRaw(hide)
        com.tarx.app.assistant.Perf.logUs(if (hide) "overlay.hide" else "overlay.show", (System.nanoTime() - tH) / 1000)
    }

}

/** The live status line as a flow, so the page can show progress while Tarx works or loads (see MainActivity). */
object LiveStatus {
    val text = kotlinx.coroutines.flow.MutableStateFlow("")
    val mode = kotlinx.coroutines.flow.MutableStateFlow(0)
    /** "prev", "toggle" or "next": a media command just ran, so the music card should flash. */
    val musicFlash = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 4)
}