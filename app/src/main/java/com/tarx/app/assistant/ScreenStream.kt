package com.tarx.app.assistant

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.util.Base64
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.tarx.app.ui.MainActivity
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.min

/**
 * Live screen feed for Gemini.
 *
 * MediaProjection -> VirtualDisplay (scaled by the GPU to [SHORT_SIDE] px on the short side) -> ImageReader.
 * Only the NEWEST frame is ever kept (older ones are dropped, nothing queues). A cheap 36x72 pixel-sample hash says
 * whether the screen changed: a static screen sends nothing. Changed frames go out at most every [MIN_GAP_MS]
 * (about 3 per second), with a trailing send so the final state of an animation is never lost.
 * JPEG quality [QUALITY]. Gemini Live reads video at about 1 frame per second whatever is sent; the point of the
 * faster feed is that the frame it reads is fresh (well under a second old), not smoother motion.
 *
 * These frames are plain screen pictures: Tarx's own overlay is visible in them and they carry no #numbers.
 * Exact tapping still uses the annotated screenshot (look_screen / screenForCalls), which hides the overlay first.
 */
object ScreenStream {
    const val SHORT_SIDE = 540
    const val QUALITY = 60
    const val MIN_GAP_MS = 1_050L
    private const val CAPTURE_GAP_MS = 160L
    private const val IDLE_KEEPALIVE_MS = 8_000L
    /** 2.5% of 255 mean luma change across a 16x16 grid ignores cursor blinks/shimmer while catching real UI updates. */
    private const val LUMA_DELTA_THRESHOLD = 6.4f

    @Volatile var active = false
        private set

    /** Receives a Base64 JPEG for every frame the pump decides to send; false means "not now, offer it again". Set by LiveSession while a session is ready. */
    @Volatile var sink: ((String) -> Boolean)? = null
        set(v) {
            field = v
            val h = handler ?: return
            h.removeCallbacks(beat)
            if (active && (v != null || continuous || watch)) h.post(beat)
        }

    private var proj: MediaProjection? = null

    /** Dev mode watch: send 3 frames a second even when nothing moves. */
    @Volatile var continuous = false
        set(v) { field = v; if (v && active) handler?.post(beat) }
    /** Accuracy mode flag (kept for compatibility; stable 1 FPS now runs whenever sink != null in Instant mode too). */
    @Volatile var watch = false
        set(v) { field = v; if (v && active) handler?.post(beat) }
    private val beat: Runnable = object : Runnable {
        override fun run() {
            val h = handler ?: return
            h.removeCallbacks(this)
            if (!active || (sink == null && !(continuous || watch))) return
            pump(fromBeat = true)
            h.postDelayed(this, if (continuous) 333L else MIN_GAP_MS)
        }
    }
    private var projCb: MediaProjection.Callback? = null
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var reader: ImageReader? = null
    private var vd: VirtualDisplay? = null
    private var outW = 0
    private var outH = 0

    private val frameLock = Any()
    private var frame: Bitmap? = null
    private var scratch: ByteBuffer? = null
    private var frameW = 0
    private var frameH = 0
    private var frameAt = 0L
    private var dirty = false
    private val lastLuma = IntArray(256)
    private val curLuma = IntArray(256)
    private var lastPkg = ""
    private var haveHash = false
    private var lastSendAt = 0L
    private var sendPending = false

    private var statAt = 0L
    private var statSent = 0
    private var statStatic = 0
    private var statBytes = 0L

    private val appLabels = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile private var homePkg: String? = null
    private var retryPending = false
    @Volatile private var lastCopyAt = 0L
    private val encodeLock = Any()
    private val encodeBuf = ByteArrayOutputStream(48 * 1024)
    @Volatile private var cachedB64: String? = null
    @Volatile private var cachedBytes = 0
    @Volatile private var cachedAt = 0L
    @Volatile private var cachedPkg = ""

