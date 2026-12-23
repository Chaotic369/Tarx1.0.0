package com.tarx.app.data

import java.io.File
import java.io.FileOutputStream

/** Writes through a temporary file, so a crash or a full disk never leaves a half-written store. Throws if it cannot save. */
fun writeSafe(f: File, text: String) {
    f.parentFile?.mkdirs()
    val tmp = File(f.path + ".tmp")
    FileOutputStream(tmp).use { it.write(text.toByteArray()); it.fd.sync() }
    check(tmp.renameTo(f)) { "could not save ${f.name}" }
}
