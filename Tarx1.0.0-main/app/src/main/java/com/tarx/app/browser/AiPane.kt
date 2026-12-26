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
import android.widget.PopupWindow
import android.widget.ScrollView
import android.view.ViewGroup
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
    private fun key(site: String = current) = "${accounts.activeFor(site)}:$site"
    private val prefs by lazy { a.getSharedPreferences("tarx_accounts", 0) }
    private val popups get() = prefs.getBoolean("popups", false)

    private fun drop(prefix: String) = webs.keys.filter { it.startsWith(prefix) }.forEach { k ->
        webs.remove(k)?.let { desktop.remove(it); LoginWebView.flush(it); host.removeView(it); it.destroy() }
    }

    private fun confirm(what: String, yes: () -> Unit) {
        AlertDialog.Builder(a).setMessage(what).setNegativeButton("Cancel", null)
            .setPositiveButton("Yes") { _, _ -> yes() }.show()
    }

    private class Item(val icon: Int, val name: String, val checked: Boolean? = null, val tap: () -> Unit)

    private var popup: PopupWindow? = null

    /** Chrome-style overflow list, dropped from the three-dot button. [header] is the icon strip on top; null is a divider. */
    private fun popupMenu(items: List<Item?>, header: List<Item> = emptyList()) {
        popup?.dismiss()
        if (!menuButton.isAttachedToWindow) return
        val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(4)) }
        val window = PopupWindow(a)
        val k = Skin(a)
        fun tint(v: ImageView, color: String) = v.apply { setColorFilter(Color.parseColor(color)) }
        fun divider() = list.addView(View(a).apply { setBackgroundColor(Color.parseColor(k.line)) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(4); bottomMargin = dp(4) })
        if (header.isNotEmpty()) {
            val strip = LinearLayout(a)
            header.forEach { h ->
                strip.addView(tint(iconButton(h.icon, h.name) { window.dismiss(); h.tap() },
                    if (h.checked == true) k.accent else k.ink), LinearLayout.LayoutParams(0, dp(38), 1f))
            }
            list.addView(strip)
            divider()
        }
        items.forEach { item ->
            if (item == null) { divider(); return@forEach }
            val line = LinearLayout(a).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp(16), 0, dp(16), 0)
                setBackgroundResource(android.util.TypedValue().also {
                    a.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true)
                }.resourceId)
                setOnClickListener { window.dismiss(); item.tap() }
            }
            line.addView(tint(ImageView(a).apply { setImageResource(item.icon) }, k.mute), LinearLayout.LayoutParams(dp(18), dp(18)))
            line.addView(TextView(a).apply {
                text = item.name
                textSize = 14f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(Color.parseColor(k.ink))
                setPadding(dp(16), 0, dp(8), 0)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            item.checked?.let { on ->
                line.addView(TextView(a).apply {
                    text = if (on) "\u2611" else "\u2610"
                    textSize = 18f
                    setTextColor(Color.parseColor(if (on) k.accent else k.mute))
                })
                line.contentDescription = item.name + if (on) ", on" else ", off"
            }
            list.addView(line, LinearLayout.LayoutParams(-1, dp(38)))
        }
        window.contentView = ScrollView(a).apply { addView(list) }
        window.width = dp(224)
        window.height = ViewGroup.LayoutParams.WRAP_CONTENT
        window.isFocusable = true
        window.isOutsideTouchable = true
        window.elevation = dp(8).toFloat()
        window.setBackgroundDrawable(GradientDrawable().apply { setColor(Color.parseColor(k.panel)); cornerRadius = dp(14).toFloat(); setStroke(dp(1), Color.parseColor(k.line)) })
        popup = window
        window.showAsDropDown(menuButton, 0, -menuButton.height, android.view.Gravity.END)
    }

    private fun menu() {
        val web = webs[key()]
        val marked = url in BrowserData.list(a, "bookmarks")
        val items = mutableListOf<Item?>(
            Item(R.drawable.ic_br_plus, "New tab") { newTab() },
            Item(R.drawable.ic_br_history, "History") { showList("history") },
            Item(R.drawable.ic_br_download, "Downloads") { showDownloads() },
            Item(R.drawable.ic_br_star, "Bookmarks") { showList("bookmarks") },
            Item(R.drawable.ic_br_layers, "Recent tabs") { showTabs() },
            null,
            Item(R.drawable.ic_br_share, "Share\u2026") { share() },
            Item(R.drawable.ic_br_search, "Find in page") { openFind() },
            Item(R.drawable.ic_br_desktop, "Desktop site", web != null && web in desktop) { toggleDesktop() },
            Item(R.drawable.ic_br_fit, "Zoom (${web?.let { PageFit.get(it) } ?: 100}%)") { zoomMenu() },
        )
        items += Item(R.drawable.ic_br_web, "Site switcher", siteBar.visibility == View.VISIBLE) {
            val show = siteBar.visibility != View.VISIBLE
            siteBar.visibility = if (show) View.VISIBLE else View.GONE
            prefs.edit().putBoolean("sitebar", show).apply()
        }
        if (onFull != null) items += Item(R.drawable.ic_br_fit, "Full screen") { onFull?.invoke() }
        items += listOf(
            null,
            Item(R.drawable.ic_br_user, "Account: ${accounts.label}") { accountMenu() },
            Item(R.drawable.ic_br_code, "More tools") { toolsMenu() },
            Item(R.drawable.ic_br_close, "Close browser") { hide() },
        )
        popupMenu(items, listOf(
            Item(R.drawable.ic_br_back, "Back") { webs[key()]?.goBack() },
            Item(R.drawable.ic_br_forward, "Forward") { forward() },
            Item(R.drawable.ic_br_star, "Bookmark", marked) { bookmark() },
            Item(R.drawable.ic_br_download, "Downloads") { showDownloads() },
            Item(R.drawable.ic_br_reload, "Reload") { reload() },
        ))
    }

    private fun showDownloads() {
        runCatching { a.startActivity(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS)) }
    }

    private fun zoomMenu() {
        popupMenu(listOf(
            Item(R.drawable.ic_br_plus, "Larger") { zoom(15); zoomMenu() },
            Item(R.drawable.ic_br_minus, "Smaller") { zoom(-15); zoomMenu() },
            Item(R.drawable.ic_br_fit, "Reset to 100%") { zoom(0) },
        ))
    }

    private fun accountMenu() {
        val items = mutableListOf<Item?>(
            Item(R.drawable.ic_br_user, "Switch account") { nextAccount() },
            Item(R.drawable.ic_br_plus, "Add account") { if (!addAccount()) noProfiles() },
        )
        if (accounts.supported) items += Item(R.drawable.ic_br_edit, "Rename account") { renameDialog() }
        if (accounts.supported && accounts.active != 0) items += Item(R.drawable.ic_br_trash, "Delete account") {
            confirm("Delete account ${accounts.label} and its logins?") {
                drop("${accounts.active}:"); accounts.delete(); this@AiPane.show()
            }
        }
        popupMenu(items)
    }

    private fun toolsMenu() {
        val page = url
        val hot = HotSync.hotOn(a)
        val auto = HotSync.updateOn(a)
        val items = mutableListOf<Item?>(
            Item(R.drawable.ic_br_copy, "Copy link") { copy(page, "Link copied") },
            Item(R.drawable.ic_br_open, "Open outside") { openOutside(page) },
            Item(R.drawable.ic_br_print, "Print or save PDF") { printPage() },
            Item(R.drawable.ic_br_code, "Copy snapshot") { agent()?.run("snapshot") { copy(it, "Snapshot copied") } },
            null,
            Item(R.drawable.ic_br_layers, "Allow popups", popups) {
                prefs.edit().putBoolean("popups", !popups).apply(); drop(""); this@AiPane.show()
            },
            Item(R.drawable.ic_br_reload, "Fix login") { fixLogin() },
            Item(R.drawable.ic_br_lock, "Clear cookies") {
                confirm("Sign account ${accounts.label} out of every site?") {
                    webs[key()]?.let { AccountProfiles.cookies(it).removeAllCookies { _ -> drop("${accounts.active}:"); this@AiPane.show() } }
                }
            },
            Item(R.drawable.ic_br_trash, "Clear history") {
                confirm("Clear browsing history?") { BrowserData.clearHistory(a) }
            },
            null,
            Item(R.drawable.ic_br_chatgpt, "Hot push", hot) {
                if (hot) { HotSync.setHot(a, false); (a as? MainActivity)?.reloadHot(true, true) }
                else confirm("Anyone who can push to your repository's main branch can then change what Tarx runs. Turn on?") {
                    HotSync.setHot(a, true)
                }
            },
            Item(R.drawable.ic_br_download, "Auto update", auto) {
                if (auto) HotSync.setUpdate(a, false)
                else confirm("Install new releases from your repository automatically?") { HotSync.setUpdate(a, true) }
            },
            Item(R.drawable.ic_br_reload, "Check for update") { updateNow() },
        )
        if (current in listOf("Gemini", "Claude", "ChatGPT")) {
            val dev = DevLoop.cfg(a)
            val mine = "browser:$current"
            val using = dev.getString("ai_pkg", null) == mine
            items += Item(R.drawable.ic_br_code, "Dev mode: use $current", using) {
                val edit = dev.edit()
                if (!using) edit.putString("ai_pkg", mine) else edit.remove("ai_pkg")
                edit.apply()
            }
        }
        popupMenu(items)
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
            val dialog = Dialog(a, if (com.tarx.app.data.ThemeMode.isDark(a)) android.R.style.Theme_Black_NoTitleBar else android.R.style.Theme_Light_NoTitleBar)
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
    private val siteTabs = HashMap<String, ImageView>()

    private val address = EditText(a).apply {
        isSingleLine = true
        textSize = 12f
        hint = "Search or type a web address"
        setSelectAllOnFocus(true)
        setTextColor(Color.parseColor("#ECECEC"))
        setHintTextColor(Color.parseColor("#7A7A7A"))
        background = null
        setPadding(dp(4), 0, dp(2), 0)
        textSize = 11.5f
        includeFontPadding = false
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
    private val tabButton = TextView(a).apply {
        textSize = 10f
        gravity = android.view.Gravity.CENTER
        includeFontPadding = false
        setTextColor(Color.parseColor("#ECECEC"))
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        background = InsetDrawable(GradientDrawable().apply { setStroke(dp(2), Color.parseColor("#ECECEC")); cornerRadius = dp(4).toFloat() }, dp(6), dp(9), dp(6), dp(9))
        contentDescription = "Tabs"
        setOnClickListener { showTabs() }
    }
    private val accountButton = TextView(a).apply {
        textSize = 10f
        maxLines = 1
        gravity = android.view.Gravity.CENTER
        includeFontPadding = false
        setTextColor(Color.parseColor("#ECECEC"))
        val icon = a.getDrawable(R.drawable.ic_br_user)!!.mutate().apply {
            setBounds(0, 0, dp(13), dp(13))
            setTint(Color.parseColor("#ECECEC"))
        }
        setCompoundDrawables(icon, null, null, null)
        compoundDrawablePadding = dp(3)
        setPadding(dp(6), 0, dp(6), 0)
        background = InsetDrawable(pillShape("#141414"), dp(2), dp(2), dp(2), dp(2))
        contentDescription = "Switch account"
        maxWidth = dp(64)
        ellipsize = android.text.TextUtils.TruncateAt.END
        setOnClickListener { if (accounts.single) accountMenu() else nextAccount() }
        setOnLongClickListener { accountMenu(); true }
    }
    private val progress = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        progressTintList = ColorStateList.valueOf(Color.parseColor("#EC3B46"))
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

    private val findCount = TextView(a).apply { textSize = 11f; setTextColor(Color.parseColor("#7A7A7A")); gravity = android.view.Gravity.CENTER }
    private val findInput = EditText(a).apply {
        isSingleLine = true
        textSize = 12f
        hint = "Find on page"
        setTextColor(Color.parseColor("#ECECEC"))
        setHintTextColor(Color.parseColor("#7A7A7A"))
        background = pillShape("#141414")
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

    var onFull: (() -> Unit)? = null

    private val menuButton = iconButton(R.drawable.ic_br_more, "Menu") { menu() }

    private val stage = FrameLayout(a)

    /** Docked Chrome-style top bar: home, address, new tab, tab switcher, menu. */
    private val toolbar = LinearLayout(a).apply {
        gravity = android.view.Gravity.CENTER_VERTICAL
        setBackgroundColor(Color.parseColor("#050505"))
        setPadding(dp(2), 0, dp(2), 0)
        val field = LinearLayout(a).apply {
            background = pillShape("#141414")
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, 0, 0)
            addView(lock, LinearLayout.LayoutParams(dp(9), dp(9)))
            addView(address, LinearLayout.LayoutParams(0, -1, 1f))
            addView(reloadButton, LinearLayout.LayoutParams(dp(22), -1))
        }
        reloadButton.setPadding(dp(4), dp(5), dp(4), dp(5))
        addView(iconButton(R.drawable.ic_br_home, "Home") { newChat() }, LinearLayout.LayoutParams(dp(28), dp(34)))
        listOf(iconButton(R.drawable.ic_br_back, "Back") { webs[key()]?.goBack() },
            iconButton(R.drawable.ic_br_forward, "Forward") { forward() }).forEach {
            it.setPadding(dp(6), dp(9), dp(6), dp(9))
            addView(it, LinearLayout.LayoutParams(dp(28), dp(34)))
        }
        addView(field, LinearLayout.LayoutParams(0, dp(24), 1f).apply { leftMargin = dp(2); rightMargin = dp(2) })
        addView(accountButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(28)))
        tabButton.setOnLongClickListener { newTab(); true }
        addView(tabButton, LinearLayout.LayoutParams(dp(28), dp(34)))
        addView(menuButton, LinearLayout.LayoutParams(dp(26), dp(34)))
    }

    /** Compact icon-only site switcher + quick account cycle button under the toolbar. */
    private val siteBar = LinearLayout(a).apply {
        gravity = android.view.Gravity.CENTER_VERTICAL
        setBackgroundColor(Color.parseColor("#050505"))
        setPadding(dp(4), 0, dp(4), dp(2))
        sites.forEach { (name, _) ->
            val res = when (name) {
                "Gemini" -> R.drawable.ic_br_gemini
                "Claude" -> R.drawable.ic_br_claude
                "ChatGPT" -> R.drawable.ic_br_chatgpt
                else -> R.drawable.ic_br_web
            }
            val tab = iconButton(res, name) { show(name) }.apply {
                setPadding(0, dp(5), 0, dp(5))
            }
            siteTabs[name] = tab
            addView(tab, LinearLayout.LayoutParams(0, dp(26), 1f))
        }
    }

    private fun hideKeyboard() {
        address.clearFocus()
        a.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(address.windowToken, 0)
    }

    val view = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.BLACK)
        visibility = View.GONE
        addView(toolbar, LinearLayout.LayoutParams(-1, dp(34)))
        siteBar.visibility = if (prefs.getBoolean("sitebar", false)) View.VISIBLE else View.GONE
        addView(siteBar, LinearLayout.LayoutParams(-1, dp(28)))
        addView(findBar, LinearLayout.LayoutParams(-1, dp(34)))
        addView(progress, LinearLayout.LayoutParams(-1, dp(1)))
        stage.addView(host, FrameLayout.LayoutParams(-1, -1))
        addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun button(label: String, tap: () -> Unit) = TextView(a).apply {
        text = label
        textSize = 12f
        gravity = android.view.Gravity.CENTER
        setTextColor(Color.parseColor(Skin(a).mute))
        setOnClickListener { tap() }
    }

    private fun iconButton(res: Int, label: String, tap: () -> Unit) = ImageView(a).apply {
        setImageResource(res)
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = label
        setPadding(dp(8), dp(9), dp(8), dp(9))   // 16 dp glyph in a 32 x 34 dp touch area
        setOnClickListener { tap() }
    }

    private fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()

    private fun pillShape(color: String) = GradientDrawable().apply {
        setColor(Color.parseColor(color))
        cornerRadius = 999f
    }

    /** Paints the toolbar for the current theme. Runs at start and whenever the theme changes. */
    fun retheme() {
        val k = Skin(a)
        val ink = Color.parseColor(k.ink); val mute = Color.parseColor(k.mute)
        listOf(view, toolbar, siteBar).forEach { it.setBackgroundColor(Color.parseColor(k.bg)) }
        (address.parent as? View)?.background = pillShape(k.pill)
        listOf(address, findInput).forEach { it.setTextColor(ink); it.setHintTextColor(mute) }
        findInput.background = pillShape(k.pill)
        findCount.setTextColor(mute)
        fun inkIcons(g: ViewGroup) {
            for (i in 0 until g.childCount) when (val v = g.getChildAt(i)) { is ImageView -> v.setColorFilter(ink); is ViewGroup -> inkIcons(v) }
        }
        inkIcons(toolbar); inkIcons(findBar)
        tabButton.setTextColor(ink)
        tabButton.background = InsetDrawable(GradientDrawable().apply { setStroke(dp(2), ink); cornerRadius = dp(4).toFloat() }, dp(6), dp(9), dp(6), dp(9))
        accountButton.setTextColor(ink)
        accountButton.compoundDrawables[0]?.setTint(ink)
        accountButton.background = InsetDrawable(pillShape(k.pill), dp(2), dp(2), dp(2), dp(2))
        accountButton.setPadding(dp(6), 0, dp(6), 0)   // an inset background replaces the padding
        progress.progressTintList = ColorStateList.valueOf(Color.parseColor(k.accent))
        markSite()
    }

    private fun markSite() = siteTabs.forEach { (name, tab) ->
        val on = name == current
        val k = Skin(a)
        tab.background = if (on) InsetDrawable(pillShape(k.pill), dp(4), dp(2), dp(4), dp(2)) else null
        val color = Color.parseColor(if (on) k.ink else k.mute)
        tab.setColorFilter(color)
        tab.setPadding(0, dp(5), 0, dp(5))   // setting a background resets the padding
    }

    init {
        runCatching {
            val names = JSONArray(tabStore.getString("tabs", "[]"))
            for (i in 0 until names.length()) tabs.add(names.getString(i))
            val urls = JSONObject(tabStore.getString("urls", "{}")!!)
            urls.keys().forEach { saved[it] = urls.getString(it) }
        }
        tabCount = tabStore.getInt("count", 0)
        retheme()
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
        lock.visibility = if (web?.url?.startsWith("https://") != false) View.VISIBLE else View.GONE
        tabButton.text = tabs.size.toString()
        accountButton.text = accounts.label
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
        hideKeyboard()
        show(if (current in tabs) current else "Web")
        webs[key()]?.loadUrl(url)
    }

    // The player page must never learn that Tarx went to the background, or it stops the video.
    private fun newWeb(): WebView = (if (slot != "player") WebView(a) else object : WebView(a) {
        override fun onWindowVisibilityChanged(visibility: Int) = super.onWindowVisibilityChanged(View.VISIBLE)
    }.also {
        it.settings.mediaPlaybackRequiresUserGesture = false
        it.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
    }).also { AdBlock.install(it) }

    fun js(code: String, done: (String) -> Unit) {
        val w = webs[key()] ?: return done("")
        w.evaluateJavascript(code) { done(it.orEmpty()) }
    }

    fun show(name: String = current) {
        current = name
        accounts.site = name
        val web = webs.getOrPut(key(name)) {
            newWeb().also { w ->
                accounts.bind(w)
                LoginWebView.setup(w, client(key(name)), if (popups) popupChrome() else chrome)   // must run before loadUrl
                if (popups) w.settings.setSupportMultipleWindows(true)
                w.tag = DomAgent(w)
                w.setFindListener { active, total, _ ->
                    if (w === webs[key()]) findCount.text = if (total == 0) "0/0" else "${active + 1}/$total"
                }
                w.setOnLongClickListener {
                    val hit = w.hitTestResult
                    val link = hit.extra
                    when {
                        hit.type == WebView.HitTestResult.SRC_ANCHOR_TYPE && link != null -> { linkSheet(link); true }
                        else -> false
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
        hideKeyboard()
        popup?.dismiss()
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
        toolbar.visibility = View.GONE
        findBar.visibility = View.VISIBLE
        findInput.requestFocus()
        a.getSystemService(InputMethodManager::class.java).showSoftInput(findInput, 0)
    }
    fun find(text: String) {
        toolbar.visibility = View.GONE
        findBar.visibility = View.VISIBLE
        if (findInput.text.toString() == text) search(text) else findInput.setText(text)
    }
    fun findNext() { webs[key()]?.findNext(true) }
    fun clearFind() {
        toolbar.visibility = View.VISIBLE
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
    fun openMenu() = accountMenu()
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
