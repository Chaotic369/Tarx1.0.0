package com.tarx.app.browser

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import com.tarx.app.TarxApp
import com.tarx.app.executor.ArtColor
import com.tarx.app.executor.SvgIconView
import com.tarx.app.executor.captionBold
import com.tarx.app.executor.uiFont

/**
 * The half-screen lyrics card: cover, title and artist, scrolling words, play bar and buttons.
 * Closes on a tap outside it (not while the keyboard is open), or when nothing has been playing for a while.
 * With [show]'s full flag it covers the whole screen and has its own close button.
 */
internal object LyricsPanel {
    private var view: View? = null
    private var wm: WindowManager? = null
    private val PLAIN = Color.parseColor("#2B2F3A")

    fun show(context: Context, full: Boolean = true, startHindi: Boolean = false): Boolean {
        val (c, type) = TarxApp.get(context).overlay.floatingHost() ?: return false
        var track = NowPlaying.read(c) ?: return false
        hide()
        val k = Kit(c)
        val manager = c.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val main = Handler(Looper.getMainLooper())
        fun dp(v: Int) = k.dp(v)
        val white = Color.WHITE
        val faint = Color.parseColor("#B3FFFFFF")

        var song = ""                       // title and artist on screen
        var request = 0                     // answers for an older song are dropped
        var english = ""
        var hindi: String? = null
        var canHindi = false
        var showHindi = false
        var converting = false
        var wantHindi = startHindi          // the language picked on the small card
        var lastArt: Bitmap? = null

        // ---------- background ----------
        val backdrop = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0.6f }
        val scrim = View(c)
        var tint = PLAIN

