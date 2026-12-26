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
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.tarx.app.assistant.Perf
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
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
 * Native audio, no web view. One player plays; paused ones hold the song being said and the last few songs, already
 * buffered, so starting one of those is only "go". Audio that has been streamed is also kept on the phone.
 * Stream addresses come from NewPipeExtractor (unofficial); any failure falls back to the web player.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object FastPlayer {
    private class Stream(val url: String, val until: Long)
    private val main = Handler(Looper.getMainLooper())
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).build()
    private val addresses = ConcurrentHashMap<String, Stream>()
    private val running = ConcurrentHashMap<String, Deferred<Stream?>>()
    @Volatile private var fails = 0
    @Volatile private var failedAt = 0L
    @Volatile private var disk: android.content.SharedPreferences? = null
    private var savedAudio: Cache? = null
    private var keeper: Job? = null
    private const val RECENT = 8
    /** Recent songs held buffered, besides the one playing and the one being said. */
    private const val KEPT = 6
    private const val AUDIO_BYTES = 256L * 1024 * 1024

    // main thread only
    private var now: ExoPlayer? = null
    private var spare: ExoPlayer? = null
    private var nowId: String? = null
    private var spareId: String? = null
    private val kept = LinkedHashMap<String, ExoPlayer>()   // oldest first
    private var idle: ExoPlayer? = null   // one emptied player, reused instead of building another
    private var askedAt = 0L

    /** A song is held by this player, so media commands belong to it. */
    @Volatile var active = false
        private set

    /** Off for 10 minutes after 3 failures in a row, so a YouTube change does not slow every song. */
    fun usable() = fails < 3 || SystemClock.elapsedRealtime() - failedAt > 600_000L || exclusive

    const val available = true
    /** "Exo Instant" is selected: there is no web fallback, so failures must not switch this player off. */
    @Volatile var exclusive = false
    /** The playing song reached its end. Main thread. */
    var onEnded: (() -> Unit)? = null

    /** Position and length in ms, and whether it is paused. Main thread. */
    fun status(done: (String, Long, Long, Boolean) -> Unit) {
        val p = now ?: return
        done(nowId.orEmpty(), if (Intro.playing) Intro.position() else p.currentPosition, p.duration.coerceAtLeast(0L), !p.playWhenReady && !Intro.playing)
    }

    fun seek(ms: Long) { main.post { val intro = Intro.playing; Intro.stop(); now?.seekTo(ms); if (intro) now?.play() } }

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

    private fun open(c: Context) { if (disk == null) disk = c.applicationContext.getSharedPreferences("fast_streams", Context.MODE_PRIVATE) }

    /** The address last found for a song, live or expired. Its format also names the audio saved on the phone. */
    private fun known(id: String): Stream? = addresses[id] ?: disk?.getString(id, null)?.let { v ->
        v.substringBefore('|').toLongOrNull()?.let { Stream(v.substringAfter('|'), it) }
    }?.also { addresses[id] = it }

    private fun cached(id: String): Stream? = known(id)?.takeIf { it.until > System.currentTimeMillis() }

    private fun keep(id: String, s: Stream) {
        addresses[id] = s
        disk?.let { d -> val e = d.edit(); if (d.all.size > 300) e.clear(); e.putString(id, "${s.until}|${s.url}").apply() }
    }

    /** The address stopped working. It is kept as expired, so the saved audio still plays. */
    private fun expire(id: String) { running.remove(id); known(id)?.let { keep(id, Stream(it.url, 0L)) } }

    private fun forget(id: String) { addresses.remove(id); running.remove(id); disk?.edit()?.remove(id)?.apply() }

    private fun audioKey(id: String, url: String) = "$id." + (Uri.parse(url).getQueryParameter("itag") ?: "0")

    /** Streamed audio, on the phone. Null when it cannot be opened: songs then only stream. */
    @Synchronized
    private fun audioCache(c: Context): Cache? = savedAudio ?: runCatching {
        SimpleCache(File(c.applicationContext.cacheDir, "songs"), LeastRecentlyUsedCacheEvictor(AUDIO_BYTES),
            StandaloneDatabaseProvider(c.applicationContext))
    }.onFailure { android.util.Log.w("Tarx", "song cache", it) }.getOrNull()?.also { savedAudio = it }

    /** Loadable without asking YouTube first: a live address, or the start of the audio is already on the phone. */
    private fun local(c: Context, id: String): Stream? = known(id)?.takeIf {
        it.until > System.currentTimeMillis() || audioCache(c)?.isCached(audioKey(id, it.url), 0, 1) == true
    }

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

    /** Opened only for audio that is not on the phone: finds a live address for the song and reads from it. */
    private class SongSource(private val net: DataSource) : DataSource {
        private var asked: Uri? = null

        override fun addTransferListener(transferListener: TransferListener) = net.addTransferListener(transferListener)

        override fun open(dataSpec: DataSpec): Long {
            asked = dataSpec.uri
            val id = dataSpec.uri.lastPathSegment ?: throw IOException("no song")
            val saved = cached(id)
            if (saved != null) try {
                return openAt(dataSpec, id, saved)
            } catch (e: HttpDataSource.InvalidResponseCodeException) {
                if (e.responseCode != 403 && e.responseCode != 410) throw e
                runCatching { net.close() }   // the address is dead (the network changed): get a new one
                expire(id)
            }
            return openAt(dataSpec, id, resolve(id))
        }

        /** Called on the player's loading thread, which may wait. */
        private fun resolve(id: String): Stream = try {
            runBlocking { withTimeoutOrNull(8_000L) { fetch(id).await() } } ?: throw IOException("no stream for the song")
        } catch (e: InterruptedException) { throw InterruptedIOException() }

        private fun openAt(spec: DataSpec, id: String, s: Stream): Long {
            // bytes of two formats must never be mixed in one saved file
            if (spec.key != null && spec.key != audioKey(id, s.url)) throw IOException("the song is offered in another format now")
            return net.open(spec.withUri(Uri.parse(s.url)))
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int) = net.read(buffer, offset, length)
        override fun getUri(): Uri? = asked   // not the stream address: the cache would remember it as a redirect
        override fun getResponseHeaders() = net.responseHeaders
        override fun close() { asked = null; net.close() }
    }

    private fun build(c: Context): ExoPlayer {
        val app = c.applicationContext
        val web = DefaultHttpDataSource.Factory()
        val online = DataSource.Factory { SongSource(web.createDataSource()) }
        val source: DataSource.Factory = audioCache(app)?.let {
            CacheDataSource.Factory().setCache(it).setUpstreamDataSourceFactory(online).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        } ?: online
        val p = ExoPlayer.Builder(app)
            .setMediaSourceFactory(DefaultMediaSourceFactory(source))
            // sound starts with 5 ms buffered; 2 s is kept loaded as the minimum
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(2_000, 15_000, 5, 5).build())
            .build()
        p.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
        p.setHandleAudioBecomingNoisy(true)
        p.setWakeMode(C.WAKE_MODE_NETWORK)
        p.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED && p === now) onEnded?.invoke()
            }
        })
        p.addAnalyticsListener(object : AnalyticsListener {
            // when sound really starts moving, for the speed log
            override fun onAudioPositionAdvancing(eventTime: AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long) {
                if (p !== now || askedAt == 0L) return
                Perf.log("song.audible", (playoutStartSystemTimeMs - askedAt).coerceAtLeast(0L))
                askedAt = 0L
            }
        })
        return p
    }

    private fun ExoPlayer.load(id: String, s: Stream) {
        playWhenReady = false
        setMediaItem(MediaItem.Builder().setUri("tarx://song/$id").setCustomCacheKey(audioKey(id, s.url)).build())
        prepare()
    }

    private fun healthy(p: ExoPlayer) = p.playerError == null && p.playbackState != Player.STATE_IDLE

    private fun free(c: Context): ExoPlayer = idle?.also { idle = null } ?: build(c)

    private fun retire(p: ExoPlayer) {
        p.playWhenReady = false
        p.stop()
        p.clearMediaItems()
        if (idle == null) idle = p else p.release()
    }

    /** [p] waits, buffered at the start of [id]. */
    private fun hold(id: String, p: ExoPlayer) {
        kept.remove(id)?.let { if (it !== p) retire(it) }
        kept[id] = p
        while (kept.size > KEPT) kept.remove(kept.keys.first())?.let { retire(it) }
    }

    /** The song just left is buffered again from its start, so going back to it is instant. */
    private fun shelve(p: ExoPlayer, id: String?) {
        if (id == null || p.playerError != null) return retire(p)
        p.playWhenReady = false
        p.stop()   // gives up audio focus
        p.seekTo(0)
        p.prepare()
        hold(id, p)
    }

    private fun take(id: String): ExoPlayer? {
        var p = kept.remove(id)
        if (p == null && spareId == id) { p = spare; spare = null; spareId = null }
        if (p != null && !healthy(p)) { retire(p); return null }
        return p
    }

    /** Main thread: [id] is already loaded, so it starts at once. */
    fun ready(id: String): Boolean =
        listOfNotNull(now.takeIf { nowId == id }, kept[id], spare.takeIf { spareId == id }).any { healthy(it) }

    private fun recent(c: Context) = c.getSharedPreferences("fast_recent", Context.MODE_PRIVATE)

    private fun recentIds(c: Context) = recent(c).getString("ids", "").orEmpty().split(',').filter { it.isNotBlank() }

    /** Buffers the recent songs that are not held yet, and renews expired addresses of the others. */
    fun warm(ctx: Context) {
        open(ctx)
        val c = ctx.applicationContext
        val ids = recentIds(c)
        io.launch {
            val missing = withContext(Dispatchers.Main) {
                ids.filter { it != nowId && it != spareId && it !in kept }.take((KEPT - kept.size).coerceAtLeast(0))
            }
            for (id in ids) local(c, id)?.let { remember(c, id, it) }
            // oldest first, so the newest is the last one that would be pushed out
            for (id in missing.asReversed()) {
                val s = local(c, id) ?: fetch(id, countFailure = false).await() ?: continue
                main.post { stock(c, id, s) }
            }
        }
        val net = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        if (keeper?.isActive == true || net.activeNetwork == null) return
        // one at a time, and a background failure never switches the fast player off
        keeper = io.launch { for (id in ids) if (cached(id) == null) fetch(id, countFailure = false).await() }
    }

    private fun stock(c: Context, id: String, s: Stream) {
        if (!usable() || id == nowId || id == spareId || id in kept || kept.size >= KEPT) return
        hold(id, free(c).apply { load(id, s) })
    }

    fun prepare(ctx: Context, id: String) {
        if (!usable()) return
        open(ctx)
        val c = ctx.applicationContext
        io.launch {
            val s = local(c, id) ?: fetch(id).await() ?: return@launch
            main.post {
                if (id == nowId || id == spareId || id in kept) return@post
                val p = spare ?: free(c).also { spare = it }
                p.load(id, s); spareId = id
            }
        }
    }

    /** Call on the main thread. True once sound is running (or a newer request took over); false = use the web player. */
    suspend fun play(ctx: Context, id: String, wanted: () -> Boolean): Boolean {
        if (!usable()) return false
        open(ctx)
        val c = ctx.applicationContext
        val saved = if (ready(id)) known(id) else local(c, id)
        val s = saved ?: withTimeoutOrNull(8_000L) { fetch(id).await() } ?: return false
        if (start(c, id, s, wanted)) return true
        drop(c, id, s)
        // A saved address stops working when the network changes: ask for a fresh one once.
        if (saved != null) {
            val fresh = withTimeoutOrNull(8_000L) { fetch(id).await() }
            if (fresh != null && wanted()) {
                if (start(c, id, fresh, wanted)) return true
                drop(c, id, fresh)
            }
        }
        if (wanted()) stop()
        return !wanted()
    }

    /** After a failed start: forget the address, and the saved audio too if the player choked on it. */
    private suspend fun drop(c: Context, id: String, s: Stream) = withContext(Dispatchers.Main) {
        var broken = false
        val p = now
        if (p != null && nowId == id) {
            broken = p.playerError != null
            now = null; nowId = null
            retire(p)
        }
        forget(id)
        if (broken) runCatching { audioCache(c)?.removeResource(audioKey(id, s.url)) }
    }

    private suspend fun start(c: Context, id: String, s: Stream, wanted: () -> Boolean): Boolean = withContext(Dispatchers.Main) {
        if (!wanted()) return@withContext true
        askedAt = System.currentTimeMillis()
        var left: ExoPlayer? = null
        var leftId: String? = null
        val p = now?.takeIf { nowId == id } ?: run {
            left = now
            leftId = nowId
            left?.playWhenReady = false
            (take(id) ?: free(c).also { it.load(id, s) }).also { now = it; nowId = id }
        }
        if (p.playbackState == Player.STATE_IDLE) p.load(id, s)
        Intro.stop()
        val intro = Intro.get(id)
        if (intro != null) {
            // memory plays the first 2 s; the player waits at that point and takes over
            p.playWhenReady = false
            p.seekTo(intro.ms)
            Intro.play(intro) { if (p === now) p.playWhenReady = true }
        } else {
            // never seek a freshly buffered player: that throws its ready audio away
            if (p.playbackState == Player.STATE_ENDED || p.currentPosition > 0) p.seekTo(0)
            p.playWhenReady = true
            io.launch { delay(5_000L); remember(c, id, s) }   // background: once the start is saved
        }
        active = true
        left?.let { shelve(it, leftId) }
        val ids = (listOf(id) + recentIds(c)).distinct().take(RECENT)
        recent(c).edit().putString("ids", ids.joinToString(",")).apply()
        val t0 = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - t0 < 4_000L) {
            if (!wanted() || intro != null || p.isPlaying) return@withContext true
            if (p.playerError != null) break
            delay(2)
        }
        false
    }

    private fun remember(c: Context, id: String, s: Stream) {
        audioCache(c)?.let { Intro.build(it, audioKey(id, s.url), id) }
    }

    /** play, pause or toggle. */
    fun control(action: String) {
        main.post {
            val p = now ?: return@post
            if (Intro.playing) {
                if (action != "play" && action != "resume") { p.seekTo(Intro.stop()); p.pause() }
                return@post
            }
            when (action) {
                "play", "resume" -> p.play()
                "pause" -> p.pause()
                else -> if (p.isPlaying) p.pause() else p.play()
            }
        }
    }

    /** Stops the playing song; it and the other buffered songs stay ready. */
    fun stop() {
        active = false
        main.post {
            if (active) return@post
            Intro.stop()
            val p = now ?: return@post
            val id = nowId
            now = null; nowId = null
            shelve(p, id)
        }
    }
}
