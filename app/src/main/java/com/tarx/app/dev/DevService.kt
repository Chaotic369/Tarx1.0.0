package com.tarx.app.dev

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.content.FileProvider
import com.tarx.app.BuildConfig
import com.tarx.app.TarxApp
import com.tarx.app.ui.MainActivity
import java.io.File
import kotlin.concurrent.thread

class DevService : Service() {
    companion object {
        private val lines = ArrayList<String>()
        @Volatile private var busy = false
        fun running() = busy
        private fun logFile(c: Context) = File(c.filesDir, "patch.log")
        /** The saved patch log, newest last. It survives an app restart, unlike the lines in memory. */
        fun history(c: Context, count: Int): String = runCatching { logFile(c).readLines().takeLast(count).joinToString("\n") }.getOrDefault("")
        fun record(c: Context, s: String) {
            runCatching {
                val f = logFile(c)
                if (f.length() > 200_000) f.writeText(f.readLines().takeLast(300).joinToString("\n") + "\n")
                val at = java.text.SimpleDateFormat("dd MMM HH:mm:ss", java.util.Locale.US).format(java.util.Date())
                f.appendText("$at  ${s.replace('\n', ' ').take(300)}\n")
            }
        }
        fun text(): String = synchronized(lines) { lines.takeLast(80).joinToString("\n") }
        private fun add(s: String) { android.util.Log.i("TarxDev", s); synchronized(lines) { lines.add(s) } }
        /** The voice AI hears about progress as it happens. */
        fun tellAi(c: Context, text: String) {
            val app = c.applicationContext as TarxApp
            Handler(Looper.getMainLooper()).post { app.live.devEvent(text) }
        }
        /** Job progress and questions show up in the Tarx chat. */
        fun chat(c: Context, text: String) {
            val app = c.applicationContext as TarxApp
            Handler(Looper.getMainLooper()).post { app.live.addEntry("tarx", text) }
        }
        fun ask(c: Context, text: String) {
            add(text)
            chat(c, "$text (reply here in chat)")
            val tap = PendingIntent.getActivity(c, 1, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            c.getSystemService(NotificationManager::class.java).notify(73, Notification.Builder(c, "dev")
                .setSmallIcon(android.R.drawable.stat_notify_chat).setContentTitle("Tarx Dev: your turn").setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(tap).setAutoCancel(true).build())
        }
        fun apk(c: Context) = File(c.cacheDir, "tarx-update.apk")
        fun installIntent(c: Context): Intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(FileProvider.getUriForFile(c, "${c.packageName}.share", apk(c)), "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("dev", "Tarx Dev", NotificationManager.IMPORTANCE_HIGH))
        fun note(text: String, tap: Intent) = Notification.Builder(this, "dev")
            .setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle("Tarx Dev").setContentText(text)
            .setContentIntent(PendingIntent.getActivity(this, 0, tap, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true).build()
        val screen = Intent(this, MainActivity::class.java)
        if (Build.VERSION.SDK_INT >= 29) startForeground(71, note("Working...", screen), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(71, note("Working...", screen))
        if (busy) { add("A job is already running."); return START_NOT_STICKY }
        busy = true
        synchronized(lines) { lines.clear() }
        DevBridge.reset()
        val task = intent?.getStringExtra("task").orEmpty()
        thread {
            val wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tarx:dev")
            wake.acquire(3 * 60 * 60_000L)
            var result = "Fetched."
            var builtOn = 0
            var tap = screen
            try {
                DevLoop.cfg(this).edit().remove("gemini_key").apply()   // drop a plain-text key saved by an older build
                val repo = RepoGuess.resolve(this, task)
                DevLoop.cfg(this).edit().putString("repo", repo).apply()
                chat(this, "Working on $repo.")
                // Only an AI's own web page writes patches. There is no API route.
                if (task.isNotEmpty()) {
                    chat(this, "Patch started with the ${DevLoop.site(this)} page. Keep Tarx on screen.")
                    // The page can only be driven while Tarx is in front; without this the job waits in silence.
                    if (com.tarx.app.browser.BrowserVoice.space?.isOnScreen() != true)
                        runCatching { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
                }
                val loop = DevLoop(this, repo) { line ->
                    add(line)
                    record(this, line)
                    if (DevRoute.isStage(line)) chat(this, line)
                    if (DevRoute.isStage(line) && !line.startsWith("Waiting for the reply")) tellAi(this, line)
                    if (line.startsWith("Committing")) DevVoice.say(this, "Pushing the change.")
                    if (line.startsWith("Build failed")) DevVoice.say(this, "The build failed. Trying a fix.")
                }
                if (task.isEmpty()) loop.fetch() else {
                    DevLoop.saveReport(this, "NOT DONE: the patch job stopped before it finished.")
                    loop.run(task)
                    if (loop.lastHotPushed) {
                        result = "DONE: ${loop.summary()} is pushed and applied live."
                    } else if (!RepoGuess.isSelf(repo)) {
                        result = "DONE: ${loop.summary()} is committed to $repo main. Nothing was installed."
                    } else {
                        check(packageManager.getPackageArchiveInfo(apk(this).path, 0)?.packageName == packageName) {
                            "The downloaded APK is not this app (wrong build flavour?)."
                        }
                        result = "BUILT: ${loop.summary()} passed the build."
                        builtOn = BuildConfig.VERSION_CODE
                        tap = installIntent(this)
                        val pi = PendingIntent.getActivity(this, 9, tap, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                        runCatching { startActivity(tap) }
                        runCatching { pi.send() }
                        val alert = Notification.Builder(this, "dev")
                            .setSmallIcon(android.R.drawable.stat_sys_download_done)
                            .setContentTitle("Tarx Update Ready").setContentText("Tap to install updated APK")
                            .setContentIntent(pi).setFullScreenIntent(pi, true).setAutoCancel(true).build()
                        nm.notify(74, alert)
                    }
                }
            } catch (e: Throwable) {
                result = "NOT DONE: " + (e.message ?: e.javaClass.simpleName)
            } finally {
                if (wake.isHeld) wake.release()
                busy = false
            }
            add(result)
            record(this, result)
            if (task.isNotEmpty()) DevLoop.saveReport(this, result, builtOn)
            chat(this, result)
            tellAi(this, result)
            DevVoice.say(this, "Tarx Dev. $result")
            stopForeground(STOP_FOREGROUND_REMOVE)
            nm.notify(72, note(result, tap))
            stopSelf()
        }
        return START_NOT_STICKY
    }
}
