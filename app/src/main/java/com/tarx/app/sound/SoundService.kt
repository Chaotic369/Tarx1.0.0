package com.tarx.app.sound

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.service.voice.VoiceInteractionService
import androidx.core.app.NotificationCompat
import com.tarx.app.TarxApp
import com.tarx.app.assistant.TarxVoiceInteractionService
import com.tarx.app.ui.MainActivity

/** Keeps the mic open while sound triggers are on, screen on or off. */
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
        if (!started) { SoundEngine.micNote = "Android blocked the microphone. Open Tarx and try again."; stopSelf(); return START_NOT_STICKY }
        SoundEngine.serviceUp = true
        if (wake == null) wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tarx:sound").apply { acquire() }
        main.removeCallbacks(tick); tick.run()
        return START_STICKY   // restart after a kill; if Android refuses the mic then, startForeground fails above and it stops
    }

    override fun onDestroy() {
        main.removeCallbacks(tick)
        SoundEngine.serviceUp = false
        SoundEngine.release()
        wake?.takeIf { it.isHeld }?.release(); wake = null
        super.onDestroy()
    }

    companion object {
        /** The default digital assistant may open the mic from the background. */
        fun isAssistant(c: Context) = runCatching { VoiceInteractionService.isActiveService(c, ComponentName(c, TarxVoiceInteractionService::class.java)) }.getOrDefault(false)

        /** Call while the app is on screen. */
        fun ensure(c: Context) {
            SoundEngine.init(TarxApp.get(c))   // loads the saved switches: after a restart nothing else has read them yet
            if (!SoundEngine.needsService || SoundEngine.serviceUp) return
            if (c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
            runCatching { c.startForegroundService(Intent(c, SoundService::class.java)) }
        }
    }
}