        // ---------- header ----------
        fun rounded(v: View, radius: Int) {
            v.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, dp(radius).toFloat()) }
            }
            v.clipToOutline = true
        }
        val art = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val note = k.icon(Icons.NOTE, faint)
        val cover = FrameLayout(c).apply {
            setBackgroundColor(Color.parseColor("#26FFFFFF"))
            addView(note, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            addView(art, -1, -1)
        }
        rounded(cover, 12)
        rounded(art, 12)
        val name = k.text("", 16f, white, false, 1).apply { typeface = uiFont(c, true) }
        val by = k.text("", 13f, faint, false, 1).apply { typeface = uiFont(c, false) }
        val pill = TextView(c).apply {
            textSize = 10.5f; typeface = uiFont(c, true); includeFontPadding = false
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = k.round(Color.TRANSPARENT, 20).apply { cornerRadius = dp(20).toFloat(); setStroke(0, Color.parseColor("#55FFFFFF")) }
        }
        val toggle = FrameLayout(c).apply {
            contentDescription = "Change lyrics language"
            setPadding(dp(8), dp(4), 0, dp(10))   // a bigger touch area than the pill
            addView(pill)
            visibility = View.GONE
        }
        val head = k.row().apply {
            addView(cover, LinearLayout.LayoutParams(dp(52), dp(52)))
            addView(k.column().apply { k.put(this, name); k.put(this, by, 5) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        }

        if (full) head.addView(k.button(Icons.CLOSE, "Exit full screen", white, 15) { hide() },
            LinearLayout.LayoutParams(dp(36), dp(36)).apply { gravity = Gravity.TOP; marginStart = dp(6) })

        // ---------- words ----------
        val latinFace = if (Build.VERSION.SDK_INT >= 28) Typeface.create(captionBold(c), 800, false) else captionBold(c)
        val devaFace = if (Build.VERSION.SDK_INT >= 28) Typeface.create(Typeface.SANS_SERIF, 800, false) else Typeface.create("sans-serif", Typeface.BOLD)
        val words = TextView(c).apply {
            textSize = if (full) 22f else 17f; setTextColor(white); typeface = latinFace; includeFontPadding = false
            val size = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, if (full) 22f else 17f, c.resources.displayMetrics)
            androidx.core.widget.TextViewCompat.setLineHeight(this, (size * 1.5f).toInt())
            setPadding(0, dp(4), 0, dp(12))
        }
        val scroll = ScrollView(c).apply {
            overScrollMode = android.view.View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false; isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(dp(20))
            addView(words)
        }

        fun paintPill() {
            toggle.visibility = if (canHindi) View.VISIBLE else View.GONE
            val label = SpannableString(if (converting) "\u2026  |  EN" else "\u0939\u093F\u0902  |  EN")
            val bar = label.indexOf('|')
            val off = if (showHindi) bar to label.length else 0 to bar
            label.setSpan(ForegroundColorSpan(Color.parseColor("#73FFFFFF")), off.first, off.second, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            label.setSpan(ForegroundColorSpan(Color.parseColor("#55FFFFFF")), bar, bar + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            pill.setTextColor(white); pill.text = label
        }

        /** Swaps the text, staying at the same lyric line (the two scripts wrap differently). */
        fun swap(toHindi: Boolean) {
            val layout = words.layout
            val line = if (layout == null) 0 else {
                val at = layout.getLineStart(layout.getLineForVertical(scroll.scrollY))
                words.text.substring(0, at).count { it == '\n' }
            }
            val atTop = scroll.scrollY == 0
            showHindi = toHindi
            words.typeface = if (toHindi) devaFace else latinFace
            words.text = if (toHindi) hindi else english
            paintPill()
            words.post {
                val l = words.layout ?: return@post
                var offset = 0
                repeat(line) { offset = words.text.indexOf('\n', offset).let { n -> if (n < 0) offset else n + 1 } }
                scroll.scrollTo(0, if (atTop) 0 else l.getLineTop(l.getLineForOffset(offset)))
            }
        }

        toggle.setOnClickListener {
            if (showHindi) swap(false)
            else if (hindi != null) swap(true)
            else if (!converting) {
                converting = true; paintPill()
                val mine = request
                val source = english
                Thread {
                    val done = Lyrics.toHindi(source)
                    main.post {
                        if (mine != request) return@post
                        converting = false
                        if (done == null) { paintPill(); Toast.makeText(c, "Could not load Hindi.", Toast.LENGTH_SHORT).show() }
                        else { hindi = done; swap(true) }
                    }
                }.start()
            }
        }

        fun load(t: NowPlaying.Track) {
            val mine = ++request
            english = ""; hindi = null; canHindi = false; showHindi = false; converting = false
            words.setOnClickListener(null); words.isClickable = false
            words.typeface = latinFace
            words.text = "Finding lyrics\u2026"
            scroll.scrollTo(0, 0)
            paintPill()
            val video = if (t.controller == null) PlayerService.videoId.takeUnless { it.startsWith("sv:") }.orEmpty() else ""
            Thread {
                val found = runCatching { Lyrics.find(t.title, t.artist, t.length / 1000L, video) }
                main.post {
                    if (mine != request) return@post
                    val result = found.getOrNull()
                    if (result != null) {
                        english = result.latin; hindi = result.hindi; canHindi = result.isHindi
                        words.text = english
                    } else if (found.isFailure) words.text = "Could not reach the lyrics services."
                    else {
                        words.text = "No lyrics found"
                        words.setOnClickListener {
                            val q = "${LyricsMatch.display(t.title)} ${t.artist.removeSuffix(" - Topic")} lyrics"
                            hide()
                            runCatching { c.applicationContext.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com/search?q=" + android.net.Uri.encode(q))).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }
                    }
                    paintPill()
                    if (wantHindi && canHindi) { wantHindi = false; toggle.performClick() }
                }
            }.start()
        }

        // ---------- play bar and buttons ----------
        var share = 0f
        val fill = white
        val bar = object : View(c) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = k.dp(3).toFloat(); strokeCap = Paint.Cap.ROUND }
            private val knob = dp(7).toFloat()      // thumb radius; the line stops this far from each end
            private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = k.accent }
            override fun onDraw(g: Canvas) {
                val y = height / 2f
                val from = knob
                val to = width - from
                paint.color = Color.parseColor("#40FFFFFF"); g.drawLine(from, y, to, y, paint)
                paint.color = fill; if (share > 0f) g.drawLine(from, y, from + (to - from) * share, y, paint)
                g.drawCircle(from + (to - from) * share, y, knob, dot)
            }
            private var dragging = false
            override fun onTouchEvent(e: MotionEvent): Boolean {
                if (track.length <= 0L || width <= 0) return false
                val at = ((e.x - knob) / (width - 2 * knob)).coerceIn(0f, 1f)
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { dragging = true; parent.requestDisallowInterceptTouchEvent(true) }
                    MotionEvent.ACTION_UP -> {
                        dragging = false
                        val ms = (track.length * at).toLong()
                        val other = track.controller
                        if (other != null) other.transportControls.seekTo(ms) else TarxPlayer.seek(ms)
                    }
                    MotionEvent.ACTION_CANCEL -> dragging = false
                }
                share = at; invalidate()
                return true
            }
            fun follow(value: Float) { if (!dragging) { share = value; invalidate() } }
        }
        // the same icons and sizes as the small music card
        val playButton = k.button(Icons.PLAY, "Play or pause", white, 18, true) { NowPlaying.toggle(track) }
        val play = playButton.getChildAt(0) as SvgIconView
        val repeatButton = k.button(Repeat.LOOP_ICON, "Repeat: off, loop, once", white, 18) {}
        fun paintRepeat() {
            val icon = repeatButton.getChildAt(0) as SvgIconView
            icon.setPath(if (Repeat.mode == Repeat.ONCE) Repeat.ONCE_ICON else Repeat.LOOP_ICON)
            icon.setColor(if (Repeat.mode != Repeat.OFF) k.accent else Color.parseColor("#80FFFFFF"))
        }
        repeatButton.setOnClickListener { Repeat.next(c); paintRepeat() }
        paintRepeat()
        val controls = k.row().apply {
            gravity = Gravity.CENTER
            addView(repeatButton, LinearLayout.LayoutParams(dp(48), dp(32)))
            addView(k.button(Icons.PREV, "Previous", white, 14, true) { NowPlaying.previous(track) }, LinearLayout.LayoutParams(dp(48), dp(32)))
            addView(playButton, LinearLayout.LayoutParams(dp(48), dp(32)))
            addView(k.button(Icons.NEXT, "Next", white, 14, true) { NowPlaying.next(track) }, LinearLayout.LayoutParams(dp(48), dp(32)))
            addView(View(c), LinearLayout.LayoutParams(dp(48), dp(32)))
        }

        // ---------- the card ----------
        val content = k.column().apply {
            setPadding(dp(18), dp(18), dp(18), dp(10))
            addView(head, -1, -2)
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(12) })
            addView(bar, LinearLayout.LayoutParams(-1, dp(18)).apply { topMargin = dp(6) })
            addView(controls, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        }

        fun keyboardTop(): Int = runCatching {
            val kb = (c as? AccessibilityService)?.windows?.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            val r = Rect(); kb?.getBoundsInScreen(r)
            if (kb != null && r.height() > 50 && r.top > 0) r.top else Int.MAX_VALUE
        }.getOrDefault(Int.MAX_VALUE)

        val box = object : FrameLayout(c) {
            override fun dispatchTouchEvent(e: MotionEvent): Boolean {
                if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                    if (!full && keyboardTop() == Int.MAX_VALUE) LyricsPanel.hide()
                    return true
                }
                return super.dispatchTouchEvent(e)
            }
        }
        box.addView(backdrop, -1, -1)
        box.addView(scrim, -1, -1)
        box.addView(content, -1, -1)
        box.isClickable = true
        if (!full) rounded(box, 28)
        else {
            // keep the header and buttons clear of the status and navigation bars
            var above = dp(36)
            var below = dp(28)
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = manager.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
                    android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                above = bars.top; below = bars.bottom
            }
            content.setPadding(dp(20), above + dp(14), dp(20), below + dp(10))
        }

        fun dress(cover: Bitmap?) {
            lastArt = cover
            art.setImageBitmap(cover)
            art.invalidateOutline()
            note.visibility = if (cover == null) View.VISIBLE else View.GONE
            tint = readable(cover?.let { ArtColor.of(it) } ?: PLAIN)
            box.setBackgroundColor(tint)
            backdrop.setImageBitmap(cover?.let { runCatching { blur(it) }.getOrNull() })
            scrim.setBackgroundColor(ColorUtils.setAlphaComponent(ColorUtils.blendARGB(tint, Color.BLACK, 0.6f), 140))
        }

        fun screenHeight(): Int = if (Build.VERSION.SDK_INT >= 30) manager.currentWindowMetrics.bounds.height()
            else android.graphics.Point().also { @Suppress("DEPRECATION") manager.defaultDisplay.getRealSize(it) }.y

        val p = WindowManager.LayoutParams(c.resources.displayMetrics.widthPixels - dp(24), 0, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                if (full && Build.VERSION.SDK_INT >= 28) layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                if (full && Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0
            }

        /** Half the screen (or all of it), moving up when the keyboard opens. True if it changed. */
        fun place(): Boolean {
            val screen = screenHeight()
            val top = if (full) 0 else dp(36)
            val bottom = minOf(if (full) screen else (screen * 0.88f).toInt(), keyboardTop().let { if (it == Int.MAX_VALUE) it else it - dp(8) })
            val height = if (full) bottom else minOf(screen / 2, bottom - top)
            val width = if (full) WindowManager.LayoutParams.MATCH_PARENT else c.resources.displayMetrics.widthPixels - dp(24)
            if (p.height == height && p.y == bottom - height && p.width == width) return false
            p.width = width; p.height = height; p.y = bottom - height
            return true
        }

        var missing = 0
        val tick = object : Runnable {
            override fun run() {
                val now = NowPlaying.read(c)
                if (now == null) { if (++missing > 8) { hide(); return } } else {
                    missing = 0
                    track = now
                    val id = now.title + "\n" + now.artist
                    val fresh = id != song
                    if (fresh) {
                        song = id
                        name.text = LyricsMatch.display(now.title)
                        by.text = now.artist.removeSuffix(" - Topic")
                        load(now)
                    }
                    val cover = now.art
                    // a new song, or its cover arrived late
                    if (fresh || (cover != null && lastArt?.let { !cover.sameAs(it) } != false)) dress(cover)
                    bar.follow(if (now.length > 0L) (now.position.toFloat() / now.length).coerceIn(0f, 1f) else 0f)
                    play.setPath(if (now.playing) Icons.PAUSE else Icons.PLAY)
                    paintRepeat()
                }
                if (place() && box.isAttachedToWindow) runCatching { manager.updateViewLayout(box, p) }
                main.postDelayed(this, 500L)
            }
        }
        box.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { main.post(tick) }
            override fun onViewDetachedFromWindow(v: View) { main.removeCallbacks(tick); request++ }
        })
        place()
        return runCatching { manager.addView(box, p); view = box; wm = manager }.isSuccess
    }

    fun hide() {
        val v = view ?: return
        view = null
        runCatching { wm?.removeView(v) }
    }

    /** Darkens a colour until white text on it is easy to read. */
    private fun readable(color: Int): Int {
        var c = color or (0xFF shl 24)
        while (ColorUtils.calculateContrast(Color.WHITE, c) < 5.0) c = ColorUtils.blendARGB(c, Color.BLACK, 0.1f)
        return c
    }

    /** A heavy blur that works on every Android version: shrink to a few pixels, average, and let the view stretch it. */
    internal fun blur(src: Bitmap): Bitmap {
        val flat = if (Build.VERSION.SDK_INT >= 26 && src.config == Bitmap.Config.HARDWARE) src.copy(Bitmap.Config.ARGB_8888, false) else src
        val n = 40
        val small = Bitmap.createScaledBitmap(flat, n, n, true)
        var px = IntArray(n * n).also { small.getPixels(it, 0, n, 0, 0, n, n) }
        repeat(6) { pass ->
            val across = pass % 2 == 0
            val out = IntArray(n * n)
            for (y in 0 until n) for (x in 0 until n) {
                var r = 0; var g = 0; var b = 0
                for (d in -3..3) {
                    val q = if (across) px[y * n + (x + d).coerceIn(0, n - 1)] else px[(y + d).coerceIn(0, n - 1) * n + x]
                    r += Color.red(q); g += Color.green(q); b += Color.blue(q)
                }
                out[y * n + x] = Color.rgb(r / 7, g / 7, b / 7)
            }
            px = out
        }
        val soft = Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
        // stretched here with filtering, so no blocks show on screen
        return Bitmap.createScaledBitmap(soft, 160, 160, true)
    }
}
