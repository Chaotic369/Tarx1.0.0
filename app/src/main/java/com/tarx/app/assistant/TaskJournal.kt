package com.tarx.app.assistant

import android.content.Context
import com.tarx.app.data.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One task Live mode worked on. It is written to disk after every step that worked, so it survives the session
 * ending, the app being killed and a brand new session starting. Targets are the ones resolved from the real
 * element (view id / text / description / position), so a replay taps the same place the same way.
 */
@Serializable
data class TaskRecord(
    val id: Long,
    val goal: String = "",
    val pkg: String? = null,
    /** Who the task was for, for example the person that was messaged. */
    val contact: String = "",
    val startedAt: Long = 0,
    val endedAt: Long = 0,
    val steps: List<Step> = emptyList(),
    val savedAs: String = "",
    /** Taught step by step by the user: saved exactly as done. */
    val taught: Boolean = false,
    val actionId: Long = 0,
    /** "" = result not confirmed. */
    val outcome: String = "",
)

/** Saves a copy of a store file that could not be read, so the next write does not destroy it. */
internal fun keepBad(f: java.io.File) {
    if (f.exists()) runCatching { f.copyTo(java.io.File(f.path + ".bad"), overwrite = true) }
}

object TaskJournal {
    private const val MAX = 40
    private val lock = Any()
    private fun file(c: Context) = java.io.File(c.filesDir, "live_tasks.json")
    private fun read(c: Context): List<TaskRecord> =
        runCatching { AppJson.decodeFromString<List<TaskRecord>>(file(c).readText()) }.onFailure { keepBad(file(c)) }.getOrDefault(emptyList())
    private fun write(c: Context, l: List<TaskRecord>) {
        runCatching {
            val tmp = java.io.File(c.filesDir, "live_tasks.json.tmp")
            // A task that typed a secret is not written at all: replaying a masked value would type the mask.
            val safe = l.filterNot { t -> t.steps.any { Redact.has(it.value) } }.map { it.copy(goal = Redact.text(it.goal)) }
            tmp.writeText(AppJson.encodeToString(safe))
            if (!tmp.renameTo(file(c))) { tmp.copyTo(file(c), overwrite = true); tmp.delete() }
        }.onFailure { android.util.Log.w("TaskJournal", "could not save tasks", it) }
    }

    fun load(c: Context): List<TaskRecord> = synchronized(lock) { read(c) }
    fun upsert(c: Context, r: TaskRecord) = synchronized(lock) {
        write(c, (listOf(r) + read(c).filter { it.id != r.id }).sortedByDescending { it.startedAt }.take(MAX))
    }
    /** An automatic draft name ends in "(d MMM HH:mm)": the user has not named that task yet. */
    val DRAFT = Regex(" \\(\\d{1,2} \\S+ \\d\\d:\\d\\d\\)$")
    fun latestUnsaved(c: Context): TaskRecord? =
        load(c).firstOrNull { it.steps.isNotEmpty() && (it.savedAs.isBlank() || DRAFT.containsMatchIn(it.savedAs)) }
    fun find(c: Context, q: String): TaskRecord? {
        val words = q.trim().lowercase().split(Regex("\\s+")).filter { it.length > 1 }
        if (words.isEmpty()) return null
        return load(c).firstOrNull { r ->
            r.steps.isNotEmpty() && (r.goal + " " + r.contact + " " + r.savedAs).lowercase().let { hay -> words.all { w -> w in hay } }
        }
    }
    fun markSaved(c: Context, id: Long, name: String, actionId: Long, contact: String) = synchronized(lock) {
        val all = read(c); val r = all.firstOrNull { it.id == id } ?: return@synchronized
        write(c, all.map { if (it.id == id) r.copy(savedAs = name, actionId = actionId, contact = contact.ifBlank { r.contact }) else it })
    }
    fun rename(c: Context, actionId: Long, name: String) = synchronized(lock) {
        write(c, read(c).map { if (it.actionId == actionId) it.copy(savedAs = name) else it })
    }
    fun remove(c: Context, id: Long) { synchronized(lock) { write(c, read(c).filterNot { it.id == id }) } }
    fun clear(c: Context) { synchronized(lock) { runCatching { file(c).delete() } } }

    /** Short memory for the Live system prompt: what was done in earlier sessions. */
    fun summary(l: List<TaskRecord>, limit: Int = 8, fmt: (Long) -> String = { SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date(it)) }): String =
        l.filter { it.steps.isNotEmpty() }.take(limit).joinToString("\n") { r ->
            "- ${fmt(r.startedAt)} · ${r.goal.ifBlank { "(untitled)" }.take(80)}" +
                (r.pkg?.let { " · app $it" } ?: "") + (if (r.contact.isNotBlank()) " · for ${r.contact}" else "") +
                " · ${r.steps.size} steps" + (if (r.savedAs.isNotBlank()) " · saved as \"${r.savedAs}\"" else " · not saved yet") + " · result: ${r.outcome.ifBlank { "not confirmed" }}"
        }
}

