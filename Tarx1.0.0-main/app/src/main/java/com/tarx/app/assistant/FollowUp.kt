package com.tarx.app.assistant

/** Whether a sentence belongs to the task already being recorded. Pure Kotlin. */
object FollowUp {
    private const val ANSWER_MS = 45_000L
    private val NEXT = Regex("(?i)^\\s*(?:and then|then|after that|next|now|also|phir|fir|uske baad|ab|aur|yes|yeah|ok|okay|haan|ha)(?![\\p{L}\\p{N}])")

    private val CORRECTION = Regex("(?i)^\\s*(?:no[, ]+)?(?:(?:that(?:'s| is| was)? )?wrong\\b|not (?:that|this)\\b|that(?:'s| is) not\\b|undo that\\b|remove that step\\b|galat\\b|गलत)")

    /** "No, wrong" / "not that one": the steps just taken were a mistake and must not be saved. */
    fun corrects(text: String): Boolean = CORRECTION.containsMatchIn(text)

    private val SAVE = Regex("(?i)(?:\\bsave\\b|सेव).*(?:\\b(?:naam|name|action|skill|task|kaam|as)\\b|नाम|काम)|(?:\\b(?:naam|name|task|kaam|action|skill)\\b|नाम|काम).*(?:\\bsave\\b|सेव)|\\b(?:isko|ise|this|it)\\s+(?:ko\\s+)?save\\b|\\bsave\\s+(?:this|it)\\b|yaad\\s+rakh")

    /** "Save this as ..." is about the task just done, not a new task. */
    fun asksToSave(text: String): Boolean = SAVE.containsMatchIn(text)

    private val TEACH_STOP = Regex("(?i)(?:stop|cancel|end) teaching|teaching (?:stop|cancel|band|khatam)|(?:sikhana|seekhna) (?:band|khatam)|सिखाना बंद")
    private val TEACH_START = Regex("(?i)\\bteach(?:ing)? you\\b|\\bwant you to learn\\b|\\blearn this\\b|\\b(?:sikha|seekha)(?:ta|ti|unga|ungi| raha| rahi| deta)|\\bsikhane\\s+(?:wala|wali|vala|vale|ja)|\\b(?:ye|yeh|isko|ise)\\s+(?:seekho|sikho|seekh lo|sikh lo)\\b|सिखा(?:ता|ती|ऊंगा| रहा| रही)|(?:ये|यह|इसे|इसको)\\s+सीख")

    fun startsTeaching(text: String): Boolean = TEACH_START.containsMatchIn(text) && !TEACH_STOP.containsMatchIn(text)
    fun stopsTeaching(text: String): Boolean = TEACH_STOP.containsMatchIn(text)

    /** [sinceAskMs] = time since Tarx last asked a question. */
    fun continues(text: String, sinceAskMs: Long): Boolean = sinceAskMs in 0..ANSWER_MS || NEXT.containsMatchIn(text)
}