    /** A copy of [src] (or [src] in place when [inPlace]=true and mutable) with the front app written over the status bar. */
    fun banner(src: Bitmap, inPlace: Boolean = false): Bitmap {
        val s = com.tarx.app.executor.TarxAccessibilityService.instance ?: return src
        val pkg = com.tarx.app.executor.ScreenIndex.snapshot.pkg.takeIf { it.isNotBlank() && it != "?" }
            ?: runCatching { s.rootInActiveWindow?.packageName?.toString() }.getOrNull()
            ?: return src
        val home = homePkg ?: runCatching {
            s.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        }.getOrNull()?.also { homePkg = it }
        val name = if (pkg == home) "HOME SCREEN" else appLabels.getOrPut(pkg) {
            runCatching { s.packageManager.getApplicationLabel(s.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
        }
        val out = if (inPlace && src.isMutable) src else src.copy(Bitmap.Config.ARGB_8888, true)
        val c = android.graphics.Canvas(out)
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = (min(out.width, out.height) * 0.032f).coerceAtLeast(14f) }
        p.color = android.graphics.Color.BLACK; c.drawRect(0f, 0f, out.width.toFloat(), p.textSize * 1.5f, p)
        p.color = android.graphics.Color.YELLOW; c.drawText("NOW: $name", 8f, p.textSize * 1.1f, p)
        return out
    }

    /** Called by the service once the user has agreed and the foreground service is running. */
    fun begin(ctx: Context, mp: MediaProjection) {
        val t0 = SystemClock.elapsedRealtime()
        teardown()
        val th = HandlerThread("TarxStream", android.os.Process.THREAD_PRIORITY_BACKGROUND).also { it.start() }
        val h = Handler(th.looper)
        thread = th; handler = h; proj = mp
        val cb = object : MediaProjection.Callback() {
            override fun onStop() {
                Perf.log("stream.stop", detail = "projection ended (the system or you stopped it)")
                ScreenStreamService.stop(ctx.applicationContext)
            }
        }
        projCb = cb
        mp.registerCallback(cb, h)   // Android 14 needs the callback before the display exists
        if (!buildDisplay(ctx)) { stop(); return }
        active = true
        if (continuous || watch || sink != null) h.post(beat)
        Perf.log("stream.start", SystemClock.elapsedRealtime() - t0, "${outW}x$outH q$QUALITY max ${1000 / MIN_GAP_MS} fps")
    }

    /** Safe to call any time, more than once. */
    fun stop() {
        val was = active
        teardown()
        if (was) Perf.log("stream.stop", detail = "stream off")
    }

    /** Screen rotated: resize the same display (Android 14 allows only one createVirtualDisplay per consent). */
    fun onRotate(ctx: Context) {
        val h = handler ?: return
        if (!active) return
        h.post {
            val t0 = SystemClock.elapsedRealtime()
            try {
                val (w, hh) = targetSize(ctx)
                if (w == outW && hh == outH) return@post
                val old = reader
                val r = newReader(w, hh)
                vd?.resize(w, hh, ctx.resources.displayMetrics.densityDpi)
                vd?.surface = r.surface
                reader = r; outW = w; outH = hh
                synchronized(frameLock) { frame = null; haveHash = false; dirty = false }
                cachedB64 = null; cachedAt = 0L; cachedBytes = 0; cachedPkg = ""; lastCopyAt = 0L
                runCatching { old?.close() }
                Perf.log("stream.rotate", SystemClock.elapsedRealtime() - t0, "${w}x$hh")
            } catch (e: Throwable) {
                Perf.log("stream.rotate", detail = e.javaClass.simpleName + ": " + e.message, ok = false)
            }
        }
    }

    /**
     * The newest screen as a Base64 JPEG, encoded right now (no waiting for a frame slot), or null when the stream
     * is off or no frame has arrived yet. Used right after an action so Gemini sees the result at once.
     */
    fun forceJpeg(): String? {
        if (!active) return null
        val t0 = System.nanoTime()
        val e = encode() ?: return null
        lastSendAt = SystemClock.elapsedRealtime()
        cachedB64 = e.b64; cachedBytes = e.bytes; cachedAt = e.at
        cachedPkg = com.tarx.app.executor.ScreenIndex.snapshot.pkg
        synchronized(frameLock) { if (frameAt == e.at) dirty = false }
        Perf.logUs("stream.force", (System.nanoTime() - t0) / 1000, "${outW}x$outH ${e.bytes / 1024}KB frame ${SystemClock.elapsedRealtime() - e.at} ms old")
        return e.b64
    }

    /** A private copy of the newest frame and when it arrived; no encoding and no rate limit. */
    fun latest(): Pair<android.graphics.Bitmap, Long>? = synchronized(frameLock) {
        frame?.takeIf { active }?.let { android.graphics.Bitmap.createBitmap(it, 0, 0, frameW, frameH) to frameAt }
    }

    // ---------- internals ----------

    private fun teardown() {
        active = false
        val p = proj; val cb = projCb
        proj = null; projCb = null
        runCatching { vd?.release() }; vd = null
        runCatching { reader?.setOnImageAvailableListener(null, null); reader?.close() }; reader = null
        if (p != null) { runCatching { if (cb != null) p.unregisterCallback(cb) }; runCatching { p.stop() } }
        runCatching { thread?.quitSafely() }; thread = null; handler = null
        synchronized(frameLock) { frame = null; scratch = null; dirty = false; haveHash = false }
        sendPending = false
        retryPending = false
        cachedB64 = null; cachedAt = 0L; cachedBytes = 0; cachedPkg = ""; lastCopyAt = 0L
    }

    private fun targetSize(ctx: Context): Pair<Int, Int> {
        val wm = ctx.getSystemService(WindowManager::class.java)
        val (rw, rh) = if (Build.VERSION.SDK_INT >= 30) wm.maximumWindowMetrics.bounds.let { it.width() to it.height() }
        else android.util.DisplayMetrics().also { @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(it) }.let { it.widthPixels to it.heightPixels }
        val k = min(1f, SHORT_SIDE.toFloat() / min(rw, rh))
        fun even(v: Float) = ((v.toInt() / 2) * 2).coerceAtLeast(2)
        return even(rw * k) to even(rh * k)
    }

    private fun newReader(w: Int, h: Int): ImageReader =
        ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2).also { it.setOnImageAvailableListener({ r -> onImage(r) }, handler) }

