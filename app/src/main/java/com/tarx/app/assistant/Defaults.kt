package com.tarx.app.assistant

import android.content.Context

/** The one place for the user's chosen apps. Asked once, saved on the phone, kept across app updates. */
object Defaults {
    private const val ASK_FOR = 60_000L
    private var waitingSong: String? = null
    private var askedAt = 0L

    private fun prefs(c: Context) = c.getSharedPreferences("song_player", Context.MODE_PRIVATE)
    /** Also picks up the choice saved by older versions (same file and key). */
    fun music(c: Context): String? = prefs(c).getString("p", null)?.takeIf { it in DefaultsTalk.NAMES }

    fun setMusic(c: Context, app: String) {
        if (app in DefaultsTalk.NAMES) prefs(c).edit().putString("p", app).apply()
        else prefs(c).edit().remove("p").apply()
    }

    private fun installed(c: Context, app: String) = SongPlay.packages(app).any { c.packageManager.getLaunchIntentForPackage(it) != null }

    /** The question to put to the user when two players are installed and none is chosen; null = just play. */
    @Synchronized
    fun question(c: Context, song: String, named: String?): String? {
        if (named != null || music(c) != null) return null
        val have = listOf("youtube", "spotify", "ytmusic").filter { installed(c, it) }
        if (have.size < 2) return null
        waitingSong = song
        askedAt = System.currentTimeMillis()
        return "Which app should play songs: " + have.joinToString(" or ") { DefaultsTalk.NAMES.getValue(it) } + "? I'll remember it."
    }

    /** The user's reply to [question]: saves the app and returns the waiting song with it; null if this is not an answer. */
    @Synchronized
    fun answer(c: Context, said: String): Pair<String, String>? {
        val song = waitingSong ?: return null
        if (System.currentTimeMillis() - askedAt > ASK_FOR) { waitingSong = null; return null }
        if (DefaultsTalk.halts(said)) { waitingSong = null; return null }
        if (said.trim().split(Regex("\\s+")).size > 6) return null
        val app = DefaultsTalk.app(Roman.of(said)) ?: return null
        waitingSong = null
        setMusic(c, app)
        return song to app
    }
}
