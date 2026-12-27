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
import android.os.PowerManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import com.tarx.app.ui.MainActivity

/** Keeps the Tarx process in memory and the music player warm, so reopening and "play X" are quick. */
class StandbyService : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var warmJob: Job? = null
    private val screenOn = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { run {
            // bring sound triggers back if the system stopped them
            if (com.tarx.app.sound.SoundService.isAssistant(applicationContext)) Thread { runCatching { com.tarx.app.sound.SoundService.ensure(applicationContext) } }.start()
            com.tarx.app.assistant.SongPlay.warm(applicationContext); warmLive() } }
    }

    /** Keeps a connection to Gemini open, so a trigger skips the network handshake. */
    private fun warmLive() {
        scope.launch {
            runCatching {
                val app = TarxApp.get(this@StandbyService)
                if (app.latestPrefs.liveEngine != "local" && !app.settings.geminiKey().isNullOrBlank()) com.tarx.app.assistant.LiveWarm.warm()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        runCatching { ContextCompat.registerReceiver(this, screenOn, android.content.IntentFilter(Intent.ACTION_SCREEN_ON), ContextCompat.RECEIVER_NOT_EXPORTED) }
    }

    override fun onDestroy() {
        com.tarx.app.data.ExitLog.add("standby service destroyed")
        runCatching { unregisterReceiver(screenOn) }
        scope.cancel()
        super.onDestroy()
    }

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
        run { com.tarx.app.assistant.SongPlay.warm(applicationContext); warmLive() }
        // If the phone kills Tarx, this brings the service back within about 15 minutes.
        runCatching {
            val again = PendingIntent.getForegroundService(this, 9, Intent(this, StandbyService::class.java), PendingIntent.FLAG_IMMUTABLE)
            getSystemService(android.app.AlarmManager::class.java).setInexactRepeating(android.app.AlarmManager.ELAPSED_REALTIME,
                android.os.SystemClock.elapsedRealtime() + 15 * 60_000L, 15 * 60_000L, again)
        }
        // Idle connections close after 5 minutes: refresh a little sooner while the screen is on.
        if (warmJob == null) warmJob = scope.launch {
            while (isActive) {
                delay(4 * 60_000L)
                if (getSystemService(PowerManager::class.java).isInteractive) run { com.tarx.app.assistant.SongPlay.warm(applicationContext); warmLive() }
            }
        }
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
