package com.tarx.app.browser

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** Numbered browser accounts, each with its own cookies and storage. 0 keeps the existing login. */
class AccountProfiles(c: Context) {
    private val prefs = c.getSharedPreferences("tarx_accounts", Context.MODE_PRIVATE)
    val supported = WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
    private val count get() = prefs.getInt("count", 1)
    private val deleted get() = prefs.getStringSet("deleted", emptySet())!!
    private val ids get() = (0 until count).filter { it.toString() !in deleted }
    /** The site on screen. Each site remembers its own account. */
    var site = ""
    fun activeFor(name: String): Int = if (supported) prefs.getInt("active_$name", prefs.getInt("active", 0)).takeIf { it in ids } ?: 0 else 0
    var active: Int
        get() = activeFor(site)
        private set(v) = prefs.edit().putInt("active_$site", v).apply()
    val single get() = ids.size < 2
    val label: String get() = prefs.getString("name_$active", null) ?: "${active + 1}"

    // A profile can only be removed before it is loaded, so finish earlier deletes at startup.
    init {
        if (supported) deleted.forEach { runCatching { ProfileStore.getInstance().deleteProfile("tarx_p$it") } }
    }

    fun all(): List<Pair<Int, String>> = ids.map { it to nameOf(it) }

    fun use(id: Int) { if (id in ids) active = id }

    fun next() { active = ids[(ids.indexOf(active) + 1) % ids.size] }

    private fun nameOf(id: Int) = prefs.getString("name_$id", null) ?: "${id + 1}"

    fun select(name: String): Boolean {
        active = ids.firstOrNull { nameOf(it).equals(name, true) } ?: return false
        return true
    }

    fun add() {
        val id = count   // ids are never reused
        prefs.edit().putInt("count", id + 1).apply()
        active = id
    }

    fun rename(name: String) = prefs.edit().putString("name_$active", name.trim().ifEmpty { null }).apply()

    /** Removes the current account (never the first). Destroy its WebViews before calling. */
    fun delete() {
        val id = active
        if (id == 0) return
        runCatching {
            ProfileStore.getInstance().getProfile("tarx_p$id")?.let {
                it.cookieManager.removeAllCookies(null)
                it.webStorage.deleteAllData()
            }
        }
        prefs.edit().putStringSet("deleted", deleted + id.toString()).apply {
            prefs.all.filter { it.key.startsWith("active") && it.value == id }.keys.forEach { putInt(it, 0) }
        }.apply()
    }

    /** Call on a new WebView before anything else touches it. */
    fun bind(web: WebView) {
        if (supported && active > 0) WebViewCompat.setProfile(web, "tarx_p$active")
    }

    companion object {
        fun cookies(web: WebView): CookieManager =
            if (WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)) WebViewCompat.getProfile(web).cookieManager
            else CookieManager.getInstance()
    }
}
