package com.tarx.app.assistant

import com.tarx.app.executor.Outcome

/**
 * Compares what Tarx SAID with what its tools RETURNED in the same request.
 * A time, a size or a count in the reply that no tool result (and nothing the user said) contains is "unbacked":
 * the model made it up (it said a zip was 2.0 MB before the zip step had run, and spoke 5/6/7 PM for to-dos the phone had put at 12/1/2 PM).
 * Pure Kotlin, no Android types, so it is unit tested on the JVM.
 */
object ReplyGuard {
    private val TIME = Regex("""\b(\d{1,2})(?:[: ]?(\d{2}))?\s*(a\.?m\.?|p\.?m\.?)(?![a-z])""", RegexOption.IGNORE_CASE)
    private val SIZE = Regex("""(\d+(?:\.\d+)?)\s*(kb|mb|gb)\b""", RegexOption.IGNORE_CASE)
    private val COUNT = Regex("""\b(\d{1,6})\s+(?:existing\s+|new\s+|changed\s+)?(?:files?|items?|folders?)\b""", RegexOption.IGNORE_CASE)

    private val CJK = Regex("[\\u3040-\\u30FF\\u3400-\\u4DBF\\u4E00-\\u9FFF\\uAC00-\\uD7AF]+")
    private val META = Regex("(?i)\\b(?:i need to acknowledge|the user(?:'s| wants| said| is)|the prompt (?:also )?(?:mentions|says)|i must keep it in mind|i will reply stating|`?window_manage`?|returned failed)\\b")

    /**
     * Cleans the words Tarx shows in the chat: drops stray Chinese/Japanese/Korean characters the model sometimes slips into
     * Hindi or English, and drops a fragment that is the model thinking out loud about the user or its prompt instead of talking to them.
     */
    private val INTERNAL = Regex("""\b(tarx_settings(\s+\w+=("[^"]*"|\S+))*|global_action|open_url|launch_app|tap_element|tap_node|window_manage|run_steps|read_screen)\b(\s*\([^)]*\))?( for \w+)?( failed[;,.]?)?""", RegexOption.IGNORE_CASE)

    fun cleanSpoken(t: String): String {
        val noCjk = CJK.replace(t, "")
        return if (META.containsMatchIn(noCjk)) "" else INTERNAL.replace(noCjk, "")
    }

    private val evidence = StringBuilder()
    private var corrections = 0

    /** A tool result of this request. */
    @Volatile private var lastBad = false
    private val CLAIM = Regex("(?i)\\b(?:has|have|had|i've|i have) (?:been )?(?:now )?(?:successfully )?(?:sent|played|opened|set|removed|liked|delivered|scrolled|moved|returned|turned|started|typed|entered|navigated|cleared|lowered|closed|attached|exported|re[ -]?exported|uploaded|pasted)\\b|\\bis (?:now )?(?:sent|playing|open|done|delivered)\\b|\\b(?:kar|kara|kiya|ki)\\s*(?:diya|dia|di|liya)\\b|\\bbhej(?:a|\\s*diya)\\b|\\bho\\s*(?:gaya|gayi|chuka|cuka|ga)\\b|\\b(?:sampann|saphal|pura|puri)\\b|कर दिया|कर दी|भेज दिया|हो गया|हो चुका|पूरा|सफल")
    private val HEDGE = Regex("(?i)\\b(?:could not|couldn'?t|can'?t|cannot|unable|failed|did not|didn'?t|not sure|unconfirmed|not confirmed|let me|trying|try again)\\b|\\b(?:nahi[nm]?|nhi)\\s+(?:ho|hua|hui|kar|bhej|mil|dikh|khul|kiya|bheja)|\\basaphal\\b|असफल|नहीं\\s+(?:हो|हुआ|कर|भेज|मिल)")
    /** A FAILED/UNCONFIRMED result happened and no read_screen has proved anything since. */
    @Volatile private var unverifiedBad = false
    @Synchronized fun sawScreen() { unverifiedBad = false; lookedSince = true; lookCount++ }

