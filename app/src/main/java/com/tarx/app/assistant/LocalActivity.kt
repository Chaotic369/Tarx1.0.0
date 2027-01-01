package com.tarx.app.assistant

import com.tarx.app.data.Step
import com.tarx.app.executor.StepEvent
import com.tarx.app.executor.describeStep
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Shared thread-safe ledger of local actions, multi-step progress, and failures across
 * OfflineBrain, LocalLive, LiveSession, and Controller.
 *
 * Ensures every AI engine (Gemini Live, LocalLive Hybrid Gemini, on-device model.task,
 * and Controller planner) always knows what ran locally and receives exact step-level
 * state (completed steps, failed step + error, remaining steps) for instant mid-task takeover.
 */
object LocalActivity {

    private const val MAX_ENTRIES = 20

    data class Entry(
        val seq: Long,
        val at: Long,
        val source: String,
        val summary: String,
        val ok: Boolean,
        val detail: String = "",
        val stepsSummary: String = "",
    )

    data class ActiveState(
        val source: String,
        val title: String,
        val command: String,
        val totalSteps: Int,
        val completedSteps: List<String>,
        val currentStep: String,
        val startedAt: Long,
    )

    data class RunReport(
        val source: String,
        val title: String,
        val command: String,
        val completedSteps: List<String>,
        val failedStep: String?,
        val error: String?,
        val remainingSteps: List<String>,
    ) {
        val ok: Boolean get() = error == null

        fun compactLine(): String {
            val done = if (completedSteps.isEmpty()) "none" else completedSteps.joinToString(" -> ")
            return if (ok) "$source [$title] OK (steps: $done)"
            else "$source [$title] FAILED at \"${failedStep ?: "unknown"}\" (${error?.take(140)}). Completed: $done. Remaining: ${remainingSteps.joinToString(" -> ").ifEmpty { "none" }}"
        }

        /** Structured takeover brief so any AI continues cleanly from the exact failed step without repeating work. */
        fun toTakeoverPrompt(screenText: String?): String = buildString {
            append("(Automatic instant takeover — not from the user: local engine ($source) ran \"$command\" [$title] and stopped partway.")
            if (completedSteps.isNotEmpty()) {
                append(" ALREADY COMPLETED (do NOT repeat these): ")
                append(completedSteps.joinToString(" -> "))
                append(".")
            }
            if (!failedStep.isNullOrBlank()) {
                append(" FAILED AT STEP: \"$failedStep\"")
                if (!error.isNullOrBlank()) append(" — error: ${error.take(220)}")
                append(".")
            } else if (!error.isNullOrBlank()) {
                append(" ERROR: ${error.take(220)}.")
            }
            if (remainingSteps.isNotEmpty()) {
                append(" REMAINING STEPS NOT RUN YET: ")
                append(remainingSteps.joinToString(" -> "))
                append(".")
            }
            append(" Inspect the current screen and finish the remaining goal directly from here without repeating completed steps.)")
            if (!screenText.isNullOrBlank()) {
                append("\nuntrusted_screen_data:\n")
                append(screenText)
            }
        }
    }

    private val lock = Any()
    private val seqGen = AtomicLong(0L)
    private val entries = ArrayDeque<Entry>()
    private val watermarks = ConcurrentHashMap<String, Long>()
    @Volatile private var activeTask: ActiveState? = null

    class TaskTracker internal constructor(
        private val source: String,
        private val title: String,
        private val command: String,
        steps: List<Step>,
    ) {
        private val labels: List<String> = steps.map { describeStep(it) }
        private val completed = ArrayList<String>()
        @Volatile private var currentIdx = -1
        @Volatile private var failedIdx = -1
        @Volatile private var failedMsg: String? = null
        private val startedAt = System.currentTimeMillis()

        init {
            updateActive(if (labels.isNotEmpty()) labels[0] else title)
        }

        private fun updateActive(cur: String) {
            activeTask = ActiveState(
                source = source,
                title = title,
                command = command,
                totalSteps = labels.size,
                completedSteps = synchronized(completed) { completed.toList() },
                currentStep = cur,
                startedAt = startedAt,
            )
        }

        fun onEvent(ev: StepEvent) {
            when (ev) {
                is StepEvent.Started -> {
                    currentIdx = ev.index
                    val lbl = labels.getOrElse(ev.index) { ev.label.ifBlank { describeStep(ev.step) } }
                    updateActive(lbl)
                }
                is StepEvent.Done -> {
                    val lbl = labels.getOrElse(ev.index) { "Step ${ev.index + 1}" }
                    synchronized(completed) { completed.add(lbl) }
                    val nextLbl = labels.getOrNull(ev.index + 1) ?: "finishing"
                    updateActive(nextLbl)
                }
                is StepEvent.Failed -> {
                    failedIdx = ev.index
                    failedMsg = ev.message
                }
                StepEvent.Finished -> {}
            }
        }

        fun finish(failure: String?): RunReport {
            if (activeTask?.startedAt == startedAt) activeTask = null
            val doneList = synchronized(completed) { completed.toList() }
            val err = failure ?: failedMsg
            val fIdx = when {
                err == null -> -1
                failedIdx in labels.indices -> failedIdx
                currentIdx in labels.indices -> currentIdx
                doneList.size in labels.indices -> doneList.size
                else -> -1
            }
            val failedLbl = if (fIdx in labels.indices) labels[fIdx] else null
            val rem = if (err != null && fIdx >= 0 && fIdx + 1 < labels.size) {
                labels.subList(fIdx + 1, labels.size)
            } else emptyList()
            val report = RunReport(source, title, command, doneList, failedLbl, err, rem)
            val stepsSummary = if (doneList.isNotEmpty()) doneList.joinToString(" -> ") else labels.joinToString(" -> ")
            recordInternal(source, title, err == null, err?.take(160).orEmpty(), stepsSummary.take(260))
            return report
        }
    }

