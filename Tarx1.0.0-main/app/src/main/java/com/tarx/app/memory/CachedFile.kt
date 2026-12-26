package com.tarx.app.memory

import java.io.File

/**
 * One file kept decoded in RAM. It is read and parsed only when the file on disk changed (time or size),
 * so a lookup costs two file-stat calls instead of a full parse. No Android code.
 *
 * [decode] may throw on a damaged file; the error is passed on and nothing is cached.
 */
class CachedFile<T : Any>(private val decode: (String) -> T, private val missing: () -> T) {
    private class Held<T>(val path: String, val time: Long, val size: Long, val value: T)
    private var held: Held<T>? = null

    @Synchronized
    fun get(f: File): T {
        val time = f.lastModified()
        val size = f.length()
        held?.let { if (it.path == f.path && it.time == time && it.size == size) return it.value }
        val value = if (time == 0L) missing() else decode(f.readText())
        held = Held(f.path, time, size, value)
        return value
    }

    /** Call right after writing [value] to [f], so the next read does not parse what was just written. */
    @Synchronized
    fun put(f: File, value: T) { held = Held(f.path, f.lastModified(), f.length(), value) }
}
