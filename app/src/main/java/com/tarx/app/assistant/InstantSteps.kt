package com.tarx.app.assistant

import com.tarx.app.data.InputTemplate
import com.tarx.app.data.Step
import com.tarx.app.data.StepType
import com.tarx.app.executor.describeStep

/**
 * Instant mode, Gemini Live: every step is tried the fastest way once. The first failure hands that step to the model,
 * which then goes back to the fast way for the next one.
 */
object InstantSteps {
    const val AI_HINT = " The fast way failed, so YOU do this step now from the attached screen, another way (tap_node, tap_coordinates, scroll, back, wait_until). " +
        "Try at least 3 different ways unless the user says stop. Never repeat a send, call, payment or delete that may have happened. Then use the fastest way again for the next step."

    private val CONTROL = setOf(StepType.IF, StepType.ELSE, StepType.END_IF, StepType.LOOP, StepType.END_LOOP, StepType.END, StepType.SET_VAR, StepType.IF_PRESENT, StepType.ON_ERROR)

    /** No branches or loops, so it can be continued from any step. */
    fun resumable(steps: List<Step>): Boolean = steps.none { it.type in CONTROL }

    /** What the model is told when a saved skill stops at [failed] (0-based), or null when it cannot be resumed part-way. */
    fun handOver(skill: String, steps: List<Step>, failed: Int, inputs: Map<String, String>, why: String): String? {
        if (failed !in steps.indices || steps.any { it.type in CONTROL }) return null
        val step = steps[failed]
        val value = if (step.type == StepType.SET_TEXT) InputTemplate.apply(step.value, inputs)?.let { " with the text \"$it\"" }.orEmpty() else ""
        val rest = if (failed == steps.lastIndex) "It is the last step." else "Then call run_skill with name \"$skill\", the same inputs and from=${failed + 2} to finish the rest the fast way."
        return "FAILED: skill \"$skill\" stopped at step ${failed + 1} of ${steps.size}: $why. Do ONLY that step yourself: ${describeStep(step)}$value. " +
            "Look at the screen first and do not repeat it if it already happened. $rest"
    }

    private val STOP = Regex("(?i)^\\s*(?:(?:hey |ok |okay )?(?:tarx|tars|tarz)[,.! ]+)?(?:stop|stop it|stop now|stop that|stop the task|cancel|cancel it|cancel that|ruko|ruk jao|ruk ja|bas|bas karo|rehne do|रुको|रुक जाओ|बस|बस करो)[.!।, ]*$")

    /** The whole sentence is a stop word ("stop the music" is not: that is a command). */
    private val HALT = Regex("""(?i)^\s*(?:(?:hey |ok |okay |no |nahi |arey |are )?(?:tarx|tars|tarz)?[,.! ]*)(?:(?:stop|ruko|ruk jao)[,.! ]*){0,3}(?:(?:don'?t|do not) (?:do|tap|click|press|open) (?:that|this|it)(?: step)?|stop (?:doing (?:that|this|it)|this step|that step|tapping|clicking)|(?:ye |yeh |wo |woh |aisa |isko )?mat (?:karo|kar|kijiye)|no stop|stop stop|ruko ruko)[.!।, ]*$""")
    /** Hinglish stops heard in testing: "kaam ko rok do", "arre ruk ja na". "gaana roko" stays a media command. */
    private val HINDI_STOP = Regex("""(?i)^\s*(?:(?:hey|ok|okay|arre|arey|are|suno|tarx)[,.! ]+){0,3}(?:(?:(?:ye |yeh )?(?:kaam|task)(?: ko)? )(?:rok do|roko|rok dijiye|band karo|band kar do)|rok do|ruko|ruk jao|ruk ja|रोक दो|काम रोक दो|काम को रोक दो)(?: na)?(?:[, ]+(?:beta|yaar|bhai))?[.!।, ]*$""")
    /** A short "stop ..." sentence with a few extra words ("stop doing this, whatever you're doing"). Media and timers stay their own commands. */
    private val LOOSE_STOP = Regex("""(?i)^\s*(?:(?:hey|ok|okay|arre|arey|are|no|nahi|tarx)[,.! ]+){0,3}(?:stop|ruko|ruk jao|ruk ja|bas karo|enough)\b[^.?!]{0,45}[.!।]*\s*$""")
    private val LOOSE_NOT = Regex("""(?i)\b(song|music|gaana|gana|video|play|timer|alarm|scroll|recording|record|reading|listening|talking|speaking|bol|sun)\b""")
    private fun looseStop(said: String) = said.trim().split(Regex("\\s+")).size <= 9 && LOOSE_STOP.matches(said) && !LOOSE_NOT.containsMatchIn(said)
    fun isStop(said: String): Boolean = STOP.matches(said) || HALT.matches(said) || HINDI_STOP.matches(said) || looseStop(said)

    /** Tools that must not run twice when the model never saw the first result. */
    val ONCE = setOf("whatsapp_message", "telegram_message", "send_sms", "send_media", "call", "type_text", "tap_node", "tap_element", "tap_coordinates", "double_tap", "press_key")
}
