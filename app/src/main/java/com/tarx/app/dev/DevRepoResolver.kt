package com.tarx.app.dev

import android.content.Context
import com.tarx.app.git.GitHubToken
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL

/** Guesses the target owner/repo from the user's chat/voice command using their GitHub account. */
object DevRepoResolver {
    private val GH_URL = Regex("github\\.com/([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)", RegexOption.IGNORE_CASE)
    private val STOP = setOf(
        "patch", "self", "change", "fix", "update", "edit", "modify", "make", "add", "remove",
        "the", "this", "my", "app", "repo", "repository", "project", "code", "ui", "screen",
        "color", "background", "default", "to", "in", "on", "of", "for", "and", "with", "from"
    )

    @Volatile private var cachedRepos: List<String> = emptyList()
    @Volatile private var cachedAt = 0L

    fun resolve(c: Context, phrase: String): String {
        val cfg = DevLoop.cfg(c)
        val fallback = cfg.getString("repo", "chaotic369/tarx1.0.0").orEmpty().ifBlank { "chaotic369/tarx1.0.0" }

        GH_URL.find(phrase)?.groupValues?.get(1)?.removeSuffix(".git")?.let { explicit ->
            cfg.edit().putString("repo", explicit).apply()
            return explicit
        }

        val token = GitHubToken(c).token
        if (token.isBlank()) return fallback
        val repos = loadRepos(token)
        if (repos.isEmpty()) return fallback

        // Exact owner/repo mention anywhere in the phrase
        repos.firstOrNull { phrase.contains(it, ignoreCase = true) }?.let { hit ->
            cfg.edit().putString("repo", hit).apply()
            return hit
        }

        val words = phrase.lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 3 && it !in STOP }

        var bestRepo = ""
        var bestScore = 0
        for (full in repos) {
            val name = full.substringAfter('/').lowercase()
            val alphaName = name.replace(Regex("[^a-z]"), "")
            var score = 0
            for (w in words) {
                val aw = w.replace(Regex("[^a-z]"), "")
                when {
                    name == w -> score += 100
                    alphaName.isNotEmpty() && alphaName == aw -> score += 90
                    name.startsWith(w) -> score += 70
                    name.contains(w) -> score += 50
                    aw.length >= 4 && alphaName.contains(aw) -> score += 40
                }
            }
            if (score > bestScore) {
                bestScore = score
                bestRepo = full
            }
        }

        val chosen = if (bestScore >= 40) bestRepo else fallback
        cfg.edit().putString("repo", chosen).apply()
        return chosen
    }

    private fun loadRepos(token: String): List<String> {
        val now = System.currentTimeMillis()
        if (cachedRepos.isNotEmpty() && now - cachedAt < 10 * 60_000L) return cachedRepos
        return runCatching {
            val conn = (URL("https://api.github.com/user/repos?per_page=100&sort=updated&affiliation=owner,collaborator").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 8_000
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (conn.responseCode !in 200..299) return@runCatching cachedRepos
            val arr = JSONArray(conn.inputStream.bufferedReader().readText())
            val list = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val fn = arr.getJSONObject(i).optString("full_name")
                if (fn.isNotBlank()) list.add(fn)
            }
            cachedRepos = list
            cachedAt = now
            list
        }.getOrDefault(cachedRepos)
    }
}
