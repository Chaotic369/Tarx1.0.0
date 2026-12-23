package com.tarx.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** Counts crashes in the first 10 seconds after start. Two in a row open recovery. */
object CrashGuard {
    private fun prefs(c: Context) = c.getSharedPreferences("tarx_crash_guard", Context.MODE_PRIVATE)

    fun start(c: Context) {
        val born = SystemClock.elapsedRealtime()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            if (SystemClock.elapsedRealtime() - born < 10_000) {
                prefs(c).edit().putInt("crashes", prefs(c).getInt("crashes", 0) + 1).commit()
            }
            previous?.uncaughtException(t, e)
        }
        Handler(Looper.getMainLooper()).postDelayed({ reset(c) }, 10_000)
    }

    fun needsRecovery(c: Context) = prefs(c).getInt("crashes", 0) >= 2
    fun reset(c: Context) { prefs(c).edit().putInt("crashes", 0).commit() }
}
