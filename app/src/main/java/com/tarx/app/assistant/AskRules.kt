package com.tarx.app.assistant

/** "Ask me before ..." rules, in English or Hinglish, about any action. The phone enforces them. Newest matching rule wins. */
object AskRules {
    private val SPLIT = Regex("[^\\p{L}\\p{M}\\p{N}]+")
    private fun words(s: String) = s.lowercase().replace(Regex("['’]"), "").split(SPLIT).filter { it.isNotEmpty() }

    private val ASK = Regex("\\b(?:ask|asking|confirm|confirmation|permission|puch\\w*|pooch\\w*|pucch\\w*)\\b|पूछ|पुछ")
    private val GATE = Regex("\\b(?:before|first|pehle|pahle|phle|phele|without|bina|confirm|confirmation|permission)\\b|पहले|बिना")
    private val NO_ASK = Regex("\\b(?:dont|do not|never|no need to|stop) (?:ask|asking|confirm)|\\bmat (?:pu|poo)\\w*|\\b(?:pu|poo)ch\\w* (?:mat|nahi|nhi)\\b|\\b(?:za|ja|zaa)\\w*rat (?:nahi|nhi|na)\\b|मत पूछ")

    /** Ways of naming the same action. Any other word in a rule (an app, a person) is matched as it is. */
    private val ACTIONS = mapOf(
        "call" to "call calls calling dial dialing phone कॉल",
        "message" to "message messages messaging msg msgs sms text texts whatsapp telegram send sending bhej bhejne bhejna मैसेज भेजने",
        "pay" to "pay pays paying payment payments upi paise paisa money transfer पेमेंट पैसे",
        "delete" to "delete deleting remove removing erase mitane hatane डिलीट",
        "open" to "open opening launch launching kholne kholna खोलने",
        "post" to "post posting share sharing upload uploading",
        "buy" to "buy buying order ordering purchase kharidne",
        "install" to "install installing download downloading",
    ).flatMap { (k, v) -> v.split(' ').map { it to k } }.toMap()

    private val STOP = ("ask asking confirm confirmation permission before first without me my i you it the a an any anyone anything someone when whenever if to do doing does make making " +
        "please always every each all everything take get check with of on in for and or then also new rule that this tarx " +
        "agar bolu bolun main mai tum to toh jab bhi kabhi hamesha ye yeh woh koi kisi kuch ko se ka ki ke ya aur krne karne krna karna kare kre karo kro kar kr " +
        "pehle pahle phle phele bina mat nahi mujh mujhe mujhse mere meri mera ek baar bar zaroor jarur hai ho hone lena le lo har sab sabhi kaam " +
        "dont do not no need stop ab abse aage liye zarurat jarurat zaroorat nhi na seedha sidha direct directly diya diye kiye karein " +
        "पहले बिना मत मुझसे करने से को या और").split(' ').toSet()
    private val RISKY = setOf("call", "message", "pay", "delete")

    private class Ask(val on: Boolean, val acts: Set<String>, val names: Set<String>)

    private fun parse(rule: String): Ask? {
        if (listOf("WHEN ", "ON ", "SAY ", "NEVER ").any { rule.startsWith(it) }) return null
        val w = words(rule)
        val t = w.joinToString(" ")
        val straight = Regex("\\b(?:seedha|sidha|direct|directly)\\b").containsMatchIn(t) && !Regex("\\b(?:dont|never|not|mat|nahi|nhi)\\b").containsMatchIn(t) &&
            w.any { ACTIONS[it] in setOf("call", "message", "pay") }
        val freely = Regex("\\b(?:bina|without)\\b").containsMatchIn(t) && !Regex("\\b(?:dont|never|not|mat|nahi)\\b").containsMatchIn(t)
        val off = NO_ASK.containsMatchIn(t) || freely || straight
        if (!straight && (!ASK.containsMatchIn(t) || (!off && !GATE.containsMatchIn(t)))) return null
        var acts = w.mapNotNull { ACTIONS[it] }.toSet()
        if ("pay" in acts && w.none { it in setOf("message", "msg", "sms", "text", "whatsapp", "telegram") }) acts = acts - "message"
        val names = w.filter { it !in STOP && it !in ACTIONS && !ASK.containsMatchIn(it) }.toSet()
        return Ask(!off, acts, names)
    }

