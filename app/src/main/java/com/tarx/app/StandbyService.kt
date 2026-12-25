package com.tarx.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.tarx.app.ui.MainActivity

/** Does no work: its only job is to keep the Tarx process in memory, so reopening is quick. */
class StandbyService : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("standby", "Standby", NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "standby").setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("Tarx is ready").setContentText("Running in the background. Tap to open.").setContentIntent(open).setOngoing(true).build()
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) startForeground(43, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(43, n)
        }
        com.tarx.app.assistant.SongPlay.warm(applicationContext)
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        start(applicationContext)   // swiped from recents: stay up
        super.onTaskRemoved(rootIntent)
    }

    companion object {
        fun start(c: Context) { runCatching { c.startForegroundService(Intent(c, StandbyService::class.java)) } }
    }
}