    /** read_screen / look_screen calls since the user last spoke, and how many times we pushed the model to look. */
    @Volatile private var lookCount = 0
    @Volatile private var lookNudges = 0
    private val LOOK_ASK = Regex("(?i)\\b(?:read|check|look(?:\\s+at)?|see|verify|dekh\\w*|rida|ceka|cek|jamca)\\s+(?:\\w+\\s+)?(?:the\\s+|my\\s+)?(?:screen|skrina|sakrina|skrin)\\b|\\b(?:screen|skrina|sakrina)\\s+(?:read|check|rida|ceka|dekh\\w*)|what(?:'s|\\s+is)\\s+(?:on|open|showing)|\\bkya\\s+(?:hai|dikha\\w*|khula\\w*)\\b.*\\b(?:screen|skrina|pe|para|upara|nice)\\b|\\babhi\\s+kya\\s+(?:hai|dikha\\w*)|\\bcheck\\s+(?:it|karo|kar|after)\\b|\\bdekh\\w*\\s+kya\\b|स्क्रीन\\s*(?:पढ़|देख|चेक)|(?:पढ़|देख|चेक)\\w*\\s*स्क्रीन")

    /** Teaching: the user gave something to keep ("yaad rakho", "from now on", "jab bhi X to Y") and nothing was saved yet in this request. */
    @Volatile private var kept = 0
    @Volatile private var teachNudges = 0
    @Synchronized fun persisted() { kept++ }
    private val TEACH = Regex("(?i)\\b(?:remember|from now on|whenever|when i say|always|never|keep in mind|yaa?d\\s*rakh\\w*|yada\\s*rakh\\w*|seva\\s*kar\\w*|save\\s*kar\\w*|jab\\s*bhi|jaba\\s*bhi|aage\\s*se|age\\s*se|hamesha|hamesa|aba\\s*se)\\b|याद\\s*रख|जब\\s*भी|आगे\\s*से|हमेशा")
    private val TEACH_ANNOUNCE = Regex("(?i)(?:going|want|about|will|ready)\\s+to\\s+teach|teach\\s+you\\s+(?:things|something|a few)|sikhane\\s+vale|kucha\\s+(?:aura\\s+)?ciza|\\?\\s*$")
    fun teachMissing(userText: String): Boolean {
        val t = userText.trim()
        return t.length >= 18 && kept == 0 && TEACH.containsMatchIn(t) && !TEACH_ANNOUNCE.containsMatchIn(t)
    }
    @Synchronized fun mayNudgeTeach(): Boolean = if (teachNudges >= 1) false else { teachNudges++; true }

    /** A refusal said out loud before any tool was tried in this request. */
    @Volatile private var refuseNudges = 0
    private val REFUSAL = Regex("""(?i)\b(?:cannot|can'?t|unable to|not able to|no permission|don'?t have (?:the )?permission|do not have (?:the )?permission|permission (?:nahi|nhi)|system restrictions?|security (?:restrictions?|boundar\w+|reasons?)|nahi kar (?:sakta|paunga|pa raha|sakte)|nahim kara (?:sakata|pa raha))\b""")
    fun refusedUntried(reply: String): Boolean = (actionCount() == 0 || blind) && REFUSAL.containsMatchIn(reply)

    /** A screenshot failed and nothing has been tried on the accessibility list since. */
    @Volatile private var blind = false
    fun screenshotOnlyTried(): Boolean = blind
    private val TREE_TOOLS = setOf("tap_node", "tap_element", "type_text", "scroll", "drag_node")
    @Synchronized fun tried(tool: String) { if (tool in TREE_TOOLS) blind = false }
    @Synchronized fun mayNudgeRefusal(): Boolean = if (refuseNudges >= 2) false else { refuseNudges++; true }

    /** Model told the user to tap/click/swipe manually instead of executing it itself. */
    @Volatile private var handoffNudges = 0
    private val HANDOFF = Regex("""(?i)\b(?:please|kindly|you(?:'ll)?\s+(?:need\s+to|can|should)|go\s+ahead\s+and|just)\s+(?:tap|click|press|swipe|scroll|open|select)\b|\b(?:tap|click|press)\s+(?:it|that|this|on\s+\w+)\s+(?:yourself|manually)\b|\b(?:aap|khud)\b[^.?!]{0,35}\b(?:tap|click|press|khol|swipe)\s*(?:kar|karo|kijiye|dijiye)""")
    private val HANDOFF_OK = Regex("""(?i)\b(?:captcha|not a robot|human|otp|password|pin|passcode|biometric|fingerprint)\b""")
    fun handedToUser(reply: String): Boolean =
        reply.isNotBlank() && !reply.trimEnd().endsWith("?") && HANDOFF.containsMatchIn(reply) && !HANDOFF_OK.containsMatchIn(reply)
    @Synchronized fun mayNudgeHandoff(): Boolean = if (handoffNudges >= 1) false else { handoffNudges++; true }

