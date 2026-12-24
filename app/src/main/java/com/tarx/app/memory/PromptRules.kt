package com.tarx.app.memory

/**
 * Chooses which remembered rules go into the model's prompt. Storage has no limit, but a long prompt makes
 * every reply slower, so the prompt has a budget. Blocking rules always go in; then rules that share words
 * with what was asked; then the newest. Rules left out are still enforced by the phone and shown by list_rules.
 */
object PromptRules {
    const val BUDGET = 4000
    private val SPLIT = Regex("[^\\p{L}\\p{M}\\p{N}]+")
    private val MUST = Regex("(?i)^never |\\b(?:never|don'?t|do not|always|before)\\b|मत |नहीं")

    class Picked(val rules: List<String>, val leftOut: Int)

    private fun words(s: String) = s.lowercase().split(SPLIT).filter { it.length > 2 }.toSet()

    fun pick(all: List<String>, said: String = "", budget: Int = BUDGET): Picked {
        if (all.sumOf { it.length + 3 } <= budget) return Picked(all, 0)
        val ask = words(said)
        val order = all.indices.sortedWith(
            compareByDescending<Int> { MUST.containsMatchIn(all[it]) }
                .thenByDescending { i -> if (ask.isEmpty()) 0 else words(all[i]).count { it in ask } }
                .thenByDescending { it })
        val keep = HashSet<Int>()
        var used = 0
        for (i in order) {
            val cost = all[i].length + 3
            if (used + cost > budget) continue
            keep.add(i); used += cost
        }
        return Picked(all.filterIndexed { i, _ -> i in keep }, all.size - keep.size)
    }
}
