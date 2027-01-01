package com.tarx.app.assistant

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.tarx.app.TarxApp

/** Tarx's browser and file manager are used only when named, or after the user made them the default by voice. */
object OwnApps {
    private val STANDING = Regex("\\b(?:default|always|hamesha)\\b")
    private val BROWSER = Regex("\\bbrowser\\b")
    private val FILES = Regex("\\b(?:file ?manager|file explorer|files app)\\b")
    private val TARX = Regex("\\btar[sxz]\\b")
    private val SYSTEM = Regex("\\b(?:system|phone|normal|chrome|brave|firefox)\\b")
    private val NEGATED = Regex("\\b(?:not|never|don'?t|remove|mat|nahi|nahin|hatao)\\b")

    private fun prefs(c: Context) = c.getSharedPreferences("own_apps", Context.MODE_PRIVATE)
    private fun said(c: Context) = Roman.of(runCatching { TarxApp.get(c).live.userNow() }.getOrDefault("")).lowercase()

    fun browser(c: Context) = prefs(c).getBoolean("browser", false) ||
        said(c).let { TARX.containsMatchIn(it) && Regex("\\btar[sxz](?: ka| ke)? browser\\b").containsMatchIn(it) }

    fun files(c: Context) = prefs(c).getBoolean("files", false) ||
        Regex("\\btar[sxz](?: ka| ke)? (?:file|files)\\b").containsMatchIn(said(c))

    /** The browser the words name: its package, "" for just "browser", null for none. */
    fun named(c: Context): String? = when (Regex("\\b(chrome|brave|firefox|browser)\\b").find(said(c))?.value) {
        "chrome" -> "com.android.chrome"
        "brave" -> "com.brave.browser"
        "firefox" -> "org.mozilla.firefox"
        "browser" -> ""
        else -> null
    }

    /** A search belongs to a browser only when one is named or already in front; otherwise it gets a fetch card. */
    fun wantsOutside(c: Context) = named(c) != null || com.tarx.app.executor.AppActions.frontBrowser() != null

    /** "Set Tarx browser as default", "use the system file manager by default". Saves the choice; other words change nothing. */
    fun learn(c: Context, words: String) {
        val t = Roman.of(words).lowercase()
        if (!STANDING.containsMatchIn(t)) return
        val key = if (FILES.containsMatchIn(t)) "files" else if (BROWSER.containsMatchIn(t)) "browser" else return
        val own = TARX.containsMatchIn(t) && !NEGATED.containsMatchIn(t)
        if (!own && !TARX.containsMatchIn(t) && !SYSTEM.containsMatchIn(t) && key == "browser") return
        val edit = prefs(c).edit().putBoolean(key, own)
        if (key == "files" && !own) {
            // "set Files by Google as default file manager": remember that app; "system"/"phone" clears it
            val name = Regex("(?:set|make|use) (.+?) (?:as )?(?:my |the )?(?:default )?file").find(t)?.groupValues?.get(1)?.trim()
            val pkg = name?.takeIf { !SYSTEM.containsMatchIn(it) && !TARX.containsMatchIn(it) }?.let { ContactBook.findApp(c, it) }
            edit.putString("files_pkg", pkg)
        }
        edit.apply()
    }

    /** The chosen file manager, else the phone's Files app, else the system storage screen. */
    fun openSystemFiles(c: Context): Boolean {
        val chosen = prefs(c).getString("files_pkg", null)?.let { c.packageManager.getLaunchIntentForPackage(it) }
        val tries = listOfNotNull(
            chosen,
            Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, "android.intent.category.APP_FILES"),
            Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://com.android.externalstorage.documents/root/primary"), "vnd.android.document/root"),
        )
        return tries.any { runCatching { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess }
    }

    fun openSystemBrowser(c: Context): Boolean = runCatching {
        c.startActivity(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
}
