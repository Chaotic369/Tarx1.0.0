package com.tarx.app.browser

import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

/** The small music card. The lyrics button shows the words inside it; a long press on them opens [LyricsPanel] full screen. */
internal object MusicCard {
    private const val EXPAND = "M4 9V4H9 M15 4H20V9 M20 15V20H15 M9 20H4V15"

    fun view(k: Kit, close: () -> Unit): View {
        val c = k.c
        val main = Handler(Looper.getMainLooper())
        var track = NowPlaying.read(c)
        val root = k.column().apply { background = k.panel(); setPadding(k.dp(12), k.dp(12), k.dp(12), k.dp(10)); isClickable = true }
        val art = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = k.round(k.soft, 10); clipToOutline = true }
        val note = k.icon(Icons.NOTE, k.mute)
        val cover = FrameLayout(c).apply {
            addView(note, FrameLayout.LayoutParams(k.dp(18), k.dp(18), Gravity.CENTER))
            addView(art, -1, -1)
        }
        val name = k.text("", 12.5f, k.ink, true, 1)
        val by = k.text("", 10.5f, k.mute, lines = 1)

        // ---- words inside the card ----
        var showing = false
        var song = ""
        var request = 0                     // answers for an older song are dropped
        var english = ""
        var hindi: String? = null
        var canHindi = false
        var showHindi = false
        var converting = false
        val latinFace = com.tarx.app.executor.captionBold(c)
        val devaFace = if (android.os.Build.VERSION.SDK_INT >= 28) android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, 700, false)
            else android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        val words = k.text("", 12.5f, k.ink).apply { typeface = latinFace; setLineSpacing(0f, 1.3f); setPadding(0, k.dp(2), 0, k.dp(10)) }
        val scroll = android.widget.ScrollView(c).apply {
            isVerticalScrollBarEnabled = false; isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(k.dp(20))
            visibility = View.GONE
            addView(words)
        }
        var faint = k.mute
        val pill = k.text("", 8f, k.ink, true).apply {
            setPadding(k.dp(5), k.dp(2), k.dp(5), k.dp(2))
            background = k.round(android.graphics.Color.TRANSPARENT, 20).apply { cornerRadius = k.dp(20).toFloat(); setStroke(maxOf(1, k.dp(1)), k.mute) }
        }
        val toggle = FrameLayout(c).apply {
            contentDescription = "Change lyrics language"; visibility = View.GONE
            setPadding(0, k.dp(4), k.dp(8), k.dp(4))
            addView(pill)
        }
        fun paintPill() {
            toggle.visibility = if (showing && canHindi) View.VISIBLE else View.GONE
            val label = android.text.SpannableString(if (converting) "\u2026 | EN" else "\u0939\u093F\u0902 | EN")
            val cut = label.indexOf('|')
            val off = if (showHindi) cut to label.length else 0 to cut
            label.setSpan(android.text.style.ForegroundColorSpan(faint), off.first, off.second, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            pill.text = label
        }
        fun write(toHindi: Boolean) {
            showHindi = toHindi
            words.typeface = if (toHindi) devaFace else latinFace
            words.text = if (toHindi) hindi else english
            paintPill()
        }
        toggle.setOnClickListener {
            if (showHindi) write(false)
            else if (hindi != null) write(true)
            else if (!converting) {
                converting = true; paintPill()
                val mine = request
                val source = english
                Thread {
                    val done = Lyrics.toHindi(source)
                    main.post {
                        if (mine != request) return@post
                        converting = false
                        if (done == null) { paintPill(); android.widget.Toast.makeText(c, "Could not load Hindi.", android.widget.Toast.LENGTH_SHORT).show() }
                        else { hindi = done; write(true) }
                    }
                }.start()
            }
        }
        fun load(t: NowPlaying.Track) {
            val mine = ++request
            song = t.title + "\n" + t.artist
            english = ""; hindi = null; canHindi = false; showHindi = false; converting = false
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
                    } else words.text = if (found.isFailure) "Could not reach the lyrics services." else "No lyrics found"
                    paintPill()
                }
            }.start()
        }
        var flip: () -> Unit = {}
        val repeats = ArrayList<Pair<FrameLayout, Int>>()
        fun paintRepeat() = repeats.forEach { (b, m) ->
            val on = Repeat.mode == m
            (b.getChildAt(0) as com.tarx.app.executor.SvgIconView).setColor(if (on) k.accent else androidx.core.graphics.ColorUtils.setAlphaComponent(name.currentTextColor, 130))
            b.isSelected = on
        }
        fun repeatButton(m: Int) = k.button(if (m == Repeat.LOOP) Repeat.LOOP_ICON else Repeat.ONCE_ICON,
            if (m == Repeat.LOOP) "Loop song" else "Repeat once", k.ink, 15) { Repeat.tap(c, m); paintRepeat() }.also { repeats.add(it to m) }
        val mode = k.button(Icons.LYRICS, "Lyrics", k.ink, 17) { flip() }
        words.setOnLongClickListener { LyricsPanel.show(c, true, showHindi); true }
        val shut = k.button(Icons.CLOSE, "Close", size = 13) { close() }
        val expand = k.button(EXPAND, "Full screen lyrics", k.ink, 10) { LyricsPanel.show(c, true, showHindi) }   // the card stays underneath
        // language and full screen, on their own line so the song name keeps its room
        val tools = k.row().apply {
            visibility = View.GONE
            addView(repeatButton(Repeat.LOOP), LinearLayout.LayoutParams(k.dp(32), k.dp(22)))
            addView(repeatButton(Repeat.ONCE), LinearLayout.LayoutParams(k.dp(32), k.dp(22)))
            addView(View(c), LinearLayout.LayoutParams(0, 1, 1f))
            addView(expand, LinearLayout.LayoutParams(k.dp(24), k.dp(22)))
        }
        val head = k.row().apply {
            addView(cover, LinearLayout.LayoutParams(k.dp(40), k.dp(40)))
            addView(k.column().apply { k.put(this, name); k.put(this, by, 4) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = k.dp(10) })
            addView(mode, LinearLayout.LayoutParams(k.dp(32), k.dp(32)))
            addView(shut, LinearLayout.LayoutParams(k.dp(26), k.dp(32)))
        }
        root.addView(head, -1, -2)
        root.addView(tools, LinearLayout.LayoutParams(-1, -2).apply { topMargin = k.dp(2) })
        root.addView(scroll, LinearLayout.LayoutParams(-1, k.dp(260)).apply { topMargin = k.dp(8) })

        var share = 0f
        var track1 = k.soft
        var track2 = k.accent
        val bar = object : View(c) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = k.dp(3).toFloat(); strokeCap = Paint.Cap.ROUND }
            override fun onDraw(g: Canvas) {
                val y = height / 2f
                val from = paint.strokeWidth / 2
                val to = width - from
                paint.color = track1; g.drawLine(from, y, to, y, paint)
                paint.color = track2; if (share > 0f) g.drawLine(from, y, from + (to - from) * share, y, paint)
            }
        }
        var play: com.tarx.app.executor.SvgIconView? = null
        val playButton = k.button(Icons.PLAY, "Play or pause", k.ink, 18, true) { track?.let { NowPlaying.toggle(it) } }
        play = playButton.getChildAt(0) as com.tarx.app.executor.SvgIconView
        val controls = k.row().apply {
            gravity = Gravity.CENTER
            addView(repeatButton(Repeat.LOOP), LinearLayout.LayoutParams(k.dp(40), k.dp(32)))
            addView(k.button(Icons.PREV, "Previous", k.ink, 14, true) { track?.let { NowPlaying.previous(it) } }, LinearLayout.LayoutParams(k.dp(40), k.dp(32)))
            addView(playButton, LinearLayout.LayoutParams(k.dp(40), k.dp(32)))
            addView(k.button(Icons.NEXT, "Next", k.ink, 14, true) { track?.let { NowPlaying.next(it) } }, LinearLayout.LayoutParams(k.dp(40), k.dp(32)))
            addView(repeatButton(Repeat.ONCE), LinearLayout.LayoutParams(k.dp(40), k.dp(32)))
        }
        val player = k.column().apply { k.put(this, bar, 0, k.dp(10)); k.put(this, controls, 4) }
        root.addView(player, LinearLayout.LayoutParams(-1, -2).apply { topMargin = k.dp(8) })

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
            val back = art?.let { BlurArt(it, k.dp(com.tarx.app.executor.cornerFor(c, 20)).toFloat()) }
            root.background = back ?: k.panel()
            root.clipToOutline = back != null
            val ink = if (back != null) android.graphics.Color.WHITE else k.ink
            faint = if (back != null) android.graphics.Color.parseColor("#B3FFFFFF") else k.mute
            val button = ink                  // pure white over the cover, so it reads on any colour
            name.setTextColor(ink); by.setTextColor(faint); words.setTextColor(ink); pill.setTextColor(button)
            (pill.background as? android.graphics.drawable.GradientDrawable)?.setStroke(maxOf(1, k.dp(1)), if (back != null) button else k.mute)
            icons(controls, button); icons(mode, button); icons(expand, button); icons(shut, if (back != null) button else k.mute)
            track1 = if (back != null) android.graphics.Color.parseColor("#73FFFFFF") else k.soft
            track2 = if (back != null) button else k.accent
            paintPill()
        }

        flip = {
            showing = !showing
            scroll.visibility = if (showing) View.VISIBLE else View.GONE
            tools.visibility = scroll.visibility
            player.visibility = if (showing) View.GONE else View.VISIBLE
            (mode.getChildAt(0) as com.tarx.app.executor.SvgIconView).setPath(if (showing) Icons.NOTE else Icons.LYRICS)
            if (showing) FloatingBrowser.hold(300)   // stays while being read
            val t = track
            if (showing && t != null && song != t.title + "\n" + t.artist) load(t) else paintPill()
        }

        fun paint() {
            val t = track ?: return
            name.text = LyricsMatch.display(t.title)
            by.text = t.artist.removeSuffix(" - Topic")
            art.setImageBitmap(t.art)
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
                    if (showing && song != now.title + "\n" + now.artist) load(now)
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