    /** True when the user asked Tarx to look/check, and no fresh read_screen/look_screen has happened since that request (or since its last action). */
    fun lookMissing(userText: String): Boolean =
        userText.isNotBlank() && LOOK_ASK.containsMatchIn(userText) && (lookCount == 0 || (actions > 0 && !lookedSince))

    /** Up to two pushes per request, so a stuck screen can never cause a loop. */
    @Synchronized fun mayNudgeLook(): Boolean = if (lookNudges >= 2) false else { lookNudges++; true }

    /** Completion audit: how many real actions this request made, and whether the screen was read after the last one. */
    @Volatile private var actions = 0
    @Volatile private var lookedSince = true
    @Synchronized fun acted() { actions++; lookedSince = false }

    /** A longer task (3+ actions) was announced as finished, but nothing has looked at the screen since its last action. */
    fun unauditedDone(reply: String): Boolean = actions >= 3 && !lookedSince && (CLAIM.containsMatchIn(reply) || CLAIM2.containsMatchIn(reply)) && !HEDGE.containsMatchIn(reply)

    fun actionCount(): Int = actions
    /** No failed or unproven step in this request. */
    fun cleanRun(): Boolean = !lastBad && !unverifiedBad

    /** "I am attaching it now" said when no tool has run for this request: words instead of the action. */
    private val PROMISE = Regex("""(?i)\bI(?:\s+am|'m|\s+will|'ll)\s+(?:now\s+)?(?:attach|search|locat|open|scroll|tap|export|re[ -]?export|upload|past|check|examin|continu|verify|switch)\w*""")
    fun emptyPromise(reply: String): Boolean = evidence.isEmpty() && !reply.trimEnd().endsWith("?") && !HEDGE.containsMatchIn(reply) && PROMISE.containsMatchIn(reply)

    /** True when the last tool result of this request failed or could not be confirmed, yet the reply says it was done. */
    /** More ways the model says "it worked" (English and Hinglish) that [CLAIM] misses: "successfully", "secured", "aa gaya", "maine scroll kiya". */
    private val CLAIM2 = Regex("""(?i)\b(?:successfully|secured|captured|extracted|bypassed|accomplished|completed|all set|sorted)\b|\b(?:aa|a)\s*gay[ai]\b|\bmil\s*gay[ai]\b|\bkhul\s*gay[ai]\b|\bshuru\s*(?:ho|kar)\w*|\bchal\s*(?:rah|gay)\w*|\bsafalta\b|\bkar\s*(?:diya|di)\b|\b(?:maine|mainne|humne|maine)\b.*\bkiya\b|\bhazir\b|\bdekhiye\b|\blijiye\b""")

    fun falseSuccess(reply: String): Boolean = (lastBad || unverifiedBad) && (CLAIM.containsMatchIn(reply) || CLAIM2.containsMatchIn(reply)) && !HEDGE.containsMatchIn(reply)

    @Volatile private var ranAt = 0L
    /** The app did something that leaves no tool result, such as starting a song. */
    fun touched() { ranAt = System.currentTimeMillis() }
    /** A "done" reply with nothing run for this request, or in the last minute. */
    fun claimWithoutTool(reply: String): Boolean = evidence.isEmpty() && System.currentTimeMillis() - ranAt > 60_000L && ClaimCheck.claims(reply)

    @Synchronized fun record(text: String) {
        if (text.isBlank()) return
        touched()
        if ("SCREENSHOT UNAVAILABLE" in text) blind = true
        lastBad = Outcome.bad(text) || text.trimStart().startsWith("Skipped")
        if (lastBad) unverifiedBad = true
        evidence.append(text).append('\n')
        if (evidence.length > 24_000) evidence.delete(0, evidence.length - 16_000)
    }

