package com.tarx.app.executor

import android.os.SystemClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** No two screenshots are ever taken closer together than [GAP_MS], whoever asks. */
object ShotGate {
    const val GAP_MS = 1_050L
    private val lock = Mutex()
    @Volatile private var last = -GAP_MS

    /** How long until the next screenshot is allowed. */
    fun waitMs(): Long = (last + GAP_MS - SystemClock.elapsedRealtime()).coerceAtLeast(0L)

    /** Call right before the system screenshot: waits for the slot, then takes it. */
    suspend fun claim() = lock.withLock {
        delay(waitMs())
        last = SystemClock.elapsedRealtime()
    }
}
