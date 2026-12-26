package com.tarx.app.assistant

import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper

/**
 * Android's recogniser plays its own start / stop sound. The streams it uses are muted for a moment around each
 * start and stop. Never while music or a video is playing, so that is not cut (the sound can be heard then).
 */
class ChimeMute(ctx: Context) {
    private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val h = Handler(Looper.getMainLooper())
    private val muted = ArrayList<Int>()
    private val undo = Runnable { restore() }

    @Synchronized fun hush(ms: Long = 700L) {
        h.removeCallbacks(undo)
        for (s in intArrayOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_SYSTEM, AudioManager.STREAM_NOTIFICATION)) {
            if (s in muted || (s == AudioManager.STREAM_MUSIC && am.isMusicActive)) continue
            runCatching { if (!am.isStreamMute(s)) { am.adjustStreamVolume(s, AudioManager.ADJUST_MUTE, 0); muted.add(s) } }
        }
        h.postDelayed(undo, ms)
    }

    @Synchronized fun restore() {
        h.removeCallbacks(undo)
        muted.forEach { s -> runCatching { am.adjustStreamVolume(s, AudioManager.ADJUST_UNMUTE, 0) } }
        muted.clear()
    }
}