    /** The user spoke again: a new request starts with no evidence. */
    @Synchronized fun reset() { evidence.setLength(0); corrections = 0; kept = 0; teachNudges = 0; refuseNudges = 0; handoffNudges = 0; blind = false; lookCount = 0; lookNudges = 0; lastBad = false; unverifiedBad = false; actions = 0; lookedSince = true; RetryBudget.reset(); Decide.newRequest() }

    @Synchronized fun evidence(): String = evidence.toString()

    /** True once per request: a single correction is allowed, never a loop. */
    @Synchronized fun mayCorrect(): Boolean = if (corrections >= 1) false else { corrections++; true }

    private fun timeKey(m: MatchResult): String {
        val h = m.groupValues[1].toInt()
        val mm = m.groupValues[2].ifEmpty { "00" }
        val ap = if (m.groupValues[3].lowercase().startsWith("p")) "pm" else "am"
        return "$h:$mm$ap"
    }

    private fun kb(m: MatchResult): Double {
        val v = m.groupValues[1].toDouble()
        return when (m.groupValues[2].lowercase()) { "gb" -> v * 1024 * 1024; "mb" -> v * 1024; else -> v }
    }

    /** A step the user can ask for, the words that ask for it, and the words a tool result has once it ran. */
    private val STEPS = listOf(
        Triple("delete", Regex("""\b(delete|remove|trash)\b""", RegexOption.IGNORE_CASE), Regex("""\b(deleted|removed|trash)\b""", RegexOption.IGNORE_CASE)),
        Triple("undo", Regex("""\bundo\b""", RegexOption.IGNORE_CASE), Regex("""\bundid\b|\brestored\b""", RegexOption.IGNORE_CASE)),
        Triple("zip", Regex("""\bzip\b""", RegexOption.IGNORE_CASE), Regex("""zip""", RegexOption.IGNORE_CASE)),
        Triple("copy", Regex("""\bcopy\b""", RegexOption.IGNORE_CASE), Regex("""\bcopied\b""", RegexOption.IGNORE_CASE)),
        Triple("move", Regex("""\bmove\b""", RegexOption.IGNORE_CASE), Regex("""\bmoved\b""", RegexOption.IGNORE_CASE)),
        Triple("pause", Regex("""\bpause\b""", RegexOption.IGNORE_CASE), Regex("""\bpaused\b""", RegexOption.IGNORE_CASE)),
        Triple("commit", Regex("""\bcommit\b""", RegexOption.IGNORE_CASE), Regex("""\bcommitted\b""", RegexOption.IGNORE_CASE)),
        Triple("push", Regex("""\bpush\b""", RegexOption.IGNORE_CASE), Regex("""\bpushed\b""", RegexOption.IGNORE_CASE)),
        Triple("import", Regex("""\bimport\b""", RegexOption.IGNORE_CASE), Regex("""\bimported\b""", RegexOption.IGNORE_CASE)),
    )

    /** Steps the user asked for that no tool result of this request shows ran: the model stopped early or wrote "done" for them. */
    fun missingSteps(request: String, evidence: String): List<String> {
        if (evidence.isBlank() || request.isBlank()) return emptyList()
        return STEPS.filter { it.second.containsMatchIn(request) && !it.third.containsMatchIn(evidence) }.map { it.first }
    }

    /** What in [reply] is not backed by [evidence] or [request]. Empty when there is no evidence at all (plain conversation). */
    fun unbacked(reply: String, request: String, evidence: String): List<String> {
        if (evidence.isBlank() || reply.isBlank()) return emptyList()
        val pool = evidence + "\n" + request
        val times = TIME.findAll(pool).map { timeKey(it) }.toSet()
        val sizes = SIZE.findAll(pool).map { kb(it) }.toList()
        val nums = Regex("""\d+""").findAll(pool).map { it.value.trimStart('0').ifEmpty { "0" } }.toSet()
        val bad = LinkedHashSet<String>()
        TIME.findAll(reply).forEach { m -> if (timeKey(m) !in times) bad += m.value.trim() }
        SIZE.findAll(reply).forEach { m ->
            val v = kb(m)
            if (sizes.none { Math.abs(it - v) <= 0.06 * Math.max(it, v) }) bad += m.value.trim()
        }
        COUNT.findAll(reply).forEach { m -> if (m.groupValues[1].trimStart('0').ifEmpty { "0" } !in nums) bad += m.value.trim() }
        return bad.toList()
    }
}
