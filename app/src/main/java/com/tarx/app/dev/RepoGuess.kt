package com.tarx.app.dev

import android.content.Context
import com.tarx.app.git.GitHubToken
import com.tarx.app.git.RepoOps

/** Picks the repository from its name in the request. No name means Tarx itself. */
object RepoGuess {
    const val SELF = "chaotic369/tarx1.0.0"
    fun isSelf(repo: String) = repo.equals(SELF, true)

    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    fun resolve(c: Context, task: String): String {
        val words = task.substringBefore("\n").split(Regex("\\s+")).map { norm(it) }.filter { it.isNotEmpty() }
        // Only words next to a cue count, so a repo called "ui" or "test" cannot hijack a normal request.
        val cues = setOf("patch", "selfpatch", "in", "repo", "repository", "project")
        val names = HashSet<String>()
        for (i in words.indices) for (n in 1..3) {
            if (i + n > words.size) break
            val before = words.getOrNull(i - 1)
            val after = words.getOrNull(i + n)
            val skip = before == "my" || before == "the"
            if (before in cues || (skip && words.getOrNull(i - 2) in cues) || after == "repo" || after == "repository")
                names.add(words.subList(i, i + n).joinToString(""))
        }
        if (names.isEmpty() || "tarx" in names) return SELF
        val gh = GitHubToken(c)
        require(gh.token.isNotEmpty()) { "Paste your GitHub token in chat first." }
        val list = RepoOps(gh).listRepos()
        val repos = (0 until list.length()).map { list.getJSONObject(it) }
        val hit = repos.firstOrNull { norm(it.getString("name")) in names }
            ?: repos.firstOrNull { norm(it.getString("name").trimEnd { ch -> ch.isDigit() || ch in ".-_v" }) in names }
        if (hit == null) {
            val asked = task.lowercase()
            require(!asked.contains(" repo")) { "No repository of yours matches that name." }
            return SELF
        }
        require(hit.getString("branch") == "main") { "${hit.getString("full")} has no main default branch." }
        return hit.getString("full")
    }
}
