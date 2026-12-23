package com.tarx.app.assistant

import java.io.File
import kotlin.math.pow

/**
 * What to do after every step. Probability: how likely each way of doing it works on this app (Beta estimate, old evidence fades).
 * Maths: expected utility picks retry, another method, ask or stop. Safety rule first: something that cannot be undone is never
 * repeated unless it clearly did not happen. Pure Kotlin, unit tested (tools/DecideTest.kt).
 */
object Decide {
    enum class Move { CONTINUE, VERIFY, RETRY, SWITCH, ASK, STOP }
    enum class Result { DONE, UNSURE, FAILED, NEEDS_USER }
    data class Choice(val move: Move, val method: String = "", val p: Double = 1.0)

    private const val VALUE = 10.0          // worth of finishing the step
    private const val COST_RETRY = 1.0
    private const val COST_SWITCH = 1.5
    private const val COST_ASK = 6.0        // interrupting the user is expensive
    private const val P_ASK = 0.95
    private const val P_MIN = 0.2           // below this another blind attempt is not worth it
    private const val MAX_SAME = 3
    private const val MAX_REQUEST = 8
    private const val HALF_LIFE_MS = 14L * 24 * 3600 * 1000

    /** Methods that can do the same job, so one can stand in for another. */
    private val FAMILIES = listOf(listOf("tap_node", "tap_element", "tap_coordinates"), listOf("scroll", "drag"), listOf("launch_app", "open_url"))

    private class Stat(var good: Double, var bad: Double, var at: Long)
    private val stats = HashMap<String, Stat>()
    private var file: File? = null
    private var lastKey = ""
    private var same = 0
    private var total = 0

    var now: () -> Long = { System.currentTimeMillis() }

    @Synchronized fun load(f: File) {
        if (file != null) return
        file = f
        runCatching { f.takeIf { it.exists() }?.forEachLine { l ->
            val p = l.split('\t')
            if (p.size == 4) stats[p[0]] = Stat(p[1].toDouble(), p[2].toDouble(), p[3].toLong())
        } }
    }

    @Synchronized fun save() {
        val f = file ?: return
        runCatching { f.writeText(stats.entries.joinToString("\n") { "${it.key}\t${it.value.good}\t${it.value.bad}\t${it.value.at}" }) }
    }

    @Synchronized fun newRequest() { lastKey = ""; same = 0; total = 0 }

    @Synchronized fun reset() { stats.clear(); file = null; newRequest() }

    private fun decayed(s: Stat): Pair<Double, Double> {
        val k = 0.5.pow((now() - s.at).coerceAtLeast(0L).toDouble() / HALF_LIFE_MS)
        return s.good * k to s.bad * k
    }

    /** Chance that [tool] works in [app]. With no history it starts at 2/3: most steps do work. */
    @Synchronized fun chance(tool: String, app: String): Double {
        val (g, b) = stats["$tool|$app"]?.let { decayed(it) } ?: (0.0 to 0.0)
        return (g + 2.0) / (g + b + 3.0)
    }

    private fun learn(tool: String, app: String, ok: Boolean) {
        val s = stats.getOrPut("$tool|$app") { Stat(0.0, 0.0, now()) }
        val (g, b) = decayed(s)
        s.good = g + if (ok) 1.0 else 0.0; s.bad = b + if (ok) 0.0 else 1.0; s.at = now()
    }

    @Synchronized fun after(tool: String, app: String, result: Result, irreversible: Boolean): Choice {
        if (result == Result.NEEDS_USER) return Choice(Move.ASK)
        // An unsure result is not evidence either way.
        if (result == Result.UNSURE) return Choice(Move.VERIFY, p = chance(tool, app))
        learn(tool, app, result == Result.DONE)
        val key = "$tool|$app"
        if (result == Result.DONE) { if (key == lastKey) same = 0; return Choice(Move.CONTINUE, p = chance(tool, app)) }
        same = if (key == lastKey) same + 1 else 1
        lastKey = key; total++
        val p = chance(tool, app)
        if (total >= MAX_REQUEST) return Choice(Move.STOP, p = p)
        // Irreversible and failed: look before anything else, so nothing is ever sent, paid or deleted twice.
        if (irreversible) return Choice(if (same >= 2) Move.ASK else Move.VERIFY, p = p)
        val pRetry = p * 0.5.pow(same - 1)      // the same move failing again is less and less likely to work
        val other = FAMILIES.firstOrNull { tool in it }.orEmpty().filter { it != tool }.maxByOrNull { chance(it, app) }.orEmpty()
        val pOther = if (other.isEmpty()) 0.0 else chance(other, app) * 0.8.pow(same - 1)
        val options = buildList {
            if (same < MAX_SAME && pRetry >= P_MIN) add(Choice(Move.RETRY, p = pRetry) to pRetry * VALUE - COST_RETRY)
            if (pOther >= P_MIN) add(Choice(Move.SWITCH, other, pOther) to pOther * VALUE - COST_SWITCH)
            add(Choice(Move.ASK, p = P_ASK) to P_ASK * VALUE - COST_ASK)
        }
        return options.maxByOrNull { it.second }!!.first
    }

    /** The line added to a tool result for the model. Empty when it can simply carry on. */
    fun advice(c: Choice): String = when (c.move) {
        Move.CONTINUE -> ""
        Move.VERIFY -> " DECISION: not proven. Read the screen before anything else; do not repeat the action."
        Move.RETRY -> " DECISION: try once more, after reading the screen."
        Move.SWITCH -> " DECISION: this way is not working here; use ${c.method} instead."
        Move.ASK -> " DECISION: ask the user one short question about what is blocking."
        Move.STOP -> " DECISION: stop now. Too many steps failed. Say what is done and what is not."
    }
}
