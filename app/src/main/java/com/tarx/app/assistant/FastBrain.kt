package com.tarx.app.assistant

import android.content.Context
import kotlinx.serialization.json.*

/**
 * Fastest mode only. It never blocks, never asks the model for an extra turn and adds nothing to the prompt.
 * Learning and file work run on a background thread. When a step fails that was fixed before, one short hint
 * is added to that failure, read from memory.
 */
object FastBrain {
    private const val MAX = 100
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val fixes = java.util.concurrent.ConcurrentHashMap<String, String>()   // failed target -> what worked next
    private var failed = ""       // background thread only, like the two below
    private var failedTurn = -1
    private var lastLearned = ""

    private val CORRECTION = Regex("(?i)\\b(galat|wrong|not th(at|is)|ye+h? nahi|kyun)\\b|गलत|क्यों")
    private val FORGET = Regex("(?i)\\b(clear|delete|reset) (the )?(brain|lesson) ?memory\\b")

    fun on(c: Context): Boolean =
        (c.applicationContext as? com.tarx.app.TarxApp)?.let { com.tarx.app.data.SpeedMode.of(it.latestPrefs) == com.tarx.app.data.SpeedMode.INSTANT } ?: true

    private fun file(c: Context) = java.io.File(c.filesDir, "fast_memory.json")

    private fun save(c: Context) {
        file(c).writeText(buildJsonObject { fixes.entries.take(MAX).forEach { put(it.key, it.value) } }.toString())
    }

    fun warm(c: Context) = io.execute {
        runCatching {
            (Json.parseToJsonElement(file(c).readText()) as JsonObject).forEach { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { fixes[k] = it } }
        }
    }

    /** Called only for a step that already failed. Memory lookup, no file access. */
    fun hint(name: String, args: JsonObject): String {
        if (fixes.isEmpty()) return ""
        val fix = fixes[LessonStore.sig(name, args)] ?: return ""
        return " LEARNED: after this failed before, \"$fix\" worked."
    }

    fun after(c: Context, turn: Int, name: String, args: JsonObject, ok: Boolean, note: String) = io.execute {
        runCatching {
            if (!LessonStore.isAction(name)) return@runCatching
            val sig = LessonStore.sig(name, args)
            if (!ok || com.tarx.app.executor.Outcome.bad(note)) {
                failed = sig; failedTurn = turn
            } else if (failed.isNotEmpty() && turn == failedTurn && sig.isNotEmpty() && sig != failed) {
                if (fixes.size >= MAX) fixes.keys.firstOrNull()?.let { fixes.remove(it) }
                fixes[failed] = TurnLog.callLine(name, args).removePrefix("call: ")
                lastLearned = failed; failed = ""
                save(c)
            }
        }
    }

    /** A complaint drops the last thing learned; "clear brain memory" drops everything. */
    fun heard(c: Context, words: String) = io.execute {
        runCatching {
            if (FORGET.containsMatchIn(words)) { fixes.clear(); file(c).delete() }
            else if (lastLearned.isNotEmpty() && CORRECTION.containsMatchIn(words)) { fixes.remove(lastLearned); lastLearned = ""; save(c) }
        }
    }
}
