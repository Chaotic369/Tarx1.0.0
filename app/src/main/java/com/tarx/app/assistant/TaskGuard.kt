package com.tarx.app.assistant

/**
 * Stops a long task from ending half done. The model keeps a checklist (task_plan); if it ends its turn while steps are
 * still open, the app sends it back to work. Pure Kotlin, no Android types, so it is testable on the JVM.
 */
object TaskGuard {
    /** Pushes allowed in a row with no step ticked off, and in total for one request. */
    private const val STALL_LIMIT = 2
    private const val TOTAL_LIMIT = 200
    /** Longest checklist, and how many of its open steps are spelled out at a time. */
    const val MAX_STEPS = 150
    private const val GATE_WORDS = 12
    private const val GATE_JOINTS = 2
    private const val SHOWN = 8

    private var armed = false
    private var closed = false
    private var lastOpen = Int.MAX_VALUE
    private var stalls = 0
    private var total = 0
    private var hinted = false
    private var gated = false
    /** True or false: how the last action of this request ended. Null: nothing has been done yet. */
    private var lastOk: Boolean? = null

    /**
     * The checklist as the model sees it after every step. [steps] start with "x" when done, else a space.
     * Only the next few open steps are spelled out, so a very long task does not flood the conversation; all stay saved.
     */
    fun summary(steps: List<String>): String {
        val open = steps.indices.filter { !steps[it].startsWith("x") }
        if (open.isEmpty()) return ""
        val more = open.size - SHOWN
        return "TASK PLAN (${steps.size - open.size} of ${steps.size} done, next is step ${open[0] + 1}): " +
            open.take(SHOWN).joinToString("; ") { "${it + 1}. ${steps[it].drop(1)}" } +
            (if (more > 0) " (+$more more open steps, shown as you go; they are saved)" else "")
    }

    /** The model set or ticked a plan in this request. A plan left over from an earlier request never restarts by itself. */
    @Synchronized fun onPlan(action: String) { armed = action.trim().lowercase() != "clear" }

    @Synchronized fun turnClosed() { closed = true }

    /** Words from the user. They start a new request only after the model's turn ended (late transcript pieces do not). */
    @Synchronized fun userSpoke() {
        if (!closed) return
        closed = false; armed = false; lastOpen = Int.MAX_VALUE; stalls = 0; total = 0; hinted = false; gated = false; lastOk = null
    }

    private val WAITING = Regex(
        "(?i)\\?\\s*$|\\b(?:which one|should i|do you want|can you|could you|tell me|please (?:tap|enter|type|do|confirm|unlock|complete)|" +
            "batao|bataiye|bataye|kaun ?sa|kaun ?si|verification code|captcha|otp)\\b"
    )

    /** True when [reply] is waiting on the user, so pushing would talk over them. */
    fun waitingOnUser(reply: String): Boolean = WAITING.containsMatchIn(reply.trim())

    /** Call when a turn ends with [open] unfinished steps. True = send the model back to work. */
    @Synchronized fun shouldContinue(open: Int, reply: String): Boolean {
        if (!armed || open <= 0 || waitingOnUser(reply)) return false
        if (open < lastOpen) stalls = 0
        lastOpen = open
        if (stalls >= STALL_LIMIT || total >= TOTAL_LIMIT) return false
        stalls++; total++
        return true
    }

    private val JOINTS = Regex("(?i)\\b(?:and then|after that|then|and|also|next|finally|phir|fir|uske baad|aur)\\b|[,;]|फिर|और|उसके बाद")

    /** Tools that may run before the checklist exists: they only look, or set the task up. */
    private val BEFORE_PLAN = setOf("task_plan", "task_start", "read_screen", "look_screen", "end_session", "remember_rule", "switch_mode", "find_tool")

    /**
     * A long request with several parts may not start without a checklist. Returns the refusal for this batch of calls,
     * or null. It refuses once per request, so a model that will not make a plan is not blocked for ever.
     */
    @Synchronized fun planGate(request: String): String? {
        if (gated || armed) return null
        if (request.trim().split(Regex("\\s+")).size < GATE_WORDS || JOINTS.findAll(request).count() < GATE_JOINTS) return null
        gated = true
        return "BLOCKED: this request has several parts and no checklist, so nothing was done. First call task_plan action=set " +
            "(through use_tool if it is not in your tool list) with every part of user_request, in order, as step => text that proves it (=> - when no screen text can). " +
            "Then carry out step 1."
    }

    /** "open this and do that": more than one thing was asked. */
    fun multiPart(request: String) = JOINTS.containsMatchIn(request)

    fun allowedBeforePlan(tool: String) = tool in BEFORE_PLAN

    /** Every tool result, except checklist calls and plain looking, goes here. */
    @Synchronized fun onResult(tool: String, ok: Boolean) { if (tool !in BEFORE_PLAN) lastOk = ok }

    /** A step with no screen proof is only ticked after something was done and it worked. Null = go ahead. */
    @Synchronized fun tickRefusal(step: Int): String? = when (lastOk) {
        true -> null
        false -> "FAILED: step $step was not ticked. The last action failed or was not confirmed. Make it work, or leave the step open and tell the user."
        null -> "FAILED: step $step was not ticked. Nothing has been done for it in this request."
    }

    /** A long spoken command with several parts and no checklist yet: ask once for one, so nothing gets dropped. */
    @Synchronized fun planHint(request: String, hasPlan: Boolean): String? {
        if (hinted || hasPlan || armed) return null
        if (request.trim().split(Regex("\\s+")).size < 10 || JOINTS.findAll(request).count() < 2) return null
        hinted = true
        return "This request has several parts. Before the next step call task_plan action=set with every part of user_request, in order. Tick each with done after the screen proves it."
    }
}
