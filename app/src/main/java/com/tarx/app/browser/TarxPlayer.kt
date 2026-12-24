package com.tarx.app.browser

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Music and video from YouTube in a hidden browser pane. Nothing shows until the user opens the player. */
object TarxPlayer {
    /** A song is loaded, so media commands belong to this player. */
    @Volatile var active = false
        private set
    private var appContext: Context? = null
    private val main = Handler(Looper.getMainLooper())

    private const val START = """(function(){
        var v=document.querySelector('video');
        if(!v){var a=document.querySelector('a[href^="/watch?v="]');if(a&&location.pathname==='/results')a.click();return 'wait'}
        if(document.querySelector('.ad-showing'))return 'wait';
        var u=document.querySelector('.ytp-unmute');if(u)u.click();
        v.muted=false;
        if(v.paused){var p=v.play();if(p&&p.catch)p.catch(function(){})}
        return (!v.paused&&v.currentTime>0.3)?'playing':'wait'})()"""

    private const val NEXT = """(function(){
        var b=document.querySelector('.ytp-next-button,[aria-label="Next video"]');
        if(b){b.click();return}
        var cur=new URLSearchParams(location.search).get('v');
        var a=Array.from(document.querySelectorAll('a[href*="/watch?v="]')).find(function(x){return x.href.indexOf(cur)<0});
        if(a)a.click()})()"""

    private suspend fun space(ctx: Context): BrowserWorkspace? {
        // The activity may be in the background: the hidden pane still loads and plays, so Tarx is not brought forward.
        BrowserVoice.space?.let { return it }
        runCatching {
            ctx.startActivity(Intent(ctx, com.tarx.app.ui.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
        repeat(24) { delay(250); BrowserVoice.space?.let { return it } }
        return null
    }

    private suspend fun js(pane: AiPane, code: String): String = withTimeoutOrNull(2_000L) {
        suspendCancellableCoroutine<String> { c -> pane.js(code) { if (c.isActive) c.resume(it) } }
    }.orEmpty()

    /** Loads YouTube in the hidden pane ahead of time, so the first song reuses its cached scripts. */
    fun warm() {
        main.post {
            val pane = BrowserVoice.space?.player ?: return@post
            if (active || (pane.url.isNotEmpty() && pane.url != "about:blank")) return@post
            pane.show("Web")
            pane.go("https://m.youtube.com")
        }
    }

    /** Plays the video [id], or the first result for [query]. True once sound is really running. */
    suspend fun play(ctx: Context, id: String?, query: String): Boolean = withContext(Dispatchers.Main) {
        val s = space(ctx) ?: return@withContext false
        appContext = ctx.applicationContext
        val pane = s.player
        val before = pane.url
        active = true
        PlayerService.send(ctx, PlayerService.PLAYING, query)
        pane.show("Web")
        pane.go(if (id != null) "https://m.youtube.com/watch?v=$id" else "https://m.youtube.com/results?search_query=" + Uri.encode(query))
        var waited = 0
        // With a new video id the check below already rejects the old song, so only searches and replays wait.
        if (id == null || before.toString().contains(id)) {
            while (pane.url == before && waited < 2_000) { delay(100); waited += 100 }
            delay(400)   // the previous song must not be taken for the new one
        }
        repeat(150) {
            // with a known id, only that video counts, so the old song is never taken for the new one
            val here = id == null || js(pane, "location.href").contains(id)
            if (here && js(pane, START).contains("playing")) return@withContext true
            delay(100)
        }
        false
    }

    /** play, pause, stop, next or previous. Null for anything else. Safe from any thread. */
    fun control(action: String): String? {
        val act = action.trim().lowercase()
        val said = when (act) {
            "play", "resume" -> "Playing now."
            "pause" -> "Paused."
            "play_pause", "toggle" -> "Done."
            "next" -> "Skipped to the next video."
            "previous", "prev" -> "Went back to the previous video."
            "stop" -> "Stopped."
            else -> return null
        }
        main.post {
            if (act == "stop") { stop(); return@post }
            val pane = BrowserVoice.space?.player ?: return@post
            val code = when (act) {
                "play", "resume" -> "var v=document.querySelector('video');if(v)v.play()"
                "pause" -> "var v=document.querySelector('video');if(v)v.pause()"
                "play_pause", "toggle" -> "var v=document.querySelector('video');if(v){v.paused?v.play():v.pause()}"
                "next" -> NEXT
                else -> "history.back()"
            }
            pane.js(code) {}
            appContext?.let { PlayerService.send(it, if (act == "pause") PlayerService.PAUSED else PlayerService.PLAYING, null) }
        }
        return said
    }

    /** Ends playback and the notification. Safe from any thread. */
    fun stop() {
        if (!active) return
        active = false
        main.post {
            BrowserVoice.space?.let { it.closeShownPlayer(); it.player.js("location.replace('about:blank')") {} }
            appContext?.let { it.stopService(Intent(it, PlayerService::class.java)) }
        }
    }
}
