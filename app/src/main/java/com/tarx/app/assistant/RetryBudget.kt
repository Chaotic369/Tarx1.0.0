package com.tarx.app.assistant

/**
 * Self-correction limit: a tool may fail and be retried (the screen is re-read in between), but three failures of the
 * same tool end the attempt. Only that tool's own success clears its count, so a read_screen between tries does not.
 * The model must then tell the user what blocks it instead of looping or pretending it worked.
 * Pure Kotlin, testable on the JVM.
 */
object RetryBudget {
    const val LIMIT = 3
    private val fails = HashMap<String, Int>()

    private var replans = 0
    /** Different routes tried before a long task gives up. */
    const val ROUTES = 6

    @Synchronized fun note(name: String, ok: Boolean): Int {
        if (ok) { fails.remove(name); return 0 }
        val n = (fails[name] ?: 0) + 1
        fails[name] = n
        return n
    }

    @Synchronized fun reset() { fails.clear(); replans = 0 }

    /**
     * Text to add to a failed result once the budget is used up, else null. With a plan open ([canReplan]) the first time
     * asks for one new plan from a fresh screen and gives the tool a new budget; after that it is a stop.
     */
    @Synchronized fun stopHint(name: String, ok: Boolean, canReplan: Boolean = false): String? {
        val n = note(name, ok)
        if (!ok && n >= LIMIT && canReplan && replans < ROUTES) {
            replans++
            fails.remove(name)
            return " REPLAN: $name has failed $n times. Call look_screen now, then task_plan action=set with only the steps still left, using a different route from what is on the screen. Never repeat a send, call, payment, post or sign-up that may have happened."
        }
        return if (!ok && n >= LIMIT) " STOP: $name has failed $n times. Do not try it again. Tell the user in one short sentence what is blocking it and ask what to do. Do not say it worked." else null
    }
}
