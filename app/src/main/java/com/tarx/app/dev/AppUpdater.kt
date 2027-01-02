package com.tarx.app.dev

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.tarx.app.BuildConfig
import org.json.JSONObject
import java.io.File

/** Downloads the APK of the latest GitHub release and installs it, if it is newer than the running app. */
object AppUpdater {
    private fun prefs(c: Context) = c.getSharedPreferences("tarx_ship", Context.MODE_PRIVATE)

    /** Blocking. Returns what happened, in plain words. [force] retries a release that was already handled. */
    @Synchronized
    fun check(c: Context, force: Boolean = false): String {
        if (!BuildConfig.ALL_PACKAGES) return "Auto update is only in the personal build."
        if (DevLoop.running) return "A Dev mode job is running. Try again when it ends."
        val git = GitHubFetch(c)
        if (!git.ready) return "Set a GitHub token and repository first."
        val p = prefs(c)
        val reply = git.get("/releases/latest", etag = if (force) null else p.getString("rel_etag", null))
        if (reply.code == 304) return "No new release."
        if (reply.code == 404) return "No release found."
        check(reply.code == 200) { "cannot read releases (${reply.code})" }
        val assets = JSONObject(String(reply.bytes!!)).getJSONArray("assets")
        fun rank(n: String) = (if (n.contains("personal", true)) 2 else 0) + (if (n.contains("arm64", true)) 1 else 0)
        val asset = (0 until assets.length()).map { assets.getJSONObject(it) }
            .filter { it.getString("name").endsWith(".apk") && !it.getString("name").contains("play", true) }
            .maxByOrNull { rank(it.getString("name")) } ?: return "The release has no APK."
        val id = "${asset.getLong("id")}"
        fun handled() = p.edit().putString("rel_etag", reply.etag).putString("rel_asset", id).apply()
        if (!force && id == p.getString("rel_asset", null)) { handled(); return "Already handled." }

        // Ask before downloading. The ETag is not saved, so the next check tries again.
        if (!c.packageManager.canRequestPackageInstalls()) {
            if (force || !p.getBoolean("asked", false)) {
                p.edit().putBoolean("asked", true).apply()
                c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            return "Allow Tarx to install apps, then try again."
        }
        val apk = File(c.cacheDir, "auto-update.apk").apply { delete() }
        val got = git.get(asset.getString("url"), "application/octet-stream", to = apk)
        check(got.code == 200) { "APK download failed (${got.code})" }

        @Suppress("DEPRECATION")
        val info = c.packageManager.getPackageArchiveInfo(apk.path, 0)
        @Suppress("DEPRECATION")
        val code = info?.let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong() }
        if (info == null || info.packageName != c.packageName || code!! <= BuildConfig.VERSION_CODE) {
            apk.delete(); handled()
            return "The release is not newer than this app (needs a higher versionCode)."
        }
        install(c, apk)
        handled()
        return "Installing build $code."
    }

    /** Android itself refuses an APK signed with a different key. */
    private fun install(c: Context, apk: File) {
        val installer = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(c.packageName)
        if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("tarx.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(c, id, Intent(c, InstallReceiver::class.java), flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }
}
