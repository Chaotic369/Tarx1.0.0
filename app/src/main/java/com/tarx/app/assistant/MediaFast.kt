package com.tarx.app.assistant

/**
 * Local, model-free media commands in English, Hindi (Devanagari) and Hinglish.
 * Matches only a COMPLETE short sentence made of known words, so "play sway" or "stop the timer" never match.
 * Returns "play", "pause", "next" or "previous" (stop is pause: it can be resumed), or null.
 */
object MediaFast {
    private val FILLER = setOf("tarx", "tars", "tarz", "वाणी", "please", "plz", "ok", "okay", "hey", "the", "a", "now", "abhi", "अभी", "जरा", "ज़रा", "यार", "भाई",
        "song", "songs", "music", "track", "video", "audio", "gana", "gaana", "gane", "गाना", "गाने", "गीत", "म्यूजिक", "म्यूज़िक", "सॉन्ग", "ये", "यह", "इसको", "इसे",
        "it", "this", "that", "to", "तो",
        "can", "could", "you", "just", "playing", "one", "yaar", "bhai", "alfred")
    private val PLAY = setOf("play", "resume", "unpause", "continue", "start", "chalu", "chalao", "chala", "chalaao", "bajao", "baja", "प्ले", "प्लै", "प्ले करो", "चालू", "चलाओ", "चला", "बजाओ", "बजा", "शुरू", "शुरु", "करो", "कर", "दो", "karo", "kar", "do")
    private val PAUSE = setOf("pause", "stop", "halt", "ruko", "roko", "rok", "band", "बंद", "बन्द", "स्टॉप", "स्टाप", "पॉज", "पॉज़", "पाउज", "रुको", "रोको", "रोक", "रुक", "ruk")
    private val NEXT = setOf("next", "skip", "agla", "अगला", "नेक्स्ट", "स्किप")
    private val PREV = setOf("previous", "prev", "pichla", "पिछला", "प्रीवियस", "प्रिवियस", "back", "पीछे")
    private val GLUE = setOf("karo", "kro", "kar", "do", "करो", "कर", "दो", "ko", "को")
    private val CHANGE = setOf("change", "badlo", "badal", "बदलो", "बदल")
    private val NOUN = setOf("song", "songs", "music", "track", "gana", "gaana", "गाना", "गाने")

    private val POINTING = setOf("ye", "yeh", "yah", "wo", "woh", "vo", "voh", "wahi", "vahi", "that", "this", "same", "ये", "यह", "वो", "वह", "वही")

    private fun words(s: String) = s.lowercase()
        .replace(Regex("[\\p{P}\\p{S}]+"), " ").replace(Regex("\\s+"), " ").trim()
        .split(" ").filter { it.isNotEmpty() }

    fun parse(said: String): String? {
        val w = words(said).filterNot { it in FILLER }
        if (w.isEmpty() || w.size > 3) return null
        // every remaining word must be a control word or a glue word ("karo", "दो"), and there must be exactly one verb kind
        val kinds = HashSet<String>()
        for (x in w) when {
            x in NEXT -> kinds += "next"
            x in CHANGE && words(said).any { it in NOUN } -> kinds += "next"
            x in PREV -> kinds += "previous"
            x in PAUSE -> kinds += "pause"
            x in PLAY && x !in GLUE -> kinds += "play"
            x in GLUE -> {}
            else -> return null
        }
        // "back" alone is the Back button, not "previous song"
        if (kinds == setOf("previous") && w.all { it == "back" || it == "पीछे" }) return null
        // "ye gana bajao" / "play that song" points at a song talked about earlier: the AI, which heard it, decides
        if (kinds == setOf("play") && words(said).let { all -> all.any { it in POINTING } && all.any { it in NOUN } }) return null
        return kinds.singleOrNull()
    }
}

/**
 * Torch with no waiting: every "torch" / "flash" in the growing transcript fires once, at once.
 * An "on" / "off" word that arrives afterwards corrects it.
 */
object TorchReflex {
    private val TORCH = setOf("torch", "flash", "flashlight", "torchlight", "batti", "bati", "बत्ती", "टॉर्च", "टार्च", "फ्लैश", "फ्लैशलाइट")
    private val ON = setOf("on", "jalao", "jala", "jalado", "chalu", "ऑन", "जलाओ", "चालू")
    private val OFF = setOf("off", "band", "bandh", "bujhao", "bujha", "butao", "buta", "ऑफ", "बंद", "बुझाओ")
    private val SPLIT = Regex("[^\\p{L}\\p{M}\\p{N}]+")

    /** false after "instant torch off": the bare word does nothing, "torch on / off" still switch. */
    @Volatile var bare = true
    private val SWITCH = Regex("\\binstant (?:torch|flash light|flashlight|flash|batti|bati) (on|off)\\b")
    /** "instant torch on" -> true, "instant torch off" -> false, anything else -> null. */
    fun switchOf(text: String): Boolean? =
        SWITCH.findAll(text.lowercase().split(SPLIT).filter { it.isNotEmpty() }.joinToString(" ")).lastOrNull()?.let { it.groupValues[1] == "on" }

    private class Heard { val done = ArrayList<Boolean?>(); var length = 0; var at = 0L }
    private val sources = HashMap<String, Heard>()
    private val EXTRA = setOf("tarx", "tars", "light", "लाइट", "turn", "switch", "the", "karo", "kar", "do", "please", "करो")

    /** The whole sentence is only torch words: nothing is left to answer. */
    fun only(text: String): Boolean {
        val w = text.lowercase().split(SPLIT).filter { it.isNotEmpty() }
        return w.any { it in TORCH } && w.all { it in TORCH || it in ON || it in OFF || it in EXTRA }
    }

    /** [text] is everything heard so far in this utterance. Returns the switches to do now: true on, false off, null toggle. */
    @Synchronized fun feed(source: String, text: String, now: Long = System.currentTimeMillis()): List<Boolean?> {
        val w = text.lowercase().split(SPLIT).filter { it.isNotEmpty() }
        val hits = ArrayList<Boolean?>()
        for (i in w.indices) {
            if (w[i] !in TORCH || w.getOrNull(i - 1) == "instant") continue   // "instant torch off" is the switch, not the torch
            var j = i + 1
            if (w.getOrNull(j) == "light" || w.getOrNull(j) == "लाइट") j++
            val next = w.getOrNull(j)
            var p = i - 1
            while (p >= 0 && (w[p] == "the" || w[p] == "my")) p--
            val before = if (p > 0 && (w[p - 1] == "turn" || w[p - 1] == "switch")) w[p] else null
            val said = before ?: next
            hits += when (said) { in ON -> true; in OFF -> false; else -> null }
        }
        val h = sources.getOrPut(source) { Heard() }
        if (hits.size < h.done.size && text.length * 2 < h.length) h.done.clear()   // a new sentence with no end report
        h.length = text.length
        h.at = now
        // Gemini mode can hear one sentence twice (captions and main transcript): skip only what the other one already switched.
        val other = sources[if (source == "cap") "main" else if (source == "main") "cap" else ""]
        val already = if (other != null && now - other.at < 2_500L) other.done.size else 0
        val out = ArrayList<Boolean?>()
        for (i in hits.indices) {
            val want = hits[i]
            if (i >= h.done.size) {
                h.done += want
                if ((want != null || bare) && i >= already) out += want
            } else if (want != null && h.done[i] != want) { h.done[i] = want; out += want }
        }
        return out
    }

    @Synchronized fun end(source: String) { sources.remove(source) }
}
