package com.tarx.app.assistant

import android.content.Context

/** The one place for the user's chosen apps. Asked once, saved on the phone, kept across app updates. */
object Defaults {
    private const val ASK_FOR = 60_000L
    private var waitingSong: String? = null
    private var askedAt = 0L

    private fun prefs(c: Context) = c.getSharedPreferences("song_player", Context.MODE_PRIVATE)
    /** Also picks up the choice saved by older versions (same file and key). */
    fun music(c: Context): String? {
        val p = prefs(c)
        // Once: move everyone to "Tarx direct" (plays inside Tarx). Saying or choosing another player afterwards still sticks.
        if (!p.getBoolean("direct_default", false)) p.edit().putString("p", "internal").putBoolean("direct_default", true).apply()
        return p.getString("p", null)?.takeIf { it in DefaultsTalk.NAMES } ?: "internal"
    }

    /** Where Exo Instant takes its audio from: JioSaavn, or YouTube. */
    fun exoSaavn(c: Context) = prefs(c).getBoolean("exo_saavn", false)
    fun setExoSaavn(c: Context, on: Boolean) { prefs(c).edit().putBoolean("exo_saavn", on).apply() }

    fun saavnKbps(c: Context) = prefs(c).getInt("saavn_kbps", 48)
    fun setSaavnKbps(c: Context, kbps: Int) { prefs(c).edit().putInt("saavn_kbps", kbps).apply() }

    fun ytKbps(c: Context) = prefs(c).getInt("yt_kbps", 160)
    fun setYtKbps(c: Context, kbps: Int) { prefs(c).edit().putInt("yt_kbps", kbps).apply() }

    fun setMusic(c: Context, app: String) {
        if (app in DefaultsTalk.NAMES) prefs(c).edit().putString("p", app).apply()
        else prefs(c).edit().remove("p").apply()
    }

    /** Saves what a spoken switch asked for and returns the name to confirm. */
    fun choose(c: Context, app: String, said: String): String {
        setMusic(c, app)
        DefaultsTalk.newSaavn(said)?.let { setExoSaavn(c, it) }
        val name = DefaultsTalk.NAMES[app] ?: app
        return if (app != "exo") name else "$name (${if (exoSaavn(c)) "JioSaavn" else "YouTube"})"
    }

    private fun installed(c: Context, app: String) = SongPlay.packages(app).any { c.packageManager.getLaunchIntentForPackage(it) != null }

    /** The question to put to the user when two players are installed and none is chosen; null = just play. */
    @Synchronized
    /** Songs play inside Tarx unless an app is named, so there is nothing to ask. */
    fun question(c: Context, song: String, named: String?): String? = null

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
