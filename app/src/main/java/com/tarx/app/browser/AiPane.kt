package com.tarx.app.browser

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Message
import android.webkit.ValueCallback
import android.net.Uri
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.graphics.Color
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.widget.ProgressBar
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.print.PrintManager
import android.text.Editable
import android.text.TextWatcher
import android.webkit.WebResourceRequest
import org.json.JSONArray
import org.json.JSONObject
import android.widget.ImageView
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import com.tarx.app.R
import com.tarx.app.dev.AppUpdater
import com.tarx.app.dev.DevLoop
import com.tarx.app.dev.HotSync
import com.tarx.app.ui.MainActivity

/** The browser half of the screen. Each site keeps its own live WebView, so switching does not reload. */
class AiPane(private val a: Activity, private val chrome: WebChromeClient, private val slot: String = "main") {
    private val sites = listOf(
        "Gemini" to "https://gemini.google.com",
        "Claude" to "https://claude.ai",
        "ChatGPT" to "https://chatgpt.com",
        "Web" to "https://www.google.com",
    )
    private val accounts = AccountProfiles(a)
    private val webs = LinkedHashMap<String, WebView>(8, 0.75f, true)   // least recently used first
    private fun key(site: String = current) = "${accounts.active}:$site"
    private val prefs by lazy { a.getSharedPreferences("tarx_accounts", 0) }
    private val popups get() = prefs.getBoolean("popups", false)

    private fun drop(prefix: String) = webs.keys.filter { it.startsWith(prefix) }.forEach { k ->
        webs.remove(k)?.let { desktop.remove(it); LoginWebView.flush(it); host.removeView(it); it.destroy() }
    }

    private fun confirm(what: String, yes: () -> Unit) {
        AlertDialog.Builder(a).setMessage(what).setNegativeButton("Cancel", null)
            .setPositiveButton("Yes") { _, _ -> yes() }.show()
    }

