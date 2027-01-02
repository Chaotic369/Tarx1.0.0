package com.tarx.app

import com.tarx.app.executor.themeChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import android.app.Application
import android.content.Context
import com.tarx.app.assistant.*
import com.tarx.app.data.*
import com.tarx.app.executor.OverlayManager
import com.tarx.app.gemini.GeminiClient
import com.tarx.app.recorder.Recorder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect

class TarxApp : Application() {
    val db: TarxDb by lazy { TarxDb.build(this) }
    val settings: SettingsRepo by lazy { SettingsRepo(this) }
    val repo: Repo by lazy { Repo(this, db.dao()) }
    val gemini: GeminiClient by lazy { GeminiClient(settings) }
    val controller: Controller by lazy { Controller(this, repo, settings, gemini) }
    val overlay: OverlayManager by lazy { OverlayManager(this) }
    val recorder: Recorder by lazy { Recorder(packageName) }
    @Volatile var latestPrefs: Prefs = Prefs()
        val live: LiveSession by lazy { LiveSession(this) }

    /** Puts a crash report in the phone's Downloads folder, readable even when Tarx cannot open. */
    private fun saveCrash(text: String) {
        if (android.os.Build.VERSION.SDK_INT < 29) return
        runCatching {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "tarx_crash_${System.currentTimeMillis()}.txt")
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            }
            val uri = contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            if (uri != null) contentResolver.openOutputStream(uri)?.use { it.write(text.take(20000).toByteArray()) }
        }
    }

    /** Native crashes and freezes skip the Java handler, so read why the last run ended. */
    private fun saveLastExit() {
        if (android.os.Build.VERSION.SDK_INT < 30) return
        val last = getSystemService(android.app.ActivityManager::class.java)
            .getHistoricalProcessExitReasons(packageName, 0, 1).firstOrNull() ?: return
        val bad = intArrayOf(
            android.app.ApplicationExitInfo.REASON_CRASH,
            android.app.ApplicationExitInfo.REASON_CRASH_NATIVE,
            android.app.ApplicationExitInfo.REASON_ANR,
            android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
        )
        if (last.reason !in bad) return
        val seen = getSharedPreferences("tarx_diag", Context.MODE_PRIVATE)
        if (last.timestamp <= seen.getLong("at", 0L)) return
        seen.edit().putLong("at", last.timestamp).commit()
        val trace = runCatching { last.traceInputStream?.bufferedReader()?.use { it.readText() } }.getOrNull().orEmpty()
        saveCrash("last exit reason=${last.reason} status=${last.status} ${last.description.orEmpty()}\n$trace")
    }

    override fun onCreate() {
        super.onCreate()
        val older = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            saveCrash("${t.name}\n" + android.util.Log.getStackTraceString(e))
            older?.uncaughtException(t, e)
        }
        runCatching { saveLastExit() }
        SmallText.apply(resources)
        CrashGuard.start(this)
        com.tarx.app.executor.Reminders.init(this)
        runCatching { com.tarx.app.executor.Reminders.sync(this) }
        // Once: remove what the old self-patch / hot push left behind.
        runCatching {
            java.io.File(filesDir, "hot").deleteRecursively()
            val ship = getSharedPreferences("tarx_ship", MODE_PRIVATE)
            if (ship.getBoolean("ui_hot", false)) getExternalFilesDir("ui")?.let { java.io.File(it, "index.html").delete() }
            ship.edit().clear().apply()
        }
        com.tarx.app.sound.TouchGestures.applyDefaults(this)
        // Record any crash to crash.txt, then let Android handle it as before.
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { java.io.File(filesDir, "crash.txt").writeText("${java.util.Date()} ${t.name}\n" + android.util.Log.getStackTraceString(e).take(8000)) }
            previous?.uncaughtException(t, e)
        }
        runCatching { com.tarx.app.assistant.Perf.init(this); com.tarx.app.assistant.Perf.log("app.start") }
        com.tarx.app.assistant.AlfredMemory.warm(filesDir)
        runCatching { com.tarx.app.assistant.MicFx.init(this) }   // saved noise / echo cleaning level
        runCatching { com.tarx.app.data.SpeedLog.attachFile(java.io.File(filesDir, "speed_log.jsonl")) }   // F18
        com.tarx.app.executor.ScreenRules.provider = { settings.userRulesCache }
        com.tarx.app.executor.SelfHeal.known = { pkg -> com.tarx.app.assistant.AppCatalog.known(this, pkg) }
        com.tarx.app.executor.SelfHeal.onHealed = { pkg, old, fixed ->   // save the repaired target into every task of that app that used the old one
            CoroutineScope(Dispatchers.IO).launch {
                runCatching {
                    repo.snapshot().second.filter { it.packageName == pkg && it.steps.any { s -> s.target == old } }.forEach { a ->
                        repo.saveAction(a.copy(steps = a.steps.map { s -> if (s.target == old) s.copy(target = fixed) else s }))
                    }
                }
            }
        }
        com.tarx.app.executor.ScreenIndex.onRead = { pkg, nodes -> CoroutineScope(Dispatchers.IO).launch { runCatching { com.tarx.app.assistant.AppCatalog.learn(this@TarxApp, pkg, nodes) } } }   // node search in the task editor   // "ON <text> => TAP <label>" rules, enforced by the step executor
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
                    settings.prefs.collect {
                        latestPrefs = it
                        com.tarx.app.executor.AccuracyFlag.on = com.tarx.app.data.SpeedMode.of(it) == "accuracy"
                        com.tarx.app.assistant.ScreenStream.watch = com.tarx.app.executor.AccuracyFlag.on
                        com.tarx.app.gemini.Thinking.deep = com.tarx.app.data.SpeedMode.of(it) == "accuracy"
                        com.tarx.app.executor.ScreenIndex.strict = com.tarx.app.gemini.Thinking.deep
                        android.os.Handler(mainLooper).post { com.tarx.app.browser.TarxPlayer.warm(this@TarxApp) }
                        // Keep Tarx always listening (also with the screen off) when the wake word is enabled.
                    }
                }
        com.tarx.app.browser.LyricsPrefetch.start(this)
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch { com.tarx.app.assistant.Understand.warmUp() }   // Hindi / Hinglish vocabulary + regexes, started first so no spoken command waits for it
        // Rewrite tarx_memory.json whenever a rule or saved action changes (and once at start).
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            combine(settings.prefs.map { it.userRules }, repo.actions) { rules, actions -> rules to actions }
                .distinctUntilChanged()
                .collect { (rules, actions) -> runCatching { com.tarx.app.data.MemoryFile.write(this@TarxApp, rules, actions) } }
        }
        com.tarx.app.data.CloudSync.start(this)
        runCatching { reportLastExit() }
        com.tarx.app.data.ExitLog.add("app started")
        runCatching { com.tarx.app.executor.ClipWatcher.start(this) }                 // clipboard history (item 7)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { repo.installedApps() }                                       // app list
            runCatching { repo.warm() }                                                // saved actions, shortcuts, phone contacts
            runCatching { repo.matcher().match("open warm up") }                       // compiles the ~40 control patterns and the matcher before the first real command
            val cloud = runCatching { settings.prefsNow().liveEngine != "local" }.getOrDefault(true)
            runCatching { if (cloud && !settings.geminiKey().isNullOrBlank()) gemini.preconnect() }
            runCatching { if (cloud && !settings.geminiKey().isNullOrBlank()) com.tarx.app.assistant.LiveWarm.warm() }   // voice socket handshake done before the first "Hey Tarx"
            delay(3_000L)   // heavy, and not needed for the first screen
            runCatching { com.tarx.app.executor.ScreenOcr.warm() }
        }   // everything the first command would otherwise build, built now, off the main thread
    }
    /** Shows once, inside Tarx, why the last process ended, so a "the app got cut" can be traced. */
    private fun reportLastExit() {
        if (android.os.Build.VERSION.SDK_INT < 30) return
        val last = getSystemService(android.app.ActivityManager::class.java)
            .getHistoricalProcessExitReasons(packageName, 0, 1).firstOrNull() ?: return
        val seen = getSharedPreferences("tarx_exit", Context.MODE_PRIVATE)
        if (last.timestamp <= seen.getLong("at", 0L)) return
        seen.edit().putLong("at", last.timestamp).apply()
        val trace = java.io.File(filesDir, "crash.txt").takeIf { it.exists() && it.lastModified() > last.timestamp - 60_000 }?.readText()?.take(2000).orEmpty()
        com.tarx.app.data.ExitLog.add("last exit: reason=${last.reason} status=${last.status} importance=${last.importance} ${last.description.orEmpty()} $trace")
        val why = when (last.reason) {
            android.app.ApplicationExitInfo.REASON_CRASH -> "it crashed"
            android.app.ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
            android.app.ApplicationExitInfo.REASON_ANR -> "it stopped responding"
            android.app.ApplicationExitInfo.REASON_LOW_MEMORY -> "the phone ran low on memory"
            android.app.ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Android judged it used too much battery or CPU"
            android.app.ApplicationExitInfo.REASON_SIGNALED, android.app.ApplicationExitInfo.REASON_OTHER -> "the system killed it"
            android.app.ApplicationExitInfo.REASON_USER_REQUESTED -> "it was force stopped or cleared"
            else -> return
        }
        val crash = java.io.File(filesDir, "crash.txt").takeIf { last.reason == android.app.ApplicationExitInfo.REASON_CRASH && it.exists() }
            ?.readText()?.lineSequence()?.take(4)?.joinToString(" ").orEmpty()
        controller.setNotice("Tarx closed last time: $why. ${last.description.orEmpty()} $crash".trim())
    }
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        @Suppress("DEPRECATION")
        if (level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_COMPLETE) runCatching { live.local.releaseModel() }
    }
    private var lastNight = 0
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        SmallText.apply(resources)
        val night = newConfig.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        if (night != lastNight) { lastNight = night; if (ThemeMode.get(this) == ThemeMode.SYSTEM) overlay.themeChanged() }
    }
    companion object { fun get(c: Context): TarxApp = c.applicationContext as TarxApp }
}
