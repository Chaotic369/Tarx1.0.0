package com.tarx.app.browser

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.stream.DeliveryMethod

/**
 * Native audio, no web view. Two players: one plays, the spare buffers the next song while it is still being said.
 * Stream addresses come from NewPipeExtractor (unofficial); any failure falls back to the web player.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object FastPlayer {
    private class Stream(val url: String, val until: Long)
    private val main = Handler(Looper.getMainLooper())
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).build()
    private val ready = ConcurrentHashMap<String, Stream>()
    private val running = ConcurrentHashMap<String, Deferred<Stream?>>()
    @Volatile private var fails = 0
    @Volatile private var failedAt = 0L
    @Volatile private var warmed = false
    @Volatile private var disk: android.content.SharedPreferences? = null
    private var keeper: Job? = null
    private const val RECENT = 8

    // main thread only
    private var now: ExoPlayer? = null
    private var spare: ExoPlayer? = null
    private var nowId: String? = null
    private var spareId: String? = null

    /** A song is held by this player, so media commands belong to it. */
    @Volatile var active = false
        private set

    /** Off for 10 minutes after 3 failures in a row, so a YouTube change does not slow every song. */
    fun usable() = fails < 3 || SystemClock.elapsedRealtime() - failedAt > 600_000L

    private object Net : Downloader() {
        override fun execute(request: Request): Response {
            val data = request.dataToSend()
            val body = data?.toRequestBody() ?: if (request.httpMethod() == "POST") ByteArray(0).toRequestBody() else null
            val b = okhttp3.Request.Builder().url(request.url()).method(request.httpMethod(), body)
                .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; rv:128.0) Gecko/20100101 Firefox/128.0")
            for ((name, values) in request.headers()) { b.removeHeader(name); values.forEach { b.addHeader(name, it) } }
            http.newCall(b.build()).execute().use { r ->
                if (r.code == 429) throw ReCaptchaException("rate limited", request.url())
                return Response(r.code, r.message, r.headers.toMultimap(), r.body?.string(), r.request.url.toString())
            }
        }
    }
    private val started: Unit by lazy { NewPipe.init(Net) }

    /** Stream addresses are also kept on disk, so a replayed song is instant after a restart. */
    private fun cached(id: String): Stream? {
        val s = ready[id] ?: disk?.getString(id, null)?.let { v ->
            v.substringBefore('|').toLongOrNull()?.let { Stream(v.substringAfter('|'), it) }
        }?.also { ready[id] = it }
        return s?.takeIf { it.until > System.currentTimeMillis() }
    }

    private fun keep(id: String, s: Stream) {
        ready[id] = s
        disk?.let { d -> val e = d.edit(); if (d.all.size > 40) e.clear(); e.putString(id, "${s.until}|${s.url}").apply() }
    }

    private fun forget(id: String) { ready.remove(id); running.remove(id); disk?.edit()?.remove(id)?.apply() }

    private fun open(c: Context) { if (disk == null) disk = c.applicationContext.getSharedPreferences("fast_streams", Context.MODE_PRIVATE) }

    @Synchronized
    private fun fetch(id: String, countFailure: Boolean = true): Deferred<Stream?> {
        cached(id)?.let { return CompletableDeferred(it) }
        running[id]?.takeIf { !it.isCompleted }?.let { return it }
        return io.async {
            val found = runCatching {
                started
                val ex = ServiceList.YouTube.getStreamExtractor("https://www.youtube.com/watch?v=$id")
                ex.fetchPage()
                val all = ex.audioStreams.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
                val pick = all.filter { it.averageBitrate <= 160 }.maxByOrNull { it.averageBitrate } ?: all.firstOrNull()
                pick?.content?.let { url ->
                    val expire = Uri.parse(url).getQueryParameter("expire")?.toLongOrNull()
                    Stream(url, if (expire != null) expire * 1000 - 60_000 else System.currentTimeMillis() + 1_800_000)
                }
            }.onFailure { android.util.Log.w("Tarx", "stream", it) }.getOrNull()
            if (found != null) { keep(id, found); fails = 0 } else if (countFailure) { fails++; failedAt = SystemClock.elapsedRealtime() }
            found
        }.also { running[id] = it }
    }

    private fun build(c: Context): ExoPlayer = ExoPlayer.Builder(c.applicationContext)
        // sound starts with 0.1 s buffered
        .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(15_000, 50_000, 100, 500).build())
        .build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            setHandleAudioBecomingNoisy(true)
            setWakeMode(C.WAKE_MODE_NETWORK)
        }

    private fun ExoPlayer.load(s: Stream) { playWhenReady = false; setMediaItem(MediaItem.fromUri(s.url)); prepare() }

    private fun recent(c: Context) = c.getSharedPreferences("fast_recent", Context.MODE_PRIVATE)

    private fun recentIds(c: Context) = recent(c).getString("ids", "").orEmpty().split(',').filter { it.isNotBlank() }

    /** First call buffers the latest song; every call renews expired addresses of the recent ones. */
    fun warm(ctx: Context) {
        open(ctx)
        val ids = recentIds(ctx)
        if (!warmed) { warmed = true; ids.firstOrNull()?.let { prepare(ctx, it) } }
        val net = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        if (keeper?.isActive == true || net.activeNetwork == null) return
        // one at a time, and a background failure never switches the fast player off
        keeper = io.launch { for (id in ids) if (cached(id) == null) fetch(id, countFailure = false).await() }
    }

    fun prepare(ctx: Context, id: String) {
        if (!usable()) return
        open(ctx)
        val c = ctx.applicationContext
        io.launch {
            val s = fetch(id).await() ?: return@launch
            main.post {
                if (id == nowId || id == spareId) return@post
                val p = spare ?: build(c).also { spare = it }
                p.load(s); spareId = id
            }
        }
    }

    /** True once sound is running (or a newer request took over); false = use the web player. */
    suspend fun play(ctx: Context, id: String, wanted: () -> Boolean): Boolean {
        if (!usable()) return false
        open(ctx)
        val saved = cached(id)
        val s = saved ?: withTimeoutOrNull(2_500L) { fetch(id).await() } ?: return false
        if (start(ctx, id, s, wanted)) return true
        forget(id)
        // A saved address stops working when the network changes: ask for a fresh one once.
        if (saved != null) {
            val fresh = withTimeoutOrNull(2_500L) { fetch(id).await() }
            if (fresh != null && wanted()) {
                withContext(Dispatchers.Main) { now?.stop(); nowId = null }
                if (start(ctx, id, fresh, wanted)) return true
                forget(id)
            }
        }
        if (wanted()) stop()
        return !wanted()
    }

    private suspend fun start(ctx: Context, id: String, s: Stream, wanted: () -> Boolean): Boolean {
        return withContext(Dispatchers.Main) {
            if (!wanted()) return@withContext true
            if (spareId == id) {
                val old = now
                now = spare; spare = old; spareId = null
                old?.stop()
            } else if (nowId != id) {
                (now ?: build(ctx).also { now = it }).load(s)
            }
            val p = now ?: return@withContext false
            nowId = id
            if (p.playbackState == Player.STATE_IDLE) p.load(s) else p.seekTo(0)
            p.playWhenReady = true
            active = true
            val prefs = recent(ctx)
            val ids = (listOf(id) + prefs.getString("ids", "").orEmpty().split(',')).filter { it.isNotBlank() }.distinct().take(RECENT)
            prefs.edit().putString("ids", ids.joinToString(",")).apply()
            val t0 = SystemClock.elapsedRealtime()
            while (SystemClock.elapsedRealtime() - t0 < 4_000L) {
                if (!wanted() || p.isPlaying) return@withContext true
                if (p.playerError != null) break
                delay(10)
            }
            false
        }
    }

    /** play, pause or toggle. */
    fun control(action: String) {
        main.post {
            val p = now ?: return@post
            when (action) {
                "play", "resume" -> p.play()
                "pause" -> p.pause()
                else -> if (p.isPlaying) p.pause() else p.play()
            }
        }
    }

    /** Stops the playing song; a buffered next one is kept. */
    fun stop() {
        active = false
        main.post { if (!active) { now?.stop(); nowId = null } }
    }
}