    private fun menu() {
        val web = webs[key()]
        val page = url
        BrowserSheet(a).apply {
            grid(
                BrowserSheet.Tile(R.drawable.ic_br_forward, "Forward") { forward() },
                BrowserSheet.Tile(R.drawable.ic_br_home, "Home") { newChat() },
                BrowserSheet.Tile(R.drawable.ic_br_plus, "New tab") { newTab() },
                BrowserSheet.Tile(R.drawable.ic_br_close, "Close") { hide() },
            )
            title("This page")
            val marked = page in BrowserData.list(a, "bookmarks")
            grid(
                BrowserSheet.Tile(R.drawable.ic_br_star, if (marked) "Saved" else "Bookmark", marked) { bookmark() },
                BrowserSheet.Tile(R.drawable.ic_br_search, "Find") { openFind() },
                BrowserSheet.Tile(R.drawable.ic_br_share, "Share") { share() },
                BrowserSheet.Tile(R.drawable.ic_br_copy, "Copy link") { copy(page, "Link copied") },
                BrowserSheet.Tile(R.drawable.ic_br_desktop, "Desktop site", web != null && web in desktop) { toggleDesktop() },
                BrowserSheet.Tile(R.drawable.ic_br_open, "Open outside") { openOutside(page) },
                BrowserSheet.Tile(R.drawable.ic_br_print, "Print or PDF") { printPage() },
                BrowserSheet.Tile(R.drawable.ic_br_code, "Copy snapshot") {
                    agent()?.run("snapshot") { copy(it, "Snapshot copied") }
                },
            )
            title("Zoom ${web?.let { PageFit.get(it) } ?: 100}%")
            grid(
                BrowserSheet.Tile(R.drawable.ic_br_minus, "Smaller") { zoom(-15) },
                BrowserSheet.Tile(R.drawable.ic_br_plus, "Larger") { zoom(15) },
                BrowserSheet.Tile(R.drawable.ic_br_fit, "Fit") { zoom(0) },
            )
            title("Library")
            grid(
                BrowserSheet.Tile(R.drawable.ic_br_star, "Bookmarks") { showList("bookmarks") },
                BrowserSheet.Tile(R.drawable.ic_br_history, "History") { showList("history") },
                BrowserSheet.Tile(R.drawable.ic_br_download, "Downloads") {
                    runCatching { a.startActivity(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)) }
                },
            )
            title("Account: ${accounts.label}")
            val account = mutableListOf(
                BrowserSheet.Tile(R.drawable.ic_br_user, "Switch") { nextAccount() },
                BrowserSheet.Tile(R.drawable.ic_br_plus, "Add") { if (!addAccount()) noProfiles() },
            )
            if (accounts.supported) account.add(BrowserSheet.Tile(R.drawable.ic_br_edit, "Rename") { renameDialog() })
            if (accounts.supported && accounts.active != 0) account.add(BrowserSheet.Tile(R.drawable.ic_br_trash, "Delete") {
                confirm("Delete account ${accounts.label} and its logins?") {
                    drop("${accounts.active}:"); accounts.delete(); this@AiPane.show()
                }
            })
            grid(*account.toTypedArray())
            title("Sign-in and privacy")
            grid(
                BrowserSheet.Tile(R.drawable.ic_br_layers, "Popups", popups) {
                    prefs.edit().putBoolean("popups", !popups).apply(); drop(""); this@AiPane.show()
                },
                BrowserSheet.Tile(R.drawable.ic_br_reload, "Fix login") { fixLogin() },
                BrowserSheet.Tile(R.drawable.ic_br_lock, "Clear cookies") {
                    confirm("Sign account ${accounts.label} out of every site?") {
                        webs[key()]?.let { AccountProfiles.cookies(it).removeAllCookies { _ -> drop("${accounts.active}:"); this@AiPane.show() } }
                    }
                },
                BrowserSheet.Tile(R.drawable.ic_br_trash, "Clear history") {
                    confirm("Clear browsing history?") { BrowserData.clearHistory(a) }
                },
            )
            title("Updates from GitHub")
            val hot = HotSync.hotOn(a)
            val auto = HotSync.updateOn(a)
            grid(
                BrowserSheet.Tile(R.drawable.ic_br_chatgpt, "Hot push", hot) {
                    if (hot) { HotSync.setHot(a, false); (a as? MainActivity)?.reloadHot(true, true) }
                    else confirm("Anyone who can push to your repository's main branch can then change what Tarx runs. Turn on?") {
                        HotSync.setHot(a, true)
                    }
                },
                BrowserSheet.Tile(R.drawable.ic_br_download, "Auto update", auto) {
                    if (auto) HotSync.setUpdate(a, false)
                    else confirm("Install new releases from your repository automatically?") { HotSync.setUpdate(a, true) }
                },
                BrowserSheet.Tile(R.drawable.ic_br_reload, "Check now") { updateNow() },
            )
            if (current in listOf("Gemini", "Claude", "ChatGPT")) {
                title("Dev mode")
                val dev = DevLoop.cfg(a)
                val mine = "browser:$current"
                val using = dev.getString("ai_pkg", null) == mine
                grid(BrowserSheet.Tile(R.drawable.ic_br_code, "Use $current", using) {
                    val edit = dev.edit()
                    if (!using) edit.putString("ai_pkg", mine) else edit.remove("ai_pkg")
                    edit.apply()
                })
            }
        }.show()
    }

    private fun updateNow() {
        Toast.makeText(a, "Checking for a new release", Toast.LENGTH_SHORT).show()
        Thread {
            val said = runCatching { AppUpdater.check(a, force = true) }.getOrElse { "Update failed: ${it.message}" }
            a.runOnUiThread { Toast.makeText(a, said, Toast.LENGTH_LONG).show() }
        }.start()
    }

    /** New page-reader files: rebuild the pages so they load them, keeping their addresses. */
    fun rescript() {
        val open = view.visibility == View.VISIBLE
        webs.entries.forEach { (k, w) -> w.url?.let { saved[k] = it } }
        drop("")
        if (open) show()
    }

    private fun renameDialog() {
        val input = EditText(a)
        AlertDialog.Builder(a).setTitle("Account name").setView(input).setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ -> accounts.rename(input.text.toString()); show() }.show()
    }

    private fun copy(value: String, said: String) {
        a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("browser", value))
        Toast.makeText(a, said, Toast.LENGTH_SHORT).show()
    }

    private fun share() {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)
        runCatching { a.startActivity(Intent.createChooser(send, null)) }
    }

    private fun openOutside(link: String) {
        runCatching { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
    }

    private fun printPage() {
        val w = webs[key()] ?: return
        val name = w.title?.takeIf { it.isNotBlank() } ?: "Page"
        a.getSystemService(PrintManager::class.java).print(name, w.createPrintDocumentAdapter(name), null)
    }

    private fun toggleDesktop() {
        val w = webs[key()] ?: return
        val mobile = desktop.remove(w)
        if (mobile == null) {
            desktop[w] = w.settings.userAgentString
            w.settings.userAgentString = w.settings.userAgentString
                .replace(Regex("\\(Linux; Android[^)]*\\)"), "(X11; Linux x86_64)").replace(" Mobile", "")
        } else w.settings.userAgentString = mobile
        w.reload()
    }

    /** Long press on a link: the usual link actions. */
    private fun linkSheet(link: String) = BrowserSheet(a).apply {
        title(link.take(80))
        grid(
            BrowserSheet.Tile(R.drawable.ic_br_plus, "New tab") { newTab(); go(link) },
            BrowserSheet.Tile(R.drawable.ic_br_copy, "Copy link") { copy(link, "Link copied") },
            BrowserSheet.Tile(R.drawable.ic_br_open, "Open outside") { openOutside(link) },
        )
    }.show()

    /** Opens window.open() sign-ins in a dialog that shares the account and can talk back to the page. */
    private fun popupChrome() = object : WebChromeClient() {
        override fun onShowFileChooser(view: WebView?, callback: ValueCallback<Array<Uri>>?, params: FileChooserParams?) =
            chrome.onShowFileChooser(view, callback, params)

        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (!isUserGesture) return false
            val child = WebView(a)
            accounts.bind(child)
            val dialog = Dialog(a, android.R.style.Theme_Black_NoTitleBar)
            LoginWebView.setup(child, object : LoginWebView.Client() {
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    dialog.dismiss()
                    return true
                }
            }, object : WebChromeClient() {
                override fun onCloseWindow(window: WebView) = dialog.dismiss()
            })
            dialog.setContentView(child)
            dialog.setOnDismissListener { LoginWebView.flush(child); child.destroy() }
            dialog.show()
            (resultMsg.obj as WebView.WebViewTransport).webView = child
            resultMsg.sendToTarget()
            return true
        }
    }

    private fun noProfiles() = Toast.makeText(a, "Update Android System WebView to use more than one account", Toast.LENGTH_LONG).show()
    var current = sites[0].first; private set
    var onHide: () -> Unit = {}
    private val tabs = mutableListOf<String>()
    private var tabCount = 0
    private val saved = HashMap<String, String>()   // addresses of pages unloaded to save memory
    private val desktop = HashMap<WebView, String>()   // pages in desktop mode -> their mobile user agent
    private val tabStore by lazy { a.getSharedPreferences("tarx_tabs_$slot", 0) }
    private fun home(name: String) = sites.firstOrNull { it.first == name }?.second ?: "https://www.google.com"
    private val host = FrameLayout(a)
    private val siteTabs = HashMap<String, TextView>()

    private val address = EditText(a).apply {
        isSingleLine = true
        textSize = 12f
        hint = "Search or type a web address"
        setSelectAllOnFocus(true)
        setTextColor(Color.parseColor("#F2F3F5"))
        setHintTextColor(Color.parseColor("#8A8F99"))
        background = null
        setPadding(dp(6), 0, dp(4), 0)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        imeOptions = EditorInfo.IME_ACTION_GO
        setOnEditorActionListener { _, _, event ->
            if (event == null || event.action == KeyEvent.ACTION_DOWN) go(text.toString())
            true
        }
    }

    private val lock = ImageView(a).apply { setImageResource(R.drawable.ic_br_lock); alpha = 0.6f; contentDescription = "Secure page" }
    private var loading = false
    private val reloadButton = iconButton(R.drawable.ic_br_reload, "Reload or stop") {
        if (loading) { stopLoading(); setLoading(false) } else reload()
    }
    private val backButton = iconButton(R.drawable.ic_br_back, "Back") { webs[key()]?.goBack() }
    private val tabButton = TextView(a).apply {
        textSize = 10f
        gravity = android.view.Gravity.CENTER
        includeFontPadding = false
        setTextColor(Color.parseColor("#0E0F12"))
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        background = InsetDrawable(GradientDrawable().apply { setColor(Color.parseColor("#F2F3F5")); cornerRadius = dp(5).toFloat() }, dp(7), dp(10), dp(7), dp(10))
        contentDescription = "Tabs"
        setOnClickListener { showTabs() }
    }
    private val progress = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        progressTintList = ColorStateList.valueOf(Color.parseColor("#F2F3F5"))
        progressBackgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
        visibility = View.INVISIBLE
    }
    private val tick: Runnable = object : Runnable {
        override fun run() {
            if (!loading) return
            val p = webs[key()]?.progress ?: 100
            progress.progress = p
            if (p >= 100) setLoading(false) else progress.postDelayed(this, 80)
        }
    }

    private fun setLoading(on: Boolean) {
        loading = on
        progress.removeCallbacks(tick)
        progress.visibility = if (on) View.VISIBLE else View.INVISIBLE
        reloadButton.setImageResource(if (on) R.drawable.ic_br_stop else R.drawable.ic_br_reload)
        if (on) progress.post(tick)
    }

    private val findCount = TextView(a).apply { textSize = 11f; setTextColor(Color.parseColor("#8A8F99")); gravity = android.view.Gravity.CENTER }
    private val findInput = EditText(a).apply {
        isSingleLine = true
        textSize = 12f
        hint = "Find on page"
        setTextColor(Color.parseColor("#F2F3F5"))
        setHintTextColor(Color.parseColor("#8A8F99"))
        background = pillShape("#1C1E23")
        setPadding(dp(12), 0, dp(12), 0)
        imeOptions = EditorInfo.IME_ACTION_SEARCH
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { search(s?.toString().orEmpty()) }
        })
        setOnEditorActionListener { _, _, _ -> findNext(); true }
    }
    private val findBar = LinearLayout(a).apply {
        visibility = View.GONE
        setPadding(dp(8), 0, dp(2), 0)
        addView(findInput, LinearLayout.LayoutParams(0, dp(30), 1f).apply { gravity = android.view.Gravity.CENTER_VERTICAL })
        addView(findCount, LinearLayout.LayoutParams(dp(44), -1))
        addView(iconButton(R.drawable.ic_br_up, "Previous match") { webs[key()]?.findNext(false) }, LinearLayout.LayoutParams(dp(32), -1))
        addView(iconButton(R.drawable.ic_br_down, "Next match") { findNext() }, LinearLayout.LayoutParams(dp(32), -1))
        addView(iconButton(R.drawable.ic_br_stop, "Close find") { clearFind() }, LinearLayout.LayoutParams(dp(32), -1))
    }

    private val fullButton: View by lazy { iconButton(R.drawable.ic_br_fit, "Full screen") { onFull?.invoke() } }
    var onFull: (() -> Unit)? = null
        set(value) { field = value; fullButton.visibility = if (value == null) View.GONE else View.VISIBLE }

    private val stage = FrameLayout(a)
    private var floatMoved = false
    private var lastTouchX = -1f
    private var lastTouchY = -1f

    private fun attachDrag(target: View) {
        var sx = 0f
        var sy = 0f
        var bx = 0f
        var by = 0f
        target.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    sx = e.rawX
                    sy = e.rawY
                    bx = floatingBar.x
                    by = floatingBar.y
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val pad = dp(6).toFloat()
                    val maxX = (stage.width - floatingBar.width - pad).coerceAtLeast(pad)
                    val maxY = (stage.height - floatingBar.height - pad).coerceAtLeast(pad)
                    floatingBar.x = (bx + (e.rawX - sx)).coerceIn(pad, maxX)
                    floatingBar.y = (by + (e.rawY - sy)).coerceIn(pad, maxY)
                    floatMoved = true
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> true
                else -> false
            }
        }
    }

    private val floatingBar: LinearLayout = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        elevation = dp(10).toFloat()
        isClickable = true
        setPadding(dp(8), dp(2), dp(8), dp(6))
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#EB14161B"))
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), Color.parseColor("#30FFFFFF"))
        }

        // Drag grip header
        val gripWrap = FrameLayout(a).apply {
            addView(
                View(a).apply {
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#66FFFFFF"))
                        cornerRadius = 999f
                    }
                },
                FrameLayout.LayoutParams(dp(36), dp(4), android.view.Gravity.CENTER)
            )
        }
        addView(gripWrap, LinearLayout.LayoutParams(-1, dp(18)))

        // Row 1: URL field (lock, address, reload/stop) + hide bar button
        val urlRow = LinearLayout(a).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        val field = LinearLayout(a).apply {
            background = pillShape("#1C1E23")
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, 0, 0)
            addView(lock, LinearLayout.LayoutParams(dp(11), dp(11)))
            addView(address, LinearLayout.LayoutParams(0, -1, 1f))
            addView(reloadButton, LinearLayout.LayoutParams(dp(30), -1))
        }
        reloadButton.setPadding(dp(8), dp(8), dp(8), dp(8))
        urlRow.addView(field, LinearLayout.LayoutParams(0, dp(34), 1f))
        urlRow.addView(
            iconButton(R.drawable.ic_br_down, "Hide floating bar") { hideFloatingBar() },
            LinearLayout.LayoutParams(dp(32), dp(34)).apply { leftMargin = dp(4) }
        )
        addView(urlRow, LinearLayout.LayoutParams(-1, dp(36)).apply { bottomMargin = dp(4) })

        // Row 2: Back, Forward, Tabs, New Tab | Fullscreen, Menu, Close browser
        val navRow = LinearLayout(a).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        fun putNav(v: View) = navRow.addView(v, LinearLayout.LayoutParams(0, dp(36), 1f))
        putNav(backButton)
        putNav(iconButton(R.drawable.ic_br_forward, "Forward") { forward() })
        putNav(tabButton)
        putNav(iconButton(R.drawable.ic_br_plus, "New tab") { newTab() })
        navRow.addView(
            View(a).apply { setBackgroundColor(Color.parseColor("#2A2D33")) },
            LinearLayout.LayoutParams(dp(1), dp(18)).apply { leftMargin = dp(3); rightMargin = dp(3) }
        )
        fullButton.visibility = View.GONE
        putNav(fullButton)
        putNav(iconButton(R.drawable.ic_br_more, "Menu") { menu() })
        putNav(iconButton(R.drawable.ic_br_close, "Close browser") { hide() })
        addView(navRow, LinearLayout.LayoutParams(-1, dp(36)).apply { bottomMargin = dp(2) })

        // Row 3: Sites (Gemini, Claude, ChatGPT, Web)
        val siteRow = LinearLayout(a).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        sites.forEach { (name, _) ->
            val tab = button(name) { show(name) }
            tab.textSize = 9.5f
            tab.includeFontPadding = false
            val res = when (name) {
                "Gemini" -> R.drawable.ic_br_gemini
                "Claude" -> R.drawable.ic_br_claude
                "ChatGPT" -> R.drawable.ic_br_chatgpt
                else -> R.drawable.ic_br_web
            }
            val tabIcon = a.getDrawable(res)!!.mutate().apply { setBounds(0, 0, dp(14), dp(14)) }
            tab.setCompoundDrawables(null, tabIcon, null, null)
            tab.compoundDrawablePadding = dp(2)
            tab.setPadding(0, dp(6), 0, dp(4))
            siteTabs[name] = tab
            siteRow.addView(tab, LinearLayout.LayoutParams(0, dp(40), 1f))
        }
        addView(siteRow, LinearLayout.LayoutParams(-1, dp(40)))

        attachDrag(gripWrap)
        attachDrag(this)
    }

    private fun clampFloatingBar() {
        if (stage.width <= 0 || stage.height <= 0 || floatingBar.width <= 0 || floatingBar.height <= 0) return
        val pad = dp(6).toFloat()
        val maxX = (stage.width - floatingBar.width - pad).coerceAtLeast(pad)
        val maxY = (stage.height - floatingBar.height - pad).coerceAtLeast(pad)
        floatingBar.x = floatingBar.x.coerceIn(pad, maxX)
        floatingBar.y = floatingBar.y.coerceIn(pad, maxY)
    }

    fun showFloatingBar(nearX: Float = -1f, nearY: Float = -1f) {
        floatingBar.visibility = View.VISIBLE
        floatingBar.bringToFront()
        floatingBar.post {
            val pad = dp(6).toFloat()
            val maxX = (stage.width - floatingBar.width - pad).coerceAtLeast(pad)
            val maxY = (stage.height - floatingBar.height - pad).coerceAtLeast(pad)
            if (!floatMoved) {
                val tx = if (nearX >= 0f) nearX - floatingBar.width / 2f else (stage.width - floatingBar.width) / 2f
                val ty = if (nearY >= 0f) nearY - floatingBar.height / 2f else dp(12).toFloat()
                floatingBar.x = tx.coerceIn(pad, maxX)
                floatingBar.y = ty.coerceIn(pad, maxY)
            } else {
                clampFloatingBar()
            }
        }
    }

    fun hideFloatingBar() {
        address.clearFocus()
        a.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(address.windowToken, 0)
        floatingBar.visibility = View.GONE
    }

    fun toggleFloatingBar(nearX: Float = -1f, nearY: Float = -1f) {
        if (floatingBar.visibility == View.VISIBLE) hideFloatingBar() else showFloatingBar(nearX, nearY)
    }

    private val floatingPill: ImageView = ImageView(a).apply {
        setImageResource(R.drawable.ic_br_more)
        setColorFilter(Color.parseColor("#F2F3F5"))
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = "Browser controls"
        elevation = dp(9).toFloat()
        setPadding(dp(9), dp(9), dp(9), dp(9))
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#D914161B"))
            cornerRadius = 999f
            setStroke(dp(1), Color.parseColor("#40FFFFFF"))
        }
        var sx = 0f; var sy = 0f; var bx = 0f; var by = 0f; var moved = false
        val slop = dp(8).toFloat()
        setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    sx = e.rawX; sy = e.rawY; bx = x; by = y; moved = false
                    v.parent?.requestDisallowInterceptTouchEvent(true); true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - sx; val dy = e.rawY - sy
                    if (!moved && (Math.abs(dx) > slop || Math.abs(dy) > slop)) moved = true
                    if (moved) {
                        val pad = dp(6).toFloat()
                        x = (bx + dx).coerceIn(pad, (stage.width - width - pad).coerceAtLeast(pad))
                        y = (by + dy).coerceIn(pad, (stage.height - height - pad).coerceAtLeast(pad))
                    }
                    true
                }
                MotionEvent.ACTION_UP -> { if (!moved) toggleFloatingBar(); true }
                else -> false
            }
        }
    }

    val view = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.BLACK)
        visibility = View.GONE
        addView(progress, LinearLayout.LayoutParams(-1, dp(2)))
        addView(findBar, LinearLayout.LayoutParams(-1, dp(38)))
        stage.addView(host, FrameLayout.LayoutParams(-1, -1))
        val barWidth = minOf(dp(308), a.resources.displayMetrics.widthPixels - dp(16))
        stage.addView(floatingBar, FrameLayout.LayoutParams(barWidth, FrameLayout.LayoutParams.WRAP_CONTENT))
        stage.addView(floatingPill, FrameLayout.LayoutParams(dp(36), dp(36), android.view.Gravity.TOP or android.view.Gravity.END).apply { topMargin = dp(10); rightMargin = dp(10) })
        stage.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (floatingBar.visibility == View.VISIBLE) clampFloatingBar()
        }
        addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun button(label: String, tap: () -> Unit) = TextView(a).apply {
        text = label
        textSize = 12f
        gravity = android.view.Gravity.CENTER
        setTextColor(Color.parseColor("#C3CCD6"))
        setOnClickListener { tap() }
    }

    private fun iconButton(res: Int, label: String, tap: () -> Unit) = ImageView(a).apply {
        setImageResource(res)
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = label
        setPadding(dp(8), dp(11), dp(8), dp(11))   // 16 dp glyph in a 32 x 38 dp touch area
        setOnClickListener { tap() }
    }

    private fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()

    private fun pillShape(color: String) = GradientDrawable().apply {
        setColor(Color.parseColor(color))
        cornerRadius = 999f
    }

    private fun markSite() = siteTabs.forEach { (name, tab) ->
        val on = name == current
        tab.background = if (on) InsetDrawable(pillShape("#1C1E23"), dp(2), dp(2), dp(2), dp(2)) else null
        val color = Color.parseColor(if (on) "#F2F3F5" else "#8A8F99")
        tab.setTextColor(color)
        tab.compoundDrawables[1]?.setTint(color)
        tab.setPadding(0, dp(6), 0, dp(4))   // setting a background resets the padding
    }

    init {
        runCatching {
            val names = JSONArray(tabStore.getString("tabs", "[]"))
            for (i in 0 until names.length()) tabs.add(names.getString(i))
            val urls = JSONObject(tabStore.getString("urls", "{}")!!)
            urls.keys().forEach { saved[it] = urls.getString(it) }
        }
        tabCount = tabStore.getInt("count", 0)
    }

    private fun persistTabs() {
        val urls = HashMap(saved)
        webs.entries.forEach { (k, w) -> w.url?.let { urls[k] = it } }
        val kept = JSONObject()
        urls.filterKeys { it.substringAfter(':') in tabs }.forEach { (k, v) -> kept.put(k, v) }
        tabStore.edit().putString("tabs", JSONArray(tabs).toString()).putString("urls", kept.toString())
            .putInt("count", tabCount).apply()
    }

    private fun updateChrome() {
        val web = webs[key()]
        backButton.alpha = if (web?.canGoBack() == true) 1f else 0.35f
        lock.visibility = if (web?.url?.startsWith("https://") != false) View.VISIBLE else View.GONE
        tabButton.text = tabs.size.toString()
    }

    /** Opens an address, or searches for the text if it is not one. */
    fun go(input: String) {
        val t = input.trim()
        if (t.isEmpty()) return
        val url = when {
            t.startsWith("http://") || t.startsWith("https://") -> t
            t.contains('.') && !t.contains(' ') -> "https://$t"
            else -> "https://www.google.com/search?q=" + Uri.encode(t)
        }
        hideFloatingBar()
        show(if (current in tabs) current else "Web")
        webs[key()]?.loadUrl(url)
    }

    fun show(name: String = current) {
        current = name
        val web = webs.getOrPut(key(name)) {
            WebView(a).also { w ->
                accounts.bind(w)
                LoginWebView.setup(w, client(key(name)), if (popups) popupChrome() else chrome)   // must run before loadUrl
                if (popups) w.settings.setSupportMultipleWindows(true)
                w.tag = DomAgent(w)
                w.setFindListener { active, total, _ ->
                    if (w === webs[key()]) findCount.text = if (total == 0) "0/0" else "${active + 1}/$total"
                }
                w.setOnTouchListener { _, ev ->
                    if (ev.action == MotionEvent.ACTION_DOWN) {
                        lastTouchX = ev.x
                        lastTouchY = ev.y
                    }
                    false
                }
                w.setOnLongClickListener {
                    val hit = w.hitTestResult
                    val link = hit.extra
                    when {
                        hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE && link != null -> { linkSheet(link); true }
                        hit.type == WebView.HitTestResult.EDIT_TEXT_TYPE -> false
                        else -> {
                            w.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            toggleFloatingBar(lastTouchX, lastTouchY)
                            true
                        }
                    }
                }
                host.addView(w, FrameLayout.LayoutParams(-1, -1))
                PageFit.attach(w)
                w.setDownloadListener { link, agent, disposition, mime, _ -> BrowserData.download(w, link, agent, disposition, mime) }
                w.loadUrl(saved[key(name)] ?: home(name))
            }
        }
        if (webs.values.any { it !== web && it.visibility == View.VISIBLE }) { clearFind(); setLoading(web.progress < 100) }
        webs.values.forEach { it.visibility = if (it === web) View.VISIBLE else View.INVISIBLE }
        view.visibility = View.VISIBLE
        markSite()
        updateChrome()
        // Keep at most six pages alive; the oldest reloads next time, its login stays.
        while (webs.size > 6) {
            val old = webs.keys.first()
            webs.remove(old)?.let { it.url?.let { u -> saved[old] = u }; desktop.remove(it); LoginWebView.flush(it); host.removeView(it); it.destroy() }
        }
        address.clearFocus()
        address.setText(web.url ?: saved[key(name)] ?: home(name))
    }

    private fun client(id: String) = object : LoginWebView.Client() {
        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            if (view === webs[key()]) {
                if (!address.hasFocus()) address.setText(url)
                updateChrome()
            }
            if (id.substringAfter(':') in tabs) persistTabs()
        }

        override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
            super.onPageStarted(view, url, favicon)
            if (view === webs[key()]) setLoading(true)
        }

        // Web pages stay inside; a tapped mail or phone link goes to its app.
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (request.url.scheme?.lowercase() in setOf("mailto", "tel") && request.hasGesture()) {
                openOutside(request.url.toString())
                return true
            }
            return super.shouldOverrideUrlLoading(view, request)
        }

        override fun onPageFinished(view: WebView, url: String?) {
            super.onPageFinished(view, url)
            (view.tag as? DomAgent)?.onPageFinished()
            PageFit.restore(view)
            BrowserData.visited(a, url.orEmpty())
            if (view === webs[key()]) { setLoading(false); updateChrome() }
        }

        // Android killed the page's process: drop this view so the next tap rebuilds it.
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            host.removeView(view)
            webs.remove(id)
            view.destroy()
            return true
        }
    }

    fun flush() = webs.values.forEach { LoginWebView.flush(it) }

    fun hide() {
        hideFloatingBar()
        flush()
        view.visibility = View.GONE
        onHide()
    }

    val url get() = webs[key()]?.url.orEmpty()
    val accountName get() = accounts.label
    fun forward() { webs[key()]?.goForward() }
    fun stopLoading() { webs[key()]?.stopLoading() }
    fun newChat() { webs[key()]?.loadUrl(home(current)) }
    fun zoom(step: Int) {
        val w = webs[key()] ?: return
        PageFit.apply(w, if (step == 0) 100 else PageFit.get(w) + step)
    }
    private fun search(text: String) {
        if (text.isEmpty()) { webs[key()]?.clearMatches(); findCount.text = "" } else webs[key()]?.findAllAsync(text)
    }
    private fun openFind() {
        findBar.visibility = View.VISIBLE
        findInput.requestFocus()
        a.getSystemService(InputMethodManager::class.java).showSoftInput(findInput, 0)
    }
    fun find(text: String) {
        findBar.visibility = View.VISIBLE
        if (findInput.text.toString() == text) search(text) else findInput.setText(text)
    }
    fun findNext() { webs[key()]?.findNext(true) }
    fun clearFind() {
        findBar.visibility = View.GONE
        findInput.setText("")
        webs[key()]?.clearMatches()
        a.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(findInput.windowToken, 0)
    }

    fun newTab() {
        val name = "Tab ${++tabCount}"
        tabs.add(name)
        show(name)
        persistTabs()
    }
    fun closeTab() { closeTab(current) }
    private fun closeTab(name: String) {
        if (name !in tabs) return
        tabs.remove(name)
        saved.keys.removeAll { it.endsWith(":$name") }
        // exact name after the account: "Tab 1" must not close "Tab 10"
        webs.keys.filter { it.endsWith(":$name") }.forEach { k ->
            webs.remove(k)?.let { desktop.remove(it); host.removeView(it); it.destroy() }
        }
        if (current == name) show(tabs.lastOrNull() ?: "Web") else updateChrome()
        persistTabs()
    }
    fun switchTab(number: Int): Boolean {
        show(tabs.getOrNull(number - 1) ?: return false)
        return true
    }
    fun showTabs() {
        BrowserSheet(a).apply {
            title("Tabs")
            val open = webs.entries.associate { it.key to it.value }
            tabs.forEach { name ->
                val page = open[key(name)]
                val address = page?.url ?: saved[key(name)] ?: home(name)
                row(page?.title?.takeIf { it.isNotBlank() } ?: name, address, name == current,
                    R.drawable.ic_br_stop, { closeTab(name); showTabs() }) { show(name) }
            }
            grid(BrowserSheet.Tile(R.drawable.ic_br_plus, "New tab") { newTab() })
        }.show()
    }
    fun bookmark() {
        val added = BrowserData.toggle(a, url)
        Toast.makeText(a, if (added) "Bookmarked" else "Bookmark removed", Toast.LENGTH_SHORT).show()
    }
    fun showList(name: String) {
        val items = BrowserData.list(a, name)
        val bookmarks = name == "bookmarks"
        BrowserSheet(a).apply {
            title(name.replaceFirstChar { it.uppercase() })
            if (items.isEmpty()) title("Nothing here yet")
            items.take(60).forEach { link ->
                val site = Uri.parse(link).host ?: link
                row(site.removePrefix("www."), link, action = if (bookmarks) R.drawable.ic_br_trash else 0,
                    onAction = { BrowserData.toggle(a, link); showList(name) }) { go(link) }
            }
        }.show()
    }
    fun fixLogin() { webs[key()]?.run { clearCache(true); reload() } }
    fun openMenu() = menu()
    fun addAccount(): Boolean {
        if (!accounts.supported) return false
        accounts.add(); show(); return true
    }
    fun switchAccount(name: String): Boolean {
        if (!accounts.supported || !accounts.select(name)) return false
        show(); return true
    }

    fun agent() = webs[key()]?.tag as? DomAgent
    fun reload() { webs[key()]?.reload() }
    fun nextAccount(): Boolean {
        if (!accounts.supported) { noProfiles(); return false }
        accounts.next(); show(); return true
    }

    /** Back button: go back in the page, then close the pane. False if the pane is closed. */
    fun back(): Boolean {
        if (view.visibility != View.VISIBLE) return false
        if (findBar.visibility == View.VISIBLE) { clearFind(); return true }
        if (floatingBar.visibility == View.VISIBLE) { hideFloatingBar(); return true }
        val w = webs[key()]
        if (w != null && w.canGoBack()) w.goBack() else hide()
        return true
    }

    fun destroy() {
        flush()
        webs.values.forEach { host.removeView(it); it.destroy() }
        webs.clear()
    }
}