    fun isAskRule(rule: String) = parse(rule)?.on == true

    private fun actionsOf(tool: String, w: List<String>): Set<String> {
        if (tool.startsWith("read_") || tool.endsWith("_rule") || tool == "list_rules") return emptySet()
        val out = mutableSetOf<String>()
        when (tool) {
            "call", "call_back", "redial" -> out += "call"
            "whatsapp_message", "telegram_message", "send_sms", "send_media" -> out += "message"
            "launch_app", "open_url" -> out += "open"
        }
        // Taps, saved actions and other tools are judged by the words they act on
        if (tool.startsWith("tap") || tool.startsWith("double_tap") || tool == "run_skill" || tool == "browser" || tool == "file")
            out += w.mapNotNull { ACTIONS[it] }
        if (w.any { it == "upi" || it == "pay" }) out += "pay"
        if ("tel" in w) out += "call"
        return out
    }

    private val ROUTINE_TOOLS = setOf(
        "read_screen", "look_screen", "scroll", "global_action", "wait_until",
        "press_key", "device_state", "find_apps", "clipboard_history"
    )
    private val JSON_KEY = Regex("\"[a-zA-Z0-9_]+\"\\s*:")

    /** The newest ask-first rule that covers this action, or null. */
    fun matching(rules: List<String>, tool: String, args: String): String? {
        if (rules.isEmpty() || tool in ROUTINE_TOOLS) return null
        val w = words(JSON_KEY.replace(args, " "))
        val acts = actionsOf(tool, w)
        val all = w + words(tool)
        for (rule in rules.asReversed()) {
            val a = parse(rule) ?: continue
            val actionFits = if (a.acts.isNotEmpty()) a.acts.any { it in acts } else a.names.isNotEmpty() || acts.any { it in RISKY }
            val nameFits = a.names.isEmpty() || a.names.any { it in all }
            if (actionFits && nameFits) return rule.takeIf { a.on }
        }
        return null
    }

    private val YES = "yes yeah yep yup ok okay confirm confirmed proceed ahead sure haan han ha kardo karo kro theek thik bilkul हाँ हां करो".split(' ').toSet()
    private val YES_FILL = "go please ji kar kr do dijiye de hai it now call send pay them him her जी कर दो ठीक है".split(' ').toSet()
    /** A bare "yes" / "haan kar do". A new command such as "Papa ko call kar do" is not one. */
    fun isYes(said: String): Boolean {
        val w = words(said)
        return w.size in 1..5 && w.any { it in YES } && w.all { it in YES || it in YES_FILL }
    }

    private const val WAIT_MS = 90_000L
    private var asked = ""
    private var askedSaid = ""
    private var askedAt = 0L
    private var held: (suspend () -> Unit)? = null

    /** Null when the action may run; else the refusal. A yes counts only after this exact action was asked about. */
    @Synchronized fun check(rules: List<String>, tool: String, args: String, said: String, now: Long = System.currentTimeMillis()): String? {
        val rule = matching(rules, tool, args) ?: return null
        val key = "$tool $args"
        if (asked == key && now - askedAt < WAIT_MS && said != askedSaid && isYes(said)) { asked = ""; return null }
        asked = key; askedSaid = said; askedAt = now
        return "NEEDS CONFIRMATION: the user's rule \"$rule\". Nothing was done. Ask the user out loud about exactly this, wait for a clear yes, then call the same tool again."
    }

    /** For the paths without the model: keep the action until the user says yes. */
    @Synchronized fun hold(run: suspend () -> Unit, now: Long = System.currentTimeMillis()) { held = run; askedAt = now }

    /** Runs the held action on a yes. Anything else the user says drops it. */
    suspend fun confirmHeld(said: String): Boolean {
        val run = synchronized(this) { held.also { held = null }?.takeIf { System.currentTimeMillis() - askedAt < WAIT_MS && isYes(said) } } ?: return false
        run()
        return true
    }
}
