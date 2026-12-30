package com.tarx.app.executor

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.graphics.Path
import android.os.Build
import com.tarx.app.TarxApp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume

/** A finger that stays on the glass and is steered by voice: "pakdo", "neeche", "thoda left", "chhodo". */
object LiveTouch {
    private const val IDLE_MS = 8000L
    private val MODE = Regex("touch mode|finger mode")
    private val HOLD = Regex("pakdo|pakad lo|hold it")
    private val DROP = Regex("chhodo|chodo|chhod do|chod do|release|drop it|stop")
    private val DIR = Regex("(?:(?:aur|thoda|little|a bit|more) )*(upar|up|neeche|niche|down|left|right)(?: (?:aur|thoda|more))*")

    private val lock = Mutex()
    private val scope = CoroutineScope(Dispatchers.Default)
    private var idle: Job? = null
    private var service: AccessibilityService? = null
    private var held: StrokeDescription? = null
    private var on = false
    private var x = 0f
    private var y = 0f

    private fun clean(s: String) = s.lowercase().trim().trimEnd('.', '!', ',')

    fun accepts(said: String): Boolean {
        val s = clean(said)
        return MODE.matches(s) || HOLD.matches(s) || (on && (DROP.matches(s) || DIR.matches(s)))
    }

    suspend fun run(svc: AccessibilityService, said: String): Boolean {
        if (Build.VERSION.SDK_INT < 26) return false
        val s = clean(said)
        if (DROP.matches(s)) { release(); return true }
        return lock.withLock {
            val m = svc.resources.displayMetrics
            if (!on) { on = true; service = svc; x = m.widthPixels / 2f; y = m.heightPixels / 2f }
            val dir = DIR.matchEntire(s)?.groupValues?.get(1)
            val ok = when {
                HOLD.matches(s) -> held != null || stroke(x, y, 750L, true)
                dir != null -> {
                    val step = m.widthPixels * (if ("thoda" in s || "little" in s || "a bit" in s) 0.08f else 0.22f)
                    var nx = x; var ny = y
                    when (dir) { "upar", "up" -> ny -= step; "left" -> nx -= step; "right" -> nx += step; else -> ny += step }
                    stroke(nx.coerceIn(m.widthPixels * .06f, m.widthPixels * .94f), ny.coerceIn(m.heightPixels * .1f, m.heightPixels * .9f), 220L, true)
                }
                MODE.matches(s) -> true
                else -> false
            }
            idle?.cancel()
            idle = scope.launch { delay(IDLE_MS); release() }
            ok
        }
    }

    suspend fun release() {
        lock.withLock {
            if (held != null) stroke(x, y, 40L, false)
            reset()
        }
    }

    private fun overlay(pass: Boolean) {
        service?.let { runCatching { TarxApp.get(it).overlay.setGesturePassThrough(pass) } }
    }

    private fun reset() { overlay(false); held = null; on = false }

    private suspend fun stroke(nx: Float, ny: Float, ms: Long, more: Boolean): Boolean {
        val svc = service ?: return false
        // A path needs some length, so a hold or a lift moves by one pixel.
        val tx = if (nx == x && ny == y) x + 1f else nx
        val path = Path().apply { moveTo(x, y); lineTo(tx, ny) }
        val next = held?.continueStroke(path, 0, ms, more) ?: StrokeDescription(path, 0, ms, more)
        if (held == null) { overlay(true); delay(20); TapBolt.strike(x, y) }
        val sent = kotlinx.coroutines.withTimeoutOrNull(ms + 2_500L) { suspendCancellableCoroutine<Boolean> { c ->
            val accepted = svc.dispatchGesture(GestureDescription.Builder().addStroke(next).build(), object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(d: GestureDescription?) { if (c.isActive) c.resume(true) }
                override fun onCancelled(d: GestureDescription?) { if (c.isActive) c.resume(false) }
            }, null)
            if (!accepted && c.isActive) c.resume(false)
        } } ?: false
        if (!sent) { reset(); return false }
        held = if (more) next else null
        x = tx; y = ny
        return true
    }
}
