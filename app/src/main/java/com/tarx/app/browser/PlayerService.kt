package com.tarx.app.browser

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
import com.tarx.app.R

/** Keeps Tarx alive while the hidden player is playing: media notification and a wake lock. */
class PlayerService : Service() {
    private var lock: PowerManager.WakeLock? = null
    private var title = "Music"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        intent?.getStringExtra("title")?.let { title = it }
        val paused = intent?.action == PAUSED
        show(paused)
        when (intent?.action) {
            TOGGLE_PAUSE -> TarxPlayer.control("pause")
            TOGGLE_PLAY -> TarxPlayer.control("play")
            STOP -> { TarxPlayer.stop(); stopSelf() }
        }
        if (paused) release() else if (intent?.action == PLAYING) hold()
        return START_NOT_STICKY
    }

    private fun hold() {
        if (lock?.isHeld == true) return
        lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tarx:player").also { it.acquire(4 * 60 * 60 * 1000L) }
    }

    private fun release() { lock?.takeIf { it.isHeld }?.release(); lock = null }

    private fun action(name: String, label: String) = Notification.Action.Builder(null, label,
        PendingIntent.getService(this, name.hashCode(), Intent(this, PlayerService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)).build()

    private fun show(paused: Boolean) {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Player", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 1,
            Intent(this, com.tarx.app.ui.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("player", true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_player)
            .setColor(runCatching { android.graphics.Color.parseColor(com.tarx.app.TarxApp.get(this).latestPrefs.accent) }.getOrDefault(0xFF6C72F5.toInt()))
            .setContentTitle(title)
            .setContentText(if (paused) "Paused" else "Playing in Tarx")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(if (paused) action(TOGGLE_PLAY, "Play") else action(TOGGLE_PAUSE, "Pause"))
            .addAction(action(STOP, "Stop"))
            .setStyle(Notification.MediaStyle().setShowActionsInCompactView(0, 1))
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(ID, n)
    }

    override fun onDestroy() { release(); super.onDestroy() }

    companion object {
        const val PLAYING = "tarx.player.PLAYING"
        const val PAUSED = "tarx.player.PAUSED"
        private const val TOGGLE_PAUSE = "tarx.player.PAUSE"
        private const val TOGGLE_PLAY = "tarx.player.PLAY"
        private const val STOP = "tarx.player.STOP"
        private const val CHANNEL = "tarx_player"
        private const val ID = 4711

        fun send(ctx: Context, action: String, title: String?) {
            val i = Intent(ctx, PlayerService::class.java).setAction(action)
            if (title != null) i.putExtra("title", title)
            runCatching { ctx.startForegroundService(i) }.onFailure { android.util.Log.w("Tarx", "player service", it) }
        }
    }
}
