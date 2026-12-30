package com.tarx.app.assistant

/** Picks the video for a spoken song name. No Android imports, so it can be tested on a computer. */
object SongPick {
    data class Video(val id: String, val title: String, val channel: String, val views: Long, val seconds: Int, val official: Boolean)

    private val SPLIT = Regex("[^\\p{L}\\p{M}\\p{N}]+")
    private val JUNK = listOf(
        "reaction", "cover", "remix", "slowed", "reverb", "karaoke", "live", "status", "shorts", "8d",
        "jukebox", "mashup", "nonstop", "playlist", "collection", "teaser", "trailer", "lofi", "instrumental", "tutorial",
    )
    private val NOT_SONG = setOf("song", "songs", "video", "trailer", "podcast", "news", "episode", "movie", "tutorial", "vlog", "gameplay")

    private fun words(s: String) = s.lowercase().split(SPLIT).filter { it.isNotEmpty() }

    /** A bare one or two word name ("Believer", "Perfect") means many things on YouTube; say it is a song. */
    fun term(q: String): String {
        val w = words(q)
        return if (w.size in 1..2 && w.none { it in NOT_SONG }) "$q song" else q
    }

    /** [found] is in YouTube's own relevance order, which counts most after the title matching. */
    fun best(q: String, found: List<Video>): String? {
        val said = words(q)
        val asked = said.filter { it.length > 1 }.ifEmpty { said }
        val joined = said.joinToString("")
        fun score(i: Int, v: Video): Double {
            val title = words(v.title)
            val all = title + words(v.channel)
            // whole words only ("tum" is not "tumhare"); joined spelling covers "tumhiho" against "Tum Hi Ho"
            val inOneWord = joined.length >= 5 && title.joinToString("").contains(joined)
            val share = if (inOneWord) 1.0 else asked.count { it in all }.toDouble() / asked.size.coerceAtLeast(1)
            var s = share * 30
            // the name leads the title: "Kesariya - Brahmastra | ..." rather than "Songs like Kesariya"
            val head = words(v.title.split('|', '-', '(', '[', ':', '\u2013', '\u2014').first()).joinToString("")
            if (head == joined) s += 6 else if (title.joinToString("").startsWith(joined)) s += 3
            s -= 12.0 * JUNK.count { it in title && it !in said }
            if (v.seconds in 1..59 || v.seconds > 600) s -= 15     // shorts and hour-long mixes
            if (v.official || "official" in title || "topic" in words(v.channel)) s += 3
            s += kotlin.math.log10(v.views.coerceAtLeast(1).toDouble())
            return s - i * 0.8
        }
        // A remembered line from the middle of a song is rarely in any title: trust the search engine's own order,
        // which matches lyrics, instead of letting view counts push one popular song to the top.
        if (asked.size >= 4 && found.none { v -> asked.count { it in words(v.title) } * 10 >= asked.size * 6 }) {
            val song = found.firstOrNull { v -> v.seconds !in 1..59 && v.seconds <= 600 && JUNK.none { it in words(v.title) && it !in said } }
            if (song != null) return song.id
        }
        return found.withIndex().maxByOrNull { score(it.index, it.value) }?.value?.id
    }
}
