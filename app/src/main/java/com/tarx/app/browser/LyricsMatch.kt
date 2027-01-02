package com.tarx.app.browser

/** Decides whether a lyrics entry is really the song that is playing. Plain Kotlin, no Android. */
object LyricsMatch {
    class Candidate(val track: String, val artist: String, val seconds: Long)

    private val BRACKETS = Regex("\\([^)]*\\)|\\[[^\\]]*\\]|\\{[^}]*\\}")
    private val NOISE = Regex("(?i)\\b(official|music video|lyric(al)? video|full (audio|video|song)|video song|audio|video|lyrical|lyrics|4k|8k|hd|hq|visuali[sz]er|vevo)\\b|- topic$")
    private val FEAT = Regex("(?i)\\b(feat|ft|featuring)\\b\\.?.*$")
    private val SPLIT = Regex("\\s[-\u2013\u2014]\\s|\\||:\\s|\\s//\\s")
    private val VERSIONS = setOf("reprise", "remix", "unplugged", "acoustic", "live", "lofi", "slowed", "reverb", "female", "male", "sad", "mashup", "instrumental", "karaoke", "cover")
    private val GENERIC = setOf("the", "and", "music", "official", "records", "series", "topic", "vevo", "youtube", "films", "company", "india", "entertainment")
    private val LABEL = Regex("(?i)music|records|series|official|youtube|vevo|films|entertainment")

    private fun tidy(s: String) = s.replace(BRACKETS, " ").replace(NOISE, " ").replace(FEAT, " ")
        .replace(Regex("[\"\u201c\u201d]"), " ").replace(Regex("\\s+"), " ").trim().trim('-', '|', ',', ':').trim()

    private fun key(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), "")
    private fun words(s: String) = s.lowercase().split(Regex("[^\\p{L}\\p{M}\\p{N}]+")).filter { it.length > 1 }.toSet()
    private fun versions(s: String) = words(s.replace(Regex("(?i)lo-fi"), "lofi")).intersect(VERSIONS)

    /** The title as shown on screen: without "(Official Video)" and whatever follows a bar. */
    fun display(raw: String) = tidy(raw.substringBefore('|')).ifEmpty { raw.trim() }

    /** Names the song could go by inside a video title, most likely first. */
    fun names(title: String): List<String> = (title.split(SPLIT).map { tidy(it) } + tidy(title))
        .filter { key(it).length > 1 }.distinctBy { key(it) }

    /** Higher is better; null means it cannot be trusted to be this song. [seconds] is 0 when unknown. */
    fun score(title: String, artist: String, seconds: Long, found: Candidate): Double? {
        val track = key(tidy(found.track))
        if (track.isEmpty() || names(title).none { key(it) == track }) return null
        if (versions(title) != versions(found.track)) return null
        val gap = if (seconds <= 0L || found.seconds <= 0L) null else kotlin.math.abs(found.seconds - seconds)
        val ours = words("$title $artist") - GENERIC - words(found.track)
        val hits = (words(found.artist) - GENERIC).count { it in ours }
        if (hits > 0) return if (gap != null && gap > 45) null else hits * 100.0 - (gap ?: 30L)
        // No artist in common: only trusted when nothing names an artist at all and the length is the same.
        val noArtist = (artist.isBlank() || LABEL.containsMatchIn(artist)) && title.split(SPLIT).size == 1
        return if (noArtist && gap != null && gap <= 2) 10.0 - gap else null
    }

    /** Second pass when no artist agrees: same song name and nearly the same length. */
    fun loose(title: String, seconds: Long, found: Candidate): Double? {
        val track = key(tidy(found.track))
        if (track.isEmpty() || names(title).none { key(it) == track } || versions(title) != versions(found.track)) return null
        if (seconds <= 0L || found.seconds <= 0L) return null
        val gap = kotlin.math.abs(found.seconds - seconds)
        return if (gap <= 8) 10.0 - gap else null
    }

    private fun bare(s: String) = key(tidy(s).split(' ').filter { it.lowercase() !in VERSIONS }.joinToString(" "))

    /** Last resort, when nothing better exists: same name in any version or length, or a name spelled nearly the same. */
    fun fallback(title: String, artist: String, seconds: Long, found: Candidate): Double? {
        val track = bare(found.track)
        if (track.length < 2) return null
        val closest = names(title).maxOfOrNull { likeness(bare(it), track) } ?: return null
        if (closest < 0.75) return null
        val singer = (words(found.artist) - GENERIC).count { it in words("$title $artist") }
        val gap = if (seconds <= 0L || found.seconds <= 0L) 60L else kotlin.math.abs(found.seconds - seconds)
        return closest * 1000.0 + singer * 100.0 - gap.coerceAtMost(99L)
    }

    /** 1.0 for equal words, lower for each letter that has to change. */
    private fun likeness(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val row = IntArray(b.length + 1); row[0] = i
            for (j in 1..b.length) row[j] = minOf(row[j - 1] + 1, prev[j] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = row
        }
        return 1.0 - prev[b.length].toDouble() / maxOf(a.length, b.length)
    }

    fun sameName(title: String, track: String) = key(tidy(track)).let { t -> t.isNotEmpty() && names(title).any { key(it) == t } }

    /** True for lyrics written in English (Latin) letters. */
    fun latin(text: String): Boolean {
        val letters = text.count { it.isLetter() }
        return letters > 20 && text.count { it.isLetter() && it < '\u0250' } >= letters * 0.95
    }
}
