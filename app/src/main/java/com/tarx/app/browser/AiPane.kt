package com.tarx.app.browser

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Message
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import android.content.ContentValues
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.webkit.MimeTypeMap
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
            .setPositiveButton("Yes") { _, _ -> yes() }.show().window?.setWindowAnimations(0)
    }

    private class Item(val icon: Int, val name: String, val checked: Boolean? = null, val tap: () -> Unit)

    private var popup: PopupWindow? = null

    /** Chrome-style overflow list, dropped from the three-dot button. [header] is the icon strip on top; null is a divider. */
    private fun popupMenu(items: List<Item?>, header: List<Item> = emptyList()) {
        popup?.dismiss()
        if (!menuButton.isAttachedToWindow) return
        val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(4)) }
        val window = PopupWindow(a).apply { animationStyle = 0 }
        val k = Skin(a)
        fun tint(v: ImageView, color: String) = v.apply { setColorFilter(Color.parseColor(color)) }
        fun divider() = list.addView(View(a).apply { setBackgroundColor(Color.parseColor(k.line)) },
            LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(4); bottomMargin = dp(4) })
        if (header.isNotEmpty()) {
            val strip = LinearLayout(a)
            header.forEach { h ->
                strip.addView(tint(iconButton(h.icon, h.name) { window.dismiss(); h.tap() },
                    if (h.checked == true) k.accent else k.ink), LinearLayout.LayoutParams(0, dp(46), 1f))
            }
            list.addView(strip)
            divider()
        }
        items.forEach { item ->
            if (item == null) { divider(); return@forEach }
            val line = LinearLayout(a).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp(16), 0, dp(16), 0)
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
                    text = if (on) "\u2713" else ""
                    textSize = 18f
                    setTextColor(Color.parseColor(if (on) k.accent else k.mute))
                })
                line.contentDescription = item.name + if (on) ", on" else ", off"
            }
            list.addView(line, LinearLayout.LayoutParams(-1, dp(46)))
        }
        window.contentView = ScrollView(a).apply { overScrollMode = android.view.View.OVER_SCROLL_NEVER; addView(list) }
        window.width = dp(224)
        window.height = ViewGroup.LayoutParams.WRAP_CONTENT
        window.isFocusable = true
        window.isOutsideTouchable = true
        window.elevation = 0f
        window.setBackgroundDrawable(GradientDrawable().apply { setColor(Color.parseColor(k.panel)); cornerRadius = dp(14).toFloat(); setStroke(0, Color.parseColor(k.line)) })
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
        )
        popupMenu(items)
    }

    private fun renameDialog() {
        val input = EditText(a)
        AlertDialog.Builder(a).setTitle("Account name").setView(input).setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ -> accounts.rename(input.text.toString()); show() }.show().window?.setWindowAnimations(0)
    }

    private fun copy(value: String, said: String) {
        a.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("browser", value))
        Toast.makeText(a, said, Toast.LENGTH_SHORT).show()
    }

    private fun share() = shareText(url)

    private fun shareText(value: String?) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, value)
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

    /** Long press on a link or picture, like Chrome. Plain text keeps the system selection menu. */
    private fun longPress(w: WebView): Boolean {
        val hit = w.hitTestResult
        val extra = hit.extra ?: return false
        when (hit.type) {
            WebView.HitTestResult.SRC_ANCHOR_TYPE, WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                val image = if (hit.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE) extra else null
                // The hit test does not give a picture link's address or the link text: ask the page.
                val reply = Handler(Looper.getMainLooper()) { m ->
                    val link = m.data.getString("url") ?: if (image == null) extra else null
                    pressSheet(w, link, image, m.data.getString("title")?.trim().orEmpty())
                    true
                }.obtainMessage()
                w.requestFocusNodeHref(reply)
            }
            WebView.HitTestResult.IMAGE_TYPE -> pressSheet(w, null, extra, "")
            else -> return false
        }
        w.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        return true
    }

    private fun pressSheet(w: WebView, link: String?, image: String?, text: String) = BrowserSheet(a).apply {
        val agent = w.settings.userAgentString
        if (link != null) {
            title(link.take(80))
            val tiles = mutableListOf(
                BrowserSheet.Tile(R.drawable.ic_br_plus, "New tab") { newTab(); go(link) },
                BrowserSheet.Tile(R.drawable.ic_br_copy, "Copy link") { copy(link, "Link copied") },
                BrowserSheet.Tile(R.drawable.ic_br_share, "Share link") { shareText(link) },
                BrowserSheet.Tile(R.drawable.ic_br_download, "Download link") { BrowserData.download(w, link, agent, null, null) },
                BrowserSheet.Tile(R.drawable.ic_br_open, "Open outside") { openOutside(link) },
                BrowserSheet.Tile(R.drawable.ic_br_layers, "Background tab") { backgroundTab(link) },
                BrowserSheet.Tile(R.drawable.ic_br_star, "Bookmark") {
                    val added = BrowserData.toggle(a, link)
                    Toast.makeText(a, if (added) "Bookmarked" else "Bookmark removed", Toast.LENGTH_SHORT).show()
                },
                BrowserSheet.Tile(R.drawable.ic_br_claude, "Ask Claude") { ask("https://claude.ai/new?q=", link) },
                BrowserSheet.Tile(R.drawable.ic_br_chatgpt, "Ask ChatGPT") { ask("https://chatgpt.com/?q=", link) },
                BrowserSheet.Tile(R.drawable.ic_br_web, "Translate") {
                    newTab(); go("https://translate.google.com/translate?sl=auto&tl=en&u=" + Uri.encode(link))
                },
                BrowserSheet.Tile(R.drawable.ic_br_history, "Old copy") { newTab(); go("https://web.archive.org/web/2/" + link) },
            )
            val clean = cleanLink(link)
            if (clean != link) tiles.add(BrowserSheet.Tile(R.drawable.ic_br_copy, "Copy clean link") { copy(clean, "Copied without tracking") })
            if (text.isNotEmpty()) tiles.add(BrowserSheet.Tile(R.drawable.ic_br_edit, "Copy text") { copy(text, "Text copied") })
            grid(*tiles.toTypedArray())
        }
        if (image != null) {
            title("Image")
            if (image.startsWith("data:")) {
                grid(BrowserSheet.Tile(R.drawable.ic_br_download, "Save image") { saveDataImage(image) })
            } else if (image.startsWith("http")) {
                val ext = MimeTypeMap.getFileExtensionFromUrl(image)
                val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "image/jpeg"
                grid(
                    BrowserSheet.Tile(R.drawable.ic_br_web, "Open image") { newTab(); go(image) },
                    BrowserSheet.Tile(R.drawable.ic_br_download, "Save image") { BrowserData.download(w, image, agent, null, mime) },
                    BrowserSheet.Tile(R.drawable.ic_br_share, "Share image") { withImage(image, agent, mime, false) },
                    BrowserSheet.Tile(R.drawable.ic_br_copy, "Copy image") { withImage(image, agent, mime, true) },
                    BrowserSheet.Tile(R.drawable.ic_br_share, "Share image link") { shareText(image) },
                    BrowserSheet.Tile(R.drawable.ic_br_copy, "Copy image link") { copy(image, "Link copied") },
                    BrowserSheet.Tile(R.drawable.ic_br_search, "Search image") {
                        newTab(); go("https://lens.google.com/uploadbyurl?url=" + Uri.encode(image))
                    },
                )
            }
        }
    }.show()

    /** The hold-menu actions by name, for voice. Returns "ok" or "error: ..." */
    fun act(verb: String, link: String, image: String, text: String): String {
        val w = webs[key()] ?: return "error: no page"
        val agent = w.settings.userAgentString
        val web = link.takeIf { it.startsWith("http") }
        val pic = image.takeIf { it.startsWith("http") || it.startsWith("data:") }
        // "download" and "share" mean the picture when the item is one; link verbs never do
        val any = web ?: pic?.takeIf { it.startsWith("http") }
        val mime = pic?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(MimeTypeMap.getFileExtensionFromUrl(it)) } ?: "image/jpeg"
        fun missing(what: String) = "error: that item has no $what"
        when (verb) {
            "save_image", "share_image", "copy_image", "search_image" -> {
                val p = pic ?: return missing("picture")
                if (p.startsWith("data:")) {
                    if (verb != "save_image") return "error: this picture can only be saved"
                    saveDataImage(p)
                } else when (verb) {
                    "save_image" -> BrowserData.download(w, p, agent, null, mime)
                    "share_image" -> withImage(p, agent, mime, false)
                    "copy_image" -> withImage(p, agent, mime, true)
                    else -> { newTab(); go("https://lens.google.com/uploadbyurl?url=" + Uri.encode(p)) }
                }
            }
            "copy_text" -> copy(text.ifBlank { return missing("text") }, "Text copied")
            else -> {
                val l = any ?: return missing("link")
                when (verb) {
                    "download" -> BrowserData.download(w, l, agent, null, null)
                    "copy_link" -> copy(l, "Link copied")
                    "copy_clean" -> copy(cleanLink(l), "Copied without tracking")
                    "share" -> shareText(l)
                    "bookmark" -> BrowserData.toggle(a, l)
                    "background_tab" -> backgroundTab(l)
                    "open_tab" -> { newTab(); go(l) }
                    "open_outside" -> openOutside(l)
                    "translate" -> { newTab(); go("https://translate.google.com/translate?sl=auto&tl=en&u=" + Uri.encode(l)) }
                    "old_copy" -> { newTab(); go("https://web.archive.org/web/2/" + l) }
                    "ask_claude" -> ask("https://claude.ai/new?q=", l)
                    "ask_chatgpt" -> ask("https://chatgpt.com/?q=", l)
                    else -> return "error: unknown action $verb"
                }
            }
        }
        return "ok"
    }

    private fun backgroundTab(link: String) {
        val name = "Tab ${++tabCount}"
        tabs.add(name)
        saved[key(name)] = link   // loads when the tab is first opened
        persistTabs()
        updateChrome()
        Toast.makeText(a, "Opened in background", Toast.LENGTH_SHORT).show()
    }

    /** Opens an assistant with the question filled in. */
    private fun ask(base: String, link: String) {
        newTab()
        go(base + Uri.encode("Summarize this page: $link"))
    }

    private fun cleanLink(link: String): String {
        val u = Uri.parse(link)
        if (!u.isHierarchical) return link
        val tracking = setOf("fbclid", "gclid", "igshid", "igsh", "mc_cid", "mc_eid", "msclkid")
        val parts = u.encodedQuery?.split('&') ?: return link
        val kept = parts.filterNot { val n = it.substringBefore('='); n.startsWith("utm_") || n in tracking }
        if (kept.size == parts.size) return link
        return u.buildUpon().encodedQuery(kept.joinToString("&").ifEmpty { null }).build().toString()
    }

    /** Fetches the picture itself, so it can be shared or pasted as a picture and not as a link. */
    private fun withImage(image: String, agent: String, guess: String, toClipboard: Boolean) {
        val cookie = AccountProfiles.cookies(webs[key()] ?: return).getCookie(image)
        Toast.makeText(a, "Getting image…", Toast.LENGTH_SHORT).show()
        Thread {
            val result = runCatching {
                val c = URL(image).openConnection() as HttpURLConnection
                c.connectTimeout = 15000
                c.readTimeout = 15000
                c.setRequestProperty("User-Agent", agent)
                cookie?.let { c.setRequestProperty("Cookie", it) }
                require(c.responseCode == 200)
                val mime = c.contentType?.substringBefore(';')?.takeIf { it.startsWith("image/") } ?: guess
                val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "jpg"
                val file = File(a.cacheDir, "shared_${System.currentTimeMillis()}.$ext")
                c.inputStream.use { input -> file.outputStream().use { input.copyTo(it) } }
                FileProvider.getUriForFile(a, a.packageName + ".share", file) to mime
            }.getOrNull()
            a.runOnUiThread {
                if (result == null) {
                    Toast.makeText(a, "Could not get this image", Toast.LENGTH_SHORT).show()
                } else if (toClipboard) {
                    a.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newUri(a.contentResolver, "image", result.first))
                    Toast.makeText(a, "Image copied", Toast.LENGTH_SHORT).show()
                } else {
                    val send = Intent(Intent.ACTION_SEND).setType(result.second)
                        .putExtra(Intent.EXTRA_STREAM, result.first)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = ClipData.newRawUri("image", result.first)
                    runCatching { a.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }
                }
            }
        }.start()
    }

    /** Pictures embedded in the page itself (data: addresses) cannot go through DownloadManager. */
    private fun saveDataImage(data: String) {
        val saved = Build.VERSION.SDK_INT >= 29 && runCatching {
            val mime = data.substringAfter("data:").substringBefore(';').substringBefore(',')
            require(data.substringBefore(',').endsWith(";base64"))
            val bytes = Base64.decode(data.substringAfter(','), Base64.DEFAULT)
            val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "img"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, "image_${System.currentTimeMillis()}.$ext")
                put(MediaStore.Downloads.MIME_TYPE, mime)
            }
            val uri = a.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
            a.contentResolver.openOutputStream(uri)!!.use { it.write(bytes) }
        }.isSuccess
        Toast.makeText(a, if (saved) "Saved to Downloads" else "Could not save this image", Toast.LENGTH_SHORT).show()
    }

    /** Opens window.open() sign-ins in a dialog that shares the account and can talk back to the page. */
    private fun popupChrome() = object : WebChromeClient() {
        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: android.webkit.GeolocationPermissions.Callback) =
            Geo.ask(a, origin, callback)

        override fun onShowFileChooser(view: WebView?, callback: ValueCallback<Array<Uri>>?, params: FileChooserParams?) =
            chrome.onShowFileChooser(view, callback, params)

        override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
            if (!isUserGesture) return false
            val child = WebView(a).apply { overScrollMode = android.view.View.OVER_SCROLL_NEVER }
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
            dialog.window?.setWindowAnimations(0)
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
        textSize = 12f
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
        background = InsetDrawable(GradientDrawable().apply { setStroke(dp(1), Color.parseColor("#ECECEC")); cornerRadius = dp(4).toFloat() }, dp(7), dp(11), dp(7), dp(11))
        contentDescription = "Tabs"
        setOnClickListener { showTabs() }
    }
    private val limits = AccountPopup(a, accounts)
    private val accountButton: ImageView = iconButton(R.drawable.ic_br_user, "Accounts") { showAccounts() }
    private val plusButton = iconButton(R.drawable.ic_br_plus, "New tab") { newTab() }

    private fun showAccounts() {
        scanLimit()
        limits.show(accountButton, { id, site ->
            if (id != accounts.active && !accounts.supported) noProfiles()
            else {
                accounts.site = current
                if (site.isEmpty()) { accounts.use(id); show() } else { accounts.site = site; accounts.use(id); show(site) }
            }
        }, { if (!addAccount()) noProfiles() }, { accountMenu() })
    }

    /** Looks for a "limit reached" notice on the AI page in front. */
    private fun scanLimit() {
        val web = webs[key()] ?: return
        val host = web.url?.let { Uri.parse(it).host } ?: return
        val site = sites.firstOrNull { it.first != "Web" && Uri.parse(it.second).host == host }?.first ?: return
        val id = accounts.active
        web.evaluateJavascript(LimitWords.SCAN) { raw ->
            val notice = runCatching { JSONArray("[$raw]").getString(0) }.getOrDefault("")
            LimitWords.resetAt(notice, System.currentTimeMillis())?.let { limits.note(id, site, it) }
        }
    }
    private val scanTick: Runnable = object : Runnable {
        override fun run() {
            if (host.isShown) scanLimit()
            host.postDelayed(this, 5_000L)
        }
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
        includeFontPadding = false
        setTextColor(Color.parseColor("#ECECEC"))
        setHintTextColor(Color.parseColor("#7A7A7A"))
        background = pillShape("#000000")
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
        addView(findInput, LinearLayout.LayoutParams(0, dp(36), 1f).apply { gravity = android.view.Gravity.CENTER_VERTICAL })
        addView(findCount, LinearLayout.LayoutParams(dp(44), -1))
        addView(iconButton(R.drawable.ic_br_up, "Previous match") { webs[key()]?.findNext(false) }, LinearLayout.LayoutParams(dp(44), -1))
        addView(iconButton(R.drawable.ic_br_down, "Next match") { findNext() }, LinearLayout.LayoutParams(dp(44), -1))
        addView(iconButton(R.drawable.ic_br_close, "Close find") { clearFind() }, LinearLayout.LayoutParams(dp(44), -1))
    }

    var onFull: (() -> Unit)? = null

    private val menuButton = iconButton(R.drawable.ic_br_more, "Menu") { menu() }

    private val stage = FrameLayout(a)

    private val backButton = iconButton(R.drawable.ic_br_back, "Back") { webs[key()]?.goBack() }
    private val forwardButton = iconButton(R.drawable.ic_br_forward, "Forward") { forward() }

    /** Address as shown when not typing: the search words, or just the site. */
    private fun short(u: String): String {
        if (!u.startsWith("http")) return u
        val x = Uri.parse(u)
        val host = x.host?.removePrefix("www.") ?: return u
        return if (host.startsWith("google.") && x.path == "/search") x.getQueryParameter("q") ?: host else host
    }

    /** Docked Chrome-style top bar: home, address, new tab, tab switcher, menu. */
    private val toolbar = LinearLayout(a).apply {
        gravity = android.view.Gravity.CENTER_VERTICAL
        setBackgroundColor(Color.parseColor("#000000"))
        setPadding(dp(2), 0, dp(2), 0)
        val field = LinearLayout(a).apply {
            background = pillShape("#000000")
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, 0, 0)
            addView(lock, LinearLayout.LayoutParams(dp(12), dp(12)))
            addView(address, LinearLayout.LayoutParams(0, -1, 1f))
            addView(reloadButton, LinearLayout.LayoutParams(dp(30), -1))
        }
        reloadButton.setPadding(dp(7), dp(7), dp(7), dp(7))
        fun slim(v: View) { v.setPadding(dp(8), dp(12), dp(8), dp(12)); addView(v, LinearLayout.LayoutParams(dp(32), dp(40))) }
        slim(iconButton(R.drawable.ic_br_home, "Home") { newChat() })
        slim(backButton)
        slim(forwardButton)
        addView(field, LinearLayout.LayoutParams(0, dp(28), 1f).apply { leftMargin = dp(2); rightMargin = dp(2) })
        slim(plusButton)
        slim(accountButton)
        tabButton.setOnLongClickListener { newTab(); true }
        addView(tabButton, LinearLayout.LayoutParams(dp(32), dp(40)))
        slim(menuButton)
    }

    /** Compact icon-only site switcher + quick account cycle button under the toolbar. */
    private val siteBar = LinearLayout(a).apply {
        gravity = android.view.Gravity.CENTER_VERTICAL
        setBackgroundColor(Color.parseColor("#000000"))
        setPadding(dp(4), 0, dp(4), dp(2))
        sites.forEach { (name, _) ->
            val res = when (name) {
                "Gemini" -> R.drawable.ic_br_gemini
                "Claude" -> R.drawable.ic_br_claude
                "ChatGPT" -> R.drawable.ic_br_chatgpt
                else -> R.drawable.ic_br_web
            }
            val tab = iconButton(res, name) { show(name) }.apply {
                setPadding(0, dp(9), 0, dp(9))
            }
            siteTabs[name] = tab
            addView(tab, LinearLayout.LayoutParams(0, dp(36), 1f))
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
        addView(toolbar, LinearLayout.LayoutParams(-1, dp(40)))
        siteBar.visibility = if (prefs.getBoolean("sitebar", false)) View.VISIBLE else View.GONE
        addView(siteBar, LinearLayout.LayoutParams(-1, dp(40)))
        addView(findBar, LinearLayout.LayoutParams(-1, dp(48)))
        addView(progress, LinearLayout.LayoutParams(-1, dp(2)))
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
        tabButton.background = InsetDrawable(GradientDrawable().apply { setStroke(dp(1), ink); cornerRadius = dp(4).toFloat() }, dp(7), dp(11), dp(7), dp(11))
        progress.progressTintList = ColorStateList.valueOf(Color.parseColor(k.accent))
        markSite()
    }

    private fun markSite() = siteTabs.forEach { (name, tab) ->
        val on = name == current
        val k = Skin(a)
        tab.background = if (on) InsetDrawable(pillShape(k.pill), dp(4), dp(2), dp(4), dp(2)) else null
        val color = Color.parseColor(if (on) k.ink else k.mute)
        tab.setColorFilter(color)
        tab.setPadding(0, dp(9), 0, dp(9))   // setting a background resets the padding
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
        host.postDelayed(scanTick, 5_000L)
        address.setOnFocusChangeListener { _, typing ->
            val field = address.parent as View
            for (i in 0 until toolbar.childCount) toolbar.getChildAt(i).let { if (it !== field) it.visibility = if (typing) View.GONE else View.VISIBLE }
            val full = url
            if (full.isNotEmpty()) address.setText(if (typing) full else short(full))
            if (typing) address.post { address.selectAll() } else updateChrome()
        }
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
        backButton.alpha = if (web?.canGoBack() == true) 1f else 0.35f
        if (!address.hasFocus()) {
            forwardButton.visibility = if (web?.canGoForward() == true) View.VISIBLE else View.GONE
        }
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
    }).also { it.overScrollMode = android.view.View.OVER_SCROLL_NEVER; AdBlock.install(it) }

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
                w.setOnLongClickListener { longPress(w) }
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
        address.setText(short(web.url ?: saved[key(name)] ?: home(name)))
    }

    private fun client(id: String) = object : LoginWebView.Client() {
        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            if (view === webs[key()]) {
                if (!address.hasFocus()) address.setText(short(url))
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
        host.removeCallbacks(scanTick)
        flush()
        webs.values.forEach { host.removeView(it); it.destroy() }
        webs.clear()
    }
}
