package com.tarx.app.ui

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.tarx.app.BuildConfig
import com.tarx.app.TarxApp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonNull
import java.io.File

/** Hosts the HTML UI (assets/ui/index.html, or a custom file pushed to the app's files/ui folder) and the native bridge. */
class MainActivity : ComponentActivity() {
    lateinit var web: WebView
    private lateinit var bridge: WebBridge
    lateinit var ai: com.tarx.app.browser.AiPane
    lateinit var workspace: com.tarx.app.browser.BrowserWorkspace
    private var secondPane: com.tarx.app.browser.AiPane? = null
    private var fetchPane: com.tarx.app.browser.AiPane? = null
    private var playerPane: com.tarx.app.browser.AiPane? = null

    var askedPerm: String? = null
    val permLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        // Android shows no dialog once a permission is blocked, so open App info where it can be allowed.
        val p = askedPerm
        if (!ok && p != null && !shouldShowRequestPermissionRationale(p)) openAppInfo()
        bridge.emit("resume", JsonNull)
    }
    private fun openAppInfo() = startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName")))
    val permsLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { bridge.emit("resume", JsonNull) }
    val exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { u -> if (u != null) bridge.onExport(u) }
    private var fileCallback: android.webkit.ValueCallback<Array<android.net.Uri>>? = null
    private val imageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { u ->
        fileCallback?.onReceiveValue(if (u != null) arrayOf(u) else null); fileCallback = null
    }
    val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { u -> if (u != null) bridge.onImport(u) }

    private var consentT0 = 0L
    companion object {
        /** Set by a voice request to read the screen while sharing is off. */
        @Volatile var askShare = false
        private var streamAsked = false
    }
    private var backAfterShare = false
    val projLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val d = r.data
        val ms = android.os.SystemClock.elapsedRealtime() - consentT0
        if (r.resultCode == RESULT_OK && d != null) {
            com.tarx.app.assistant.Perf.log("stream.consent", ms, "granted")
            com.tarx.app.assistant.ScreenStreamService.start(this, r.resultCode, d)
        } else com.tarx.app.assistant.Perf.log("stream.consent", ms, "denied", ok = false)
        if (backAfterShare) { backAfterShare = false; moveTaskToBack(true) }   // back to the screen the user wants read
        bridge.emit("resume", JsonNull)
        web.postDelayed({ bridge.emit("resume", JsonNull) }, 900)   // the stream starts a moment after the dialog closes
    }

    /** Android's screen-capture dialog (needed once per stream session on Android 14+). */
    fun requestProjection() {
        consentT0 = android.os.SystemClock.elapsedRealtime()
        val mpm = getSystemService(android.media.projection.MediaProjectionManager::class.java)
        projLauncher.launch(if (Build.VERSION.SDK_INT >= 34) mpm.createScreenCaptureIntent(android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay()) else mpm.createScreenCaptureIntent())
    }

    val customUi: File get() = File(getExternalFilesDir("ui"), "index.html")
    val isDark: Boolean get() = com.tarx.app.data.ThemeMode.isDark(this)

    /** Asked once: without this exemption many phones stop background apps. */
    private fun askToStayAlive() = runCatching {
        val prefs = getSharedPreferences("tarx_alive", MODE_PRIVATE)
        if (prefs.getBoolean("asked", false) || getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) return@runCatching
        prefs.edit().putBoolean("asked", true).apply()
        startActivity(android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:$packageName")))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(if (isDark) com.tarx.app.R.style.Theme_Tarx else com.tarx.app.R.style.Theme_Tarx_Light)
        com.tarx.app.SmallText.apply(resources)
        enableEdgeToEdge()
                if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true) }
                else @Suppress("DEPRECATION") window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
                super.onCreate(savedInstanceState)
        if (com.tarx.app.CrashGuard.needsRecovery(this)) {
            startActivity(Intent(this, com.tarx.app.SafeRecoveryActivity::class.java)); finish(); return
        }
        window.attributes = window.attributes.apply { preferredRefreshRate = 120f }
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)   // chrome://inspect to edit the UI live
        val bg = if (isDark) Color.parseColor("#000000") else Color.parseColor("#F3F3F3")
        window.decorView.setBackgroundColor(bg)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = !isDark
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = !isDark
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.also { it.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        hideBars()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        @Suppress("DEPRECATION") run { window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT }
        if (Build.VERSION.SDK_INT >= 29) { window.isStatusBarContrastEnforced = false; window.isNavigationBarContrastEnforced = false }
        web = WebView(this).apply {
            alpha = 0f   // stay hidden until all head stylesheets finish first styled frame (zero flash/jitter)
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true; settings.allowFileAccess = true
            settings.textZoom = com.tarx.app.SmallText.zoom(0.9f)   // smaller text only; boxes, icons and spacing keep their size
            setBackgroundColor(bg); overScrollMode = WebView.OVER_SCROLL_NEVER
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String?) {
                    view.post { if (view.alpha < 1f) view.alpha = 1f }
                }
                // A dead renderer (GPU / shader crash) must not take the app down: rebuild the screen.
                override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                    (view.parent as? android.view.ViewGroup)?.removeView(view)
                    recreate(); return true
                }
            }
            postDelayed({ if (alpha < 1f) alpha = 1f }, 450L)
            webChromeClient = object : WebChromeClient() {
                override fun onGeolocationPermissionsShowPrompt(origin: String, callback: android.webkit.GeolocationPermissions.Callback) =
                    com.tarx.app.browser.Geo.ask(this@MainActivity, origin, callback)
                override fun onShowFileChooser(view: WebView?, callback: android.webkit.ValueCallback<Array<android.net.Uri>>?, params: FileChooserParams?): Boolean {
                    fileCallback?.onReceiveValue(null); fileCallback = callback
                    imageLauncher.launch("image/*"); return true
                }
            }
        }
        if (Build.VERSION.SDK_INT >= 35) web.requestedFrameRate = android.view.View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
        bridge = WebBridge(this)
        web.addJavascriptInterface(bridge, "TarxNative")
        // A WebView ignores its own padding for page content, so a frame around it holds the system-bar spacing.
        ai = com.tarx.app.browser.AiPane(this, web.webChromeClient!!)
        val second = com.tarx.app.browser.AiPane(this, web.webChromeClient!!, "second")
        secondPane = second
        val fetch = com.tarx.app.browser.AiPane(this, web.webChromeClient!!, "fetch")
        fetchPane = fetch
        val player = com.tarx.app.browser.AiPane(this, web.webChromeClient!!, "player")
        playerPane = player
        workspace = com.tarx.app.browser.BrowserWorkspace(this, ai, second, fetch, player, web)
        com.tarx.app.browser.BrowserVoice.space = workspace
        val frame = android.widget.FrameLayout(this).apply { addView(workspace.view) }
        setContentView(frame)
        // ask for the panel's highest refresh rate at the current resolution
        @Suppress("DEPRECATION") val screen = windowManager.defaultDisplay
        screen.supportedModes.filter { it.physicalWidth == screen.mode.physicalWidth && it.physicalHeight == screen.mode.physicalHeight }
            .maxByOrNull { it.refreshRate }?.let { best -> window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId } }
        ViewCompat.setOnApplyWindowInsetsListener(frame) { v, i ->
            val b = i.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            // On the Tarx screens the page runs under both bars; browser panes stay between them.
            val under = workspace.mode == "hidden" && !workspace.webFull
            val ime = i.getInsets(WindowInsetsCompat.Type.ime()).bottom
            v.setPadding(b.left, if (under) 0 else b.top, b.right, if (under) ime else b.bottom)
            bridge.setInsets(if (under) b.top else 0, if (under && ime == 0) b.bottom else 0)
            WindowInsetsCompat.CONSUMED
        }
        com.tarx.app.StandbyService.start(this)
        askToStayAlive()
        loadUi()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (workspace.back()) return
                web.evaluateJavascript("(window.__back&&window.__back())===true") { r ->
                    if (r != "true") moveTaskToBack(true)   // sleep, do not close
                }
            }
        })
        val app = TarxApp.get(this)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { app.controller.state.map { bridge.assistantJson(it) }.distinctUntilChanged().collect { bridge.emit("assistant", it) } }
                // The window behind the page (status / navigation bar areas) follows the Tarx theme live, not the phone's dark mode.
                launch { com.tarx.app.data.ThemeMode.changes.collect { setTheme(if (isDark) com.tarx.app.R.style.Theme_Tarx else com.tarx.app.R.style.Theme_Tarx_Light); applyChrome(isDark); workspace.retheme(); bridge.emit("theme", kotlinx.serialization.json.JsonPrimitive(com.tarx.app.data.ThemeMode.get(this@MainActivity))) } }
                launch { app.recorder.review.collect { pkg -> if (pkg != null) { bridge.emit("recording", bridge.recordingJson(pkg)); app.recorder.review.value = null } } }
                                launch { app.live.active.collect { bridge.emit("live", kotlinx.serialization.json.JsonPrimitive(it)) } }
                launch { com.tarx.app.assistant.Perf.json.collect { bridge.emit("perf", kotlinx.serialization.json.Json.parseToJsonElement(it)); kotlinx.coroutines.delay(250) } }
                // Home cards turned on or off by voice appear at once, without reopening the app
                launch { app.settings.prefs.map { it.widgets }.distinctUntilChanged().collect { bridge.emit("widgets", kotlinx.serialization.json.JsonPrimitive(it)) } }
                launch { app.live.micOn.collect { bridge.emit("liveMic", kotlinx.serialization.json.JsonPrimitive(it)) } }
                launch { app.live.chat.collect { bridge.emit("liveChat", com.tarx.app.assistant.LiveHistory.chatJson(it)) } }
                launch { com.tarx.app.executor.LiveStatus.text.collect { bridge.emit("liveStatus", kotlinx.serialization.json.JsonPrimitive(it)) } }
            launch { com.tarx.app.executor.LiveStatus.mode.collect { bridge.emit("liveMode", kotlinx.serialization.json.JsonPrimitive(it)) } }
            launch { com.tarx.app.executor.LiveStatus.musicFlash.collect { bridge.emit("mflash", kotlinx.serialization.json.JsonPrimitive(it)) } }
            }
        }
        handleIntent(intent)
    }

    /** Paints everything behind the web page for the Tarx theme (black / white). */
    private fun applyChrome(dark: Boolean) {
        val c = Color.parseColor(if (dark) "#000000" else "#F3F3F3")
        window.decorView.setBackgroundColor(c)
        if (::web.isInitialized) web.setBackgroundColor(c)
        val ic = WindowCompat.getInsetsController(window, window.decorView)
        ic.isAppearanceLightStatusBars = !dark
        ic.isAppearanceLightNavigationBars = !dark
    }



    fun loadUi() { if (customUi.exists()) web.loadUrl("file://" + customUi.absolutePath) else web.loadUrl("file:///android_asset/ui/index.html") }
    private fun hideBars() {
        val c = WindowCompat.getInsetsController(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        // Full-screen browser keeps both bars hidden; everywhere else the UI sits between them.
        if (::workspace.isInitialized && workspace.mode == "full") return
        c.show(WindowInsetsCompat.Type.systemBars())
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) hideBars() }
    override fun onResume() {
        if (askShare) { askShare = false; backAfterShare = true; window.decorView.post { requestProjection() } }
        super.onResume(); askStreamForAccuracy(); Thread { runCatching { com.tarx.app.sound.SoundService.ensure(applicationContext) } }.start(); hideBars(); if (::bridge.isInitialized) bridge.emit("resume", JsonNull) }
    /** Gemini sees every page through the live stream. Android wants consent each time, so ask once per app start, unless switched off. Never while a voice session is running: the dialog would cover the task. */
    private fun askStreamForAccuracy() {
        window.decorView.postDelayed({
            if (!streamAsked && !isFinishing && !com.tarx.app.TarxApp.get(this).live.active.value && getSharedPreferences("tarx_stream", MODE_PRIVATE).getBoolean("wanted", true) && !com.tarx.app.assistant.ScreenStream.active) {
                streamAsked = true
                runCatching { requestProjection() }
            }
        }, 1_500L)
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handleIntent(intent) }
    private fun handleIntent(i: Intent?) { if (i?.getBooleanExtra("askLocation", false) == true) { i.removeExtra("askLocation"); permsLauncher.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION)) }; if (i?.getBooleanExtra("browser", false) == true) { i.removeExtra("browser"); window.decorView.post { workspace.set("full") } }; if (i?.getBooleanExtra("player", false) == true) { i.removeExtra("player"); window.decorView.post { workspace.openPlayer() } }; i?.getStringExtra("listen")?.let { src -> window.decorView.post { TarxApp.get(this).live.start(src) } } }
    override fun onPause() { ai.flush(); secondPane?.flush(); fetchPane?.flush(); playerPane?.flush(); super.onPause() }
    override fun onDestroy() { if (::web.isInitialized) { com.tarx.app.browser.TarxPlayer.activityGone(); ai.destroy(); secondPane?.destroy(); fetchPane?.destroy(); playerPane?.destroy(); if (com.tarx.app.browser.BrowserVoice.space === workspace) com.tarx.app.browser.BrowserVoice.space = null; web.removeJavascriptInterface("TarxNative"); web.destroy() }; super.onDestroy() }
}
