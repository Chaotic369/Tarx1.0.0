package com.tarx.app.assistant

import android.content.Context

/** The checklist for a long task, kept on disk so it survives reconnects, new sessions and app restarts. */
object TaskPlan {
    private const val FRESH_MS = 2 * 60 * 60 * 1000L
    private fun file(c: Context) = java.io.File(c.filesDir, "task_plan.txt")

    @Synchronized private fun read(c: Context): List<String> = runCatching {
        file(c).takeIf { System.currentTimeMillis() - it.lastModified() < FRESH_MS }?.readLines()?.filter { it.length > 1 }
    }.getOrNull().orEmpty()

    @Synchronized fun clear(c: Context) { runCatching { file(c).delete() } }

    @Synchronized fun apply(c: Context, action: String, value: String): String {
        val steps = read(c).toMutableList()
        when (action.trim().lowercase()) {
            "set" -> {
                steps.clear()
                val parts = value.split('\n', ';').map { it.trim() }.filter { it.isNotEmpty() }
                if (parts.size > TaskGuard.MAX_STEPS) return "FAILED: ${parts.size} steps is too many for one plan. Set the first ${TaskGuard.MAX_STEPS}, and set the rest after those are done."
                parts.forEach { steps += " " + com.tarx.app.data.Redact.text(it) }
                if (steps.isEmpty()) return "FAILED: give the steps in value, separated by semicolons."
            }
            "done" -> {
                val n = value.trim().toIntOrNull()
                if (n == null || n !in 1..steps.size) return "FAILED: value must be a step number from 1 to ${steps.size}."
                steps[n - 1] = "x" + steps[n - 1].drop(1)
            }
            "clear" -> { clear(c); return "Plan cleared." }
            else -> return "FAILED: action must be set, done or clear."
        }
        return runCatching { file(c).writeText(steps.joinToString("\n")); note(c).ifEmpty { "All ${steps.size} steps are done." } }
            .getOrElse { "FAILED: could not save the plan." }
    }

    /** How many steps are still unfinished. */
    fun open(c: Context): Int = read(c).count { !it.startsWith("x") }

    /** Empty when there is nothing left to do. */
    fun note(c: Context): String = TaskGuard.summary(read(c))
}
