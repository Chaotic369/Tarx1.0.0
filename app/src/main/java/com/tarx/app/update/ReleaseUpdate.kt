package com.tarx.app.update

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.core.content.FileProvider
import com.tarx.app.BuildConfig
import com.tarx.app.git.GitHubToken
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONObject

/** "Install latest release": fetch the APK of the latest GitHub release, save it, open Android's installer. */
object ReleaseUpdate {
    private const val REPO = "chaotic369/tarx1.0.0"
    @Volatile private var busy = false

    private val ASK = Regex(
        "(?i)^(?:(?:hey |ok )?tar[sxz] )?(?:please )?(?:" +
            "(?:fetch|download|install|get)(?: and install)?(?: the| your| tarx)? (?:latest|new) (?:release|update|version|apk|build)(?: of tar[sxz])?" +
            "|(?:latest|new) (?:release|update|version|apk|build) (?:fetch|download|install)(?: kar(?: ?do| ?lo|o)?)?" +
            "|update (?:tar[sxz]|yourself)" +
            ")(?: please)?[.!]?$")

    /** True when [said] asked for the update. [reply] gets one short line now; the result comes as a toast. */
    fun handle(c: Context, said: String, reply: (String) -> Unit): Boolean {
        if (!ASK.matches(said.trim())) return false
        reply(start(c))
        return true
    }

    fun start(c: Context): String {
        if (!BuildConfig.ALL_PACKAGES) return "Updating from GitHub is only in the personal build."
        if (busy) return "The latest release is already downloading."
        busy = true
        val app = c.applicationContext
        Thread {
            val said = runCatching { fetch(app) }.getOrElse { "Update failed: ${it.message}" }
            busy = false
            Handler(Looper.getMainLooper()).post { Toast.makeText(app, said, Toast.LENGTH_LONG).show() }
        }.start()
        return "Downloading the latest release."
    }

    /** Follows redirects by hand so the token only ever goes to api.github.com. */
    private fun <T> get(c: Context, address: String, accept: String, read: (java.io.InputStream) -> T): T {
        var next = address
        repeat(5) {
            val url = URL(next)
            require(url.protocol == "https") { "Refusing a non-https address." }
            val h = url.openConnection() as HttpURLConnection
            h.instanceFollowRedirects = false
            h.connectTimeout = 8_000
            h.readTimeout = 60_000
            if (url.host == "api.github.com") {
                GitHubToken(c).token.takeIf { it.isNotEmpty() }?.let { h.setRequestProperty("Authorization", "Bearer $it") }
                h.setRequestProperty("Accept", accept)
            }
            val code = h.responseCode
            if (code in intArrayOf(301, 302, 303, 307, 308)) { next = h.getHeaderField("Location"); return@repeat }
            check(code == 200) { if (code == 404) "no release found (a private repository needs your GitHub token)" else "GitHub answered $code" }
            return h.inputStream.use(read)
        }
        error("too many redirects")
    }

    private fun fetch(c: Context): String {
        val repo = c.getSharedPreferences("dev_cfg", Context.MODE_PRIVATE).getString("repo", "").orEmpty().ifEmpty { REPO }
        val release = JSONObject(get(c, "https://api.github.com/repos/$repo/releases/latest", "application/vnd.github+json") { it.readBytes().decodeToString() })
        val assets = release.getJSONArray("assets")
        val asset = (0 until assets.length()).map { assets.getJSONObject(it) }
            .firstOrNull { it.getString("name").endsWith(".apk") && !it.getString("name").contains("play", true) }
            ?: return "The latest release has no APK."
        val apk = File(c.getExternalFilesDir("update") ?: c.cacheDir, "Tarx.apk")
        val part = File(apk.path + ".part")
        get(c, asset.getString("url"), "application/octet-stream") { input -> part.outputStream().use { input.copyTo(it) } }
        check(part.renameTo(apk)) { "cannot save the APK" }
        val kept = if (saveToDownloads(c, apk)) " It is also in Downloads." else ""

        @Suppress("DEPRECATION")
        val info = c.packageManager.getPackageArchiveInfo(apk.path, 0) ?: return "Downloaded, but the file is not a valid APK."
        @Suppress("DEPRECATION")
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        if (info.packageName != c.packageName) return "Downloaded, but it is a different app.$kept"
        if (code <= BuildConfig.VERSION_CODE) return "Downloaded build $code. It is not newer than this one.$kept"

        if (!c.packageManager.canRequestPackageInstalls()) {
            c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return "Downloaded. Allow Tarx to install apps, then say it again.$kept"
        }
        val uri = FileProvider.getUriForFile(c, "${c.packageName}.share", apk)
        c.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
        return "Downloaded build $code. Tap Install.$kept"
    }

    private fun saveToDownloads(c: Context, apk: File): Boolean {
        if (Build.VERSION.SDK_INT < 29) return false
        return runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, "Tarx.apk")
                put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val uri = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
            c.contentResolver.openOutputStream(uri)!!.use { out -> apk.inputStream().use { it.copyTo(out) } }
            true
        }.getOrDefault(false)
    }
}
