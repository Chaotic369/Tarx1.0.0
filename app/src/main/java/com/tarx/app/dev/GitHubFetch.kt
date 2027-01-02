package com.tarx.app.dev

import android.content.Context
import com.tarx.app.git.GitHubToken
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Small GET helper for the hot push and the updater. Blocking: call off the main thread. */
internal class GitHubFetch(c: Context) {
    private val token = GitHubToken(c).token
    val repo = DevLoop.cfg(c).getString("repo", "").orEmpty()
    val ready get() = token.isNotEmpty() && repo.isNotEmpty()

    class Reply(val code: Int, val etag: String?, val bytes: ByteArray?)

    /** Follows redirects by hand so the token only ever goes to api.github.com. With [to], the body is saved there. */
    fun get(path: String, accept: String = "application/vnd.github+json", etag: String? = null, to: File? = null): Reply {
        var next = if (path.startsWith("https://")) path else "https://api.github.com/repos/$repo$path"
        repeat(5) {
            val url = URL(next)
            require(url.protocol == "https") { "Refusing a non-https address." }
            val h = url.openConnection() as HttpURLConnection
            h.instanceFollowRedirects = false
            h.useCaches = false
            h.connectTimeout = 4_000
            h.readTimeout = if (to == null) 8_000 else 60_000
            if (url.host == "api.github.com") {
                h.setRequestProperty("Authorization", "Bearer $token")
                h.setRequestProperty("Accept", accept)
                if (etag != null) h.setRequestProperty("If-None-Match", etag)
            }
            val code = h.responseCode
            if (code in intArrayOf(301, 302, 303, 307, 308)) { next = h.getHeaderField("Location"); return@repeat }
            val bytes = if (code != 200) null else h.inputStream.use { input ->
                if (to == null) input.readBytes() else { to.outputStream().use { input.copyTo(it) }; null }
            }
            return Reply(code, h.getHeaderField("ETag"), bytes)
        }
        error("Too many redirects.")
    }
}