/** Steps of the task Live mode is working on right now. Every step is also written to the journal on disk. */
class SkillTrace(private val ctx: Context) {
    private var cur: TaskRecord? = null
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor()
    /** The last thing the user said, used as the goal when the model forgot to call task_start. */
    @Volatile var hint: String = ""
    /** The user's own words that the current record started from (the goal may be reworded by the model). */
    @Volatile var said: String = ""
        private set
    val goal: String get() = cur?.goal.orEmpty()
    val startPkg: String? get() = cur?.pkg

    private var mark = 0
    private var skipBack = false
    /** The user is teaching: one task until it is saved, nothing run on the side, nothing tidied away. */
    @Volatile var teaching = false
        private set

    @Synchronized fun teach(on: Boolean) {
        if (on && !teaching) close()
        teaching = on
    }
    private var newSentence = false
    private var lastStepAt = 0L

    /** The next step may belong to a new task; [add] decides when it arrives. */
    @Synchronized fun mayEnd() { newSentence = true }

    /** Called for every sentence: a correction drops the steps done since the sentence before it. */
    @Synchronized fun sentence(correction: Boolean) {
        if (correction) { truncate(mark); skipBack = true }
        mark = size()
    }

    private fun persist(r: TaskRecord) { if (r.steps.isNotEmpty()) io.execute { TaskJournal.upsert(ctx, r) } }

    @Synchronized fun begin(goal: String, pkg: String?, contact: String = "") {
        if (teaching) return
        close()
        val now = System.currentTimeMillis()
        said = hint
        cur = TaskRecord(id = now, goal = goal.take(120), pkg = pkg, contact = contact.trim(), startedAt = now)
    }
    @Synchronized fun add(s: Step, pkg: String?) {
        // Going back to undo a mistake is not part of the task.
        if (skipBack && (s.type == StepType.BACK || (s.type == StepType.GLOBAL && s.value.equals("back", true)))) return
        skipBack = false
        val now = System.currentTimeMillis()
        // A task spoken in several sentences stays one task, unless there was a long pause or another app is opened.
        val old = cur
        if (!teaching && newSentence && old != null && (old.savedAs.isNotBlank() || now - lastStepAt > 90_000L ||
                (s.type == com.tarx.app.data.StepType.LAUNCH && s.value != old.pkg))) close()
        newSentence = false
        lastStepAt = now
        if (cur == null) said = hint
        val c = cur ?: TaskRecord(id = now, goal = hint.take(120), pkg = pkg, startedAt = now, taught = teaching)
        val next = c.copy(pkg = if (c.steps.isEmpty() && c.pkg == null) pkg else c.pkg, goal = c.goal.ifBlank { hint.take(120) }, steps = c.steps + s, outcome = "")
        cur = next; persist(next)
    }
    @Synchronized fun snapshot(): List<Step> = cur?.steps.orEmpty()
    /** F14: forgets steps after the first [n] (their result turned out not to be proven). */
    @Synchronized fun truncate(n: Int) {
        val c = cur ?: return
        if (c.steps.size <= n) return
        val next = c.copy(steps = c.steps.take(n))
        cur = next; io.execute { TaskJournal.upsert(ctx, next) }
    }
    /** The task being recorded right now (null when it has no steps). Unlike [recall] it never falls back to an older task. */
    @Synchronized fun current(): TaskRecord? = cur?.takeIf { it.steps.isNotEmpty() }
    @Synchronized fun size() = cur?.steps?.size ?: 0

    /** The task to save: the one in progress, otherwise the newest unsaved one from earlier (even from a previous session). */
    @Synchronized fun recall(): TaskRecord? = cur?.takeIf { it.steps.isNotEmpty() }
        ?: if (teaching) null else TaskJournal.latestUnsaved(ctx)?.takeIf { System.currentTimeMillis() - maxOf(it.startedAt, it.endedAt) < 10 * 60_000L }

    @Synchronized fun markSaved(r: TaskRecord, name: String, actionId: Long, contact: String) {
        val done = r.copy(savedAs = name, actionId = actionId, contact = contact.ifBlank { r.contact })
        if (cur?.id == r.id) { cur = done; persist(done) } else io.execute { TaskJournal.markSaved(ctx, r.id, name, actionId, contact) }
    }

    /** Stores whether the current (or a just finished) task worked. */
    @Synchronized fun verdict(o: String) {
        val c = cur
        if (c != null) { cur = c.copy(outcome = o); persist(c.copy(outcome = o)); return }
        io.execute {
            TaskJournal.load(ctx).maxByOrNull { it.startedAt }?.takeIf { System.currentTimeMillis() - maxOf(it.startedAt, it.endedAt) < 120_000L }
                ?.let { TaskJournal.upsert(ctx, it.copy(outcome = o)) }
        }
    }

    /** Ends the current task but keeps it in the journal. */
    @Synchronized fun close() {
        cur?.let { if (it.steps.isNotEmpty()) persist(it.copy(endedAt = System.currentTimeMillis())) }
        cur = null
        said = ""
        mark = 0
        skipBack = false
        newSentence = false
    }
    @Synchronized fun clear() = close()
}
