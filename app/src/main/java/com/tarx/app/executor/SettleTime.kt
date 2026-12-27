package com.tarx.app.executor

/** How long the screen must be still before Tarx acts on it: 100 ms, then 200 ms and 300 ms while steps keep failing. */
object SettleTime {
    private const val BASE_MS = 100L
    private const val MAX_MS = 300L

    @Volatile var ms = BASE_MS
        private set

    /** Result of a step that works on the screen. One success returns to the base time. */
    @Synchronized fun report(ok: Boolean) { ms = if (ok) BASE_MS else (ms + BASE_MS).coerceAtMost(MAX_MS) }
}

/** True while the Accuracy preset is on; for code that has no Context. */
object AccuracyFlag { @Volatile var on = false }
