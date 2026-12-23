package com.tarx.app.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * One place that times everything and shows it in the chat as small grey lines.
 *
 *   Perf.log("tool:open_app", 212)          one line:  tool:open_app 212 ms
 *   Perf.span("shot.jpeg") { ... }          times the block
 *   Perf.log("a11y.event")                  count only (no time): shown as a roll-up
 *
 * Noise control: the first [SOLO] lines of a tag in every 5 s window are shown one by one; after that the tag is
 * rolled up into a single "tag ×N avg X max Y (5s)" line. Failures are always shown on their own.
 * Lines live in memory only (last [KEEP]) and are also written to logcat under "TarxPerf".
 * Never put user text, passwords or keys in [detail].
 */
object Perf {
    private const val TAG = "TarxPerf"
    private const val WINDOW_MS = 5_000L
    private const val SOLO = 3
    private const val KEEP = 120

    @Volatile var enabled = false
        private set

    /** JSON array [{at, t, ok}] of the latest lines; MainActivity forwards it to the chat page. */
    val json = MutableStateFlow("[]")

    private class Acc { var start = 0L; var n = 0; var rolled = 0; var sumUs = 0L; var maxUs = 0L; var timed = 0; var posted = false }
    private class Line(val at: Long, val text: String, val ok: Boolean)

    private val accs = HashMap<String, Acc>()
    private val ring = ArrayList<Line>()
    private val lock = Any()
    private val main by lazy { Handler(Looper.getMainLooper()) }

    fun init(ctx: Context) {
        enabled = ctx.getSharedPreferences("tarx_perf", Context.MODE_PRIVATE).getBoolean("on", false)
    }

    fun setEnabled(ctx: Context, on: Boolean) {
        enabled = on
        ctx.getSharedPreferences("tarx_perf", Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()
        if (!on) synchronized(lock) { ring.clear(); accs.clear(); json.value = "[]" } else log("perf.on", detail = "timing logs on")
    }

    /** [ms] < 0 means "no time". With no time and no detail the call is only counted. */
    fun log(tag: String, ms: Long = -1, detail: String = "", ok: Boolean = true) =
        logUs(tag, if (ms < 0) -1 else ms * 1000, detail, ok)

    fun logUs(tag: String, us: Long, detail: String = "", ok: Boolean = true) {
        if (!enabled) return
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val a = accs.getOrPut(tag) { Acc() }
            if (now - a.start > WINDOW_MS) { flushLocked(tag, a, now); a.start = now; a.n = 0 }
            a.n++
            val countOnly = us < 0 && detail.isEmpty()
            if (!countOnly && (a.n <= SOLO || !ok)) { addLocked(now, line(tag, us, detail, ok), ok); return }
            a.rolled++
            if (us >= 0) { a.sumUs += us; a.timed++; if (us > a.maxUs) a.maxUs = us }
            if (!a.posted) {
                a.posted = true
                main.postDelayed({ synchronized(lock) { a.posted = false; flushLocked(tag, a, System.currentTimeMillis()) } }, WINDOW_MS - (now - a.start) + 50)
            }
        }
    }

    /** Times [block] and logs it under [tag]; a thrown exception is logged as a failure and rethrown. */
    inline fun <T> span(tag: String, detail: String = "", block: () -> T): T {
        val t0 = System.nanoTime()
        var ok = true
        try { return block() } catch (e: Throwable) { ok = false; throw e } finally { logUs(tag, (System.nanoTime() - t0) / 1000, detail, ok) }
    }

    private fun fmt(us: Long): String = if (us < 10_000) String.format("%.1f ms", us / 1000.0) else "${us / 1000} ms"

    private fun line(tag: String, us: Long, detail: String, ok: Boolean): String {
        val d = if (detail.isEmpty()) "" else "  " + com.tarx.app.data.Redact.text(detail).take(110)
        return (if (ok) "" else "✕ ") + tag + (if (us >= 0) " " + fmt(us) else "") + d
    }

    private fun flushLocked(tag: String, a: Acc, now: Long) {
        if (a.rolled == 0) return
        val t = if (a.timed > 0) " avg ${fmt(a.sumUs / a.timed)} max ${fmt(a.maxUs)}" else ""
        addLocked(now, "$tag ×${a.rolled}$t (5s)", true)
        a.rolled = 0; a.sumUs = 0; a.maxUs = 0; a.timed = 0
    }

    private fun addLocked(at: Long, text: String, ok: Boolean) {
        Log.i(TAG, text)
        ring.add(Line(at, text, ok))
        while (ring.size > KEEP) ring.removeAt(0)
        val arr = JSONArray()
        ring.forEach { arr.put(JSONObject().put("at", it.at).put("t", it.text).put("ok", it.ok)) }
        json.value = arr.toString()
    }
}
