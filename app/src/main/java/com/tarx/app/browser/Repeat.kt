package com.tarx.app.browser

import android.content.Context
import android.os.Handler
import android.os.Looper

/**
 * Loop (the song again and again) and repeat once (one more time, then carry on).
 * Jumps back just before the end, so the player never gets to move on. Works with the views closed. Main thread.
 */
internal object Repeat {
    const val OFF = 0
    const val LOOP = 1
    const val ONCE = 2
    const val LOOP_ICON = "M17,3 L20,6 L17,9 M4,11 V10 A4,4 0 0 1 8,6 H20 M7,21 L4,18 L7,15 M20,13 V14 A4,4 0 0 1 16,18 H4"
    const val ONCE_ICON = "$LOOP_ICON M10.8,10.6 L12.4,9.6 V14.6"
    private const val END = 1_300L

    var mode = OFF; private set
    private var song = ""
    private var jumpedAt = 0L
    private var app: Context? = null
    private val main = Handler(Looper.getMainLooper())

    /** The single button: off, loop, once, off. */
    fun next(c: Context) = tap(c, if (mode == OFF) LOOP else ONCE)

    /** Tapping the lit mode turns it off. */
    fun tap(c: Context, wanted: Int) {
        app = c.applicationContext
        mode = if (mode == wanted) OFF else wanted
        song = NowPlaying.read(c)?.let { it.title + "\n" + it.artist }.orEmpty()
        main.removeCallbacks(watch)
        if (mode != OFF) main.post(watch)
    }

    private val watch: Runnable = object : Runnable {
        override fun run() {
            val c = app ?: return
            if (mode == OFF) return
            var next = 400L
            val t = NowPlaying.read(c)
            if (t != null) {
                val now = t.title + "\n" + t.artist
                // "once" belongs to the song it was tapped on; "loop" follows whatever is chosen
                if (mode == ONCE && now != song) { mode = OFF; return }
                val left = t.length - t.position
                val time = android.os.SystemClock.elapsedRealtime()
                if (t.playing && t.length > 5_000L && time - jumpedAt > 4_000L) {
                    if (left <= END) {
                        jumpedAt = time
                        t.controller?.transportControls?.seekTo(0L) ?: TarxPlayer.seek(0L)
                        if (mode == ONCE) { mode = OFF; return }
                    } else next = minOf(next, maxOf(100L, left - END))
                }
            }
            main.postDelayed(this, next)
        }
    }
}
