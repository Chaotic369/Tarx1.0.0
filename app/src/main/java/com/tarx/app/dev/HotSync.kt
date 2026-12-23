package com.tarx.app.dev

import android.content.Context
import android.widget.Toast
import com.tarx.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Hot push: while Tarx is on screen, main is checked every 4 seconds and the web files are applied without a build.
 * Only the UI page and the two browser files can change this way. Kotlin changes need a new APK (see AppUpdater).
 */
object HotSync {
    private const val POLL_MS = 4_000L
    private const val UPDATE_EVERY = 15   // releases are checked every 15th poll: about once a minute

    private fun prefs(c: Context) = c.getSharedPreferences("tarx_ship", Context.MODE_PRIVATE)
    fun hotOn(c: Context) = prefs(c).getBoolean("hot", false)
    fun updateOn(c: Context) = prefs(c).getBoolean("update", false)
    fun setUpdate(c: Context, on: Boolean) = prefs(c).edit().putBoolean("update", on).remove("rel_etag").apply()

    fun setHot(c: Context, on: Boolean) {
        prefs(c).edit().putBoolean("hot", on).apply()
        if (!on) reset(c) else prefs(c).edit().remove("sha").remove("etag").apply()
    }

    private class Target(val repoPath: String, val asset: String, val file: File, val ui: Boolean)

    private fun targets(c: Context) = listOf(
        Target("app/src/main/assets/ui/index.html", "ui/index.html", File(c.getExternalFilesDir("ui"), "index.html"), true),
        Target("app/src/main/assets/browser/dom_agent.js", "browser/dom_agent.js", File(c.filesDir, "hot/dom_agent.js"), false),
        Target("app/src/main/assets/browser/ai_selectors.json", "browser/ai_selectors.json", File(c.filesDir, "hot/ai_selectors.json"), false),
    )

    /** Removes hot files, so the copies inside the APK are used again. A UI file you placed by hand is left alone. */
    fun reset(c: Context) {
        File(c.filesDir, "hot").deleteRecursively()
        if (prefs(c).getBoolean("ui_hot", false)) File(c.getExternalFilesDir("ui"), "index.html").delete()
        prefs(c).edit().remove("sha").remove("etag").remove("ui_hot").apply()
    }

    /** Call before the UI loads. A newly installed APK must not stay hidden behind older hot files. */
    fun onAppStart(c: Context) {
        if (prefs(c).getInt("vc", 0) == BuildConfig.VERSION_CODE) return
        reset(c)
        prefs(c).edit().putInt("vc", BuildConfig.VERSION_CODE).apply()
    }

    suspend fun watch(c: Context, apply: (ui: Boolean, browser: Boolean) -> Unit) {
        var turn = 0
        var lastError = ""
        while (true) {
            var wait = POLL_MS
            try {
                if (hotOn(c) && !DevLoop.running) {
                    val changed = withContext(Dispatchers.IO) { pull(c) }
                    if (changed != null) {
                        apply(changed.first, changed.second)
                        Toast.makeText(c, "Updated from GitHub", Toast.LENGTH_SHORT).show()
                    }
                }
                if (updateOn(c) && !DevLoop.running && turn % UPDATE_EVERY == 0) withContext(Dispatchers.IO) { AppUpdater.check(c) }
                lastError = ""
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.message ?: e.javaClass.simpleName
                if (message != lastError) Toast.makeText(c, "GitHub sync: $message", Toast.LENGTH_LONG).show()
                lastError = message
                wait = 30_000L
            }
            turn++
            delay(wait)
        }
    }

    /** (UI changed, browser files changed), or null when there is nothing new. */
    private fun pull(c: Context): Pair<Boolean, Boolean>? {
        val git = GitHubFetch(c)
        if (!git.ready) return null
        val p = prefs(c)
        val head = git.get("/commits/main", "application/vnd.github.sha", p.getString("etag", null))
        if (head.code == 304) return null
        check(head.code == 200) { "cannot read main (${head.code})" }
        val sha = String(head.bytes!!).trim()
        if (sha == p.getString("sha", null)) { p.edit().putString("etag", head.etag).apply(); return null }

        // Download and check everything first, then write, so a half-finished push is never applied.
        val fresh = targets(c).mapNotNull { t ->
            val r = git.get("/contents/${t.repoPath}?ref=$sha", "application/vnd.github.raw+json")
            if (r.code == 404) return@mapNotNull null
            check(r.code == 200) { "cannot download ${t.asset} (${r.code})" }
            val bytes = r.bytes!!
            val text = String(bytes)
            require(text.isNotBlank()) { "${t.asset} is empty" }
            if (t.asset.endsWith(".json")) JSONObject(text)
            if (t.ui) require(text.trimEnd().endsWith("</html>")) { "index.html looks cut off" }
            val now = if (t.file.isFile) t.file.readBytes() else c.assets.open(t.asset).use { it.readBytes() }
            if (now.contentEquals(bytes)) null else t to bytes
        }
        fresh.forEach { (t, bytes) ->
            t.file.parentFile?.mkdirs()
            val part = File(t.file.path + ".part").apply { writeBytes(bytes) }
            check(part.renameTo(t.file)) { "cannot save ${t.asset}" }
            if (t.ui) p.edit().putBoolean("ui_hot", true).apply()
        }
        p.edit().putString("sha", sha).putString("etag", head.etag).apply()
        if (fresh.isEmpty()) return null
        return fresh.any { it.first.ui } to fresh.any { !it.first.ui }
    }
}
