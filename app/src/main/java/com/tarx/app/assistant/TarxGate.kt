package com.tarx.app.assistant

/** "Only act when I say Tarx": decides whether a spoken sentence is addressed to Tarx. */
object TarxGate {
    /** After "Tarx" (or tars / tarz) the conversation stays open: no need to repeat the name until this much silence. */
    const val WINDOW_MS = 40_000L

    private val rx = Regex("""^[\s\p{P}]*(?:(?:hey|ok|okay|hi|hello)[\s,]+)?(?:alfred|tars|tarz|taars|taarz|tarrs|tarus|taurus|tauras|towers|tarx|tarks|tarcs|taarx|टार्स|टारस|तार्स|टार्ज़|टार्क्स|टारक्स)(?![\p{L}\p{M}\p{N}])[\s,.:;!?\-]*""", RegexOption.IGNORE_CASE)

    /** The sentence without the leading "Tarx" (empty if only "Tarx" was said), or null when it did not start with Tarx. */
    fun strip(t: String): String? {
        val m = rx.find(t) ?: return null
        MicFx.confirmVoice()   // "Tars" was heard: learn the user's voice level from it
        return t.substring(m.range.last + 1).trim()
    }

    const val WAKE_RULE = "\n\nWAKE WORD MODE IS ON: you stay connected in the background and wake up when a sentence begins with \"Tarx\" (spelled with an x but pronounced \"tars\"; it may be transcribed Tars, Tarz or Taars). Once woken, the conversation stays open: keep answering follow-ups WITHOUT the name for as long as the user keeps talking. Only after about 40 seconds of silence do you go back to waiting, and then only a sentence that begins with Tarx, Tars or Tarz wakes you again. While a task or action is still running you are never asleep. Background talk while you are asleep is not meant for you: say nothing and call no tools, stay completely silent. A direct answer to a question you just asked always counts as addressed. When addressed, ignore the word Tarx itself and do what follows it. If the user says only \"Tarx\", reply with just \"Yes?\"."
}

/** "Search only when I say search": a web search needs the word in what the user said. A bare word or topic ("cat") is never a search. */
object SearchGate {
    private val WORD = Regex("""(?<![\p{L}\p{M}\p{N}])(?:search|google|look\s*up|lookup|find\s+out|browse|khoj\w*|dhund\w*|dhoond\w*|सर्च|खोज\w*|ढूंढ\w*|ढूँढ\w*|गूगल)(?![\p{L}\p{M}\p{N}])""", RegexOption.IGNORE_CASE)
    /** [said]: the user's latest words. Blank = not known yet, so it is let through. */
    fun allowed(said: String): Boolean = said.isBlank() || WORD.containsMatchIn(said)

    private val TOK = Regex("""[\p{L}\p{M}\p{N}]+""")
    private val FILLER = Regex("""search|google|look|up|lookup|for|khoj\w*|dhund\w*|dhoond\w*""")

    /**
     * A bare trigger word ("Google", "search") with nothing to look up is not a search: the model used to invent a query from noise.
     * Without a trigger word, a query of two or more words that the user really said still counts as asked ("any YT to MP3 converter").
     */
    fun allowed(said: String, query: String): Boolean {
        if (said.isBlank()) return true
        val heard = TOK.findAll(said.lowercase()).map { it.value }.toList()
        if (WORD.containsMatchIn(said)) return heard.any { it.length >= 2 && !FILLER.matches(it) }
        val real = TOK.findAll(query.lowercase()).map { it.value }.filter { it.length >= 2 && !FILLER.matches(it) }.toList()
        if (real.size < 2) return false
        // The model may translate or tidy words the user said ("bhada" -> "fare", "Kross" -> "Cross"), and the transcript can be spelled
        // differently, so about half of the query words matching what was heard is enough; a made-up query out of noise still has far fewer.
        val hit = real.count { w -> heard.any { s -> s == w || (s.length >= 3 && w.length >= 3 && (s.startsWith(w.take(3)) || w.startsWith(s.take(3)))) } }
        return hit * 2 >= real.size || (hit >= 2 && real.size <= 6)
    }
}
