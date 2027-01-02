package com.tarx.app.executor

import java.util.concurrent.atomic.AtomicLong

/**
 * Says how old a screen read is in UI changes rather than milliseconds, plus monotonic frame fencing ([seq]). Pure Kotlin.
 * A [Mark] is taken BEFORE the tree is walked, so a change that lands during the walk is not lost.
 * dirty = anything changed since; moved = the window or scroll position changed, so stored coordinates must not be tapped.
 */
class ScreenStamp {
    data class Mark(val content: Long = 0L, val layout: Long = 0L)

    private val content = AtomicLong(1)
    private val layout = AtomicLong(1)
    private val screenSeq = AtomicLong(1)

    val seq: Long get() = screenSeq.get()
    val layoutSeq: Long get() = layout.get()

    fun touch(moved: Boolean = false) {
        content.incrementAndGet()
        if (moved) {
            layout.incrementAndGet()
            screenSeq.incrementAndGet()
        }
    }

    fun markFrameSent(): Long = screenSeq.incrementAndGet()
    fun mark() = Mark(content.get(), layout.get())
    fun dirty(m: Mark) = m.content != content.get()
    fun moved(m: Mark) = m.layout != layout.get()
    fun movedSince(sentLayout: Long): Boolean = sentLayout > 0L && layout.get() != sentLayout
}
