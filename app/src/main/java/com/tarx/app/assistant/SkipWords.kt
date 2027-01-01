package com.tarx.app.assistant

/** Pure (no Android) rule for "next / previous song": the whole sentence must be the music command, never a word inside it. */
object SkipWords {
    private val NEXT = setOf("next", "skip", "agla", "agli", "agle", "dusra", "doosra", "dusri", "doosri", "other", "another")
    private val PREVIOUS = setOf("previous", "prev", "last", "pichla", "pichhla", "pichli", "pichhli", "pichle", "peechla")
    private val ALONE = setOf("next", "skip", "previous", "prev")   // clear enough without the word "song"
    private val NOUN = setOf("song", "songs", "track", "music", "video", "gana", "gaana", "gaane", "gane")
    private val FILLER = setOf("tarx", "tars", "tarz", "hey", "ok", "okay", "please", "pls", "yaar", "zara", "jara", "action",
        "the", "a", "this", "play", "chalao", "chala", "chalado", "bajao", "baja", "lagao", "laga", "sunao", "suna",
        "kar", "karo", "kro", "kardo", "do", "de", "dena", "wala", "wali", "go", "to", "pe", "par")

    /** "next", "previous", or null when the sentence is about anything else. */
    fun of(said: String): String? {
        val words = said.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.isNotEmpty() && it !in FILLER }
        val noun = words.any { it in NOUN }
        val way = words.filter { it !in NOUN }.distinct().singleOrNull() ?: return null
        if (!noun && way !in ALONE) return null
        return when (way) { in NEXT -> "next"; in PREVIOUS -> "previous"; else -> null }
    }

    /** Any one part of "pause and next song" may be the command. */
    fun inSentence(said: String, value: String) =
        said.split(Regex("(?i)\\s*(?:[,.!?।]|\\b(?:and|aur|then|phir)\\b)\\s*")).any { of(it) == value }

    private val ANY = Regex("(?i)\\b(?:${(NEXT + PREVIOUS).joinToString("|")})\\b")
    fun mentioned(said: String) = ANY.containsMatchIn(said)
}
