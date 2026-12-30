package com.tarx.app.browser

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager

/** Fetches the playing song's lyrics before anyone taps, so the card opens with them. */
object LyricsPrefetch {
    private var last = ""
    private var started = false

    fun start(c: Context) {
        if (started) return
        started = true
        val app = c.applicationContext
        val main = Handler(Looper.getMainLooper())
        val power = app.getSystemService(PowerManager::class.java)
        main.post(object : Runnable {
            override fun run() {
                if (power.isInteractive) runCatching {
                    val t = NowPlaying.read(app)
                    if (t != null && t.playing && t.length > 0L && t.title + t.artist != last) {
                        last = t.title + t.artist
                        val video = if (t.controller == null) PlayerService.videoId.takeUnless { it.startsWith("sv:") }.orEmpty() else ""
                        Thread {
                            runCatching { Lyrics.find(t.title, t.artist, t.length / 1000L, video) }
                                .onFailure { main.postDelayed({ last = "" }, 15_000L) }   // no network: try again
                        }.start()
                    }
                }
                main.postDelayed(this, 1500L)
            }
        })
    }
}
