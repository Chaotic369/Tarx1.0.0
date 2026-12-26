package com.tarx.app.assistant

/** One app shortcut, ready to launch. */
data class HotShortcut(val pkg: String, val label: String, val uri: String)

/**
 * Spoken name -> app shortcut. Pure Kotlin. A name used by two apps is left out (never guess which one),
 * and so is anything about money.
 */
class ShortcutIndex(items: List<HotShortcut>, private val appName: (String) -> String? = { null }, private val key: (String) -> String) {
    private val money = Regex("\\b(pay|payment|upi|transfer|checkout|buy|recharge)\\b", RegexOption.IGNORE_CASE)
    private val byKey: Map<String, HotShortcut> = items
        .filter { !money.containsMatchIn(it.label) }
        .flatMap { s -> listOfNotNull(s.label, appName(s.pkg)?.let { "$it ${s.label}" }, appName(s.pkg)?.let { "${s.label} $it" }).map { key(it) to s } }
        .groupBy({ it.first }, { it.second })
        .filter { (k, v) -> k.length >= 4 && v.distinctBy { it.uri }.size == 1 }
        .mapValues { it.value.first() }

    /** [spoken] must be the whole name; no partial or fuzzy match. */
    fun find(spoken: String): HotShortcut? = byKey[key(spoken)]
}
