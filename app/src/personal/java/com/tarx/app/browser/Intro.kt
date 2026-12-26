package com.tarx.app.browser

import android.media.*
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.ContentMetadata
import java.io.ByteArrayOutputStream

/** The first 2 seconds of saved songs, already decoded in memory, so they sound before the player is running. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object Intro {
    class Pcm(val bytes: ByteArray, val rate: Int, val channels: Int) {
        val frames get() = bytes.size / (2 * channels)
        val ms get() = frames * 1000L / rate
    }
    private const val MAX = 40   // about 15 MB
    private val kept = object : LinkedHashMap<String, Pcm>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pcm>) = size > MAX
    }
    private val main = Handler(Looper.getMainLooper())
    private var track: AudioTrack? = null   // main thread
    private var next: (() -> Unit)? = null
    private var length = 0L

    val playing get() = track != null

    @Synchronized fun get(id: String): Pcm? = kept[id]

    /** Background thread. Reads only what is already on the phone. */
    fun build(cache: Cache, key: String, id: String) {
        if (get(id) != null) return
        runCatching { decode(cache, key) }.onFailure { android.util.Log.w("Tarx", "intro", it) }.getOrNull()
            ?.let { synchronized(this) { kept[id] = it } }
    }

    private class Saved(val cache: Cache, val key: String) : MediaDataSource() {
        private val source = CacheDataSource(cache, null)
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (size == 0) return 0
            return try {
                source.open(DataSpec.Builder().setUri(Uri.parse("tarx://intro")).setKey(key).setPosition(position).build())
                source.read(buffer, offset, size)
            } catch (e: Exception) { -1 } finally { runCatching { source.close() } }
        }
        override fun getSize() = ContentMetadata.getContentLength(cache.getContentMetadata(key))
        override fun close() {}
    }

    private fun decode(cache: Cache, key: String): Pcm? {
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            ex.setDataSource(Saved(cache, key))
            val i = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") } ?: return null
            val format = ex.getTrackFormat(i)
            ex.selectTrack(i)
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val dec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!).also { codec = it }
            dec.configure(format, null, null, 0); dec.start()
            val out = ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var fed = false
            val until = System.currentTimeMillis() + 5_000L
            while (out.size() < rate * channels * 4 && System.currentTimeMillis() < until) {
                if (!fed) {
                    val n = dec.dequeueInputBuffer(5_000L)
                    if (n >= 0) {
                        val size = ex.readSampleData(dec.getInputBuffer(n)!!, 0)
                        if (size < 0) { dec.queueInputBuffer(n, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM); fed = true }
                        else { dec.queueInputBuffer(n, 0, size, ex.sampleTime, 0); ex.advance() }
                    }
                }
                val o = dec.dequeueOutputBuffer(info, 5_000L)
                if (o >= 0) {
                    val b = dec.getOutputBuffer(o)!!
                    val bytes = ByteArray(info.size)
                    b.position(info.offset); b.get(bytes); out.write(bytes)
                    dec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                } else if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    rate = dec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = dec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
            }
            if (channels !in 1..2) return null
            // only a full 2 seconds: a half-saved start would leave a hole at the handover
            val want = rate * channels * 4
            return if (out.size() >= want) Pcm(out.toByteArray().copyOf(want), rate, channels) else null
        } finally {
            runCatching { codec?.release() }
            ex.release()
        }
    }

    /** Main thread. [then] runs as the intro ends. */
    fun play(p: Pcm, then: () -> Unit) {
        stop()
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(p.rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(if (p.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(p.bytes.size)
            .build()
        t.write(p.bytes, 0, p.bytes.size)
        track = t; next = then; length = p.ms
        t.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(a: AudioTrack) { finish(a) }
            override fun onPeriodicNotification(a: AudioTrack) {}
        }, main)
        t.notificationMarkerPosition = p.frames - p.rate / 50   // 20 ms early, for the player to start
        t.play()
        main.postDelayed({ finish(t) }, p.ms + 300L)   // in case the marker is never reported
    }

    private fun finish(a: AudioTrack) {
        if (track !== a) return
        val go = next
        next = null
        go?.invoke()
        main.postDelayed({ if (track === a) { track = null; a.release() } }, 40L)   // let the last samples sound
    }

    /** Position in ms. Main thread. */
    fun position(): Long = track?.let { t -> runCatching { t.playbackHeadPosition * 1000L / t.sampleRate }.getOrDefault(length) } ?: 0L

    /** Silences the intro without starting the player. Returns where it was. Main thread. */
    fun stop(): Long {
        val at = position()
        val t = track ?: return at
        track = null; next = null
        runCatching { t.pause(); t.release() }
        return at
    }
}
