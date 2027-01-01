package com.tarx.app.ui

import com.tarx.app.executor.themeChanged
import com.tarx.app.executor.showRecorder
import com.tarx.app.executor.showFloatingButton
import android.Manifest
import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import java.util.Calendar
import android.util.Base64
import android.view.View
import android.webkit.JavascriptInterface
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.tarx.app.BuildConfig
import com.tarx.app.TarxApp
import com.tarx.app.assistant.AssistantState
import com.tarx.app.assistant.Lanes
import com.tarx.app.assistant.LiveHistory
import com.tarx.app.assistant.SkillQuality
import com.tarx.app.assistant.SkillStore
import com.tarx.app.assistant.TurnLog
import com.tarx.app.assistant.WrongStore
import com.tarx.app.data.*
import com.tarx.app.data.Target
import com.tarx.app.executor.StepExecutor
import com.tarx.app.executor.StepFailure
import com.tarx.app.executor.TarxAccessibilityService
import com.tarx.app.gemini.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * JSON bridge between the HTML UI and the native app. JS calls TarxNative.call(id, method, argsJson); the answer arrives
 * through window.__tarx.res(id, ok, json). Native pushes events through window.__tarx.ev(name, json).
 * Everything the UI shows comes from here; there is no sample data inside the app.
 */
class WebBridge(private val a: MainActivity) {
    private val app = TarxApp.get(a)
    private var recJob: Job? = null
    @Volatile private var cachedTopInsetPx: Int = -1
    @Volatile private var cachedBottomInsetPx: Int = -1
    @Volatile private var statusBarHex: String = "#f5f6f8"
    private var insetWatcherInstalled = false

    init {
        Handler(Looper.getMainLooper()).post {
            runCatching { installInsetWatcher() }
        }
    }

