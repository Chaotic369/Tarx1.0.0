package com.tarx.app.browser

import android.content.ComponentName
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.tarx.app.executor.SvgIconView
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import org.json.JSONArray

/** Time-synced lyrics for the song that is playing. Data: lrclib.net. */
object LyricsCard {
    private class Line(val at: Long, val text: String)
    private class Song(val lines: List<Line>, val synced: Boolean, val exact: Boolean = true)

    private val STAMP = Regex("\\[(\\d+):(\\d+)(?:\\.(\\d+))?\\]")
    private val NOISE = Regex("(?i)\\([^)]*\\)|\\[[^\\]]*\\]|\\|.*$|official|video|audio|lyrical|full song|- topic|vevo")

    private fun clean(s: String) = s.replace(NOISE, " ").replace(Regex("\\s+"), " ").trim()

    /** The player that is playing, else the first one. Null without notification access. */
    fun player(c: Context): MediaController? = runCatching {
        val all = c.getSystemService(MediaSessionManager::class.java)
            .getActiveSessions(ComponentName(c, com.tarx.app.executor.NotificationCleaner::class.java))
        all.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: all.firstOrNull()
    }.getOrNull()

    /** For Tarx's own player the spoken words name the song better than the long video title. */
    private fun title(c: Context, p: MediaController?): String {
        if (p?.packageName == c.packageName && PlayerService.said.isNotEmpty()) return PlayerService.said
        return p?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty()
    }

    private fun length(p: MediaController?) = (p?.metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L) / 1000L

    private fun position(p: MediaController): Long {
        val s = p.playbackState ?: return 0L
        if (s.state != PlaybackState.STATE_PLAYING) return s.position
        return s.position + ((SystemClock.elapsedRealtime() - s.lastPositionUpdateTime) * s.playbackSpeed).toLong()
    }

    private fun search(query: String): JSONArray = runCatching {
        val link = URL("https://lrclib.net/api/search?$query").openConnection() as HttpURLConnection
        link.connectTimeout = 4000; link.readTimeout = 6000
        link.setRequestProperty("User-Agent", "Tarx/1.0 (Android)")
        try { JSONArray(link.inputStream.bufferedReader().use { it.readText() }) } finally { link.disconnect() }
    }.getOrDefault(JSONArray())

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** [seconds] is 0 when unknown. Synced results close to the song length win. */
    private fun load(name: String, artist: String, seconds: Long): Song? {
        var found = search("track_name=" + enc(clean(name)) + if (artist.isBlank()) "" else "&artist_name=" + enc(clean(artist)))
        if (found.length() == 0) found = search("q=" + enc(clean(name)))
        val all = (0 until found.length()).map { found.getJSONObject(it) }
        fun has(key: String) = all.filter { !it.isNull(key) && it.optString(key).isNotBlank() }
        fun gap(d: Double) = if (seconds <= 0L) 0.0 else kotlin.math.abs(d - seconds)
        val timed = has("syncedLyrics").minByOrNull { gap(it.optDouble("duration", 0.0)) }
        if (timed != null) {
            val lines = timed.getString("syncedLyrics").lines().mapNotNull { raw ->
                val m = STAMP.find(raw) ?: return@mapNotNull null
                val at = m.groupValues[1].toLong() * 60_000L + m.groupValues[2].toLong() * 1000L +
                    m.groupValues[3].padEnd(3, '0').take(3).toLong()
                Line(at, raw.replace(STAMP, "").trim().ifEmpty { "\u266a" })
            }
            // timings from a different cut of the song would drift, so show those as plain text
            if (lines.isNotEmpty()) return Song(lines, true, gap(timed.optDouble("duration", 0.0)) <= 4.0)
        }
        val plain = has("plainLyrics").firstOrNull() ?: return null
        return Song(plain.getString("plainLyrics").lines().map { Line(0L, it) }, false)
    }

    private fun prefs(c: Context) = c.getSharedPreferences("lyrics", Context.MODE_PRIVATE)
    /** Whether the person left the lyrics showing last time. */
    fun open(c: Context) = prefs(c).getBoolean("open", true)

