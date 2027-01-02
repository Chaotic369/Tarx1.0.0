package com.tarx.app.executor

import android.service.notification.NotificationListenerService

/** Lets Tarx clear notifications directly (no tapping the shade's "Clear all" button). Needs Notification access, granted once in Settings. */
class NotificationCleaner : NotificationListenerService() {
    companion object {
        @Volatile var instance: NotificationCleaner? = null

        /** Android can drop the listener while access stays on: ask for it back and wait briefly. Never call on the main thread. */
        fun reconnect(c: android.content.Context): NotificationCleaner? {
            val on = android.provider.Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners").orEmpty()
            if (!on.contains(c.packageName + "/")) return null
            runCatching { requestRebind(android.content.ComponentName(c, NotificationCleaner::class.java)) }
            var waited = 0
            while (instance == null && waited < 2500) { Thread.sleep(100); waited += 100 }
            return instance
        }
    }
    override fun onListenerConnected() { instance = this }
    override fun onListenerDisconnected() { if (instance === this) instance = null }
}
