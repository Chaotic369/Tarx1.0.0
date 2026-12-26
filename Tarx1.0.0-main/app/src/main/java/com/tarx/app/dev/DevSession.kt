package com.tarx.app.dev

import android.content.Context

/** The AI chat that patch jobs keep using, so a new request carries on where the last one stopped. */
object DevSession {
    private const val MAX_TURNS = 80   // after this a chat gets slow and forgetful: start a fresh one with a recap
    private fun prefs(c: Context) = c.getSharedPreferences("dev_session", Context.MODE_PRIVATE)

    /** Turn numbers never repeat, so an old reply left in the chat cannot be read as the new one. */
    @Synchronized
    fun nextTurn(c: Context): Int = (prefs(c).getInt("turn", 0) + 1).also { prefs(c).edit().putInt("turn", it).apply() }

    /** The saved conversation for this repository on [site]; null = start a new one. */
    fun url(c: Context, repo: String, site: String): String? = prefs(c).let { p ->
        p.getString("url", null)?.takeIf { p.getString("repo", null) == repo && p.getString("site", null) == site && p.getInt("used", 0) < MAX_TURNS }
    }
    fun site(c: Context): String? = prefs(c).getString("site", null)

    fun save(c: Context, repo: String, site: String, url: String, fresh: Boolean) {
        // Only a real conversation page, not the site's home page.
        if (android.net.Uri.parse(url).pathSegments.none { it.length >= 8 }) return
        val used = if (fresh) 1 else prefs(c).getInt("used", 0) + 1
        prefs(c).edit().putString("repo", repo).putString("site", site).putString("url", url).putInt("used", used).apply()
    }

    fun clear(c: Context) = prefs(c).edit().remove("url").remove("used").apply()
}
