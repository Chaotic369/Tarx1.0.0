package com.tarx.app.assistant

import android.util.Log
import java.io.File

/**
 * One line per spoken turn showing where the time went:
 *   think = you stopped talking -> first sign of a reply from the server
 *   audio = you stopped talking -> first reply audio arrived on the phone
 *   play  = audio arrived -> first sample written to the speaker
 *   tools = time spent running tools
 * Written to filesDir/timeline.jsonl (last ~300 turns) and shown in Settings > Speed report.
 */
object TurnTimeline {
    private const val TAG = "TarxTimeline"
    private class Turn { var userEnd = 0L; var serverFirst = 0L; var audioIn = 0L; var play = 0L; var tools = 0L; var toolList = StringBuilder(); var interrupted = false; var typed = false }
    private var cur = Turn()
    private val recent = ArrayList<String>()
    private val lock = Any()

    private fun now() = System.currentTimeMillis()

    /** Typed or spoken input has just been sent; [at] is when the user stopped. */
    fun userEnd(at: Long, typed: Boolean = false) {
        synchronized(lock) { if (cur.userEnd == 0L) { cur.userEnd = at; cur.typed = typed } }
    }

    /** First sign of a reply from the server. [lastVoiceAt] is the last time the mic heard voice, used as "the user stopped". */
    fun serverFirst(lastVoiceAt: Long) {
        synchronized(lock) {
            if (cur.serverFirst == 0L) {
                cur.serverFirst = now()
                if (cur.userEnd == 0L && lastVoiceAt > 0L && cur.serverFirst - lastVoiceAt < 30_000L) cur.userEnd = lastVoiceAt
            }
        }
    }

    fun audioIn() {
        synchronized(lock) { if (cur.audioIn == 0L) cur.audioIn = now() }
    }
    fun play() {
        synchronized(lock) { if (cur.play == 0L && cur.audioIn != 0L) cur.play = now() }
    }
    fun tool(name: String, ms: Long, ok: Boolean) {
        synchronized(lock) {
            cur.tools += ms
            if (cur.toolList.length < 120) cur.toolList.append(name).append(if (ok) "" else "!").append(' ').append(ms).append("ms ")
        }
    }
    fun interrupted() {
        synchronized(lock) { cur.interrupted = true }
    }

    /** The turn is complete: write its line and start a new one. */
    fun end(dir: File?) {
        val t: Turn = synchronized(lock) { val x = cur; cur = Turn(); x }
        if (t.serverFirst == 0L && t.audioIn == 0L && t.tools == 0L) return
        fun d(a: Long, b: Long) = if (a > 0L && b > 0L && b >= a) (b - a).toString() else "-"
        val line = "think=${d(t.userEnd, t.serverFirst)} audio=${d(t.userEnd, t.audioIn)} play=${d(t.audioIn, t.play)} tools=${t.tools}ms" +
            (if (t.toolList.isNotEmpty()) " [${t.toolList.trim()}]" else "") + (if (t.interrupted) " interrupted" else "") + (if (t.typed) " typed" else "")
        Log.i(TAG, line)
        Perf.log("turn", detail = line)
        synchronized(lock) { recent.add(line); if (recent.size > 40) recent.removeAt(0); Unit }
        if (dir != null) runCatching {
            val f = File(dir, "timeline.jsonl")
            if (f.length() > 60_000L) f.writeText(f.readLines().takeLast(150).joinToString("\n") + "\n")
            f.appendText("{\"at\":${now()},\"t\":\"$line\"}\n")
        }
    }

    /** Text for the Settings screen: the average and the last few turns. */
    fun report(dir: File?): String {
        val lines = synchronized(lock) { recent.toList() }.ifEmpty {
            runCatching { File(dir, "timeline.jsonl").readLines().takeLast(40).map { it.substringAfter("\"t\":\"").substringBeforeLast("\"}") } }.getOrDefault(emptyList())
        }
        if (lines.isEmpty()) return "No turns recorded yet. Talk to Tarx, then open this again."
        fun avg(key: String): String {
            val v = lines.mapNotNull { Regex("$key=(\\d+)").find(it)?.groupValues?.get(1)?.toLongOrNull() }
            return if (v.isEmpty()) "-" else "${v.sum() / v.size} ms"
        }
        return "Average over ${lines.size} turns\nthink ${avg("think")}   audio ${avg("audio")}   play ${avg("play")}\n" +
            "(think = you stop talking to first server reply; audio = to first reply sound on the phone; play = phone delay)\n\nLast turns:\n" + lines.takeLast(12).joinToString("\n")
    }
}
