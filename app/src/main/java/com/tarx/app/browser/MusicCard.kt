package com.tarx.app.browser

import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.tarx.app.TarxApp

/** Compact floating music card. Opens right at the overlay's position; tap outside or empty space to minimise back to the pill. */
object MusicCard {
    private const val EXPAND = "M4 9V4H9 M15 4H20V9 M20 15V20H15 M9 20H4V15"
    private const val IDLE_MS = 25_000L
    private val hostMain = Handler(Looper.getMainLooper())
    private var wm: WindowManager? = null
    private var win: View? = null
    private var hostCtx: Context? = null
    private var closedAt = 0L
    private val autoDismiss = Runnable { hide() }

    /** Opens or toggles the floating music card right over Tarx's overlay pill. Zero browser / zero WebView. */
    fun show(ctx: Context) {
        if (win != null) { hide(); return }
        if (SystemClock.uptimeMillis() - closedAt < 600L) return
        if (NowPlaying.read(ctx) == null) return
        val anchor: Rect? = TarxApp.get(ctx).overlay.surfaceBounds()
        val (c, type) = TarxApp.get(ctx).overlay.floatingHost() ?: return
        runCatching {
            val k = Kit(c)
            val manager = c.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val dm = c.resources.displayMetrics
            val pad = k.dp(8)
            val scale = (TarxApp.get(c).latestPrefs.overlayOrb.coerceIn(40, 100) / 48f).coerceIn(0.88f, 1.45f)
            val width = minOf(k.dp((176f * scale).toInt()), dm.widthPixels - k.dp(16))
            val screen = if (android.os.Build.VERSION.SDK_INT >= 30) manager.maximumWindowMetrics.bounds.height() else dm.heightPixels
            val barId = c.resources.getIdentifier("status_bar_height", "dimen", "android")
            val bar = if (barId != 0) c.resources.getDimensionPixelSize(barId) else k.dp(32)
            val slot = FrameLayout(c).apply {
                clipChildren = false; clipToPadding = false
                addView(view(k) { hide() }, FrameLayout.LayoutParams(-1, -2))
            }
            var lp: WindowManager.LayoutParams? = null
            val slop = android.view.ViewConfiguration.get(c).scaledTouchSlop * 2.2
            val frame = object : FrameLayout(c) {
                private var dragging = false; private var fromHead = false
                private var downX = 0f; private var downY = 0f; private var startX = 0; private var startY = 0
                override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
                    val p = lp ?: return false
                    if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                        dragging = false; fromHead = e.y <= pad + k.dp(52)
                        downX = e.rawX; downY = e.rawY; startX = p.x; startY = p.y
                    }
                    if (e.actionMasked == MotionEvent.ACTION_MOVE && fromHead &&
                        Math.hypot((e.rawX - downX).toDouble(), (e.rawY - downY).toDouble()) > slop) dragging = true
                    return dragging
                }
                override fun onTouchEvent(e: MotionEvent): Boolean {
                    val p = lp ?: return super.onTouchEvent(e)
                    if (e.actionMasked == MotionEvent.ACTION_MOVE && dragging) {
                        val up = if (p.gravity and Gravity.VERTICAL_GRAVITY_MASK == Gravity.BOTTOM) -1 else 1
                        p.x = (startX + e.rawX - downX).toInt().coerceIn(-pad, maxOf(0, dm.widthPixels - p.width + pad))
                        p.y = (startY + up * (e.rawY - downY)).toInt().coerceIn(if (up > 0) bar - pad else 0, maxOf(0, screen - k.dp(84)))
                        runCatching { manager.updateViewLayout(this, p) }
                    }
                    return true
                }
                private fun inside(e: MotionEvent) = e.x >= slot.left && e.x <= slot.right && e.y >= slot.top && e.y <= slot.bottom
                override fun dispatchTouchEvent(e: MotionEvent): Boolean {
                    when (e.actionMasked) {
                        MotionEvent.ACTION_OUTSIDE -> { hide(); return true }
                        MotionEvent.ACTION_DOWN -> if (!inside(e)) { hide(); return true } else hostMain.removeCallbacks(autoDismiss)
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { hostMain.removeCallbacks(autoDismiss); hostMain.postDelayed(autoDismiss, IDLE_MS) }
                    }
                    return super.dispatchTouchEvent(e)
                }
            }.apply {
                setPadding(pad, pad, pad, pad); clipChildren = false; clipToPadding = false
                addView(slot, FrameLayout.LayoutParams(-1, -2))
            }
            @Suppress("DEPRECATION")
            val p = WindowManager.LayoutParams(
                width + pad * 2, -2, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
                PixelFormat.TRANSLUCENT
            ).apply {
                if (android.os.Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                if (anchor != null) {
                    val margin = k.dp(6); val estCardH = k.dp((92f * scale).toInt())
                    val desiredLeft = if (anchor.left + width <= dm.widthPixels - margin) anchor.left else anchor.right - width
                    val clampedLeft = desiredLeft.coerceIn(margin, maxOf(margin, dm.widthPixels - width - margin))
                    if (anchor.top + estCardH <= screen - k.dp(12)) {
                        gravity = Gravity.TOP or Gravity.START
                        y = (anchor.top - pad).coerceIn(bar - pad, maxOf(bar - pad, screen - estCardH - pad))
                    } else {
                        gravity = Gravity.BOTTOM or Gravity.START
                        y = (screen - anchor.bottom - pad).coerceIn(k.dp(6) - pad, maxOf(k.dp(6), screen - estCardH - pad))
                    }
                    x = clampedLeft - pad
                } else {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = bar + k.dp(48)
                }
            }
            lp = p
            manager.addView(frame, p)
            wm = manager; win = frame; hostCtx = c.applicationContext
            frame.postDelayed({ if (win === frame) TarxApp.get(c).overlay.standAside(true) }, 32L)
            hostMain.removeCallbacks(autoDismiss); hostMain.postDelayed(autoDismiss, IDLE_MS)
        }
    }

    fun hide() {
        hostMain.removeCallbacks(autoDismiss)
        val v = win ?: return
        win = null; closedAt = SystemClock.uptimeMillis()
        runCatching { wm?.removeView(v) }
        wm = null
        hostCtx?.let { runCatching { TarxApp.get(it).overlay.standAside(false) } }
        hostCtx = null
    }

    internal fun view(k: Kit, close: () -> Unit): View {
        val c = k.c
        val main = Handler(Looper.getMainLooper())
        var track = NowPlaying.read(c)
        val scale = (com.tarx.app.TarxApp.get(c).latestPrefs.overlayOrb.coerceIn(40, 100) / 48f).coerceIn(0.88f, 1.45f)
        fun sd(v: Float) = k.dp((v * scale).toInt().coerceAtLeast(1))

        val padH = sd(9f); val padT = sd(8f); val padB = sd(6f)
        val root = k.column().apply { background = k.panel(); setPadding(padH, padT, padH, padB); isClickable = true }
        val art = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = k.round(k.soft, 8); clipToOutline = true }
        // the corner shape is set here, not taken from the background, so a new picture never shows square first
        art.outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(v: View, o: android.graphics.Outline) {
                o.setRoundRect(0, 0, v.width, v.height, k.dp(com.tarx.app.executor.cornerFor(c, 8)).toFloat())
            }
        }
        val note = k.icon(Icons.NOTE, k.mute)
        val coverSize = sd(32f)
        val cover = FrameLayout(c).apply {
            addView(note, FrameLayout.LayoutParams(sd(14f), sd(14f), Gravity.CENTER))
            addView(art, -1, -1)
        }
        val name = k.text("", 11.5f * scale.coerceAtMost(1.25f), k.ink, true, 1)
        val by = k.text("", 9.5f * scale.coerceAtMost(1.25f), k.mute, lines = 1)

        var repeatIcon: com.tarx.app.executor.SvgIconView? = null
        fun paintRepeat() {
            val icon = repeatIcon ?: return
            icon.setPath(if (Repeat.mode == Repeat.ONCE) Repeat.ONCE_ICON else Repeat.LOOP_ICON)
            icon.setColor(if (Repeat.mode != Repeat.OFF) k.accent else androidx.core.graphics.ColorUtils.setAlphaComponent(name.currentTextColor, 130))
        }
        val icSm = (12f * scale.coerceAtMost(1.25f)).toInt()
        val icMd = (13f * scale.coerceAtMost(1.25f)).toInt()
        val icPlay = (15f * scale.coerceAtMost(1.25f)).toInt()
        val repeat = k.button(Repeat.LOOP_ICON, "Repeat: off, loop, once", k.ink, icMd) { Repeat.next(c); paintRepeat() }
        repeatIcon = repeat.getChildAt(0) as com.tarx.app.executor.SvgIconView
        val shut = k.button(Icons.CLOSE, "Close", size = icSm) { close() }
        val expand = k.button(EXPAND, "Full screen", k.ink, icSm) { LyricsPanel.show(c, true) }   // the card stays underneath
        val head = k.row().apply {
            addView(cover, LinearLayout.LayoutParams(coverSize, coverSize))
            addView(k.column().apply { k.put(this, name); k.put(this, by, 2) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = sd(8f) })
            addView(shut, LinearLayout.LayoutParams(sd(22f), sd(24f)))
        }
        root.addView(head, -1, -2)
        root.setOnClickListener { close() }   // tapping any empty part of the card minimises it back to the pill

        var share = 0f
        var track1 = k.soft
        var track2 = k.accent
        val bar = object : View(c) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = k.dp(2).coerceAtLeast(2).toFloat(); strokeCap = Paint.Cap.ROUND }
            override fun onDraw(g: Canvas) {
                val y = height / 2f
                val from = paint.strokeWidth / 2
                val to = width - from
                paint.color = track1; g.drawLine(from, y, to, y, paint)
                paint.color = track2; if (share > 0f) g.drawLine(from, y, from + (to - from) * share, y, paint)
            }
        }
        var play: com.tarx.app.executor.SvgIconView? = null
        val playButton = k.button(Icons.PLAY, "Play or pause", k.ink, icPlay, true) { track?.let { NowPlaying.toggle(it) } }
        play = playButton.getChildAt(0) as com.tarx.app.executor.SvgIconView
        val btnH = sd(26f)
        fun btnLp() = LinearLayout.LayoutParams(0, btnH, 1f)
        val controls = k.row().apply {
            gravity = Gravity.CENTER
            addView(repeat, btnLp())
            addView(k.button(Icons.PREV, "Previous", k.ink, icMd, true) { track?.let { NowPlaying.previous(it) } }, btnLp())
            addView(playButton, btnLp())
            addView(k.button(Icons.NEXT, "Next", k.ink, icMd, true) { track?.let { NowPlaying.next(it) } }, btnLp())
            addView(expand, btnLp())
        }
        val player = k.column().apply { k.put(this, bar, 0, sd(7f)); k.put(this, controls, 2) }
        root.addView(player, LinearLayout.LayoutParams(-1, -2).apply { topMargin = sd(5f) })

        // ---- the blurred cover behind the card, with buttons in its colour ----
        var wornKey = ""   // other apps give a new Bitmap object on every read, so the song's name decides, not the object
        fun icons(v: View, color: Int) {
            if (v is com.tarx.app.executor.SvgIconView) v.setColor(color)
            else if (v is android.view.ViewGroup) for (i in 0 until v.childCount) icons(v.getChildAt(i), color)
        }
        fun dress(art: android.graphics.Bitmap?, song: String) {
            val sig = song + if (art != null) "+" else "-"
            if (sig == wornKey) return
            wornKey = sig
            val back = art?.let { BlurArt(it, k.dp(com.tarx.app.executor.cornerFor(c, 16)).toFloat()) }
            root.background = back ?: k.panel()
            root.clipToOutline = back != null
            val ink = if (back != null) android.graphics.Color.WHITE else k.ink
            val faint = if (back != null) android.graphics.Color.parseColor("#B3FFFFFF") else k.mute
            val button = ink                  // pure white over the cover, so it reads on any colour
            name.setTextColor(ink); by.setTextColor(faint)
            icons(controls, button); icons(shut, if (back != null) button else k.mute)
            track1 = if (back != null) android.graphics.Color.parseColor("#73FFFFFF") else k.soft
            track2 = if (back != null) button else k.accent
        }

        fun paint() {
            val t = track ?: return
            name.text = LyricsMatch.display(t.title)
            by.text = t.artist.removeSuffix(" - Topic")
            art.setImageBitmap(t.art)
            art.invalidateOutline()
            dress(t.art, t.title + "\n" + t.artist)
            paintRepeat()
            share = if (t.length > 0L) (t.position.toFloat() / t.length).coerceIn(0f, 1f) else 0f
            bar.invalidate()
            play?.setPath(if (t.playing) Icons.PAUSE else Icons.PLAY)
        }

        var missing = 0
        var seenSong = ""
        var seenAt = 0L
        val tick = object : Runnable {
            override fun run() {
                val now = NowPlaying.read(c)
                if (now == null) { if (++missing > 8) { close(); return } } else {
                    missing = 0
                    track = now
                    val key = now.title + "\n" + now.artist
                    if (key != seenSong) { seenSong = key; seenAt = android.os.SystemClock.elapsedRealtime() }
                    paint()
                }
                // a new song's cover is usually a moment behind: look again soon, but only for a few seconds
                val waiting = now != null && now.art == null && android.os.SystemClock.elapsedRealtime() - seenAt < 4_000L
                main.postDelayed(this, if (waiting) 150L else 500L)
            }
        }
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { main.post(tick) }
            override fun onViewDetachedFromWindow(v: View) { main.removeCallbacks(tick) }
        })
        paint()
        return root
    }
}
