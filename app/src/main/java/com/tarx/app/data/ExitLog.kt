package com.tarx.app.data

import android.os.Environment
import java.io.File

/** Plain log in Download/tarx-exit-log.txt, to find out why Tarx closes. Never throws. */
object ExitLog {
    @Synchronized fun add(line: String) {
        runCatching {
            val f = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "tarx-exit-log.txt")
            if (f.length() > 200_000) f.delete()
            f.appendText("${java.util.Date()}  $line\n")
        }
    }

    /** Runs one shutdown step: a failure is logged and the rest still runs. */
    fun step(name: String, block: () -> Unit) {
        add("live end: $name")
        runCatching(block).onFailure { add("FAILED $name: ${android.util.Log.getStackTraceString(it).take(1500)}") }
    }
}
