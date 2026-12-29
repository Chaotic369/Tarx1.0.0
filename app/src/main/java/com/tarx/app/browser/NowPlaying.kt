package com.tarx.app.browser

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock

/** The song on this phone: any player (with notification access), else Tarx's own. */
object NowPlaying {
    class Track(val title: String, val artist: String, val length: Long, val position: Long, val playing: Boolean, val art: Bitmap?, val controller: MediaController?)

    @Volatile private var last: String? = null   // the other app that was playing most recently

    private fun sessions(c: Context): List<MediaController> = runCatching {
        c.getSystemService(MediaSessionManager::class.java)
            .getActiveSessions(ComponentName(c, com.tarx.app.executor.NotificationCleaner::class.java))
    }.getOrDefault(emptyList())

    private fun track(p: MediaController): Track? {
        val data = p.metadata ?: return null
        val title = data.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() } ?: return null
        val state = p.playbackState
        val playing = state?.state == PlaybackState.STATE_PLAYING
        var at = state?.position ?: 0L
        if (playing && state != null) at += ((SystemClock.elapsedRealtime() - state.lastPositionUpdateTime) * state.playbackSpeed).toLong()
        return Track(title, data.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(), data.getLong(MediaMetadata.METADATA_KEY_DURATION),
            at.coerceAtLeast(0L), playing, data.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART) ?: data.getBitmap(MediaMetadata.METADATA_KEY_ART), p)
    }

    /** The playing song, else a paused one, else null. */
    fun read(c: Context): Track? {
        val others = sessions(c)
        others.filter { it.playbackState?.state == PlaybackState.STATE_PLAYING }.firstNotNullOfOrNull { track(it) }?.let {
            last = it.controller?.packageName
            return it
        }
        if (PlayerService.current()?.playing == true) last = null
        // paused from here or elsewhere: stay on that app, so Play resumes it
        others.firstOrNull { it.packageName == last }?.let { track(it) }?.let { return it }
        val own = PlayerService.current()
        if (own != null) return own
        return others.firstNotNullOfOrNull { track(it) }
    }

    fun toggle(t: Track) {
        val p = t.controller
        if (p == null) TarxPlayer.control(if (t.playing) "pause" else "play")
        else if (t.playing) p.transportControls.pause()
        else p.transportControls.play()
    }

    fun next(t: Track) { t.controller?.transportControls?.skipToNext() ?: run { TarxPlayer.control("next") } }
    fun previous(t: Track) { t.controller?.transportControls?.skipToPrevious() ?: run { TarxPlayer.control("previous") } }
}