    private fun buildDisplay(ctx: Context): Boolean = try {
        val (w, h) = targetSize(ctx)
        val r = newReader(w, h)
        val d = proj!!.createVirtualDisplay("TarxStream", w, h, ctx.resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, handler)
        reader = r; vd = d; outW = w; outH = h
        true
    } catch (e: Throwable) {
        Perf.log("stream.build", detail = e.javaClass.simpleName + ": " + e.message, ok = false)
        false
    }

    private fun onImage(r: ImageReader) {
        val img = try { r.acquireLatestImage() } catch (e: Throwable) { null } ?: return
        val nowMs = SystemClock.elapsedRealtime()
        // Drop redundant 60/120 Hz frames in microseconds without touching RAM so Instant mode stays zero-lag.
        if (haveHash && nowMs - lastCopyAt < CAPTURE_GAP_MS) {
            img.close()
            return
        }
        lastCopyAt = nowMs
        val t0 = System.nanoTime()
        try {
            val plane = img.planes[0]
            val buf = plane.buffer
            val rowStride = plane.rowStride
            val px = plane.pixelStride
            val w = img.width
            val h = img.height
            val pkgNow = com.tarx.app.executor.ScreenIndex.snapshot.pkg
            val meanDelta = sampleLumaDelta(buf, rowStride, px, w, h)
            if (haveHash && pkgNow == lastPkg && meanDelta < LUMA_DELTA_THRESHOLD) { statStatic++; return }   // <2.5% luma change: skip static frame
            System.arraycopy(curLuma, 0, lastLuma, 0, 256)
            lastPkg = pkgNow
            haveHash = true
            synchronized(frameLock) {
                val bw = rowStride / px
                var bmp = frame
                if (bmp == null || bmp.width != bw || bmp.height != h) { bmp = Bitmap.createBitmap(bw, h, Bitmap.Config.ARGB_8888); frame = bmp }
                buf.rewind()
                if (rowStride == w * px) bmp!!.copyPixelsFromBuffer(buf)
                else {   // padded rows: the last row is shorter than a full stride, so copy through a full-size scratch buffer
                    var s = scratch
                    if (s == null || s.capacity() != bw * h * px) { s = ByteBuffer.allocateDirect(bw * h * px); scratch = s }
                    s!!.clear(); s.put(buf); s.rewind()
                    bmp!!.copyPixelsFromBuffer(s)
                }
                frameW = w; frameH = h; frameAt = SystemClock.elapsedRealtime(); dirty = true
            }
        } catch (e: Throwable) {
            Perf.log("stream.copy", detail = e.javaClass.simpleName + ": " + e.message, ok = false)
        } finally {
            img.close()
        }
        Perf.logUs("stream.copy", (System.nanoTime() - t0) / 1000)
        com.tarx.app.executor.HotFrame.onStreamFrame?.invoke()
        scheduleSend()
    }

