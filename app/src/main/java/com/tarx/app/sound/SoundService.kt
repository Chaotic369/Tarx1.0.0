package com.tarx.app.sound

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.tarx.app.TarxApp
import com.tarx.app.ui.MainActivity

/** Keeps the mic allowed while sound triggers are on, and pauses it whenever Tarx itself needs the mic. */
class SoundService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var wake: PowerManager.WakeLock? = null
    private val tick = object : Runnable {
        override fun run() {
            if (!SoundEngine.needsService) { stopSelf(); return }
            runCatching { SoundEngine.sync() }
            main.postDelayed(this, 200)
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        SoundEngine.init(TarxApp.get(this))
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("sound", "Sound triggers", NotificationManager.IMPORTANCE_LOW))
        val n = NotificationCompat.Builder(this, "sound").setSmallIcon(com.tarx.app.R.drawable.ic_launcher)
            .setContentTitle("Sound triggers are on").setContentText("Listening on this phone only.").setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)).build()
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= 30) startForeground(41, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) else startForeground(41, n)
        }.isSuccess
        if (!started) { stopSelf(); return START_NOT_STICKY }
        SoundEngine.serviceUp = true
        if (wake == null) wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tarx:sound").apply { acquire() }
        main.removeCallbacks(tick); tick.run()
        return START_NOT_STICKY   // Android 14 will not let a mic service restart itself from the background
    }

    override fun onDestroy() {
        main.removeCallbacks(tick)
        SoundEngine.serviceUp = false
        SoundEngine.release()
        wake?.takeIf { it.isHeld }?.release(); wake = null
        super.onDestroy()
    }

    companion object {
        /** Call while the app is on screen. */
        fun ensure(c: Context) {
            SoundEngine.init(TarxApp.get(c))   // loads the saved switches: after a restart nothing else has read them yet
            if (!SoundEngine.needsService || SoundEngine.serviceUp) return
            if (c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            runCatching { c.startForegroundService(Intent(c, SoundService::class.java)) }
        }
    }
}