    private fun installInsetWatcher() {
        if (insetWatcherInstalled) return
        val web = a.web
        insetWatcherInstalled = true
        applyStatusBarLook(statusBarHex)
        updateInsetsAndPush(force = false)
        web.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateInsetsAndPush(force = false)
        }
        web.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                updateInsetsAndPush(force = false)
            }
            override fun onViewDetachedFromWindow(v: View) {}
        })
        web.post { updateInsetsAndPush(force = false) }
        web.postDelayed({ updateInsetsAndPush(force = false) }, 250L)
    }



    private var barTop = 0
    private var barBottom = 0
    /** The bar sizes the page must keep clear, sent by MainActivity. */
    fun setInsets(top: Int, bottom: Int) { barTop = top; barBottom = bottom; updateInsetsAndPush(force = true) }
    private fun measureTopInsetPx(): Int = barTop

    private fun measureBottomInsetPx(): Int = barBottom

    private fun updateInsetsAndPush(force: Boolean) {
        val topPx = measureTopInsetPx()
        val botPx = measureBottomInsetPx()
        if (topPx < 0 && botPx < 0) return
        val changed = (topPx >= 0 && topPx != cachedTopInsetPx) || (botPx >= 0 && botPx != cachedBottomInsetPx)
        if (topPx >= 0) cachedTopInsetPx = topPx
        if (botPx >= 0) cachedBottomInsetPx = botPx
        if (changed || force) {
            emit("insets", buildJsonObject {
                if (cachedTopInsetPx >= 0) put("topPx", cachedTopInsetPx)
                if (cachedBottomInsetPx >= 0) put("bottomPx", cachedBottomInsetPx)
            })
        }
    }

    private fun applyStatusBarLook(hex: String) {
        val w = a.window ?: return
        runCatching {
            val color = Color.parseColor(hex)
            if (Build.VERSION.SDK_INT < 35) {
                @Suppress("DEPRECATION")
                w.statusBarColor = android.graphics.Color.TRANSPARENT
                @Suppress("DEPRECATION")
                w.navigationBarColor = android.graphics.Color.TRANSPARENT
            }
            // Stop Android drawing its own shade behind the 3-button navigation bar.
            if (Build.VERSION.SDK_INT >= 29) w.isNavigationBarContrastEnforced = false
            // Both bars are see-through, so the window behind them carries the UI colour.
            w.decorView.setBackgroundColor(color)
            val lum = (Color.red(color) * 299 + Color.green(color) * 587 + Color.blue(color) * 114) / 1000
            WindowCompat.getInsetsController(w, w.decorView).isAppearanceLightStatusBars = lum > 85
            WindowCompat.getInsetsController(w, w.decorView).isAppearanceLightNavigationBars = lum > 85
        }
    }

    @JavascriptInterface fun openAi() { a.runOnUiThread { a.workspace.set("full") } }
    @JavascriptInterface fun isDark(): Boolean = a.isDark
    @JavascriptInterface fun powerSave(): Boolean = (a.getSystemService(Context.POWER_SERVICE) as PowerManager).isPowerSaveMode
    @JavascriptInterface fun uiSource(): String = if (a.customUi.exists()) a.customUi.absolutePath else "bundled (assets/ui/index.html)"
    @JavascriptInterface fun audioLevel(): String = com.tarx.app.assistant.OrbAudio.read(a).toString()
    @JavascriptInterface fun audioMusic(): Boolean = com.tarx.app.assistant.OrbAudio.audible()
    @JavascriptInterface fun audioDetail(): String = com.tarx.app.assistant.OrbAudio.detail.toString()
    @JavascriptInterface fun audioKick(): String = com.tarx.app.assistant.OrbAudio.kick.toString()
    @JavascriptInterface fun uiPoll(): String = com.tarx.app.assistant.AppVoice.takeUi()
    @JavascriptInterface fun topInsetPx(): Int = cachedTopInsetPx
    @JavascriptInterface fun bottomInsetPx(): Int = cachedBottomInsetPx
    @JavascriptInterface fun setStatusBarBg(hex: String) {
        statusBarHex = hex
        a.runOnUiThread { applyStatusBarLook(hex) }
    }

    @JavascriptInterface fun call(id: Int, method: String, args: String) {
        a.runOnUiThread {
            a.lifecycleScope.launch {
                var ok = true
                val tUi = System.nanoTime()
                val out: JsonElement = try { handle(method, Json.parseToJsonElement(args).jsonObject) }
                catch (e: CancellationException) { throw e }
                catch (e: GeminiException) { ok = false; JsonPrimitive((e.message ?: "Gemini error") + (e.retryAfterSec?.let { " Retry in ${it}s." } ?: "")) }
                catch (e: Exception) { ok = false; JsonPrimitive(e.message ?: "Something went wrong. Please try again.") }
                com.tarx.app.assistant.Perf.logUs("ui:$method", (System.nanoTime() - tUi) / 1000, uiDetail(method, args), ok)
                a.web.evaluateJavascript("window.__tarx.res($id,$ok,${js(out)})", null)
            }
        }
    }

    /** Only setPref says what changed; secrets are never shown. */
    private fun uiDetail(method: String, args: String): String {
        if (method != "setPref") return ""
        return runCatching {
            val o = Json.parseToJsonElement(args).jsonObject
            val k = o["key"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (Regex("(?i)key|pin|token|pass|secret").containsMatchIn(k)) k else k + "=" + o["value"]?.jsonPrimitive?.contentOrNull.orEmpty().take(24)
        }.getOrDefault("")
    }

    private fun js(e: JsonElement) = e.toString().replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
    fun emit(name: String, data: JsonElement) = a.runOnUiThread { a.web.evaluateJavascript("window.__tarx&&window.__tarx.ev(${JsonPrimitive(name)},${js(data)})", null) }

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull ?: ""
    private fun JsonObject.bool(k: String) = this[k]?.jsonPrimitive?.booleanOrNull ?: false
    private inline fun <reified T> JsonObject.dec(k: String): T = AppJson.decodeFromJsonElement(this[k] ?: JsonNull)
    private inline fun <reified T> enc(v: T): JsonElement = AppJson.encodeToJsonElement(v)

    // ---------- JSON builders ----------
    private fun prefsJson(p: Prefs) = buildJsonObject {
        put("perfLog", com.tarx.app.assistant.Perf.enabled); put("screenStream", com.tarx.app.assistant.ScreenStream.active); put("silenceSec", p.silenceSec); put("model", p.model)
        put("volumeDoubleDown", p.volumeDoubleDown); put("volumeUpDown", p.volumeUpDown); put("floatingButton", p.floatingButton); put("coachEnabled", com.tarx.app.executor.CoachMode.enabled(app))
        put("confirmRisky", p.confirmRisky); put("tarxFirst", p.tarxFirst); put("turboSteps", p.turboSteps); put("speedMode", com.tarx.app.data.SpeedMode.of(p)); put("hasGeminiKey", p.hasGeminiKey)
        put("externalTriggers", p.externalTriggers); put("liveModel", p.liveModel); put("instantModel", p.instantModel); put("liveVoice", p.liveVoice); put("voices", buildJsonArray { com.tarx.app.assistant.Voices.STANDARD.forEach { add(JsonPrimitive(it)) } }); put("humour", p.humour)
        put("songPlayer", com.tarx.app.assistant.SongPlay.player(app)); put("exoSaavn", com.tarx.app.assistant.Defaults.exoSaavn(app)); put("saavnKbps", com.tarx.app.assistant.Defaults.saavnKbps(app)); put("ytKbps", com.tarx.app.assistant.Defaults.ytKbps(app)); put("overlayOpacity", p.overlayOpacity); put("overlayBg", p.overlayBg); put("overlayText", p.overlayText); put("overlayRadius", p.overlayRadius); put("overlayOrb", p.overlayOrb); put("overlayOutline", p.overlayOutline); put("voiceOutput", p.voiceOutput); put("autoSaveTasks", p.autoSaveTasks); put("accent", p.accent); put("widgets", p.widgets); put("theme", com.tarx.app.data.ThemeMode.get(app))
        put("liveEngine", p.liveEngine); put("adBlock", com.tarx.app.browser.AdBlock.enabled(app)); put("popupBlock", com.tarx.app.browser.AdBlock.popups(app)); put("adBlocked", com.tarx.app.browser.AdBlock.blocked); put("songWords", com.tarx.app.assistant.SongWords.on(app)); put("voskFire", com.tarx.app.assistant.VoskFire.on(app)); put("noWait", com.tarx.app.assistant.InstantControls.noWait(app)); put("aiFirst", com.tarx.app.assistant.Shortcuts.aiFirst(app)); put("localSpeak", p.localSpeak); put("localOffline", p.localOffline); put("askBeforeSend", p.askBeforeSend); put("autoReadScreen", p.autoReadScreen); put("searchBrowser", p.searchBrowser)
        put("autoPinPay", p.autoPinPay); put("hasSavedPin", p.hasSavedPin); put("userRules", buildJsonArray { p.userRules.forEach { add(it) } })
        put("liveModels", buildJsonArray { LIVE_MODELS.forEach { (id, d) -> addJsonObject { put("id", id); put("desc", d) } } })
    }

    @Volatile private var cachedScreenMs: Long = -1L
    @Volatile private var cachedScreenAt: Long = 0L

    private fun screenTimeTodayMs(): Long {
        val nowCheck = System.currentTimeMillis()
        if (cachedScreenAt > 0L && nowCheck - cachedScreenAt < 15_000L) return cachedScreenMs
        val appOps = a.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return -1L
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), a.packageName)
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), a.packageName)
        }
        if (mode != AppOpsManager.MODE_ALLOWED) {
            cachedScreenMs = -1L; cachedScreenAt = nowCheck
            return -1L
        }
        val usm = a.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return -1L
        val start = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val now = System.currentTimeMillis()
        var total = 0L
        runCatching {
            val events = usm.queryEvents(start, now)
            val ev = UsageEvents.Event()
            var curPkg: String? = null
            var curStart = -1L
            while (events.hasNextEvent()) {
                events.getNextEvent(ev)
                when (ev.eventType) {
                    1 -> { // ACTIVITY_RESUMED / MOVE_TO_FOREGROUND
                        if (curStart > 0L) total += (ev.timeStamp - curStart).coerceIn(0L, 4 * 3_600_000L)
                        curPkg = ev.packageName
                        curStart = ev.timeStamp
                    }
                    2, 23 -> { // ACTIVITY_PAUSED / ACTIVITY_STOPPED
                        if (curStart > 0L && ev.packageName == curPkg) {
                            total += (ev.timeStamp - curStart).coerceIn(0L, 4 * 3_600_000L)
                            curStart = -1L; curPkg = null
                        }
                    }
                    16, 17 -> { // SCREEN_NON_INTERACTIVE / KEYGUARD_SHOWN
                        if (curStart > 0L) {
                            total += (ev.timeStamp - curStart).coerceIn(0L, 4 * 3_600_000L)
                            curStart = -1L; curPkg = null
                        }
                    }
                }
            }
            val interactive = (a.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive == true
            if (curStart > 0L && interactive) total += (now - curStart).coerceIn(0L, 4 * 3_600_000L)
        }
        cachedScreenMs = total; cachedScreenAt = now
        return total
    }

    @Volatile private var cachedBridgeStats: JsonObject? = null
    @Volatile private var cachedBridgeStatsAt: Long = 0L

    private fun deviceStatsJson(): JsonObject {
        val nowMs = System.currentTimeMillis()
        cachedBridgeStats?.let { if (nowMs - cachedBridgeStatsAt < 8_000L) return it }
        return buildJsonObject {
        val bm = a.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val bi = runCatching { a.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }.getOrNull()
        val batPct = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 }
            ?: run {
                val lv = bi?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val sc = bi?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
                if (lv >= 0 && sc > 0) (lv * 100) / sc else -1
            }
        val batStatus = bi?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val batCharging = batStatus == BatteryManager.BATTERY_STATUS_CHARGING || batStatus == BatteryManager.BATTERY_STATUS_FULL
        val batTempC = (bi?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0

        val am = a.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val ramTotal = mi.totalMem
        val ramAvail = mi.availMem
        val ramUsed = (ramTotal - ramAvail).coerceAtLeast(0L)

        val st = StatFs(Environment.getDataDirectory().path)
        val storTotal = st.totalBytes
        val storAvail = st.availableBytes
        val storUsed = (storTotal - storAvail).coerceAtLeast(0L)

        val scrMs = screenTimeTodayMs()

        put("batPct", batPct)
        put("batCharging", batCharging)
        put("batTempC", batTempC)
        put("ramUsed", ramUsed)
        put("ramTotal", ramTotal)
        put("storUsed", storUsed)
        put("storTotal", storTotal)
        put("screenTimeMs", scrMs)
        }.also { cachedBridgeStats = it; cachedBridgeStatsAt = nowMs }
    }

    fun assistantJson(s: AssistantState): JsonElement = buildJsonObject {
        put("listening", s.listening); put("heard", s.heard); put("status", s.status); put("thinking", s.thinking); put("running", s.running)
        put("error", s.error?.let { JsonPrimitive(it) } ?: JsonNull)
        putJsonArray("log") { s.log.forEach { l -> addJsonObject { put("text", l.text); put("state", l.state.toString()) } } }
        put("pending", s.pending?.let { p -> buildJsonObject {
            put("title", p.title); put("steps", enc(p.steps)); put("inputs", enc(p.inputs)); put("missing", enc(p.missing)); put("fromAi", p.fromAi); put("risky", enc(p.risky))
        } } ?: JsonNull)
    }

    fun recordingJson(pkg: String): JsonElement = buildJsonObject { put("p", pkg); put("steps", enc(app.recorder.steps.value)) }

    private fun laneJson(act: ActionDef): JsonObject {
        val d = Lanes.resolve(app, act)
        val st = Lanes.state(app, act.id)
        return buildJsonObject {
            put("fast", d.fast)
            put("lane", if (d.fast) "FAST" else "SLOW")
            put("auto", st.mode == "auto")
            put("mode", st.mode)
            put("laneMode", st.mode.uppercase())
            put("reason", d.reason)
            put("laneReason", d.reason)
            put("locked", d.locked)
            put("hardLock", d.locked)
            put("cleanStreak", st.streak)
            put("needsAttention", d.needsAttention)
            put("attentionReason", d.attentionReason)
            put("downshifts", st.downshifts)
            put("history", buildJsonArray { st.history.forEach { add(it) } })
        }
    }

    private suspend fun dataJson(): JsonElement {
        val (apps, actions, aliases) = app.repo.snapshot()
        val runs = app.repo.runs.first()
        return buildJsonObject {
            put("apps", enc(apps)); put("actions", enc(actions))
            put("lanes", buildJsonObject { actions.forEach { x -> put(x.id.toString(), laneJson(x)) } })
            put("aliases", enc(aliases))
            putJsonArray("runs") { runs.forEach { r -> addJsonObject { put("at", r.at); put("title", r.title); put("ok", r.ok); put("detail", r.detail) } } }
        }
    }

    private class P(val id: String, val title: String, val why: String, val group: String, val granted: () -> Boolean)
    private fun has(p: String) = a.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    private val perms = listOf(
        P("accessibility", "Accessibility service", "Performs and records taps, typing and scrolling; volume-key trigger.", "core") { TarxAccessibilityService.connected },
        P("overlay", "Display over other apps", "Optional: floating mic button when the accessibility service is off. The status pill and recorder bubble use the accessibility overlay.", "core") { Settings.canDrawOverlays(a) },
        P("mic", "Microphone", "Listen for commands and the wake word.", "core") { has(Manifest.permission.RECORD_AUDIO) },
        P("notifications", "Notifications", "Required to show the wake-word service notification.", "core") { Build.VERSION.SDK_INT < 33 || has(Manifest.permission.POST_NOTIFICATIONS) },
        P("battery", "Battery optimisation exemption", "Keeps the wake-word service alive in the background.", "core") { (a.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(a.packageName) },
        P("location", "Location (weather)", "Weather for where you are. Without it Tarx asks for the city.", "ondemand") { has(Manifest.permission.ACCESS_COARSE_LOCATION) },
        P("contacts", "Contacts", "Search your contacts to create spoken shortcuts.", "ondemand") { has(Manifest.permission.READ_CONTACTS) && has(Manifest.permission.WRITE_CONTACTS) },
        P("writesettings", "Modify system settings", "Lets Live mode change brightness, rotation and screen timeout.", "ondemand") { Settings.System.canWrite(a) },
        P("dnd", "Do Not Disturb access", "Lets Live mode switch Do Not Disturb on and off.", "ondemand") { (a.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager).isNotificationPolicyAccessGranted },
        P("secure", "Secure settings (adb grant)", "Optional power access: one-time command from a PC, adb shell pm grant com.tarx.app android.permission.WRITE_SECURE_SETTINGS. Unlocks writing secure/global settings.", "ondemand") { has(Manifest.permission.WRITE_SECURE_SETTINGS) },
        P("phone", "Phone", "Place calls directly for “call mom”. Without it Tarx opens the dialer instead.", "ondemand") { has(Manifest.permission.CALL_PHONE) },
        P("sms_send", "Send texts (SMS)", "“Send SMS to Mom hello”. Personal build only.", "ondemand") { has(Manifest.permission.SEND_SMS) },
        P("sms_read", "Read texts (SMS)", "“Read my texts”. Personal build only.", "ondemand") { has(Manifest.permission.READ_SMS) },
        P("calllog", "Call log", "“Missed calls”, “redial”, “call back”. Personal build only.", "ondemand") { has(Manifest.permission.READ_CALL_LOG) },
        P("cal_read", "Calendar (read)", "“What's on my calendar”. Personal build only.", "ondemand") { has(Manifest.permission.READ_CALENDAR) },
        P("cal_write", "Calendar (write)", "“Add event…”, “remind me…”. Personal build only.", "ondemand") { has(Manifest.permission.WRITE_CALENDAR) },
        P("answer", "Answer and end calls", "“Answer”, “hang up”, “reject”. Personal build only.", "ondemand") { has(Manifest.permission.ANSWER_PHONE_CALLS) },
        P("media", "Notification access (music)", "Lets Tarx read and clear your notifications, and lets Home show the playing song with a live visualizer.", "ondemand") { androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(a).contains(a.packageName) },
    )
    /** F25: service health for the Permissions card: restart log, and the instruction when the phone keeps stopping Tarx. */
    private fun healthJson(): JsonElement {
        val r = com.tarx.app.executor.TarxHealth.report(a)
        return buildJsonObject {
            put("connected", r.connected); put("enabledInSettings", r.enabledInSettings)
            put("show", r.advice.show); put("headline", r.advice.headline)
            put("restarts24h", r.snapshot.restarts24h); put("windowFails24h", r.snapshot.windowFails24h)
            put("lastRestart", if (r.snapshot.lastRestartMs > 0) com.tarx.app.executor.ServiceHealth.clock(r.snapshot.lastRestartMs) else "")
            putJsonArray("steps") { r.advice.steps.forEach { add(it) } }
            putJsonArray("lines") { r.lines.forEach { add(it) } }
        }
    }
    private fun permsJson() = buildJsonArray { perms.forEach { p -> addJsonObject { put("id", p.id); put("title", p.title); put("why", p.why); put("group", p.group); put("granted", p.granted()) } } }

    private fun requestPerm(id: String) {
        fun sys(action: String, pkg: Boolean = false) = a.startActivity(Intent(action).apply { if (pkg) data = Uri.parse("package:${a.packageName}") })
        fun rt(p: String) { if (has(p)) a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}"))) else { a.askedPerm = p; a.permLauncher.launch(p) } }
        when (id) {
            "accessibility" -> sys(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            "overlay" -> sys(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true)
            "mic" -> rt(Manifest.permission.RECORD_AUDIO)
            "notifications" -> if (Build.VERSION.SDK_INT >= 33) rt(Manifest.permission.POST_NOTIFICATIONS)
            "battery" -> sys(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, true)
            "contacts" -> {
                val missing = arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS).filter { !has(it) }
                if (missing.isEmpty()) a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.packageName}")))
                else a.permsLauncher.launch(missing.toTypedArray())
            }
            "location" -> rt(Manifest.permission.ACCESS_COARSE_LOCATION)
            "phone" -> rt(Manifest.permission.CALL_PHONE)
            "sms_send" -> rt(Manifest.permission.SEND_SMS)
            "sms_read" -> rt(Manifest.permission.READ_SMS)
            "calllog" -> rt(Manifest.permission.READ_CALL_LOG)
            "answer" -> rt(Manifest.permission.ANSWER_PHONE_CALLS)
            "cal_read" -> rt(Manifest.permission.READ_CALENDAR)
            "cal_write" -> rt(Manifest.permission.WRITE_CALENDAR)
            "writesettings" -> sys(Settings.ACTION_MANAGE_WRITE_SETTINGS, true)
            "dnd" -> sys(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            "media" -> sys(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        }
    }

    private var mediaKey = ""
    private var mediaArt = ""

    private fun mediaController(): android.media.session.MediaController? = try {
        val msm = a.getSystemService(Context.MEDIA_SESSION_SERVICE) as android.media.session.MediaSessionManager
        val l = msm.getActiveSessions(android.content.ComponentName(a, com.tarx.app.executor.NotificationCleaner::class.java))
        val pl = l.filter { val st = it.playbackState?.state; st == android.media.session.PlaybackState.STATE_PLAYING || st == android.media.session.PlaybackState.STATE_BUFFERING }
        pl.firstOrNull { !it.metadata?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank() } ?: pl.firstOrNull() ?: l.firstOrNull()
    } catch (e: Exception) { null }

    private fun mediaAppLabel(pkg: String): String = runCatching {
        a.packageManager.getApplicationLabel(a.packageManager.getApplicationInfo(pkg, 0)).toString()
    }.getOrDefault(pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() })

    private fun mediaJson(force: Boolean): JsonElement {
        val c = mediaController()
        if (c == null) {
            val am = a.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
            return if (am.isMusicActive) buildJsonObject { put("playing", true); put("title", ""); put("artist", ""); put("art", ""); put("same", false); put("basic", true) } else JsonNull
        }
        val md = c.metadata
        val isPlaying = c.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING
        val rawTitle = md?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotBlank() }
            ?: md?.getString(android.media.MediaMetadata.METADATA_KEY_DISPLAY_TITLE)?.takeIf { it.isNotBlank() } ?: ""
        if (rawTitle.isBlank() && !isPlaying) return JsonNull
        val title = rawTitle.ifBlank { mediaAppLabel(c.packageName ?: "") }
        val artist = md?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)?.takeIf { it.isNotBlank() }
            ?: md?.getString(android.media.MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.takeIf { it.isNotBlank() }
            ?: md?.getString(android.media.MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)?.takeIf { it.isNotBlank() }
            ?: md?.getString(android.media.MediaMetadata.METADATA_KEY_AUTHOR)?.takeIf { it.isNotBlank() }
            ?: if (rawTitle.isBlank()) "" else mediaAppLabel(c.packageName ?: "")
        val key = "${c.packageName}|$title|$artist"
        val fresh = force || key != mediaKey
        if (fresh) {
            mediaKey = key
            var bmp: Bitmap? = md?.getBitmap(android.media.MediaMetadata.METADATA_KEY_ART)
                ?: md?.getBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: md?.getBitmap(android.media.MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            if (bmp == null) {
                val us = md?.getString(android.media.MediaMetadata.METADATA_KEY_ART_URI)
                    ?: md?.getString(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
                    ?: md?.getString(android.media.MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
                if (!us.isNullOrBlank() && (us.startsWith("content:") || us.startsWith("file:"))) {
                    bmp = runCatching { a.contentResolver.openInputStream(Uri.parse(us))?.use { android.graphics.BitmapFactory.decodeStream(it) } }.getOrNull()
                }
            }
            mediaArt = if (bmp != null) runCatching {
                val side = minOf(bmp.width, bmp.height).coerceAtLeast(1)
                val sq = if (bmp.width != bmp.height) Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side) else bmp
                val target = minOf(side, 288)
                val sm = if (side > target) Bitmap.createScaledBitmap(sq, target, target, true) else sq
                val bo = ByteArrayOutputStream()
                try { sm.compress(Bitmap.CompressFormat.JPEG, 88, bo) } finally {
                    if (sm !== sq && sm !== bmp) sm.recycle()
                    if (sq !== bmp) sq.recycle()
                }
                "data:image/jpeg;base64," + Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP)
            }.getOrDefault("") else ""
        }
        val ps = c.playbackState
        val playing = ps?.state == android.media.session.PlaybackState.STATE_PLAYING
        val dur = md?.getLong(android.media.MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        var pos = (ps?.position ?: 0L).coerceAtLeast(0L)
        if (playing && ps != null) pos += ((android.os.SystemClock.elapsedRealtime() - ps.lastPositionUpdateTime) * ps.playbackSpeed).toLong()
        if (dur > 0) pos = pos.coerceIn(0L, dur)
        return buildJsonObject {
            put("playing", playing); put("title", title); put("artist", artist); put("app", c.packageName ?: "")
            put("dur", dur); put("pos", pos)
            put("vol", (a.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager).let { it.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).toFloat() / it.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC) })
            put("art", if (fresh) mediaArt else ""); put("same", !fresh); put("basic", false)
        }
    }

    private var duckReq: android.media.AudioFocusRequest? = null

    private fun mediaDuck(on: Boolean) {
        val am = a.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
        if (on) {
            if (duckReq != null) return
            val r = android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setOnAudioFocusChangeListener { _ -> }
                .build()
            if (am.requestAudioFocus(r) == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED) duckReq = r
        } else {
            duckReq?.let { am.abandonAudioFocusRequest(it) }
            duckReq = null
        }
    }

    private fun mediaCtl(cmd: String, ms: Long = 0L) {
        val mc = mediaController() ?: return
        val t = mc.transportControls
        when (cmd) {
            "next" -> t.skipToNext()
            "prev" -> t.skipToPrevious()
            "seek" -> t.seekTo(ms)
            "stop" -> t.stop()
            "app" -> a.packageManager.getLaunchIntentForPackage(mc.packageName ?: "")?.let { a.startActivity(it) }
            else -> if (mc.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING) t.pause() else t.play()
        }
    }

    private suspend fun iconData(pkg: String): String = withContext(Dispatchers.Default) {
        runCatching {
            val bmp = (app.repo.iconFor(pkg) ?: return@runCatching "").toBitmap(96, 96)
            val bo = ByteArrayOutputStream(); bmp.compress(Bitmap.CompressFormat.PNG, 100, bo)
            "data:image/png;base64," + Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP)
        }.getOrDefault("")
    }

    // ---------- methods ----------
    private suspend fun handle(m: String, q: JsonObject): JsonElement = when (m) {
        "boot" -> {
            installInsetWatcher()
            val topPx = measureTopInsetPx().let { if (it >= 0) { cachedTopInsetPx = it; it } else cachedTopInsetPx }
            val botPx = measureBottomInsetPx().let { if (it >= 0) { cachedBottomInsetPx = it; it } else cachedBottomInsetPx }
            val prefs = app.settings.prefs.first()
            val (prefsJ, dataJ, permsJ) = withContext(Dispatchers.Default) {
                Triple(prefsJson(prefs), dataJson(), permsJson())
            }
            buildJsonObject {
                put("dark", a.isDark); put("flavorAll", BuildConfig.ALL_PACKAGES); put("version", BuildConfig.VERSION_NAME)
                put("topInsetPx", topPx)
                put("bottomInsetPx", botPx)
                put("prefs", prefsJ); put("data", dataJ); put("perms", permsJ)
                put("health", runCatching { healthJson() }.getOrDefault(JsonNull))
            }
        }
        "data" -> withContext(Dispatchers.Default) { dataJson() }
        "deviceStats" -> withContext(Dispatchers.Default) { deviceStatsJson() }
        "openUsageSettings" -> { a.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); JsonNull }
        "todosGet" -> withContext(Dispatchers.Default) { Json.parseToJsonElement(com.tarx.app.assistant.TodoStore.jsonString(app)) }
        "todosSave" -> withContext(Dispatchers.Default) { Json.parseToJsonElement(com.tarx.app.assistant.TodoStore.saveFromUi(app, q["data"]?.toString() ?: "{}")) }
        "todosToggle" -> withContext(Dispatchers.Default) { Json.parseToJsonElement(com.tarx.app.assistant.TodoStore.toggleById(app, q.str("id"))) }
        "instantGet" -> withContext(Dispatchers.Default) { val (ap, ac, _) = app.repo.snapshot(); com.tarx.app.assistant.InstantControls.json(app, ap, ac) }
        "instantSet" -> withContext(Dispatchers.Default) { com.tarx.app.assistant.InstantControls.save(app, q); val (ap, ac, _) = app.repo.snapshot(); com.tarx.app.assistant.InstantControls.json(app, ap, ac) }
        "prefs" -> { val p = app.settings.prefs.first(); withContext(Dispatchers.Default) { prefsJson(p) } }
        "perms" -> withContext(Dispatchers.Default) { permsJson() }
        "health" -> withContext(Dispatchers.Default) { healthJson() }
        "healthClear" -> { com.tarx.app.executor.TarxHealth.get(a).clearLog(); withContext(Dispatchers.Default) { healthJson() } }
        "getKey" -> { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey"))); JsonNull }
        "requestPerm" -> { requestPerm(q.str("id")); JsonNull }
        "shortcuts" -> withContext(Dispatchers.Default) { com.tarx.app.assistant.AppShortcuts.list(app, q.str("p")) }
        "appIntents" -> withContext(Dispatchers.Default) { com.tarx.app.assistant.AppCatalog.intents(app, q.str("p")) }
        "appNodes" -> withContext(Dispatchers.Default) { com.tarx.app.assistant.AppCatalog.nodes(app, q.str("p"), app.repo.snapshot().second) }
        "shortcutAdd" -> {
            a.startActivity(Intent(a, com.tarx.app.assistant.ShortcutPickActivity::class.java)
                .putExtra("pkg", q.str("p")).putExtra("cls", q.str("cls")).putExtra("uri", q.str("uri")).putExtra("label", q.str("label")))
            JsonNull
        }
        "media" -> withContext(Dispatchers.Default) { mediaJson(q.bool("fresh")) }
        "mediaCtl" -> { mediaCtl(q.str("c"), q["ms"]?.jsonPrimitive?.longOrNull ?: 0L); JsonNull }
        "mediaDuck" -> { mediaDuck(q.bool("on")); JsonNull }
        "mediaRepeat" -> withContext(Dispatchers.Main) { if (q.bool("tap")) com.tarx.app.browser.Repeat.next(a); JsonPrimitive(com.tarx.app.browser.Repeat.mode) }
        "mediaFull" -> withContext(Dispatchers.Main) { JsonPrimitive(com.tarx.app.browser.LyricsPanel.show(a, true)) }
        "mediaVol" -> { val am = a.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager; val mx = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC); am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, ((q["v"]?.jsonPrimitive?.float ?: 0f) * mx + 0.5f).toInt().coerceIn(0, mx), 0); JsonNull }
        "icon" -> JsonPrimitive(iconData(q.str("p")))
        "installed" -> withContext(Dispatchers.Default) { buildJsonArray { app.repo.installedApps().forEach { x -> addJsonObject { put("p", x.packageName); put("label", x.label) } } } }
        "addApp" -> { val p = q.str("p").trim(); val manual = q.bool("manual")
            val note = if (manual && !app.repo.isInstalled(p)) "$p is not installed on this phone. Added anyway so you can build actions for it." else ""
            app.repo.addApp(p, q.str("label"), manual); app.live.refreshCatalog(); JsonPrimitive(note) }
        "removeApp" -> { app.repo.removeApp(q.str("p")); app.live.refreshCatalog(); JsonNull }
        "saveAction" -> {
            var act: ActionDef = q.dec("action")
            val old = app.repo.snapshot().second.firstOrNull { it.id == act.id }
            if (old != null) act = act.copy(steps = SkillQuality.keepLearned(old.steps, act.steps))
            val id = app.repo.saveAction(act)
            if (SkillStore.load(app).any { it.actionId == id }) SkillStore.learned(app, id, act.name, changed = old == null || old.steps != act.steps)
            app.live.refreshCatalog()
            JsonPrimitive(id)
        }
        "lane", "setActionLane" -> {
            val id = q.str("id").toLongOrNull() ?: 0L
            val act = app.repo.snapshot().second.firstOrNull { it.id == id }
            if (m == "setActionLane" && act != null) Lanes.choose(app, act, q.str("mode"))
            if (act == null) JsonNull else laneJson(act)
        }
        "resetLanes" -> { Lanes.resetAll(app); JsonNull }
        "deleteAction" -> {
            val id = q["id"]!!.jsonPrimitive.long
            app.repo.deleteAction(id); SkillStore.forget(app, id); app.live.refreshCatalog(); JsonNull
        }
        "contacts" -> if (!has(Manifest.permission.READ_CONTACTS)) buildJsonObject { put("needsPermission", true) }
            else buildJsonObject { put("results", buildJsonArray { app.repo.searchContacts(q.str("q")).forEach { c -> addJsonObject { put("name", c.name); put("number", c.number) } } }) }
        "saveAlias" -> { app.repo.saveAlias(q.dec("alias")); JsonNull }
        "deleteAlias" -> { app.repo.deleteAlias(q.str("alias")); JsonNull }
        "cleanRecording" -> {
            val raw: List<Step> = q.dec("steps")
            val cleaned = app.recorder.cleanRecordedSteps(raw)
            buildJsonObject { put("steps", enc(cleaned)) }
        }
        // assistant
        "listen" -> { app.live.trigger("Mic tap"); JsonNull }
        "dryRunPending" -> {
            val inps: Map<String, String> = q["inputs"]?.jsonObject?.mapValues { it.value.jsonPrimitive.content } ?: emptyMap()
            app.controller.dryRunPending(inps)
            JsonNull
        }
        "approvePending" -> {
            val inps: Map<String, String> = q["inputs"]?.jsonObject?.mapValues { it.value.jsonPrimitive.content } ?: emptyMap()
            val save = q.bool("saveMacro")
            app.controller.approve(inps, saveAsMacro = save)
            JsonNull
        }
        "stopListen" -> { app.live.stop(); JsonNull }
        "liveStart" -> { app.live.start(); JsonNull }
        "liveStop" -> { app.live.stop(); JsonNull }
        "liveStartLocal" -> { if (app.live.active.value) app.live.stop() else app.live.start("Settings", mic = true, forceLocal = true); JsonNull }
        "taught" -> {
            val g = com.tarx.app.executor.GestureTeach
            JsonPrimitive(if (q.str("op") == "set") runCatching { g.importAll(app, q.str("data")); "" }.getOrElse { it.message ?: "Could not read that text" } else g.exportAll(app))
        }
        "touch" -> {
            val op = q.str("op")
            if (op == "set") com.tarx.app.sound.TouchGestures.save(app, q.str("data"))
            if (op == "play") {
                val name = q.str("name")
                a.runOnUiThread { a.moveTaskToBack(true) }
                android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ com.tarx.app.sound.TouchGestures.play(app, name) }, 2500L)
            }
            JsonPrimitive(if (op == "export") com.tarx.app.sound.TouchGestures.export(app) else com.tarx.app.sound.TouchGestures.load(app))
        }
        "sound" -> {
            com.tarx.app.sound.SoundEngine.init(app)
            val op = q.str("op")
            if (op.isNotEmpty() && op != "get") withContext(Dispatchers.Default) { com.tarx.app.sound.SoundEngine.command(q.keys.associateWith { q.str(it) }) }
            if ((op == "teach" || ((op == "enable" || op == "wordsOn" || op == "tfOn") && q.str("value") == "true")) && app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                a.runOnUiThread { a.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 77) }
            else com.tarx.app.sound.SoundService.ensure(a)
            Json.parseToJsonElement(com.tarx.app.sound.SoundEngine.status().toString())
        }
        "liveState" -> JsonPrimitive(app.live.active.value)
        "liveSessions" -> LiveHistory.sessionsJson(app)
        "diagReport" -> JsonPrimitive(withContext(Dispatchers.IO) { com.tarx.app.assistant.DiagReport.export(app, a, q.str("mode")) })
        "clearLive" -> { LiveHistory.clear(app); JsonNull }
        // F12: "that was wrong" on a request, the list of marked requests, and taking a mark back
        "flagWrong" -> { val r = app.live.flagWrongAt(q.str("at").toLongOrNull() ?: 0L)
            buildJsonObject { put("found", r != null); put("flagged", r == true); put("ids", buildJsonArray { WrongStore.ids(app).forEach { add(it) } }) } }
        "wrongIds" -> buildJsonArray { WrongStore.ids(app).forEach { add(it) } }
        "wrongList" -> { val l = WrongStore.load(app)
            buildJsonObject { put("items", AppJson.encodeToJsonElement(l)); put("report", TurnLog.report(l))
                put("patterns", buildJsonArray { TurnLog.patterns(l).forEach { (k, n) -> addJsonObject { put("k", k); put("n", n) } } }) } }
        "wrongDelete" -> { WrongStore.delete(app, q.str("id").toLongOrNull() ?: 0L); JsonNull }
        "wrongClear" -> { WrongStore.clear(app); JsonNull }
        "liveSkills" -> { val meta = SkillStore.load(app).associateBy { it.actionId }
            buildJsonArray { app.repo.snapshot().second.filter { meta.containsKey(it.id) }.forEach { d ->
                val sk = meta[d.id]!!
                val ld = Lanes.resolve(app, d)
                val ls = Lanes.state(app, d.id)
                addJsonObject {
                    put("id", d.id); put("name", d.name); put("steps", d.steps.size)
                    put("runs", sk.runs); put("ok", sk.ok); put("avgMs", sk.avgMs); put("version", sk.version)
                    put("lastError", sk.lastError); put("score", SkillQuality.label(sk)); put("grade", sk.grade.name)
                    put("lane", if (ld.fast) "FAST" else "SLOW"); put("laneMode", ls.mode.uppercase()); put("laneReason", ld.reason)
                    put("cleanStreak", ls.streak); put("hardLock", ld.locked)
                    put("needsAttention", ld.needsAttention); put("attentionReason", ld.attentionReason)
                    put("phrases", buildJsonArray { d.phrases.forEach { add(it) } })
                }
            } } }
        "liveSkillDelete" -> { val id = q.str("id").toLongOrNull(); if (id != null) { app.repo.deleteAction(id); SkillStore.forget(app, id); app.live.refreshCatalog() }; JsonNull }
        "stop" -> { app.controller.stop(); JsonNull }
        "command" -> { app.live.sendText(q.str("text")); JsonNull }
        "timelineReport" -> JsonPrimitive(com.tarx.app.assistant.TurnTimeline.report(app.filesDir))
        "liveSend" -> { app.live.sendText(q.str("text")); JsonNull }
        "liveMic" -> { app.live.setMic(!app.live.micOn.value); JsonNull }
        "liveChat" -> LiveHistory.chatJson(app.live.chat.value)
        "liveMicState" -> JsonPrimitive(app.live.micOn.value)
        "timerState" -> buildJsonObject {
            put("active", com.tarx.app.executor.BlackoutOverlay.hasTimer)
            put("type", com.tarx.app.executor.BlackoutOverlay.timerType)
            put("len", com.tarx.app.executor.BlackoutOverlay.timerLenMs)
            put("from", com.tarx.app.executor.BlackoutOverlay.timerFromMs)
            put("paused", com.tarx.app.executor.BlackoutOverlay.timerPausedAtMs)
            put("label", com.tarx.app.executor.BlackoutOverlay.timerLabel)
            put("done", com.tarx.app.executor.BlackoutOverlay.timerDone)
        }
        "timerCtl" -> {
            when (q.str("a")) {
                "pause" -> com.tarx.app.executor.BlackoutOverlay.togglePause()
                "restart" -> com.tarx.app.executor.BlackoutOverlay.restartTimer()
                "blackout" -> com.tarx.app.executor.BlackoutOverlay.enterBlackoutFromMain()
                "stop" -> com.tarx.app.executor.BlackoutOverlay.close()
            }
            buildJsonObject {
                put("active", com.tarx.app.executor.BlackoutOverlay.hasTimer)
                put("type", com.tarx.app.executor.BlackoutOverlay.timerType)
                put("len", com.tarx.app.executor.BlackoutOverlay.timerLenMs)
                put("from", com.tarx.app.executor.BlackoutOverlay.timerFromMs)
                put("paused", com.tarx.app.executor.BlackoutOverlay.timerPausedAtMs)
                put("label", com.tarx.app.executor.BlackoutOverlay.timerLabel)
                put("done", com.tarx.app.executor.BlackoutOverlay.timerDone)
            }
        }
        "approve" -> { app.controller.approve(q.dec("inputs")); JsonNull }
        "reject" -> { app.controller.reject(); JsonNull }
        "clearError" -> { app.controller.clearError(); JsonNull }
        "run" -> { app.controller.execute(q.str("title"), q.dec("steps"), q.dec("inputs")); JsonNull }
        "testStep" -> {
            val svc = TarxAccessibilityService.instance
            if (svc == null) JsonPrimitive("Failed: accessibility service is off.")
            else { val s: Step = q.dec("step"); JsonPrimitive(try { "OK: " + StepExecutor(svc.driver(), secretProvider = { app.settings.savedPassword() }).runStep(s) } catch (e: StepFailure) { "Failed: " + e.message }) }
        }
        "record" -> {
            val pkg = q.str("p"); val rec = app.recorder; val overlay = app.overlay
            if (TarxAccessibilityService.instance == null) throw IllegalStateException("Turn on the accessibility service first (Settings > Permissions).")
            rec.start(pkg)
            overlay.showRecorder(onStop = {
                rec.stop(); overlay.hideRecorder(); recJob?.cancel(); rec.review.value = pkg
                a.startActivity(Intent(a, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }, countText = { "${rec.steps.value.size} steps" })
            recJob?.cancel(); recJob = a.lifecycleScope.launch { rec.steps.collect { overlay.updateRecorder("${it.size} steps") } }
            val li = app.repo.launchIntent(pkg)
            if (li != null) { a.startActivity(li.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); JsonNull } else JsonPrimitive("This app has no launcher activity; open it manually.")
        }
        "draft" -> {
            val pkg = q.str("p"); val label = app.repo.snapshot().first.firstOrNull { it.packageName == pkg }?.label ?: pkg
            val model = app.settings.prefs.first().model; val cmd = "In $label ($pkg): ${q.str("text")}"
            val first = PlanValidator.validate(app.gemini.plan(cmd, listOf(AppDef(pkg, label)), model), setOf(pkg))
            // One automatic retry that tells Gemini exactly what was wrong with its first plan.
            val result = if (first is PlanResult.Invalid) PlanValidator.validate(app.gemini.plan(cmd + "\nYour previous plan was rejected: " + first.errors.joinToString(" ") + " Return a corrected plan.", listOf(AppDef(pkg, label)), model), setOf(pkg)) else first
            when (result) { is PlanResult.Ok -> enc(result.steps); is PlanResult.Invalid -> throw IllegalStateException(result.errors.joinToString(" ")) }
        }
        // settings
        "setPref" -> { setPref(q.str("key"), q["value"]!!.jsonPrimitive); prefsJson(app.settings.prefs.first()) }
        "savePin" -> { val pin = q.str("pin").trim(); if (pin.isEmpty()) throw IllegalArgumentException("PIN is empty"); app.settings.savePassword(pin); prefsJson(app.settings.prefs.first()) }
        "clearPin" -> { app.settings.clearPassword(); prefsJson(app.settings.prefs.first()) }
        "addRule" -> {
            val rule = q.str("rule").trim()
            if (rule.isNotEmpty()) {
                app.settings.addUserRule(rule)
                if (Regex("(?i)\\b(pin|mpin|pay|payment)\\b").containsMatchIn(rule) &&
                    Regex("(?i)don.?t ask|never ask|myself|auto|always enter|without asking").containsMatchIn(rule)) app.settings.setAutoPinPay(true)
            }
            prefsJson(app.settings.prefs.first())
        }
        "memTasks" -> buildJsonArray {
            com.tarx.app.assistant.TaskJournal.load(app).sortedByDescending { it.startedAt }.take(15).forEach { t ->
                add(buildJsonObject { put("id", t.id.toString()); put("text", t.goal.ifBlank { "(untitled)" }); put("result", t.outcome.ifBlank { "not confirmed" }) })
            }
        }
        "forgetTask" -> { com.tarx.app.assistant.TaskJournal.remove(app, q.str("id").toLong()); JsonPrimitive(true) }
        "forgetPhrase" -> {
            val (_, actions, _) = app.repo.snapshot()
            actions.firstOrNull { it.id == q.str("id").toLong() }?.let { a -> app.repo.saveAction(a.copy(phrases = a.phrases - q.str("phrase"))); app.live.refreshCatalog() }
            JsonPrimitive(true)
        }
        "deleteRule" -> { app.settings.removeUserRule(q.str("rule")); prefsJson(app.settings.prefs.first()) }
        "saveKey" -> saveKey(q.str("key"))
        "cloudStatus" -> JsonPrimitive(com.tarx.app.data.CloudSync.status)
        "cloudSignIn" -> JsonPrimitive(com.tarx.app.data.CloudSync.signIn(app, q.str("email"), q.str("password")))
        "cloudSignOut" -> JsonPrimitive(com.tarx.app.data.CloudSync.signOut(app))
        "models" -> modelsJson(app.gemini.listModels())
        "export" -> { a.exportLauncher.launch("tarx-export.json"); JsonNull }
        "import" -> { a.importLauncher.launch(arrayOf("application/json", "text/plain")); JsonNull }
        "clearRuns" -> { app.repo.clearRuns(); JsonNull }
        "openAssistantSettings" -> { a.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)); JsonNull }
        "uiInfo" -> buildJsonObject { put("source", uiSource()); put("custom", a.customUi.absolutePath) }
        "resetUi" -> { a.customUi.delete(); a.runOnUiThread { a.loadUi() }; JsonNull }
        "reloadUi" -> { a.runOnUiThread { a.loadUi() }; JsonNull }
        // chat
        "chat" -> chat(q)
        "applyProposal" -> JsonPrimitive(applyProposal(q["proposal"]!!.jsonObject))
        else -> throw IllegalArgumentException("Unknown method $m")
    }

    private suspend fun setPref(k: String, v: JsonPrimitive) {
        val s = app.settings
        when (k) {
            "perfLog" -> com.tarx.app.assistant.Perf.setEnabled(app, v.boolean)
            "screenStream" -> {
                app.getSharedPreferences("tarx_stream", android.content.Context.MODE_PRIVATE).edit().putBoolean("wanted", v.boolean).apply()
                if (v.boolean) a.requestProjection() else com.tarx.app.assistant.ScreenStreamService.stop(app)
            }
            "silenceSec" -> s.setSilence(v.float)
            "volumeDoubleDown" -> s.setVolDD(v.boolean)
            "volumeUpDown" -> s.setVolUD(v.boolean)
            "confirmRisky" -> s.setConfirm(v.boolean)
            "tarxFirst" -> s.setTarxFirst(v.boolean)
            "turboSteps" -> s.setTurbo(v.boolean)
            "speedMode" -> {
                s.setSpeedMode(v.content)
                if (v.content == "accuracy" && !com.tarx.app.assistant.ScreenStream.active) a.runOnUiThread { a.requestProjection() }
            }
            "externalTriggers" -> s.setExternal(v.boolean)
            "model" -> s.setModel(v.content)
            "liveModel" -> s.setLiveModel(v.content)
            "instantModel" -> s.setInstantModel(v.content)
            "liveVoice" -> { s.setLiveVoice(v.content); app.live.voiceChanged(v.content) }
            "humour" -> {
                val n = v.content.toIntOrNull()?.coerceIn(0, 100) ?: com.tarx.app.assistant.Humour.resolve(app.latestPrefs.humour, v.content) ?: return
                s.setHumour(n); app.latestPrefs = app.latestPrefs.copy(humour = n); app.live.humourChanged(n)
            }
            "localSpeak" -> s.setLocalSpeak(v.boolean)
            "localOffline" -> s.setLocalOffline(v.boolean)
            "overlayOpacity" -> { s.setOverlayOpacity(v.float.toInt()); app.overlay.applyPrefs(s.prefs.first()) }
            "theme" -> { com.tarx.app.data.ThemeMode.set(app, v.content); app.overlay.themeChanged() }
            "overlayBg" -> { s.setOverlayBg(v.content); app.overlay.applyPrefs(s.prefs.first()) }
            "overlayText" -> { s.setOverlayText(v.float); app.overlay.applyPrefs(s.prefs.first()) }
            "overlayRadius" -> { s.setOverlayRadius(v.float.toInt()); app.overlay.applyPrefs(s.prefs.first()) }
            "songPlayer" -> com.tarx.app.assistant.SongPlay.setPlayer(app, v.content)
            "saavnKbps" -> v.content.toInt().let { kbps ->
                com.tarx.app.assistant.Defaults.setSaavnKbps(app, kbps)
                android.os.Handler(android.os.Looper.getMainLooper()).post { com.tarx.app.browser.FastPlayer.quality(kbps) }
            }
            "ytKbps" -> {
                com.tarx.app.assistant.Defaults.setYtKbps(app, v.content.toInt())
                android.os.Handler(android.os.Looper.getMainLooper()).post { com.tarx.app.browser.FastPlayer.youtubeQuality(app) }
            }
            "exoSaavn" -> com.tarx.app.assistant.Defaults.setExoSaavn(app, v.boolean)
            "overlayOrb" -> { s.setOverlayOrb(v.float.toInt()); app.overlay.applyPrefs(s.prefs.first()) }
            "overlayOutline" -> { s.setOverlayOutline(v.boolean); app.overlay.applyPrefs(s.prefs.first()) }
            "voiceOutput" -> s.setVoiceOutput(v.content)
            "widgets" -> { s.setWidgets(v.content); app.overlay.applyPrefs(s.prefs.first()) }
            "aiFirst" -> com.tarx.app.assistant.Shortcuts.setAiFirst(app, v.boolean)
            "autoSaveTasks" -> s.setAutoSaveTasks(v.boolean)
            "accent" -> { s.setAccent(v.content); app.overlay.applyPrefs(s.prefs.first()) }
            "liveEngine" -> s.setLiveEngine(v.content)
            "voskFire" -> com.tarx.app.assistant.VoskFire.set(app, v.boolean)
            "songWords" -> com.tarx.app.assistant.SongWords.set(app, v.boolean)
            "adBlock" -> com.tarx.app.browser.AdBlock.set(app, "ads", v.boolean)
            "popupBlock" -> com.tarx.app.browser.AdBlock.set(app, "popups", v.boolean)
            "noWait" -> com.tarx.app.assistant.InstantControls.setNoWait(app, v.boolean)
            "askBeforeSend" -> s.setAskBeforeSend(v.boolean)
            "autoPinPay" -> s.setAutoPinPay(v.boolean)
            "autoReadScreen" -> s.setAutoReadScreen(v.boolean)
            "searchBrowser" -> s.setSearchBrowser(v.content)
            "coachEnabled" -> com.tarx.app.executor.CoachMode.setEnabled(app, v.boolean)
            "floatingButton" -> { s.setFloat(v.boolean); app.overlay.showFloatingButton(v.boolean) }
            else -> throw IllegalArgumentException("Unknown setting $k")
        }
    }

    private fun modelsJson(l: List<ModelInfo>) = buildJsonArray { l.forEach { m -> addJsonObject { put("id", m.id); put("name", m.displayName); put("desc", m.description) } } }

    /** Real ListModels + generateContent request. The key is stored (encrypted) only if the test succeeds. */
    private suspend fun saveKey(key: String): JsonElement {
        val k = key.trim(); val model = app.settings.prefs.first().model
        val list = app.gemini.listModels(k)
        val use = if (list.any { it.id == model }) model else list.firstOrNull { it.id.contains("flash-lite") }?.id ?: list.firstOrNull { it.id.contains("flash") }?.id ?: model
        val reply = app.gemini.test(k, use)
        app.settings.saveGeminiKey(k); if (use != model) app.settings.setModel(use)
        return buildJsonObject {
            put("status", "Connected · $use replied “${reply.take(20)}”" + if (use != model) " ($model was not in your model list, switched)" else "")
            put("models", modelsJson(list)); put("model", use)
        }
    }

    private suspend fun chat(q: JsonObject): JsonElement {
        val (apps, actions, _) = app.repo.snapshot()
        val ctx = "Apps: " + (apps.map { it.label to it.packageName } + app.repo.installedApps().take(200).map { it.label to it.packageName }).distinct().joinToString { "${it.first}=${it.second}" } + "\nActions: " + actions.joinToString { "${it.name}@${it.packageName}" }
        val hist = q["history"]!!.jsonArray.map { it.jsonObject.str("role") to it.jsonObject.str("text") }
        val r = app.gemini.chat(hist, app.settings.prefs.first().model, ctx)
        val errs = mutableListOf<String>()
        val props = r.toolCalls.mapNotNull { c -> try { proposal(c) } catch (e: Exception) { errs += "I could not build that ${c.name} proposal (${e.message}). Try rephrasing."; null } }
        return buildJsonObject {
            put("text", (listOf(r.text.trim()) + errs).filter { it.isNotBlank() }.joinToString("\n"))
            putJsonArray("proposals") { props.forEach { add(it) } }
        }
    }

    private fun proposal(c: ToolCall): JsonObject? = when (c.name) {
        "create_action" -> {
            val pkg = c.args["packageName"]!!.jsonPrimitive.content
            val planSteps = AppJson.decodeFromJsonElement<List<PlanStep>>(c.args["steps"] ?: throw IllegalArgumentException("it sent no steps"))
            val known = app.repo.installedApps().map { it.packageName }.toSet() + pkg
            when (val res = PlanValidator.validate(Plan("", planSteps), known)) {
                is PlanResult.Ok -> buildJsonObject { put("kind", "action"); put("packageName", pkg); put("name", c.args["name"]!!.jsonPrimitive.content); put("steps", enc(res.steps)) }
                is PlanResult.Invalid -> throw IllegalArgumentException(res.errors.joinToString(" "))
            }
        }
        "set_setting" -> buildJsonObject { put("kind", "setting"); put("key", c.args["key"]?.jsonPrimitive?.content ?: ""); put("value", c.args["value"]?.jsonPrimitive?.content ?: "") }
        else -> null
    }

    /** Runs only after the user taps Approve in the UI. */
    private suspend fun applyProposal(p: JsonObject): String = when (p.str("kind")) {
        "action" -> {
            val pkg = p.str("packageName")
            if (app.repo.snapshot().first.none { it.packageName == pkg }) app.repo.addApp(pkg, pkg, true)
            app.repo.saveAction(ActionDef(packageName = pkg, name = p.str("name"), steps = p.dec("steps"))); "Saved action “${p.str("name")}”."
        }
        "setting" -> when (p.str("key")) {
            "silenceSec" -> p.str("value").toFloatOrNull()?.takeIf { it in 0f..10f }?.let { app.settings.setSilence(it); "Silence set to $it s." } ?: "Refused: silenceSec must be 0–10 (0 = instant, no wait)."
            "model" -> { app.settings.setModel(p.str("value")); "Model set to ${p.str("value")}." }
            "confirmRisky" -> { app.settings.setConfirm(p.str("value").toBooleanStrictOrNull() ?: true); "Updated confirmation setting." }
            else -> "Refused: unknown setting “${p.str("key")}”."
        }
        else -> "Refused: unknown proposal."
    }

    // ---------- file picker results ----------
    fun onExport(u: Uri) { a.lifecycleScope.launch { runCatching {
        val t = app.repo.exportJson(); a.contentResolver.openOutputStream(u)!!.use { it.write(t.toByteArray()) }; emit("toast", JsonPrimitive("Exported."))
    }.onFailure { emit("toast", JsonPrimitive("Export failed: ${it.message}")) } } }
    fun onImport(u: Uri) { a.lifecycleScope.launch {
        val msg = runCatching { app.repo.importJson(a.contentResolver.openInputStream(u)!!.bufferedReader().readText()) }.getOrElse { "Import failed: ${it.message}" }
        emit("toast", JsonPrimitive(msg)); emit("resume", JsonNull)
    } }
}