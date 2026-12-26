package com.tarx.app.assistant

/** Pure (no Android) reading of what the user says about default apps and about "play". */
object DefaultsTalk {
    val NAMES = mapOf("youtube" to "YouTube", "ytmusic" to "YouTube Music", "spotify" to "Spotify", "brave" to "Brave", "chrome" to "Chrome", "internal" to "Tarx direct", "exo" to "Exo Instant")
    private val APPS = listOf(
        "ytmusic" to Regex("\\b(?:youtube|yt) ?music\\b"),
        "spotify" to Regex("\\bspotify\\b"),
        "youtube" to Regex("\\b(?:youtube|you tube|yt)\\b(?! ?music)"),
        "brave" to Regex("\\bbrave\\b"),
    )
    private val STANDING = Regex("\\b(?:always|hamesha|default|from now(?: on)?|ab se|every time|har baar|jab bhi)\\b")
    private val MUSIC = Regex("\\b(?:songs?|music|gana|gaana|gaane|play)\\b")
    private val NEGATED = Regex("\\b(?:not|never|don'?t|mat|nahi|nahin)\\b")
    // Talking ABOUT play ("woh play wala cheez theek karo") is not asking to play.
    private val ABOUT = Regex("\\b(?:play (?:wala|wali|wale|button|store|feature|problem|issue)|fix (?:the|this|that|it|karo|kar)|(?:theek|thik) (?:karo|kar)|cheez|when(?:ever)? (?:i|you) (?:say|tell)|as soon as|jab (?:bhi|hum|main|mai)|hum bole|kyun|kyu|kyon|kaahe|karte ho|kar chuke|bolenge|bolunga)\\b")
    private val HALT = Regex("\\b(?:stop|cancel|ruko|ruk jao|rehne do|mat karo|mat bajao|don'?t play)\\b[.!]?$")

    /** The one app named; null when none or two different ones are named (that is not an answer). */
    fun app(said: String): String? {
        val t = said.lowercase()
        return APPS.filter { it.second.containsMatchIn(t) }.map { it.first }.singleOrNull()
    }

    /** "Always play songs in Spotify": the app to remember, or null. */
    fun newDefault(said: String): String? {
        val t = said.lowercase()
        if (!STANDING.containsMatchIn(t) || !MUSIC.containsMatchIn(t) || NEGATED.containsMatchIn(t)) return null
        return app(t)
    }

    fun aboutPlay(said: String) = ABOUT.containsMatchIn(said.lowercase()) || said.trim().split(Regex("\\s+")).size > 12

    fun halts(said: String) = HALT.containsMatchIn(said.lowercase().trim())
}
