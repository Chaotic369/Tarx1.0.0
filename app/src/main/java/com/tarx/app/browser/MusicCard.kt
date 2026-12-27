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

/** The small music card. Lyrics are fetched only when the lyrics button is tapped, and never move on their own. */
internal object MusicCard {
    /** [touched] restarts the card's closing timer. */
    fun view(k: Kit, limit: Int, touched: () -> Unit, close: () -> Unit): View {
        val c = k.c
        val main = Handler(Looper.getMainLooper())
        var track = NowPlaying.read(c)
        var lyricsFor: String? = null   // the song whose words are on screen; null = player face
        var request = 0

        val root = k.column().apply { background = k.panel(); setPadding(k.dp(12), k.dp(12), k.dp(12), k.dp(10)); isClickable = true }
        val art = ImageView(c).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = k.round(k.soft, 10); clipToOutline = true }
        val note = k.icon(Icons.NOTE, k.mute)
        val cover = FrameLayout(c).apply {
            addView(note, FrameLayout.LayoutParams(k.dp(18), k.dp(18), Gravity.CENTER))
            addView(art, -1, -1)
        }
        val name = k.text("", 12.5f, k.ink, true, 1)
        val by = k.text("", 10.5f, k.mute, lines = 1)
        var switch: () -> Unit = {}
        val mode = k.button(Icons.LYRICS, "Lyrics", k.ink, 17) { switch() }
        val head = k.row().apply {
            addView(cover, LinearLayout.LayoutParams(k.dp(40), k.dp(40)))
            addView(k.column().apply { k.put(this, name); k.put(this, by, 4) }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = k.dp(10) })
            addView(mode, LinearLayout.LayoutParams(k.dp(32), k.dp(32)))
            addView(k.button(Icons.CLOSE, "Close", size = 13) { close() }, LinearLayout.LayoutParams(k.dp(26), k.dp(32)))
        }
        root.addView(head, -1, -2)

        var share = 0f
        val bar = object : View(c) {
            private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = k.dp(3).toFloat(); strokeCap = Paint.Cap.ROUND }
            override fun onDraw(g: Canvas) {
                val y = height / 2f
                val from = paint.strokeWidth / 2
                val to = width - from
                paint.color = k.soft; g.drawLine(from, y, to, y, paint)
                paint.color = k.accent; if (share > 0f) g.drawLine(from, y, from + (to - from) * share, y, paint)
            }
        }
        var play: com.tarx.app.executor.SvgIconView? = null
        val playButton = k.button(Icons.PLAY, "Play or pause", k.ink, 18, true) { track?.let { NowPlaying.toggle(it) } }
        play = playButton.getChildAt(0) as com.tarx.app.executor.SvgIconView
        val controls = k.row().apply {
            gravity = Gravity.CENTER
            addView(k.button(Icons.PREV, "Previous", k.ink, 14, true) { track?.let { NowPlaying.previous(it) } }, LinearLayout.LayoutParams(k.dp(48), k.dp(32)))
            addView(playButton, LinearLayout.LayoutParams(k.dp(48), k.dp(32)))
            addView(k.button(Icons.NEXT, "Next", k.ink, 14, true) { track?.let { NowPlaying.next(it) } }, LinearLayout.LayoutParams(k.dp(48), k.dp(32)))
        }
        val player = k.column().apply { k.put(this, bar, 0, k.dp(10)); k.put(this, controls, 4) }
        val words = k.text("", 12f).apply { setLineSpacing(0f, 1.35f) }
        val scroll = CapScroll(c, limit).apply { addView(words); visibility = View.GONE }
        val taps = android.view.GestureDetector(c, object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: android.view.MotionEvent): Boolean {
                if (LyricsPanel.show(c, name.text.toString(), words.text)) close()
                return true
            }
        })
        words.isClickable = true
        words.setOnTouchListener { _, e -> taps.onTouchEvent(e); false }
        root.addView(player, LinearLayout.LayoutParams(-1, -2).apply { topMargin = k.dp(8) })
        root.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { topMargin = k.dp(10) })

        fun face(lyrics: Boolean) {
            player.visibility = if (lyrics) View.GONE else View.VISIBLE
            scroll.visibility = if (lyrics) View.VISIBLE else View.GONE
            val icon = mode.getChildAt(0) as com.tarx.app.executor.SvgIconView
            icon.setPath(if (lyrics) Icons.NOTE else Icons.LYRICS)
            mode.contentDescription = if (lyrics) "Back to music" else "Lyrics"
            if (!lyrics) { lyricsFor = null; request++ }
        }

        fun paint() {
            val t = track ?: return
            name.text = LyricsMatch.display(t.title)
            by.text = t.artist.removeSuffix(" - Topic")
            art.setImageBitmap(t.art)
            share = if (t.length > 0L) (t.position.toFloat() / t.length).coerceIn(0f, 1f) else 0f
            bar.invalidate()
            play?.setPath(if (t.playing) Icons.PAUSE else Icons.PLAY)
        }

        switch = {
            val t = track
            if (lyricsFor != null) face(false) else if (t != null) {
                lyricsFor = t.title
                face(true)
                words.text = "Finding lyrics\u2026"
                scroll.scrollTo(0, 0)
                val mine = ++request
                val video = if (t.controller == null) PlayerService.videoId.takeUnless { it.startsWith("sv:") }.orEmpty() else ""
                Thread {
                    val found = runCatching { Lyrics.find(t.title, t.artist, t.length / 1000L, video) }
                    main.post {
                        if (mine != request) return@post
                        val text = found.getOrNull()?.let { LyricsClean.strip(it) }
                        words.text = text ?: if (found.isFailure) "Could not reach the lyrics services." else "No lyrics found."
                        // nothing in the lyrics services: the web search opens by itself
                        if (text == null && found.isSuccess) {
                            val link = "https://www.google.com/search?q=" + android.net.Uri.encode("${LyricsMatch.display(t.title)} ${t.artist.removeSuffix(" - Topic")} lyrics")
                            close()
                            BrowserVoice.openFull(c.applicationContext, link)
                            return@post
                        }
                        touched()
                    }
                }.start()
            }
        }

        var missing = 0
        val tick = object : Runnable {
            override fun run() {
                val now = NowPlaying.read(c)
                if (now == null) { if (++missing > 8) { close(); return } } else {
                    missing = 0
                    track = now
                    // another song began: its words are not fetched until asked for
                    if (lyricsFor != null && lyricsFor != now.title) face(false)
                    paint()
                }
                main.postDelayed(this, 500L)
            }
        }
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { main.post(tick) }
            override fun onViewDetachedFromWindow(v: View) { main.removeCallbacks(tick); request++ }
        })
        paint()
        return root
    }
}
