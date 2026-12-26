package com.tarx.app.executor

import java.util.concurrent.atomic.AtomicLong

/**
 * Says how old a screen read is in UI changes rather than milliseconds. Pure Kotlin.
 * A [Mark] is taken BEFORE the tree is walked, so a change that lands during the walk is not lost.
 * dirty = anything changed since; moved = the window or scroll position changed, so stored coordinates must not be tapped.
 */
class ScreenStamp {
    data class Mark(val content: Long = 0L, val layout: Long = 0L)

    private val content = AtomicLong(1)
    private val layout = AtomicLong(1)

    fun touch(moved: Boolean = false) { content.incrementAndGet(); if (moved) layout.incrementAndGet() }
    fun mark() = Mark(content.get(), layout.get())
    fun dirty(m: Mark) = m.content != content.get()
    fun moved(m: Mark) = m.layout != layout.get()
}
