package com.tarx.app.git

import android.content.Context

/** Named pairs of GitHub repo and token. The token is copied only in its encrypted form. */
object GitProfiles {
    private val SAVE = Regex("(?i)save (?:this )?git ?hub profile (?:as )?(.+?)[.!]?")
    private val USE = Regex("(?i)switch git ?hub (?:profile |account )?to (.+?)[.!]?")

    /** The reply to say, or null if the phrase is not about GitHub profiles. */
    fun handle(c: Context, phrase: String): String? {
        SAVE.matchEntire(phrase.trim())?.let { return save(c, it.groupValues[1].lowercase()) }
        USE.matchEntire(phrase.trim())?.let { return use(c, it.groupValues[1].lowercase()) }
        return null
    }

    private fun tokens(c: Context) = c.getSharedPreferences("github_cfg", Context.MODE_PRIVATE)
    private fun dev(c: Context) = c.getSharedPreferences("dev_cfg", Context.MODE_PRIVATE)

    private fun save(c: Context, name: String): String {
        val token = tokens(c).getString("token_enc", null) ?: return "Add a GitHub token first."
        val repo = dev(c).getString("repo", "").orEmpty()
        if (repo.isEmpty()) return "Set a repository in Dev mode first."
        tokens(c).edit().putString("p_token_$name", token).putString("p_repo_$name", repo).apply()
        return "Saved GitHub profile $name for $repo."
    }

    private fun use(c: Context, name: String): String {
        val token = tokens(c).getString("p_token_$name", null) ?: return "No GitHub profile called $name."
        val repo = tokens(c).getString("p_repo_$name", "").orEmpty()
        tokens(c).edit().putString("token_enc", token).apply()
        dev(c).edit().putString("repo", repo).apply()
        return "GitHub is now $name: $repo."
    }
}