    /** A deep version of the artwork's colour: white and black text both stay readable on it. */
    fun tint(art: android.graphics.Bitmap): Int {
        val hsl = FloatArray(3)
        androidx.core.graphics.ColorUtils.colorToHSL(android.graphics.Bitmap.createScaledBitmap(art, 1, 1, true).getPixel(0, 0), hsl)
        if (hsl[1] > 0.08f) hsl[1] = hsl[1].coerceAtLeast(0.55f)
        hsl[2] = 0.42f
        while (Color.luminance(androidx.core.graphics.ColorUtils.HSLToColor(hsl)) > 0.17f) hsl[2] -= 0.02f
        return androidx.core.graphics.ColorUtils.HSLToColor(hsl)
    }

    /** [named] is empty for "the song playing now". [keep] holds the card open, [resize] follows Hide and Show. */
    fun build(c: Context, named: String, ink: Int, mute: Int, accent: Int, keep: () -> Unit, resize: (Boolean) -> Unit): View {
        fun dp(v: Int) = (v * c.resources.displayMetrics.density).toInt()
        fun label(size: Float, color: Int) = TextView(c).apply { textSize = size; setTextColor(color) }
        val main = Handler(Looper.getMainLooper())
        val head = label(14f, Color.WHITE).apply { maxLines = 1; typeface = Typeface.DEFAULT_BOLD }
        val sub = label(11f, 0xB3FFFFFF.toInt()).apply { maxLines = 1 }
        val list = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(c).apply {
            addView(list); isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(dp(48))
        }
        var offset = 0L
        var shown = open(c)
        fun round(color: Int, r: Int) = android.graphics.drawable.GradientDrawable().apply { setColor(color); cornerRadius = dp(r).toFloat() }
        fun icon(path: String, size: Int, name: String) = android.widget.FrameLayout(c).apply {
            addView(SvgIconView(c, path, filled = true).apply { setColor(Color.WHITE) },
                android.widget.FrameLayout.LayoutParams(dp(size), dp(size), Gravity.CENTER))
            contentDescription = name
        }
        val previous = icon("M6,5 H8.5 V19 H6 Z M19,5 V19 L9.5,12 Z", 18, "Previous")
        val next = icon("M15.5,5 H18 V19 H15.5 Z M5,5 L14.5,12 L5,19 Z", 18, "Next")
        val pause = label(20f, Color.WHITE).apply { gravity = Gravity.CENTER }
        val bar = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(previous, LinearLayout.LayoutParams(0, dp(40), 1f))
            addView(pause, LinearLayout.LayoutParams(dp(112), dp(40)))
            addView(next, LinearLayout.LayoutParams(0, dp(40), 1f))
        }
        val cover = android.widget.ImageView(c).apply { scaleType = android.widget.ImageView.ScaleType.CENTER_CROP }
        val scrim = View(c)
        val progress = android.widget.ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x66FFFFFF)
        }
        val passed = label(10f, 0xB3FFFFFF.toInt())
        val total = label(10f, 0xB3FFFFFF.toInt()).apply { gravity = Gravity.END }
        var moving = false
        // the sound bars: they move while the song plays, the lyrics icon beside them swaps artwork and lyrics
        val wave = object : View(c) {
            private val paint = android.graphics.Paint(1).apply { color = Color.WHITE; strokeWidth = dp(2).toFloat(); strokeCap = android.graphics.Paint.Cap.ROUND }
            override fun onDraw(g: android.graphics.Canvas) {
                val t = if (moving) SystemClock.uptimeMillis() / 160.0 else 0.0
                for (i in 0 until 17) {
                    val x = width * (i + 0.5f) / 17
                    val half = height * (0.08f + 0.34f * kotlin.math.abs(kotlin.math.sin(i * 1.7 + t)).toFloat())
                    g.drawLine(x, height / 2f - half, x, height / 2f + half, paint)
                }
                if (moving) postInvalidateDelayed(80L)
            }
        }
        val topNames = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; addView(sub); addView(head) }
        val lowArtist = label(11f, 0xB3FFFFFF.toInt()).apply { maxLines = 1 }
        val lowName = label(14f, Color.WHITE).apply { maxLines = 1; typeface = Typeface.DEFAULT_BOLD }
        val heart = label(22f, Color.WHITE).apply { gravity = Gravity.CENTER; contentDescription = "Like" }
        val lowRow = LinearLayout(c).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; addView(lowArtist); addView(lowName) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(heart, dp(36), dp(36))
        }
        val lyricsIcon = android.widget.FrameLayout(c).apply {
            addView(SvgIconView(c, "M4,5 H20 V16 H11 L6,20 V16 H4 Z M8,9 H16 M8,12 H13", filled = false).apply { setColor(Color.WHITE) },
                android.widget.FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            contentDescription = "Lyrics"
        }
        fun liked() = prefs(c).getStringSet("liked", emptySet()).orEmpty()
        var art: android.graphics.Bitmap? = null
        var soft: android.graphics.Bitmap? = null
        fun face() {
            art?.let { cover.setImageBitmap(if (shown) soft else it) }
            scroll.visibility = if (shown) View.VISIBLE else View.INVISIBLE
            lyricsIcon.alpha = if (shown) 1f else 0.6f
            topNames.visibility = if (shown) View.VISIBLE else View.INVISIBLE
            lowRow.visibility = if (shown) View.GONE else View.VISIBLE
            scrim.background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                if (shown) intArrayOf(0x8C000000.toInt(), 0xA6000000.toInt()) else intArrayOf(0, 0x33000000, 0xF2000000.toInt()))
            heart.text = if (head.text.toString() in liked()) "\u2665" else "\u2661"
        }
        val column = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(10))
            addView(LinearLayout(c).apply {
                addView(topNames, LinearLayout.LayoutParams(0, -2, 1f))
                addView(lyricsIcon, dp(36), dp(30))
                addView(wave, dp(68), dp(30))
            })
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(6); bottomMargin = dp(6) })
            addView(lowRow, -1, -2)
            addView(progress, -1, dp(10))
            addView(LinearLayout(c).apply { addView(passed, LinearLayout.LayoutParams(0, -2, 1f)); addView(total, LinearLayout.LayoutParams(0, -2, 1f)) })
            addView(bar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        val root = android.widget.FrameLayout(c).apply {
            val style = com.tarx.app.executor.OverlayStyle.from(com.tarx.app.TarxApp.get(c).latestPrefs)
            background = round(0xFF0C0D0E.toInt(), com.tarx.app.executor.cornerFor(c, 34)); clipToOutline = true
            if (style.outline) foreground = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(com.tarx.app.executor.cornerFor(c, 34)).toFloat()
                setStroke(dp(1), PlayerService.nowSong?.accent ?: accent)
            }
            addView(cover, -1, -1); addView(scrim, -1, -1); addView(column, -1, -1)
        }
        var views: List<TextView> = emptyList()
        var song: Song? = null
        var playing = ""
        var current = -1
        var request = 0
        var touched = 0L
        var loaded = 0L

        fun matches(p: MediaController?): Boolean {
            val t = clean(title(c, p))
            return named.isEmpty() || (t.isNotEmpty() && (t.contains(named, true) || named.contains(t, true)))
        }

        fun message(s: String) {
            list.removeAllViews(); views = emptyList()
            list.addView(label(11f, Color.WHITE).apply { text = s })
        }

        fun fill(s: Song) {
            list.removeAllViews()
            views = s.lines.mapIndexed { i, line ->
                label(if (s.synced) 13.5f else 12f, Color.WHITE).apply {
                    text = line.text; typeface = Typeface.DEFAULT_BOLD
                    if (s.synced) alpha = 0.3f
                    setPadding(0, dp(3), 0, dp(3))
                    if (s.synced) setOnClickListener {
                        val p = player(c)
                        if (matches(p)) p?.transportControls?.seekTo(maxOf(0L, s.lines[i].at - offset))
                        touched = 0L; keep()
                    }
                    list.addView(this)
                }
            }
            if (!s.synced) sub.text = "${lowArtist.text} (not synced)"
            scroll.scrollTo(0, 0)
        }

        fun start() {
            val p = player(c)
            playing = title(c, p)
            val name = named.ifEmpty { playing }
            val data = p?.metadata
            val artist = if (named.isEmpty() && p?.packageName != c.packageName) data?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty() else ""
            val seconds = if (matches(p)) length(p) else 0L
            loaded = seconds; offset = 0L
            song = null; current = -1; request++
            val mine = request
            head.text = clean(data?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty().takeIf { named.isEmpty() }.orEmpty()).ifEmpty { clean(name) }.ifEmpty { "Lyrics" }
            sub.text = data?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty().takeIf { matches(p) }.orEmpty()
            lowName.text = head.text; lowArtist.text = sub.text; face()
            if (name.isEmpty()) {
                message("No song found. Play a song, and allow notification access for Tarx.")
                return
            }
            message("Finding lyrics\u2026")
            Thread {
                val found = runCatching { load(name, artist, seconds) }.getOrNull()
                main.post {
                    if (mine != request) return@post
                    song = found
                    if (found == null) message("No lyrics found for this song.") else fill(found)
                }
            }.start()
        }

        val tick = object : Runnable {
            override fun run() {
                val p = player(c)
                val heard = title(c, p)
                // the next song started, or the length of this one has just become known
                if ((named.isEmpty() && heard.isNotEmpty() && heard != playing) || (loaded == 0L && matches(p) && length(p) > 0L)) start()
                val playingNow = p?.playbackState?.state == PlaybackState.STATE_PLAYING
                pause.text = if (playingNow) "\u275a\u275a" else "\u25b6\uFE0E"
                pause.contentDescription = if (playingNow) "Pause" else "Play"
                if (playingNow != moving) { moving = playingNow; wave.invalidate() }
                fun clock(seconds: Long) = "%d:%02d".format(seconds / 60, seconds % 60)
                if (p != null) { passed.text = clock(position(p) / 1000L); total.text = clock(length(p)) }
                val s = song
                val picture = if (matches(p)) p?.metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) else null
                if (picture != null && picture !== art) { art = picture; soft = SongLook.of(picture, "", "").blur; face() }
                if (p != null && length(p) > 0L) progress.progress = (position(p) / length(p)).toInt().coerceIn(0, 1000)
                if (p != null && p.playbackState?.state == PlaybackState.STATE_PLAYING) keep()
                if (s != null && s.synced && p != null && matches(p)) {
                    val now = position(p) + 250L + offset
                    val index = s.lines.indexOfLast { it.at <= now }
                    if (index != current && index < views.size) {
                        views.forEachIndexed { i, v -> v.alpha = if (i == index) 1f else 0.3f }
                        current = index
                        // leave the list alone for a while after the person scrolls it
                        if (index >= 0 && SystemClock.elapsedRealtime() - touched > 4000L)
                            scroll.smoothScrollTo(0, views[index].top - scroll.height / 3)
                    }
                }
                main.postDelayed(this, 200L)
            }
        }
        scroll.setOnTouchListener { _, _ -> touched = SystemClock.elapsedRealtime(); false }
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { main.post(tick) }
            override fun onViewDetachedFromWindow(v: View) { main.removeCallbacks(tick); request++ }
        })
        pause.setOnClickListener {
            val p = player(c)
            if (p?.playbackState?.state == PlaybackState.STATE_PLAYING) p.transportControls.pause() else p?.transportControls?.play()
            keep()
        }
        lyricsIcon.setOnClickListener {
            shown = !shown
            prefs(c).edit().putBoolean("open", shown).apply()
            face(); resize(shown); keep()
        }
        heart.setOnClickListener {
            val name = head.text.toString()
            prefs(c).edit().putStringSet("liked", if (name in liked()) liked() - name else liked() + name).apply()
            face(); keep()
        }
        previous.setOnClickListener { player(c)?.transportControls?.skipToPrevious(); keep() }
        next.setOnClickListener { player(c)?.transportControls?.skipToNext(); keep() }
        // hold previous or next to nudge the lyric timing
        previous.setOnLongClickListener { offset -= 500L; current = -1; keep(); true }
        next.setOnLongClickListener { offset += 500L; current = -1; keep(); true }
        face()
        start()
        return root
    }
}
