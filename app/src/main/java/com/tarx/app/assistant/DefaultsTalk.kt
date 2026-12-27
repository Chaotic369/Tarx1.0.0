package com.tarx.app.assistant

/** Pure (no Android) reading of what the user says about default apps and about "play". */
object DefaultsTalk {
    val NAMES = mapOf("youtube" to "YouTube", "ytmusic" to "YouTube Music", "spotify" to "Spotify", "brave" to "Brave", "chrome" to "Chrome", "internal" to "Tarx direct", "exo" to "Exo Instant")
    private val APPS = listOf(
        "ytmusic" to Regex("\\b(?:youtube|yt) ?music\\b"),
        "spotify" to Regex("\\bspotify\\b"),
        "youtube" to Regex("\\b(?:youtube|you tube|yt)\\b(?! ?music)"),
        "brave" to Regex("\\bbrave\\b"),
        "chrome" to Regex("\\bchrome\\b"),
        "internal" to Regex("\\b(?:tar[sxz] )?direct\\b|\\btar[sxz] (?:player|pe|par|se)\\b|\\b(?:to|with|use) tar[sxz]\\b|\\binternal\\b"),
    )
    // "change music to youtube", "use tarx direct for songs": a setting, never a song to search.
    private val SWITCH = Regex("\\b(?:switch|change|set|use|shift|badlo|badal)\\b")
    private val PLAYER = Regex("\\b(?:songs?|music|gana|gaana|gaane|player)\\b")
    private val OTHER_SETTING = Regex("\\b(?:volume|timer|alarm|ringtone|wallpaper)\\b")
    private val OLD = Regex("\\b(?:from|instead of|not) (?:the )?(?:youtube music|youtube|tar[sxz] direct|direct|spotify|brave|chrome)\\b")
    private val PLAY_ASK = Regex("\\bplay\\b(?! (?:store|button))|\\b(?:bajao|bjao|baja do|chalao|chala do)\\b|\\b(?:gaana|gana|song|music)\\b.*\\b(?:lagao|laga do|sunao|suna do)\\b")
    private val NOT_A_PLAY = Regex("^(?:(?:hey |ok )?tar[sxz] )?(?:how|what|why|where|when|who|did|does|is|are)\\b|\\b(?:search|google|look up|chess|game|don'?t|mat)\\b")

    /** The user asked to hear something, so no web card may be fetched for these words. */
    fun wantsSong(said: String): Boolean {
        val t = said.lowercase().trim()
        return PLAY_ASK.containsMatchIn(t) && !NOT_A_PLAY.containsMatchIn(t) && newDefault(t) == null
    }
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
        val low = said.lowercase()
        // "exo instant" and "jiosaavn" name Tarx's native player; "music search to youtube" names its source, not the YouTube app.
        if (SWITCH.containsMatchIn(low) && (PLAYER.containsMatchIn(low) || SAAVN.containsMatchIn(low) || EXO.containsMatchIn(low)) && !NEGATED.containsMatchIn(low)) {
            val t2 = low.replace(OLD_SOURCE, " ")
            if (SAAVN.containsMatchIn(t2) || EXO.containsMatchIn(t2) || (SEARCH.containsMatchIn(t2) && YT.containsMatchIn(t2))) return "exo"
        }
        val all = said.lowercase()
        val t = all.replace(OLD, " ")
        val standing = STANDING.containsMatchIn(t) && MUSIC.containsMatchIn(t)
        val switch = SWITCH.containsMatchIn(t) && PLAYER.containsMatchIn(t) && !OTHER_SETTING.containsMatchIn(t)
        // "use tarx direct" needs no other word: the name can only mean the player.
        val own = SWITCH.containsMatchIn(t) && Regex("\\btar[sxz] direct\\b").containsMatchIn(t)
        if (!(standing || switch || own) || NEGATED.containsMatchIn(t)) return null
        return app(t)
    }

    private val SAAVN = Regex("\\b(?:jio ?(?:saavn|savn|savan|sawan|saavan)|saavn|savn|saavan)\\b")
    private val EXO = Regex("\\bexo(?: ?instant)?\\b")
    private val SEARCH = Regex("\\b(?:search|source)\\b")
    private val YT = Regex("\\b(?:youtube|you tube|yt)\\b(?! ?music)")
    private val OLD_SOURCE = Regex("\\b(?:from|instead of|not) (?:the )?(?:youtube|you tube|yt|jio ?saavn|saavn)\\b")

    /** Exo Instant's source named in a switch sentence: true = JioSaavn, false = YouTube, null = not named. */
    fun newSaavn(said: String): Boolean? {
        if (newDefault(said) != "exo") return null
        val t = said.lowercase().replace(OLD_SOURCE, " ")
        return if (SAAVN.containsMatchIn(t)) true else if (YT.containsMatchIn(t)) false else null
    }

    fun aboutPlay(said: String) = ABOUT.containsMatchIn(said.lowercase()) || said.trim().split(Regex("\\s+")).size > 12

    fun halts(said: String) = HALT.containsMatchIn(said.lowercase().trim())
}
