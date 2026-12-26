package com.tarx.app.assistant

/** Scroll and swipe with strength and count: "thoda neeche", "scroll down a lot 3 times", "swipe left twice". Pure Kotlin. */
object GestureWords {
    class Move(val swipe: Boolean, val dir: String, val strength: String?, val times: Int)

    private val DIRS = mapOf("up" to "up", "upar" to "up", "uper" to "up", "down" to "down", "neeche" to "down", "niche" to "down", "left" to "left", "right" to "right")
    private val LITTLE = setOf("little", "bit", "slightly", "thoda", "thora", "halka", "small")
    private val LOT = setOf("lot", "much", "far", "zyada", "jyada", "bahut", "hard", "fast", "faster", "quickly", "tez")
    private val SLOW = setOf("slow", "slowly", "gently", "dheere", "aaram")
    private val HALF = setOf("half", "aadha", "adha")
    private val COUNT = mapOf("twice" to 2, "thrice" to 3, "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "ek" to 1, "do" to 2, "teen" to 3, "char" to 4, "paanch" to 5)
    private val TIMES = setOf("times", "time", "baar", "bar")
    private val FILL = setOf("a", "the", "please", "karo", "kar", "kardo", "do", "jao", "se", "scroll", "swipe", "more", "aur", "by", "very", "page", "screen", "thi")

    fun parse(said: String): Move? {
        val w = said.lowercase().trim().trimEnd('.', '!', '?').split(' ').filter { it.isNotEmpty() }
        if (w.isEmpty() || w.size > 7) return null
        var dir: String? = null
        var strength: String? = null
        var times = 1
        var hindi = false
        for ((i, x) in w.withIndex()) {
            val next = w.getOrNull(i + 1)
            val n = x.toIntOrNull() ?: COUNT[x]
            when {
                x in DIRS -> { if (dir != null) return null; dir = DIRS[x]; if (x == "neeche" || x == "niche" || x == "upar" || x == "uper") hindi = true }
                n != null && next in TIMES -> times = n.coerceIn(1, 10)
                x == "twice" || x == "thrice" -> times = COUNT.getValue(x)
                x in TIMES -> {}
                x in LITTLE -> strength = "little"
                x in LOT -> strength = "lot"
                x in SLOW -> strength = "slow"
                x in HALF -> strength = "half"
                x !in FILL -> return null
            }
        }
        val verb = "scroll" in w || "swipe" in w
        if (dir == null || !(verb || hindi)) return null
        return Move("swipe" in w, dir, strength, times)
    }

    /** Tool arguments: "scroll" moves the page, a swipe is a finger path ("drag"). */
    fun control(m: Move): LocalIntent.Control {
        val args = mutableMapOf<String, String>()
        if (m.times > 1) args["times"] = "${m.times}"
        if (!m.swipe) {
            args["direction"] = m.dir
            when (m.strength) {
                "little" -> args["amount"] = "0.3"
                "half" -> args["amount"] = "0.5"
                "lot" -> args["mode"] = "fast"
                "slow" -> args["mode"] = "slow"
            }
            return LocalIntent.Control("scroll", args, "")
        }
        val span = when (m.strength) { "little" -> 0.30; "half" -> 0.50; "lot" -> 0.86; else -> 0.70 }
        val ms = when (m.strength) { "lot" -> 150; "slow" -> 700; else -> 250 }
        val a = 0.5 - span / 2; val b = 0.5 + span / 2
        val p = when (m.dir) { "left" -> listOf(b, 0.5, a, 0.5); "right" -> listOf(a, 0.5, b, 0.5); "up" -> listOf(0.5, b, 0.5, a); else -> listOf(0.5, a, 0.5, b) }
        listOf("x1", "y1", "x2", "y2").forEachIndexed { i, k -> args[k] = "%.2f".format(java.util.Locale.US, p[i]) }
        args["durationMs"] = "$ms"
        return LocalIntent.Control("drag", args, "")
    }
}
