package com.tarx.app.browser

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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

    /** "Tarx direct": a 1 px web view of its own, so no activity or other app is needed. */
    private var ghost: android.webkit.WebView? = null
    /** Raised by every new song and by stop: an older load that is still waiting must give up. */
    @Volatile private var turn = 0

    private fun ghost(ctx: Context): android.webkit.WebView? {
        ghost?.let { return it }
        val app = ctx.applicationContext
        if (!android.provider.Settings.canDrawOverlays(app)) return null
        return runCatching {
            val w = android.webkit.WebView(app)
            w.settings.javaScriptEnabled = true
            w.settings.domStorageEnabled = true
            w.settings.mediaPlaybackRequiresUserGesture = false
            w.webViewClient = object : android.webkit.WebViewClient() {
                // Without this, Android kills the whole app when the web view's process dies.
                override fun onRenderProcessGone(view: android.webkit.WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                    if (ghost === view) { ghost = null; turn++; stop() }
                    runCatching { app.getSystemService(android.view.WindowManager::class.java).removeView(view); view.destroy() }
                    return true
                }
            }
            AdBlock.install(w)
            val lp = android.view.WindowManager.LayoutParams(1, 1,
                android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                android.graphics.PixelFormat.TRANSLUCENT)
            app.getSystemService(android.view.WindowManager::class.java).addView(w, lp)
            loadShell(w)
            ghost = w
            w
        }.getOrNull()
    }

    /** One embedded player that stays loaded: a new song is only loadVideoById, no page reload. */
    private const val SHELL = """<!doctype html><html><body style="margin:0"><div id="p"></div><script>
var P,ready=false,want=null,held=null,err=0,dead=0;
function onYouTubeIframeAPIReady(){P=new YT.Player('p',{width:320,height:180,playerVars:{autoplay:1,playsinline:1},events:{
onReady:function(){ready=true;if(want)tarxLoad(want)},onStateChange:function(e){if(held&&e.data===1){P.pauseVideo();P.seekTo(0,true)}},onError:function(e){err=e.data}}})}
function tarxLoad(id){var pre=held===id&&!err;held=null;want=id;err=0;if(ready){P.unMute();if(pre)P.playVideo();else P.loadVideoById(id)}}
function tarxPrep(id){if(!ready||held===id||(want&&!held&&P.getPlayerState()!==0))return;want=id;held=id;err=0;P.mute();P.loadVideoById(id)}
function tarxStop(){want=null;held=null;if(ready)P.stopVideo()}
function tarxState(id){if(dead)return 'error';if(err)return 'error'+err;if(!ready)return 'wait';var d=P.getVideoData();
return d&&d.video_id===id&&P.getPlayerState()===1&&P.getCurrentTime()>0.05?'playing':'wait'}
</script><script src="https://www.youtube.com/iframe_api" onerror="dead=1"></script></body></html>"""

    private var embedded = false
    private var current: String? = null

    private fun loadShell(w: android.webkit.WebView) {
        embedded = true
        w.loadDataWithBaseURL("https://com.tarx.app/", SHELL, "text/html", "utf-8", null)
    }

    /** Buffers [id] muted and paused while the command is still being said. Never interrupts a loaded song. */
    fun prepare(ctx: Context, id: String) {
        main.post {
            if (!com.tarx.app.assistant.SongPlay.direct(ctx)) return@post
            if (FastPlayer.usable()) { FastPlayer.prepare(ctx, id); return@post }
            if (ctx.getSharedPreferences("song_noembed", Context.MODE_PRIVATE).getBoolean(id, false)) return@post
            val w = ghost(ctx) ?: return@post
            if (embedded) w.evaluateJavascript("window.tarxPrep&&tarxPrep('$id')", null)
        }
    }

    fun playAsync(ctx: Context, id: String?, query: String) {
        kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch { play(ctx, id, query) }
    }

    private suspend fun playGhost(ctx: Context, w: android.webkit.WebView, id: String?, query: String): Boolean {
        appContext = ctx.applicationContext
        val mine = ++turn
        val noEmbed = ctx.getSharedPreferences("song_noembed", Context.MODE_PRIVATE)
        BrowserVoice.space?.player?.js("var v=document.querySelector('video');if(v)v.pause()") {}
        active = true
        PlayerService.send(ctx, PlayerService.PLAYING, query)
        suspend fun run(code: String) = withTimeoutOrNull(2_000L) {
            suspendCancellableCoroutine<String> { c -> w.evaluateJavascript(code) { if (c.isActive) c.resume(it.orEmpty()) } }
        }.orEmpty()
        current = id
        if (id != null && !noEmbed.getBoolean(id, false)) {
            if (!embedded) loadShell(w)
            run("window.tarxLoad?tarxLoad('$id'):0")
            for (i in 0 until 80) {
                if (mine != turn) return true   // a newer song (or stop) took over
                // the shell may still be loading: keep handing it the id until it has taken it
                val state = run("window.tarxState?(want==='$id'?tarxState('$id'):(tarxLoad('$id'),'wait')):'wait'")
                if (state.contains("playing")) return true
                if (state.contains("error")) {   // use the full watch page; 101/150 = this video never embeds
                    if (state.contains("101") || state.contains("150")) noEmbed.edit().putBoolean(id, true).apply()
                    break
                }
                delay(50)
            }
        }
        if (mine != turn) return true
        embedded = false
        run("window.__tarxOld=1")
        w.loadUrl(if (id != null) "https://m.youtube.com/watch?v=$id" else "https://m.youtube.com/results?search_query=" + Uri.encode(query))
        repeat(150) {
            if (mine != turn) return true
            // the old page still carries the marker, so its song is never taken for the new one
            if (run("window.__tarxOld?'old':location.href").let { u -> !u.contains("old") && (id == null || u.contains(id)) } &&
                run(START).contains("playing")) return true
            delay(100)
        }
        return false
    }

    private fun quietWeb() {
        ghost?.let { if (embedded) it.evaluateJavascript("window.tarxStop&&tarxStop()", null) else loadShell(it) }
        BrowserVoice.space?.player?.js("var v=document.querySelector('video');if(v)v.pause()") {}
    }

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
    fun warm(ctx: Context? = null) {
        main.post {
            if (ctx != null && com.tarx.app.assistant.SongPlay.direct(ctx)) { FastPlayer.warm(ctx); ghost(ctx); return@post }
            val pane = BrowserVoice.space?.player ?: return@post
            if (active || (pane.url.isNotEmpty() && pane.url != "about:blank")) return@post
            pane.show("Web")
            pane.go("https://m.youtube.com")
        }
    }

    /** Plays the video [id], or the first result for [query]. True once sound is really running. */
    suspend fun play(ctx: Context, id: String?, query: String): Boolean = withContext(Dispatchers.Main) {
        val direct = com.tarx.app.assistant.SongPlay.direct(ctx)
        if (direct && id != null && FastPlayer.usable()) {
            val mine = ++turn
            appContext = ctx.applicationContext
            active = true
            fun announce() { quietWeb(); PlayerService.send(ctx, PlayerService.PLAYING, query) }
            // A buffered song starts first; silencing the web player and posting the notification follow.
            val ready = FastPlayer.ready(id)
            if (!ready) announce()
            if (FastPlayer.play(ctx, id) { mine == turn }) {
                if (mine == turn) { current = id; if (ready) announce() }
                return@withContext true
            }
            if (mine != turn) return@withContext true
        }
        FastPlayer.stop()   // the web player takes this one
        if (direct) ghost(ctx)?.let { return@withContext playGhost(ctx, it, id, query) }
        // Leaving direct mode: drop the background view so two songs never overlap.
        ghost?.let { g -> runCatching { g.context.getSystemService(android.view.WindowManager::class.java).removeView(g); g.destroy() }; ghost = null }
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
            if (FastPlayer.active) {
                if (act != "next" && act != "previous" && act != "prev") {
                    FastPlayer.control(act)
                    appContext?.let { PlayerService.send(it, if (act == "pause") PlayerService.PAUSED else PlayerService.PLAYING, null) }
                    return@post
                }
                FastPlayer.stop()   // next / previous need the watch page's list
                appContext?.let { ghost(it) }
            }
            val g = ghost
            val pane = BrowserVoice.space?.player
            if (g == null && pane == null) return@post
            val code = when (act) {
                "play", "resume" -> "var v=document.querySelector('video');if(v)v.play()"
                "pause" -> "var v=document.querySelector('video');if(v)v.pause()"
                "play_pause", "toggle" -> "var v=document.querySelector('video');if(v){v.paused?v.play():v.pause()}"
                "next" -> NEXT
                else -> "history.back()"
            }
            if (g != null && embedded) {
                when (act) {
                    "play", "resume" -> g.evaluateJavascript("P.playVideo()", null)
                    "pause" -> g.evaluateJavascript("P.pauseVideo()", null)
                    "play_pause", "toggle" -> g.evaluateJavascript("P.getPlayerState()===1?P.pauseVideo():P.playVideo()", null)
                    else -> current?.let { id ->   // next / previous need the watch page's own list
                        embedded = false
                        g.loadUrl("https://m.youtube.com/watch?v=$id")
                        if (act == "next") main.postDelayed({ g.evaluateJavascript(NEXT, null) }, 3_000L)
                    }
                }
            } else if (g != null) g.evaluateJavascript(code, null) else pane?.js(code) {}
            appContext?.let { PlayerService.send(it, if (act == "pause") PlayerService.PAUSED else PlayerService.PLAYING, null) }
        }
        return said
    }

    /** The app window closed: the background player keeps going, only a song in the window's own pane ends. */
    fun activityGone() { if (ghost == null && !FastPlayer.active) stop() }

    /** Ends playback and the notification. Safe from any thread. */
    fun stop() {
        if (!active) return
        turn++
        active = false
        FastPlayer.stop()
        main.post {
            ghost?.let { if (embedded) it.evaluateJavascript("window.tarxStop&&tarxStop()", null) else loadShell(it) }
            BrowserVoice.space?.let { it.closeShownPlayer(); it.player.js("location.replace('about:blank')") {} }
            appContext?.let { it.stopService(Intent(it, PlayerService::class.java)) }
        }
    }
}
