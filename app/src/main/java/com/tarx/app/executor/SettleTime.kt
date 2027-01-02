package com.tarx.app.executor

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

/** How long the screen must be still before Tarx acts on it: 90 ms base, scaling up only while steps keep failing. */
object SettleTime {
    private const val BASE_MS = 90L
    private const val MAX_MS = 270L

    @Volatile var ms = BASE_MS
        private set

    private val lastEventNs = AtomicLong(0L)
    @Volatile private var pendingSignal: CompletableDeferred<Unit>? = null

    /** Call from AccessibilityService.onAccessibilityEvent for non-Tarx UI changes. */
    fun onUiEvent() {
        lastEventNs.set(System.nanoTime())
        pendingSignal?.complete(Unit)
    }

    /** Result of a step that works on the screen. One success returns to the base time. */
    @Synchronized fun report(ok: Boolean) {
        ms = if (ok) BASE_MS else (ms + BASE_MS).coerceAtMost(MAX_MS)
    }

    /**
     * Event-driven settle: returns as soon as UI events stay quiet for [quietMs],
     * bounded by [minWaitMs]..[maxWaitMs]. Replaces blind fixed delays.
     */
    suspend fun awaitQuiet(
        maxWaitMs: Long,
        quietMs: Long = ms,
        minWaitMs: Long = 25L
    ) {
        val cap = maxWaitMs.coerceAtLeast(minWaitMs)
        val quiet = quietMs.coerceIn(35L, cap)
        val startNs = System.nanoTime()
        if (minWaitMs > 0L) delay(minWaitMs)
        while (true) {
            val nowNs = System.nanoTime()
            val elapsedMs = (nowNs - startNs) / 1_000_000L
            if (elapsedMs >= cap) return
            val sinceEvMs = (nowNs - lastEventNs.get()) / 1_000_000L
            val needQuietMs = quiet - sinceEvMs
            if (needQuietMs <= 0L) return
            val waitMs = minOf(needQuietMs, cap - elapsedMs)
            val sig = CompletableDeferred<Unit>()
            pendingSignal = sig
            val gotEvent = withTimeoutOrNull(waitMs) { sig.await(); true } ?: false
            if (pendingSignal === sig) pendingSignal = null
            if (!gotEvent) return
        }
    }
}

/** True while the Accuracy preset is on; for code that has no Context. */
object AccuracyFlag { @Volatile var on = false }
