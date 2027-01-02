package com.tarx.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Brings Tarx back after a reboot or an app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != null) com.tarx.app.executor.Reminders.sync(c)
        if (i.action == Intent.ACTION_BOOT_COMPLETED || i.action == Intent.ACTION_MY_PACKAGE_REPLACED) StandbyService.start(c)
    }
}
