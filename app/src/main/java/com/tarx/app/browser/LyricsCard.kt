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

    /** [named] is empty for "the song playing now". [keep] holds the card open, [resize] follows Hide and Show. */
    fun build(c: Context, named: String, ink: Int, mute: Int, accent: Int, keep: () -> Unit, resize: (Boolean) -> Unit): View {
        fun dp(v: Int) = (v * c.resources.displayMetrics.density).toInt()
        fun label(size: Float, color: Int) = TextView(c).apply { textSize = size; setTextColor(color) }
        val main = Handler(Looper.getMainLooper())
        val head = label(14f, ink).apply { maxLines = 1; typeface = Typeface.DEFAULT_BOLD }
        val sub = label(10.5f, mute).apply { maxLines = 1 }
        val list = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(c).apply {
            addView(list); isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true; setFadingEdgeLength(dp(48))
        }
        var offset = 0L
        var shown = open(c)
        fun button(name: String) = label(11f, ink).apply {
            text = name; gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.argb(40, Color.red(accent), Color.green(accent), Color.blue(accent))); cornerRadius = dp(12).toFloat()
            }
        }
        val pause = button("\u275a\u275a")
        val toggle = button(if (shown) "Lyrics chhupao" else "Lyrics dikhao")
        val earlier = button("\u2212 0.5s")
        val later = button("+ 0.5s")
        val bar = LinearLayout(c).apply {
            listOf(earlier to 1f, pause to 1f, toggle to 2f, later to 1f).forEach { (v, weight) ->
                addView(v, LinearLayout.LayoutParams(0, -2, weight).apply { marginEnd = dp(4) })
            }
        }
        scroll.visibility = if (shown) View.VISIBLE else View.GONE
        val root = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            addView(head); addView(sub)
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })
            addView(bar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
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
            list.addView(label(13f, mute).apply { text = s })
        }

        fun fill(s: Song) {
            list.removeAllViews()
            views = s.lines.mapIndexed { i, line ->
                label(if (s.synced) 18f else 14f, ink).apply {
                    text = line.text; typeface = Typeface.DEFAULT_BOLD
                    alpha = if (s.synced) 0.35f else 0.9f
                    setPadding(0, dp(5), 0, dp(5))
                    if (s.synced) setOnClickListener {
                        val p = player(c)
                        if (matches(p)) p?.transportControls?.seekTo(maxOf(0L, s.lines[i].at - offset))
                        touched = 0L; keep()
                    }
                    list.addView(this)
                }
            }
            sub.text = (if (!s.synced) "Not synced" else if (s.exact) "Synced" else "Timing \u00b10.5s se set karein") + " \u2022 lrclib.net"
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
            head.text = clean(name).ifEmpty { "Lyrics" }
            sub.text = artist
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
                pause.text = if (p?.playbackState?.state == PlaybackState.STATE_PLAYING) "\u275a\u275a" else "\u25b6"
                val s = song
                if (p != null && p.playbackState?.state == PlaybackState.STATE_PLAYING) keep()
                if (s != null && s.synced && p != null && matches(p)) {
                    val now = position(p) + 250L + offset
                    val index = s.lines.indexOfLast { it.at <= now }
                    if (index != current && index < views.size) {
                        views.getOrNull(index)?.animate()?.alpha(1f)?.setDuration(250L)?.start()
                        views.forEachIndexed { i, v -> if (i != index) { v.alpha = 0.35f; v.setTextColor(ink) } }
                        views.getOrNull(index)?.setTextColor(Color.WHITE.takeIf { Color.luminance(ink) > 0.5f } ?: accent)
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
        toggle.setOnClickListener {
            shown = !shown
            prefs(c).edit().putBoolean("open", shown).apply()
            scroll.visibility = if (shown) View.VISIBLE else View.GONE
            toggle.text = if (shown) "Lyrics chhupao" else "Lyrics dikhao"
            resize(shown); keep()
        }
        earlier.setOnClickListener { offset -= 500L; current = -1; keep() }
        later.setOnClickListener { offset += 500L; current = -1; keep() }
        start()
        return root
    }
}