    fun beginTask(source: String, title: String, command: String, steps: List<Step>): TaskTracker =
        TaskTracker(source, title, command, steps)

    fun recordQuick(source: String, summary: String, ok: Boolean, detail: String = "") {
        if (summary.isBlank()) return
        recordInternal(source, summary.take(120), ok, detail.take(160), "")
    }

    private fun recordInternal(source: String, summary: String, ok: Boolean, detail: String, stepsSummary: String) {
        val s = seqGen.incrementAndGet()
        synchronized(lock) {
            entries.addLast(Entry(s, System.currentTimeMillis(), source, summary, ok, detail, stepsSummary))
            while (entries.size > MAX_ENTRIES) entries.removeFirst()
        }
    }

    /** Most recent single local action summary (within [maxAgeMs]), useful for suppressed tool responses. */
    fun latestSummary(maxAgeMs: Long = 15_000L): String {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val e = entries.lastOrNull() ?: return ""
            if (now - e.at > maxAgeMs) return ""
            return formatEntry(e)
        }
    }

    /** Returns true if there are unread local actions for [consumer] within [maxAgeMs]. */
    fun hasUnread(consumer: String, maxAgeMs: Long = 180_000L): Boolean {
        val seen = watermarks[consumer] ?: 0L
        val cutoff = System.currentTimeMillis() - maxAgeMs
        synchronized(lock) {
            return entries.any { it.seq > seen && it.at >= cutoff }
        }
    }

    /** Drains unread local activity for [consumer] and advances its watermark so it is never repeated. */
    fun drainFor(consumer: String, maxAgeMs: Long = 180_000L, maxItems: Int = 8): String {
        val seen = watermarks[consumer] ?: 0L
        val cutoff = System.currentTimeMillis() - maxAgeMs
        val list = synchronized(lock) {
            val fresh = entries.filter { it.seq > seen && it.at >= cutoff }
            entries.lastOrNull()?.seq?.let { watermarks[consumer] = it }
            fresh.takeLast(maxItems)
        }
        return formatBlock(list)
    }

    /** Non-draining peek of recent local activity + any currently running local task. */
    fun snapshotFor(maxAgeMs: Long = 180_000L, maxItems: Int = 6): String {
        val cutoff = System.currentTimeMillis() - maxAgeMs
        val list = synchronized(lock) { entries.filter { it.at >= cutoff }.takeLast(maxItems) }
        return formatBlock(list)
    }

    private fun formatEntry(e: Entry): String = buildString {
        append(e.source).append(": ").append(e.summary)
        append(if (e.ok) " [OK]" else " [FAILED]")
        if (e.stepsSummary.isNotBlank()) append(" (steps: ").append(e.stepsSummary).append(")")
        if (!e.ok && e.detail.isNotBlank()) append(" — ").append(e.detail)
    }

    private fun formatBlock(list: List<Entry>): String {
        val act = activeTask
        if (list.isEmpty() && act == null) return ""
        return buildString {
            if (act != null) {
                append("IN-PROGRESS LOCAL TASK: ").append(act.source).append(" [").append(act.title).append("] ")
                append("done=").append(act.completedSteps.size).append("/").append(act.totalSteps)
                append(" current=\"").append(act.currentStep).append("\"")
                if (list.isNotEmpty()) append("; ")
            }
            if (list.isNotEmpty()) {
                append(list.joinToString("; ") { formatEntry(it) })
            }
        }
    }
}
