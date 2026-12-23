package com.tarx.app.dev

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import com.tarx.app.assistant.ScreenStream
import com.tarx.app.assistant.ScreenStreamService
import com.tarx.app.git.GitHubToken
import java.io.File
import kotlin.concurrent.thread

/** Separate native screen, so Dev mode still opens if a change breaks the main UI. */
class DevActivity : Activity() {
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var logView: TextView
    private val tick = object : Runnable {
        override fun run() {
            logView.text = DevService.text()
            if (hasWindowFocus() && DevBridge.pending != null && !DevBridge.sent) sendToAi()
            ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        // A part shared here goes straight back to the AI app; the last one opens this screen.
        if (takeShared(intent) == DevBridge.Got.PART) { finish(); return }
        val p = DevLoop.cfg(this)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 100, 40, 100) }
        fun field(hint: String, value: String = "", secret: Boolean = false) = EditText(this).also {
            it.hint = hint; it.setText(value)
            if (secret) it.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            box.addView(it)
        }
        fun button(label: String, act: () -> Unit) = box.addView(Button(this).apply { text = label; setOnClickListener { act() } })
        val repo = field("owner/repository", p.getString("repo", "").orEmpty())
        val token = field("GitHub token (blank = keep saved)", secret = true)
        val apps = RadioGroup(this)
        (AiApps.ALL.map { it.name to it.pkg } + ("Hands-free (free Gemini API key)" to "api"))
            .forEachIndexed { n, (name, pkg) ->
                apps.addView(RadioButton(this).apply { id = n + 1; text = name; tag = pkg })
                if (p.getString("ai_pkg", AiApps.ALL[0].pkg) == pkg) apps.check(n + 1)
            }
        apps.setOnCheckedChangeListener { g, id -> p.edit().putString("ai_pkg", g.findViewById<RadioButton>(id).tag as String).apply() }
        box.addView(apps)
        box.addView(android.widget.CheckBox(this).apply {
            text = "Paste, send and copy for me (needs Tarx accessibility)"
            isChecked = p.getBoolean("auto", true)
            setOnCheckedChangeListener { _, on -> p.edit().putBoolean("auto", on).apply() }
        })
        box.addView(android.widget.CheckBox(this).apply {
            text = "Watch my screen while Dev mode runs (3 fps, sent to Gemini in a Live session)"
            isChecked = p.getBoolean("watch", false)
            setOnCheckedChangeListener { _, on -> p.edit().putBoolean("watch", on).apply() }
        })
        val task = field("What should change? (or your answer to the AI)")
        fun start(what: String) {
            p.edit().putString("repo", repo.text.toString().trim()).apply()
            if (token.text.isNotBlank()) { GitHubToken(this).token = token.text.toString(); token.setText("") }
            startForegroundService(Intent(this, DevService::class.java).putExtra("task", what))
            if (what.isNotEmpty() && p.getBoolean("watch", false)) watch()
        }
        button("Fetch latest") { start("") }
        button("Change, push and build") { if (task.text.isNotBlank()) start(task.text.toString()) }
        button("Send my answer") {
            if (DevBridge.question != null && task.text.isNotBlank()) { DevBridge.answer(task.text.toString()); task.setText("") }
        }
        button("Start this reply again") { if (DevBridge.pending != null) { DevBridge.clearParts(); sendToAi() } }
        button("Allow installing updates") {
            startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
        }
        button("Install downloaded APK") { if (DevService.apk(this).isFile) startActivity(DevService.installIntent(this)) }
        logView = TextView(this).apply { setTextIsSelectable(true) }
        box.addView(logView)
        setContentView(ScrollView(this).apply { addView(box) })
        if (intent?.getBooleanExtra("watch", false) == true) watch()
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    /** Android asks the user to allow screen capture each time; Tarx does not tap it for them. */
    private fun watch() {
        ScreenStream.continuous = true
        if (ScreenStream.active) return
        val mpm = getSystemService(android.media.projection.MediaProjectionManager::class.java)
        @Suppress("DEPRECATION") startActivityForResult(mpm.createScreenCaptureIntent(), 7)
    }

