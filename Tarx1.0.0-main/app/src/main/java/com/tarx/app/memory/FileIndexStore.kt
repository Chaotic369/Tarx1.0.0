package com.tarx.app.memory

import java.io.*

/** Saves the file-name index between app starts. A damaged or foreign file is ignored (the walk rebuilds it). No Android code. */
object FileIndexStore {
    class Entry(val path: String, val dir: Boolean, val size: Long, val mtime: Long)
    private const val VERSION = 1

    fun save(f: File, root: String, entries: Sequence<Entry>, count: Int) {
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ".tmp")
        DataOutputStream(BufferedOutputStream(FileOutputStream(tmp), 1 shl 16)).use { o ->
            o.writeInt(VERSION); o.writeUTF(root); o.writeInt(count)
            entries.forEach { o.writeUTF(it.path); o.writeBoolean(it.dir); o.writeLong(it.size); o.writeLong(it.mtime) }
        }
        tmp.renameTo(f)
    }

    fun load(f: File, root: String): List<Entry>? = runCatching {
        if (!f.isFile) return null
        DataInputStream(BufferedInputStream(FileInputStream(f), 1 shl 16)).use { i ->
            if (i.readInt() != VERSION || i.readUTF() != root) return null
            List(i.readInt()) { Entry(i.readUTF(), i.readBoolean(), i.readLong(), i.readLong()) }
        }
    }.getOrNull()
}