    /** 1 ms 16 x 16 mean-luma delta over the RGBA ByteBuffer (zero allocations). */
    private fun sampleLumaDelta(buf: ByteBuffer, rowStride: Int, px: Int, w: Int, h: Int): Float {
        val grid = 16
        var diffSum = 0
        var idx = 0
        for (j in 0 until grid) {
            val rowOff = ((j * (h - 1)) / (grid - 1)) * rowStride
            for (i in 0 until grid) {
                val off = rowOff + ((i * (w - 1)) / (grid - 1)) * px
                if (off + 2 >= buf.limit()) continue
                val r = buf.get(off).toInt() and 0xFF
                val g = buf.get(off + 1).toInt() and 0xFF
                val b = buf.get(off + 2).toInt() and 0xFF
                val y = (r * 77 + g * 150 + b * 29) ushr 8
                curLuma[idx] = y
                if (haveHash) diffSum += kotlin.math.abs(y - lastLuma[idx])
                idx++
            }
        }
        return if (!haveHash) 255f else diffSum / 256f
    }

    private fun scheduleSend() {
        val h = handler ?: return
        if (sendPending || continuous || sink == null) return
        // If >= 1 s has elapsed since last send, push the new screen right away; otherwise the steady 1 FPS beat sends it.
        if (SystemClock.elapsedRealtime() - lastSendAt >= MIN_GAP_MS) {
            sendPending = true
            h.post { sendPending = false; pump(fromBeat = false) }
        }
    }

