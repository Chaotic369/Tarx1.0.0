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
            // The view is 1 px: without this Android may drop its process while nothing is playing.
            if (android.os.Build.VERSION.SDK_INT >= 26) w.setRendererPriorityPolicy(android.webkit.WebView.RENDERER_PRIORITY_IMPORTANT, false)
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
    private const val SHELL = """<!doctype html><html><body style="margin:0"><div id="p"></div><div id="q"></div><script>
var P,Q,ready=false,want=null,held=null,err=0,dead=0,cued=null,ramp=0;
function make(el,done){return new YT.Player(el,{width:320,height:180,playerVars:{autoplay:1,playsinline:1},events:{onReady:done,
onStateChange:function(e){var t=e.target;if(t===P){if(held&&e.data===1){t.pauseVideo();t.seekTo(0,true)}if(e.data===0&&cued)tarxCross(cued,300)}else if(cued&&!ramp&&e.data===1){t.pauseVideo();t.seekTo(0,true)}},
onError:function(e){if(e.target===P)err=e.data;else cued=null}}})}
function onYouTubeIframeAPIReady(){P=make('p',function(){ready=true;P.ok=true;if(want)tarxLoad(want)});Q=make('q',function(){Q.ok=true;if(cued)tarxCue(cued)})}
function settle(){if(!ramp)return;clearInterval(ramp);ramp=0;Q.stopVideo();Q.setVolume(100);P.setVolume(100);loadQ()}
function tarxLoad(id){if(cued===id&&Q&&Q.ok&&tarxCross(id,120))return;var pre=held===id&&!err;held=null;want=id;err=0;if(ready){settle();P.unMute();P.setVolume(100);if(pre)P.playVideo();else P.loadVideoById(id)}}
function tarxPrep(id){if(!ready||held===id)return;if(want&&!held&&P.getPlayerState()!==0){if(cued!==id&&Q&&Q.ok)tarxCue(id);return}want=id;held=id;err=0;P.mute();P.loadVideoById(id)}
function tarxCue(id){cued=id;if(!ramp)loadQ()}
function loadQ(){if(cued&&Q&&Q.ok){Q.mute();Q.loadVideoById(cued)}}
function tarxCross(id,ms){if(cued!==id||!Q||!Q.ok)return false;settle();var o=P;P=Q;Q=o;cued=null;want=id;held=null;err=0;
P.setVolume(0);P.unMute();P.playVideo();var t0=0,w0=Date.now();
// the old song stays loud until the new one is really audible, then an equal-power fade
ramp=setInterval(function(){if(!t0){if(P.getPlayerState()!==1&&Date.now()-w0<2500)return;t0=Date.now()}var k=Math.min(1,(Date.now()-t0)/ms);P.setVolume(Math.round(100*Math.sin(k*1.5708)));Q.setVolume(Math.round(100*Math.cos(k*1.5708)));if(k>=1)settle()},50);return true}
function tarxPause(){if(!ready){want=null;return}settle();if(P.getPlayerState()!==1&&P.getCurrentTime()<0.5)held=want;P.pauseVideo()}
function tarxPlay(){if(!ready)return;held=null;P.unMute();P.playVideo()}
function tarxStop(){want=null;held=null;cued=null;settle();if(ready){P.stopVideo();if(Q&&Q.ok)Q.stopVideo()}}
setInterval(function(){if(!ready||!cued||ramp||held||P.getPlayerState()!==1)return;var d=P.getDuration();if(d>30&&d-P.getCurrentTime()<=6)tarxCross(cued,5000)},300);
function tarxHas(id){if(!ready||err||held||want!==id)return false;var d=P.getVideoData(),s=P.getPlayerState();return !!d&&d.video_id===id&&(s===1||s===2||s===3)}
function tarxState(id){if(dead)return 'error';if(err)return 'error'+err;if(!ready)return 'wait';var d=P.getVideoData();
return d&&d.video_id===id&&P.getPlayerState()===1&&P.getCurrentTime()>0.05?'playing':'wait'}
</script><script src="https://www.youtube.com/iframe_api" onerror="dead=1"></script></body></html>"""

    // ---------- what plays next: auto change is always on ----------
    private val history = ArrayList<String>()
    private val upcoming = ArrayList<String>()
    private var songNow = ""
    private var switchedAt = 0L
    private var filling = false
    private var filledAt = 0L
    private var stalledSince = 0L
    private var wantNext = false

    /** Called whenever the player reports its video: keeps the next one lined up. Main thread. */
    fun onSong(id: String) {
        if (id.isEmpty() || id == songNow) return
        // just after a switch the old video may still be reported
        if (id == history.lastOrNull() && android.os.SystemClock.elapsedRealtime() - switchedAt < 5_000L) return
        if (songNow.isNotEmpty()) history.add(songNow)
        songNow = id; current = id; wantNext = false
        upcoming.removeAll { it == id || it in history }
        cueNext()
        if (upcoming.size < 3) fill(id)
    }

    private fun cueNext() {
        val next = upcoming.firstOrNull() ?: return
        val c = appContext
        if (c != null && exo(c)) FastPlayer.prepare(c, next)
        else if (embedded) ghost?.evaluateJavascript("window.tarxCue&&tarxCue('$next')", null)
    }

    /** YouTube's own mix for this song, read in the background. */
    private fun fill(id: String) {
        if (filling) return
        filling = true; filledAt = android.os.SystemClock.elapsedRealtime()
        Thread {
            val found = if (id.startsWith("sv:")) runCatching { FastPlayer.saavnMore(id) }.getOrDefault(emptyList()) else runCatching {
                val c = java.net.URL("https://www.youtube.com/youtubei/v1/next?prettyPrint=false").openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 4000; c.readTimeout = 4000; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                val body = """{"context":{"client":{"clientName":"WEB","clientVersion":"2.20261201.00.00","hl":"en","gl":"IN"}},"videoId":"$id","playlistId":"RD$id"}"""
                c.outputStream.use { it.write(body.toByteArray()) }
                val text = try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
                Regex("\"(?:playlistPanelVideoRenderer|compactVideoRenderer)\":\\{.{0,3000}?\"videoId\":\"([\\w-]{11})\"|\"contentId\":\"([\\w-]{11})\"", RegexOption.DOT_MATCHES_ALL)
                    .findAll(text).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.distinct().take(20).toList()
            }.getOrDefault(emptyList())
            val list = found.ifEmpty { com.tarx.app.browser.MoreSongs.like(PlayerService.current()?.artist.orEmpty()) }
            main.post {
                filling = false
                if (!active) return@post
                if (songNow != id) { if (upcoming.isEmpty()) fill(songNow); return@post }
                var fresh = list.filter { it != id && it !in history && it !in upcoming }
                // everything in the mix was already heard: repeat older ones rather than stop
                if (fresh.isEmpty() && upcoming.isEmpty()) fresh = list.filter { it != id && it !in history.takeLast(5) }
                upcoming.addAll(fresh)
                cueNext()
                if (wantNext && upcoming.isNotEmpty()) { wantNext = false; step(true) }
                else if (wantNext) { wantNext = false; if (!exo(appContext ?: return@post)) pageNext() }
            }
        }.start()
    }

    /** Moves to the next or previous song with a short fade. False when nothing is lined up. Main thread. */
    private fun step(forward: Boolean): Boolean {
        val native = appContext?.let { exo(it) } == true
        val g = ghost
        if (g == null && !native) return false
        val id = (if (forward) upcoming.removeFirstOrNull() else history.removeLastOrNull())
        if (id == null) {
            // Nothing lined up yet: fetch the mix, then move on. No slow page reload.
            if (forward && songNow.isNotEmpty()) { wantNext = true; fill(songNow); return true }
            return false
        }
        if (songNow.isNotEmpty()) { if (forward) history.add(songNow) else upcoming.add(0, songNow) }
        songNow = id; current = id; switchedAt = android.os.SystemClock.elapsedRealtime()
        if (!native && embedded) { g?.evaluateJavascript("tarxCross('$id',300)||tarxLoad('$id')", null); cueNext() }
        else appContext?.let { c ->
            kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch {
                // a song that will not play is passed over, at most three in a row
                if (!play(c, id, "Music") && songNow == id && skipped++ < 3) step(true) else skipped = 0
            }
        }
        if (upcoming.size < 3) fill(id)
        return true
    }

    /** Last resort when no mix came back: the watch page's own next button. */
    private fun pageNext() {
        val g = ghost ?: return
        val id = current ?: return
        embedded = false
        g.loadUrl("https://m.youtube.com/watch?v=$id")
        main.postDelayed({ g.evaluateJavascript(NEXT, null) }, 1_500L)
    }

    private var skipped = 0
    private var skipAt = 0L

    /** The same song asked again while it is loaded resumes where it is; it never starts over. */
    private suspend fun resumed(ctx: Context, id: String): Boolean {
        if (!active || id != current) return false
        val held = if (exo(ctx)) FastPlayer.holding(id) else ghost?.takeIf { embedded }?.let { w ->
            withTimeoutOrNull(500L) {
                suspendCancellableCoroutine<String> { c -> w.evaluateJavascript("window.tarxHas?tarxHas('$id'):false") { if (c.isActive) c.resume(it.orEmpty()) } }
            } == "true"
        } == true
        if (held) control("play")
        return held
    }

    /** A song that ended or cannot be played moves on by itself. Called with each status poll. */
    fun tick() {
        val g = ghost ?: return
        if (!active) return
        val t = android.os.SystemClock.elapsedRealtime()
        if (upcoming.isEmpty() && songNow.isNotEmpty() && t - filledAt > 10_000L) fill(songNow)
        // a song that never starts: push it once more, then move on (a paused song is left alone)
        if (embedded) g.evaluateJavascript("window.P&&P.getPlayerState&&!held&&want?P.getPlayerState():1") { raw ->
            val state = raw?.toIntOrNull() ?: 1
            val now = android.os.SystemClock.elapsedRealtime()
            if (state != -1 && state != 5 && state != 3) stalledSince = 0L
            else if (stalledSince == 0L) stalledSince = now
            else if (now - stalledSince > 15_000L && state != 3) { stalledSince = 0L; control("next") }
            else if (now - stalledSince > 4_000L) g.evaluateJavascript("P.playVideo()", null)
        }
        val code = if (embedded) "window.P&&P.getPlayerState?(!held&&(err>0||P.getPlayerState()===0)):false"
            else "(function(){var v=document.querySelector('video');return !!(v&&v.ended)})()"
        g.evaluateJavascript(code) { if (it == "true" && android.os.SystemClock.elapsedRealtime() - switchedAt > 5_000L) { switchedAt = android.os.SystemClock.elapsedRealtime(); control("next") } }
    }

    private var embedded = false
    private var current: String? = null

    private fun loadShell(w: android.webkit.WebView) {
        embedded = true
        w.loadDataWithBaseURL("https://com.tarx.app/", SHELL, "text/html", "utf-8", null)
    }

    /** "Exo Instant" chosen in Settings: only the native player is used. */
    private fun exo(ctx: Context) = (FastPlayer.available && com.tarx.app.assistant.Defaults.music(ctx) == "exo")
        .also { FastPlayer.exclusive = it }

    fun saavn(ctx: Context) = exo(ctx) && com.tarx.app.assistant.Defaults.exoSaavn(ctx)

    private fun dropGhost() {
        ghost?.let { g -> runCatching { g.context.getSystemService(android.view.WindowManager::class.java).removeView(g); g.destroy() } }
        ghost = null
    }

    private suspend fun playExo(ctx: Context, id: String?, query: String): Boolean {
        appContext = ctx.applicationContext
        val mine = ++turn
        dropGhost()
        BrowserVoice.space?.player?.js("var v=document.querySelector('video');if(v)v.pause()") {}
        if (id == null) return false
        active = true
        current = id
        FastPlayer.onEnded = { control("next") }
        PlayerService.send(ctx, PlayerService.PLAYING, query, id)
        val ok = FastPlayer.play(ctx, id) { mine == turn }
        if (mine != turn) return true
        // cued only after this song has taken its buffered player, so the next one cannot push it out
        if (ok) { onSong(id); cueNext() } else PlayerService.send(ctx, PlayerService.PAUSED, null)
        return ok
    }

    /** Buffers [id] muted and paused while the command is still being said. Never interrupts a loaded song. */
    fun prepare(ctx: Context, id: String) {
        main.post {
            if (exo(ctx)) { FastPlayer.prepare(ctx, id); return@post }
            if (!com.tarx.app.assistant.SongPlay.direct(ctx)) return@post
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
        PlayerService.send(ctx, PlayerService.PLAYING, query, id)
        suspend fun run(code: String) = withTimeoutOrNull(2_000L) {
            suspendCancellableCoroutine<String> { c -> w.evaluateJavascript(code) { if (c.isActive) c.resume(it.orEmpty()) } }
        }.orEmpty()
        current = id
        if (id != null && !noEmbed.getBoolean(id, false)) {
            if (!embedded) loadShell(w)
            run("window.tarxLoad?tarxLoad('$id'):0")
            for (i in 0 until 200) {
                if (mine != turn) return true   // a newer song (or stop) took over
                // the shell may still be loading: keep handing it the id until it has taken it
                val state = run("window.tarxState?(want==='$id'?tarxState('$id'):(tarxLoad('$id'),'wait')):'wait'")
                if (state.contains("playing")) return true
                if (state.contains("error")) {   // use the full watch page; 101/150 = this video never embeds
                    if (state.contains("101") || state.contains("150")) noEmbed.edit().putBoolean(id, true).apply()
                    break
                }
                delay(20)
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
            if (ctx != null && exo(ctx)) { FastPlayer.warm(ctx); return@post }
            if (ctx != null && com.tarx.app.assistant.SongPlay.direct(ctx)) { ghost(ctx); return@post }
            val pane = BrowserVoice.space?.player ?: return@post
            if (active || (pane.url.isNotEmpty() && pane.url != "about:blank")) return@post
            pane.show("Web")
            pane.go("https://m.youtube.com")
        }
    }

    /** Plays the video [id], or the first result for [query]. True once sound is really running. */
    suspend fun play(ctx: Context, id: String?, query: String): Boolean = withContext(Dispatchers.Main) {
        if (id != null && resumed(ctx, id)) return@withContext true
        val direct = com.tarx.app.assistant.SongPlay.direct(ctx)
        if (exo(ctx)) return@withContext playExo(ctx, id, query)
        FastPlayer.stop()
        // Otherwise everything plays in Tarx's own browser.
        if (direct) ghost(ctx)?.let {
            val ok = playGhost(ctx, it, id, query)
            if (!ok) PlayerService.send(ctx, PlayerService.PAUSED, null)
            return@withContext ok
        }
        // Leaving direct mode: drop the background view so two songs never overlap.
        ghost?.let { g -> runCatching { g.context.getSystemService(android.view.WindowManager::class.java).removeView(g); g.destroy() }; ghost = null }
        val s = space(ctx) ?: return@withContext false
        appContext = ctx.applicationContext
        val pane = s.player
        val before = pane.url
        active = true
        PlayerService.send(ctx, PlayerService.PLAYING, query, id)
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
        PlayerService.send(ctx, PlayerService.PAUSED, null)
        false
    }

    /** A slow network can start a song after [play] gave up: brief check before falling back to the next result. */
    suspend fun startedLate(ctx: Context, id: String?, query: String): Boolean = withContext(Dispatchers.Main) {
        val mine = turn
        val checks = if (exo(ctx)) 2 else 4
        repeat(checks) {
            if (mine != turn || !active) return@withContext false
            val moving = withTimeoutOrNull(400L) {
                suspendCancellableCoroutine<Boolean> { c ->
                    status { now, position, _, paused -> if (c.isActive) c.resume((id == null || now == id) && !paused && position > 250L) }
                }
            } == true
            if (moving) { PlayerService.send(ctx, PlayerService.PLAYING, query, id); return@withContext true }
            delay(250)
        }
        false
    }

    private fun onPage(code: String, done: (String) -> Unit) {
        val g = ghost
        if (g != null) g.evaluateJavascript(code) { done(it.orEmpty()) } else BrowserVoice.space?.player?.js(code) { done(it) }
    }

    /** Video id, position and length in ms, and whether it is paused. Main thread. */
    fun status(done: (String, Long, Long, Boolean) -> Unit) = if (FastPlayer.active) FastPlayer.status(done) else onPage(
        "(function(){if(window.tarxState&&window.P&&P.getCurrentTime){var d=P.getVideoData();return [d?d.video_id:'',P.getCurrentTime()||0,P.getDuration()||0,P.getPlayerState()!==1&&P.getPlayerState()!==3]}" +
            "var v=document.querySelector('video');return v?[new URLSearchParams(location.search).get('v')||'',v.currentTime||0,v.duration||0,v.paused]:null})()"
    ) { raw ->
        runCatching {
            val a = org.json.JSONArray(raw)
            done(a.optString(0), (a.optDouble(1, 0.0) * 1000).toLong(), (a.optDouble(2, 0.0) * 1000).toLong(), a.optBoolean(3))
        }
    }

    fun seek(ms: Long) {
        if (FastPlayer.active) { FastPlayer.seek(ms); return }
        val at = ms / 1000.0
        onPage("if(window.tarxState&&window.P&&P.seekTo)P.seekTo($at,true);else{var v=document.querySelector('video');if(v)v.currentTime=$at}") {}
    }

    /** The answer to "what audio quality is playing". */
    fun qualityAnswer(): String = if (!active) "Nothing is playing in Tarx. The YouTube app and Spotify do not tell Tarx their quality."
        else FastPlayer.playingQuality?.let { "Playing $it." }
            ?: "The quality is not available for this song. Tarx direct leaves it to YouTube; Exo Instant can show it."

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
        if (act == "next") {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - skipAt < 700L) return said
            skipAt = now
        }
        if (act == "pause") turn++   // a load still in progress gives up
        main.post {
            if (act == "stop") { stop(); return@post }
            if (FastPlayer.active) {
                if (act != "next" && act != "previous" && act != "prev") {
                    FastPlayer.control(act)
                    appContext?.let { PlayerService.send(it, if (act == "pause") PlayerService.PAUSED else PlayerService.PLAYING, null) }
                    return@post
                }
                if (appContext?.let { exo(it) } == true) { step(act == "next"); return@post }
                FastPlayer.stop()   // next / previous need the watch page's list
                appContext?.let { ghost(it) }
            }
            if (act == "next" && step(true) || (act == "previous" || act == "prev") && step(false)) {
                appContext?.let { PlayerService.send(it, PlayerService.PLAYING, null) }
                return@post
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
                    "play", "resume" -> g.evaluateJavascript("tarxPlay()", null)
                    "pause" -> g.evaluateJavascript("tarxPause()", null)
                    "play_pause", "toggle" -> g.evaluateJavascript("P.getPlayerState()===1?P.pauseVideo():P.playVideo()", null)
                    else -> current?.let { id ->   // next / previous need the watch page's own list
                        embedded = false
                        g.loadUrl("https://m.youtube.com/watch?v=$id")
                        if (act == "next") main.postDelayed({ g.evaluateJavascript(NEXT, null) }, 1_500L)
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
        history.clear(); upcoming.clear(); songNow = ""; wantNext = false
        FastPlayer.stop()
        main.post {
            ghost?.let { if (embedded) it.evaluateJavascript("window.tarxStop&&tarxStop()", null) else loadShell(it) }
            BrowserVoice.space?.let { it.closeShownPlayer(); it.player.js("location.replace('about:blank')") {} }
            appContext?.let { it.stopService(Intent(it, PlayerService::class.java)) }
        }
    }
}
