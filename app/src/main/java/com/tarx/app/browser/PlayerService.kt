package com.tarx.app.browser

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.tarx.app.R
import java.net.URL

/** Keeps Tarx alive while the hidden player is playing, and tells the system what is playing. */
class PlayerService : Service() {
    private var lock: PowerManager.WakeLock? = null
    private var title = "Music"
    private var channel = ""
    /** The spoken words of the song being played; [title] becomes the video's own title. */
    private var asked = ""
    private var art: Bitmap? = null
    private var look: SongLook? = null
    private var shownId = ""
    private var position = 0L
    private var duration = 0L
    private var paused = false
    private val main = Handler(Looper.getMainLooper())
    private var session: MediaSession? = null

    /** Reads the real position and video from the page, so the seek bar and artwork stay true. */
    private val poll = object : Runnable {
        override fun run() {
            TarxPlayer.status { id, pos, dur, isPaused ->
                if (session == null) return@status
                position = pos; duration = dur; measured = android.os.SystemClock.elapsedRealtime()
                val changed = paused != isPaused
                paused = isPaused
                // a song still loading reads as paused: that must not close the listener
                if (!isPaused || pos > 0) com.tarx.app.assistant.SongWords.update(this@PlayerService, !isPaused)
                if (id.isNotEmpty() && id != shownId) load(id)
                TarxPlayer.onSong(id)
                TarxPlayer.tick()
                publish()
                if (changed) show()
            }
            main.postDelayed(this, 2_000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        com.tarx.app.assistant.SongWords.preload(this)
        session = MediaSession(this, "Tarx").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { TarxPlayer.control("play") }
                override fun onPause() { TarxPlayer.control("pause") }
                override fun onStop() { TarxPlayer.stop(); stopSelf() }
                override fun onSkipToNext() { TarxPlayer.control("next") }
                override fun onSkipToPrevious() { TarxPlayer.control("previous") }
                override fun onSeekTo(pos: Long) { TarxPlayer.seek(pos); position = pos; measured = android.os.SystemClock.elapsedRealtime(); publish() }
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getStringExtra("title")?.let { if (it != asked) { asked = it; said = it; measured = android.os.SystemClock.elapsedRealtime(); title = it; channel = ""; art = null; shownId = ""; position = 0L; duration = 0L } }
        // the id is known when playing starts: no waiting for the first status poll to find it
        intent?.getStringExtra("id")?.takeIf { it.isNotEmpty() && it != shownId }?.let { load(it) }
        if (intent?.action == PAUSED) paused = true
        if (intent?.action == PLAYING) paused = false
        if (intent?.action == PAUSED || intent?.action == PLAYING) com.tarx.app.assistant.SongWords.update(this, intent.action == PLAYING)
        publish()
        show()
        when (intent?.action) {
            TOGGLE_PAUSE -> TarxPlayer.control("pause")
            TOGGLE_PLAY -> TarxPlayer.control("play")
            STOP -> { TarxPlayer.stop(); stopSelf() }
        }
        if (intent?.action == PAUSED) release() else if (intent?.action == PLAYING) hold()
        main.removeCallbacks(poll); main.postDelayed(poll, 300L)
        return START_NOT_STICKY
    }

    /** Title, channel and thumbnail of the video, fetched once per video. The cover and the name travel side by side; whichever lands first shows first. */
    private fun load(id: String) {
        // a second video under the same request is the next song: its own title names it
        if (shownId.isNotEmpty()) said = ""
        shownId = id
        videoId = id
        // a song heard before shows its cover at once
        synchronized(thumbs) { thumbs[id] }?.let { art = it; publish(); show() }
        fun open(url: String) = URL(url).openConnection().apply { connectTimeout = 4000; readTimeout = 4000 }.getInputStream()
        fun name(t: String?, by: String?) = main.post {
            if (session == null || shownId != id) return@post
            t?.takeIf { it.isNotBlank() }?.let { title = it }
            channel = by.orEmpty()
            publish(); show()
        }
        Thread {
            val saavn = if (id.startsWith("sv:")) FastPlayer.saavnInfo(id) else null
            if (saavn != null) name(saavn.first, saavn.second)
            else Thread {
                val info = runCatching {
                    org.json.JSONObject(open("https://www.youtube.com/oembed?format=json&url=https://www.youtube.com/watch?v=$id").use { it.readBytes().decodeToString() })
                }.getOrNull()
                name(info?.optString("title"), info?.optString("author_name"))
            }.start()
            // the small 16:9 cover (about 10 KB) is plenty for the card and arrives far sooner than the full-size one
            val pictures = if (saavn != null) listOf(saavn.third) else listOf("mqdefault", "hqdefault").map { "https://i.ytimg.com/vi/$id/$it.jpg" }
            val picture = pictures.firstNotNullOfOrNull { address ->
                runCatching { open(address).use { BitmapFactory.decodeStream(it) } }.getOrNull()
            }?.let { if (it.width > 640) Bitmap.createScaledBitmap(it, 640, it.height * 640 / it.width, true) else it }
            // blur and colour are worked out here, so the main thread only draws
            picture?.let { BlurArt.prime(it); synchronized(thumbs) { thumbs[id] = it } }
            main.post {
                if (session == null || shownId != id) return@post
                picture?.let { art = it }
                publish(); show()
            }
        }.start()
    }

    private fun publish() {
        nowSong = if (paused) null else art?.let { picture ->
            val name = title; val by = channel.ifBlank { "YouTube" }
            (look?.takeIf { it.art === picture && it.title == name && it.artist == by } ?: SongLook(picture, name, by)).also { look = it }
        }
        own = Own(title, channel.ifBlank { "YouTube" }, duration, position, measured, paused, art)
        val s = session ?: return
        s.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, channel.ifBlank { "YouTube" })
            .putLong(MediaMetadata.METADATA_KEY_DURATION, duration)
            .apply { art?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) } }
            .build())
        s.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP or
                PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO)
            .setState(if (paused) PlaybackState.STATE_PAUSED else PlaybackState.STATE_PLAYING, position, if (paused) 0f else 1f, measured)
            .build())
    }

    private fun hold() {
        if (lock?.isHeld == true) return
        lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tarx:player").also { it.acquire(4 * 60 * 60 * 1000L) }
    }

    private fun release() { lock?.takeIf { it.isHeld }?.release(); lock = null }

    private fun action(icon: Int, name: String, label: String) = Notification.Action.Builder(
        android.graphics.drawable.Icon.createWithResource(this, icon), label,
        PendingIntent.getService(this, name.hashCode(), Intent(this, PlayerService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)).build()

    private fun show() {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Player", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 1,
            Intent(this, com.tarx.app.ui.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("player", true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_player)
            .setColor(runCatching { android.graphics.Color.parseColor(com.tarx.app.TarxApp.get(this).latestPrefs.accent) }.getOrDefault(0xFF6C72F5.toInt()))
            .setContentTitle(title)
            .setContentText(channel.ifBlank { if (paused) "Paused" else "Playing in Tarx" })
            .setLargeIcon(art)
            .setContentIntent(open)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(!paused)
            .addAction(if (paused) action(android.R.drawable.ic_media_play, TOGGLE_PLAY, "Play") else action(android.R.drawable.ic_media_pause, TOGGLE_PAUSE, "Pause"))
            .addAction(action(android.R.drawable.ic_menu_close_clear_cancel, STOP, "Stop"))
            .setStyle(Notification.MediaStyle().setMediaSession(session?.sessionToken).setShowActionsInCompactView(0, 1))
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(ID, n)
    }

    override fun onDestroy() {
        nowSong = null
        own = null
        videoId = ""
        main.removeCallbacks(poll)
        com.tarx.app.assistant.SongWords.update(this, false)
        session?.release(); session = null
        release()
        super.onDestroy()
    }

    companion object {
        private class Own(val title: String, val channel: String, val length: Long, val position: Long, val measured: Long, val paused: Boolean, val art: Bitmap?)
        @Volatile private var own: Own? = null
        /** Tarx's own song, readable without notification access. */
        fun current(): NowPlaying.Track? = own?.takeIf { it.title.isNotBlank() }?.let {
            val at = if (it.paused) it.position else it.position + (android.os.SystemClock.elapsedRealtime() - it.measured)
            NowPlaying.Track(it.title, it.channel, it.length, at, !it.paused, it.art, null)
        }
        /** The words that asked for the current song. */
        @Volatile var said = ""
        /** The video now playing in Tarx, for exact lyrics. */
        @Volatile var videoId = ""
        /** The song while it plays, else null. The main overlay wears it. */
        @Volatile var nowSong: SongLook? = null
        /** When [position] was last read from the player. */
        private var measured = 0L
        const val PLAYING = "tarx.player.PLAYING"
        const val PAUSED = "tarx.player.PAUSED"
        private const val TOGGLE_PAUSE = "tarx.player.PAUSE"
        private const val TOGGLE_PLAY = "tarx.player.PLAY"
        private const val STOP = "tarx.player.STOP"
        private const val CHANNEL = "tarx_player"
        private const val ID = 4711

        /** The covers of the last few songs, so a repeated song shows at once. */
        private val thumbs = object : LinkedHashMap<String, Bitmap>(8, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > 8
        }

        fun send(ctx: Context, action: String, title: String?, id: String? = null) {
            val i = Intent(ctx, PlayerService::class.java).setAction(action)
            if (title != null) i.putExtra("title", title)
            if (id != null) i.putExtra("id", id)
            runCatching { ctx.startForegroundService(i) }.onFailure { android.util.Log.w("Tarx", "player service", it) }
        }
    }
}
