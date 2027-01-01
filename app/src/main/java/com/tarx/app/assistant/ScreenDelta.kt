package com.tarx.app.assistant

/**
 * Sends the model only what changed since the last FULL screen list. Changes are always measured against that full list,
 * so one missed update cannot add up. Element numbers are only reused when the list has the same numbers as before.
 * Pure Kotlin, testable on a JVM.
 */
class ScreenDelta {
    private var base: List<String> = emptyList()
    private var baseApp = ""
    private var baseAt = 0L
    private var sent = 0

    @Synchronized fun reset() { base = emptyList() }

    @Synchronized fun payload(screen: String, full: Boolean, nowMs: Long = System.currentTimeMillis()): String {
        val lines = screen.lines()
        val items = lines.filter { it.startsWith("#") }
        val app = lines.firstOrNull { it.startsWith("app=") }?.substringBefore(' ').orEmpty()
        val changed = if (items.size == base.size) items.filterIndexed { i, l -> l != base[i] } else items
        val whole = full || base.isEmpty() || items.isEmpty() || app != baseApp || items.size != base.size ||
            changed.size * 100 > items.size * 15 || sent >= MAX_DELTAS || nowMs - baseAt > MAX_AGE_MS
        if (whole) { base = items; baseApp = app; baseAt = nowMs; sent = 0; return screen }
        sent++
        val note = if (changed.isEmpty()) "(Elements are the same as in the last full list, with the same numbers.)"
            else "(Same numbered list as the last full one, except these lines:)\n" + changed.joinToString("\n")
        return (lines.filterNot { it.startsWith("#") } + note).filter { it.isNotBlank() }.joinToString("\n")
    }

    private companion object {
        const val MAX_DELTAS = 1
        const val MAX_AGE_MS = 8_000L
    }
}
