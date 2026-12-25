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

    private fun cached(id: String) = ready[id]?.takeIf { it.until > System.currentTimeMillis() }

    @Synchronized
    private fun fetch(id: String): Deferred<Stream?> {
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
            if (found != null) { ready[id] = found; fails = 0 } else { fails++; failedAt = SystemClock.elapsedRealtime() }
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

    /** Once per process: the last songs get their addresses ahead, and the latest one is buffered. */
    fun warm(ctx: Context) {
        if (warmed) return
        warmed = true
        val ids = recent(ctx).getString("ids", "").orEmpty().split(',').filter { it.isNotBlank() }
        ids.forEachIndexed { i, id -> if (i == 0) prepare(ctx, id) else fetch(id) }
    }

    fun prepare(ctx: Context, id: String) {
        if (!usable()) return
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
        val s = cached(id) ?: withTimeoutOrNull(2_500L) { fetch(id).await() } ?: return false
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
            val ids = (listOf(id) + prefs.getString("ids", "").orEmpty().split(',')).filter { it.isNotBlank() }.distinct().take(3)
            prefs.edit().putString("ids", ids.joinToString(",")).apply()
            val t0 = SystemClock.elapsedRealtime()
            while (SystemClock.elapsedRealtime() - t0 < 4_000L) {
                if (!wanted() || p.isPlaying) return@withContext true
                if (p.playerError != null) break
                delay(10)
            }
            ready.remove(id)
            stop()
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
