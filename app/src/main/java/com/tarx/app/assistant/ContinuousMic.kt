package com.tarx.app.assistant

import android.annotation.SuppressLint
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.ParcelFileDescriptor
import android.speech.RecognizerIntent
import android.annotation.TargetApi
import kotlin.math.sqrt

/**
 * Android 13+: Tarx records the mic itself and streams it to the system recogniser, so one session stays open
 * with no restarts between phrases. Results arrive as segments.
 *
 * Not every recogniser supports this, so [deaf] is called once if speech is clearly going in and nothing comes back.
 */
@TargetApi(Build.VERSION_CODES.TIRAMISU)
class ContinuousMic(private val muted: () -> Boolean, private val level: (Float) -> Unit, private val music: () -> Boolean, private val deaf: () -> Unit) {
    private var read: ParcelFileDescriptor? = null
    @Volatile private var running = false
    @Volatile private var voiced = 0

    /** Also gets every frame the recogniser gets (Vosk command mode). */
    internal var ear: (() -> VoskFire.Ear?)? = null

    /** The recogniser returned words: it is hearing us. */
    fun heard() { voiced = 0 }

    @SuppressLint("MissingPermission")
    fun attach(intent: Intent): Boolean {
        stop()
        val rec = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, 8192)
        }.getOrNull() ?: return false
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); return false }
        val pipe = runCatching { ParcelFileDescriptor.createPipe() }.getOrNull() ?: run { rec.release(); return false }
        read = pipe[0]
        running = true
        voiced = 0
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, RATE)
        intent.putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
        val mine = pipe[0]
        Thread({
            var fx: MicFx.Fx? = null
            val frame = ByteArray(640)   // 20 ms
            val second = runCatching { ear?.invoke() }.getOrNull()
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(pipe[1]).use { out ->
                    fx = MicFx.attach(rec.audioSessionId)   // the phone's echo / noise cancelling, so music is less in the way
                    rec.startRecording()
                    var frames = 0
                    var musicOn = false
                    while (running && read === mine) {
                        val n = rec.read(frame, 0, frame.size)
                        if (n < 0) break
                        if (muted()) frame.fill(0)   // Tarx's own voice is sent as silence
                        var sum = 0.0
                        for (i in 0 until n - 1 step 2) { val s = ((frame[i + 1].toInt() shl 8) or (frame[i].toInt() and 0xff)).toDouble(); sum += s * s }
                        val rms = if (n > 1) sqrt(sum / (n / 2)) else 0.0
                        level((rms / 4000.0).toFloat().coerceIn(0f, 1f))
                        if (frames++ % 25 == 0) musicOn = music()
                        if (rms > 1500 && !musicOn && ++voiced == DEAF_FRAMES) deaf()   // music is not speech
                        second?.feed(frame, n)
                        out.write(frame, 0, n)
                    }
                }
            } catch (_: Exception) {   // the recogniser closed its end
            } finally { second?.close(); runCatching { rec.stop() }; fx?.release(); rec.release() }
        }, "tarx-continuous-mic").start()
        return true
    }

    fun stop() {
        running = false
        runCatching { read?.close() }
        read = null
    }

    private companion object {
        const val RATE = 16000
        const val DEAF_FRAMES = 200   // 4 s of clear speech with no words back
    }
}
