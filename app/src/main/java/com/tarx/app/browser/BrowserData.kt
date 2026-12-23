package com.tarx.app.browser

import android.app.DownloadManager
import android.content.Context
import android.os.Environment
import android.webkit.URLUtil
import android.webkit.WebView
import android.widget.Toast
import org.json.JSONArray

/** Bookmarks, history and downloads. Lists are newest first. */
object BrowserData {
    private fun prefs(c: Context) = c.getSharedPreferences("tarx_browser", 0)

    fun list(c: Context, name: String): List<String> {
        val a = JSONArray(prefs(c).getString(name, "[]"))
        return (0 until a.length()).map { a.getString(it) }
    }

    private fun save(c: Context, name: String, items: List<String>) =
        prefs(c).edit().putString(name, JSONArray(items).toString()).apply()

    fun visited(c: Context, url: String) {
        if (url.startsWith("http")) save(c, "history", (listOf(url) + (list(c, "history") - url)).take(200))
    }

    /** Adds or removes. True if the page is now bookmarked. */
    fun toggle(c: Context, url: String): Boolean {
        val old = list(c, "bookmarks")
        save(c, "bookmarks", if (url in old) old - url else listOf(url) + old)
        return url !in old
    }

    fun clearHistory(c: Context) = save(c, "history", emptyList())

    fun download(web: WebView, url: String, agent: String, disposition: String?, mime: String?) {
        val c = web.context
        val started = runCatching {
            val name = URLUtil.guessFileName(url, disposition, mime)
            val request = DownloadManager.Request(android.net.Uri.parse(url))
                .addRequestHeader("User-Agent", agent)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
            AccountProfiles.cookies(web).getCookie(url)?.let { request.addRequestHeader("Cookie", it) }
            c.getSystemService(DownloadManager::class.java).enqueue(request)
        }.isSuccess
        Toast.makeText(c, if (started) "Downloading" else "This download type is not supported", Toast.LENGTH_SHORT).show()
    }
}
