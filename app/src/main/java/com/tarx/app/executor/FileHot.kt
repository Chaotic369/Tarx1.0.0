package com.tarx.app.executor

import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * The file manager's hot cache: names, sizes, dates and counts of the folders it shows or works in, held in memory,
 * with their subfolders read ahead in the background so opening one costs no disk reads. Pure JVM.
 * A listing is used only while the folder's own time is unchanged and it is under [MAX_AGE_MS] old; our own changes
 * and watched changes by other apps drop it at once.
 */
class FileHot(private val read: (File, Boolean) -> List<FileOps.Entry>) {
    private class Hit(val list: List<FileOps.Entry>, val mtime: Long, val at: Long)
    private val map = ConcurrentHashMap<String, Hit>()
    private val changes = AtomicInteger()
    private val wanted = AtomicInteger()
    private val worker by lazy { Executors.newSingleThreadExecutor { r -> Thread(r, "fm-hot").apply { isDaemon = true } } }

    fun list(dir: File, hidden: Boolean): List<FileOps.Entry> {
        val key = dir.path + SEP + hidden
        val mtime = dir.lastModified()
        val now = System.currentTimeMillis()
        map[key]?.let { if (it.mtime == mtime && now - it.at < MAX_AGE_MS) return it.list }
        val before = changes.get()
        val list = read(dir, hidden)
        // Something changed while reading: hand it out, but do not keep what may already be old.
        if (changes.get() == before) {
            if (map.size >= MAX_FOLDERS) map.clear()
            map[key] = Hit(list, mtime, now)
        }
        return list
    }

    /** Reads [dir] and then its subfolders in the background. A newer call replaces one still running. */
    fun warm(dir: File, hidden: Boolean) {
        val mine = wanted.incrementAndGet()
        worker.execute {
            runCatching {
                for (e in list(dir, hidden).asSequence().filter { it.dir }.take(MAX_AHEAD)) {
                    if (wanted.get() != mine) break
                    runCatching { list(File(dir, e.name), hidden) }
                }
            }
        }
    }

    /** [f] changed: forget it, everything under it, and the two folders above (their rows and item counts). */
    fun drop(f: File) {
        changes.incrementAndGet()
        val path = f.path
        val above = listOfNotNull(path, f.parent, f.parentFile?.parent)
        map.keys.removeAll { key -> val d = key.substringBeforeLast(SEP); d in above || d.startsWith("$path/") }
    }

    fun clear() { changes.incrementAndGet(); map.clear() }

    private companion object {
        const val SEP = '|'
        const val MAX_AGE_MS = 15_000L
        const val MAX_FOLDERS = 600
        const val MAX_AHEAD = 60
    }
}