    @Deprecated("plain Activity")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        if (request != 7) return
        if (result == RESULT_OK && data != null) { DevService.startedWatch = true; ScreenStreamService.start(this, result, data) }
        else ScreenStream.continuous = false
    }

    /** First message: shared into a new chat. Later ones: copied, so they are pasted into that same chat. */
    private fun sendToAi() {
        val m = DevBridge.pending ?: return
        val pkg = DevLoop.cfg(this).getString("ai_pkg", AiApps.ALL[0].pkg) ?: return
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Tarx Dev", m.text))
        DevBridge.sent = true
        val open = if (m.newChat) Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, m.text).setPackage(pkg)
            else packageManager.getLaunchIntentForPackage(pkg)
        val ok = open != null && runCatching { startActivity(open) }.isSuccess
        val step = if (m.newChat) "Send, then copy the reply's code block and tap here." else "Paste in the same chat, send, copy the code block, tap here."
        DevService.ask(this, if (ok) step else "That AI app could not be opened. The message is copied.")
    }

    /** Android lets only the focused app read the clipboard, so the reply is picked up here. */
    override fun onWindowFocusChanged(focused: Boolean) {
        super.onWindowFocusChanged(focused)
        if (!focused) return
        val clip = getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this)?.toString() ?: return
        report(DevBridge.offer(clip))
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        if (i.getBooleanExtra("watch", false)) { watch(); return }
        if (takeShared(i) == DevBridge.Got.PART) moveTaskToBack(true)
    }

    /** Text sent here with Share, or from the text selection menu, so no copy button is needed. */
    private fun takeShared(i: Intent?): DevBridge.Got {
        val text = when (i?.action) {
            Intent.ACTION_SEND -> i.getCharSequenceExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_PROCESS_TEXT -> i.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            else -> null
        } ?: return DevBridge.Got.NOTHING
        return DevBridge.offer(text.toString()).also { report(it) }
    }

    private fun report(got: DevBridge.Got) {
        val text = when (got) {
            DevBridge.Got.PART -> "Part saved. Copy the next one."
            DevBridge.Got.ALL -> "Full reply received."
            else -> return
        }
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    override fun onResume() { super.onResume(); tick.run() }
    override fun onPause() { super.onPause(); ui.removeCallbacks(tick) }
}

class DevService : Service() {
    companion object {
        private val lines = ArrayList<String>()
        @Volatile private var busy = false
        @Volatile var startedWatch = false
        fun running() = busy
        fun text(): String = synchronized(lines) { lines.takeLast(80).joinToString("\n") }
        private fun add(s: String) { android.util.Log.i("TarxDev", s); synchronized(lines) { lines.add(s) } }
        fun ask(c: Context, text: String) {
            add(text)
            val tap = PendingIntent.getActivity(c, 1, Intent(c, com.tarx.app.ui.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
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
        val screen = Intent(this, com.tarx.app.ui.MainActivity::class.java)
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
            var tap = screen
            try {
                val resolvedRepo = DevRepoResolver.resolve(this, task)
                add("Repo: $resolvedRepo")
                val loop = DevLoop(this, resolvedRepo, intent?.getBooleanExtra("api", false) == true) { line ->
                    add(line)
                    if (line.startsWith("Committing")) DevVoice.say(this, "Pushing the change.")
                    if (line.startsWith("Build failed")) DevVoice.say(this, "The build failed. Trying a fix.")
                }
                if (task.isEmpty()) loop.fetch() else {
                    loop.fetch()
                    loop.run(task)
                    if (loop.lastHotPushed) {
                        result = "Hot-pushed live."
                    } else {
                        check(packageManager.getPackageArchiveInfo(apk(this).path, 0)?.packageName == packageName) {
                            "The downloaded APK is not this app (wrong build flavour?)."
                        }
                        result = "Update ready. Opening installer."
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
            } catch (e: Exception) {
                result = e.message ?: e.javaClass.simpleName
            } finally {
                if (wake.isHeld) wake.release()
                busy = false
            }
            // End the watch with the job; a stream the user started themselves stays on.
            ScreenStream.continuous = false
            if (startedWatch) { startedWatch = false; ScreenStreamService.stop(this) }
            add(result)
            DevVoice.say(this, "Tarx Dev. $result")
            stopForeground(STOP_FOREGROUND_REMOVE)
            nm.notify(72, note(result, tap))
            stopSelf()
        }
        return START_NOT_STICKY
    }
}