    private fun pump(fromBeat: Boolean = false) {
        val sk = sink ?: return
        val now = SystemClock.elapsedRealtime()
        val gap = if (continuous) 333L else MIN_GAP_MS
        if (now - lastSendAt < gap) return
        val curPkg = com.tarx.app.executor.ScreenIndex.snapshot.pkg
        val pkgChanged = curPkg.isNotBlank() && curPkg != cachedPkg
        val needEncode = dirty || cachedB64 == null || pkgChanged
        // Never waste a 1 FPS Gemini Live slot on an unchanged static frame; keepalive only every 8 s.
        if (!needEncode && !continuous && (now - lastSendAt < IDLE_KEEPALIVE_MS)) return
        val b64: String
        val bytes: Int
        val encUs: Long
        val at: Long
        if (needEncode) {
            val e = encode() ?: return
            b64 = e.b64; bytes = e.bytes; encUs = e.encUs; at = e.at
            cachedB64 = b64; cachedBytes = bytes; cachedAt = at; cachedPkg = curPkg
        } else {
            b64 = cachedB64 ?: return
            bytes = cachedBytes; encUs = 0L; at = cachedAt
        }
        if (!sk(b64)) {
            // Yielded to an active tool, busy WebSocket, or PIN screen: retry cleanly if screen changed.
            if (dirty && !retryPending) {
                retryPending = true
                handler?.postDelayed({ retryPending = false; pump(fromBeat = false) }, 250L)
            }
            return
        }
        lastSendAt = now
        com.tarx.app.executor.ScreenIndex.stamp.markFrameSent()
        synchronized(frameLock) { if (frameAt == at) dirty = false }
        statSent++; statBytes += bytes
        if (encUs > 0L) {
            Perf.logUs("stream.encode", encUs, "${outW}x$outH ${bytes / 1024}KB")
            Perf.log("stream.age", now - at, "screen change to frame sent")
        }
        if (statAt == 0L) statAt = now
        if (now - statAt >= 5_000L) {
            val secs = (now - statAt) / 1000.0
            Perf.log("stream.rate", detail = String.format("%.1f fps sent, %d static frames skipped, avg %d KB", statSent / secs, statStatic, if (statSent > 0) statBytes / statSent / 1024 else 0))
            statAt = now; statSent = 0; statStatic = 0; statBytes = 0
        }
    }

    private class Enc(val b64: String, val bytes: Int, val encUs: Long, val at: Long)

    private fun encode(): Enc? = synchronized(encodeLock) {
        val t0 = System.nanoTime()
        val snap = synchronized(frameLock) {
            val b = frame ?: return null
            Bitmap.createBitmap(b, 0, 0, frameW, frameH) to frameAt
        }
        val (src, at) = snap
        encodeBuf.reset()
        val marked = banner(src, inPlace = true)
        marked.compress(Bitmap.CompressFormat.JPEG, QUALITY, encodeBuf)
        if (marked !== src) marked.recycle()
        src.recycle()
        val bytes = encodeBuf.toByteArray()
        Enc(Base64.encodeToString(bytes, Base64.NO_WRAP), bytes.size, (System.nanoTime() - t0) / 1000, at)
    }
}

/** Foreground service of type mediaProjection: Android 14+ requires it to be running before the projection is created. */
class ScreenStreamService : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("stream", "Screen stream", NotificationManager.IMPORTANCE_LOW))
        val n = NotificationCompat.Builder(this, "stream").setSmallIcon(com.tarx.app.R.drawable.ic_launcher)
            .setContentTitle("Tarx is sharing your screen with Gemini")
            .setContentText("Live screen stream is on. Turn it off in Tarx settings.")
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(44, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION) else startForeground(44, n)
        val code = intent?.getIntExtra("code", 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra("data", Intent::class.java)
        else @Suppress("DEPRECATION") intent?.getParcelableExtra("data")
        if (data == null || code == 0) { stopSelf(); return START_NOT_STICKY }
        try {
            val mp = getSystemService(MediaProjectionManager::class.java).getMediaProjection(code, data)
            if (mp == null) { stopSelf(); return START_NOT_STICKY }
            ScreenStream.begin(applicationContext, mp)
            if (!ScreenStream.active) stopSelf()
        } catch (e: Throwable) {
            Perf.log("stream.start", detail = e.javaClass.simpleName + ": " + e.message, ok = false)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); ScreenStream.onRotate(applicationContext) }
    override fun onDestroy() { ScreenStream.stop(); super.onDestroy() }

    companion object {
        fun start(c: Context, code: Int, data: Intent) {
            c.startForegroundService(Intent(c, ScreenStreamService::class.java).putExtra("code", code).putExtra("data", data))
        }
        fun stop(c: Context) { c.stopService(Intent(c, ScreenStreamService::class.java)) }
    }
}
