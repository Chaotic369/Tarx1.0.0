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

/** Compact floating music card. Opens right at the overlay's position; tap any empty spot to minimise back to the pill. */
internal object MusicCard {
    private const val EXPAND = "M4 9V4H9 M15 4H20V9 M20 15V20H15 M9 20H4V15"

    fun view(k: Kit, close: () -> Unit): View {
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
