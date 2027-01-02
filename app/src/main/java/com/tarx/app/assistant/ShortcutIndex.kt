package com.tarx.app.assistant

/** One app shortcut, ready to launch. */
data class HotShortcut(val pkg: String, val label: String, val uri: String)

/**
 * Spoken name -> app shortcut. Pure Kotlin. A name used by two apps is left out (never guess which one),
 * and so is anything about money.
 */
class ShortcutIndex(items: List<HotShortcut>, private val appName: (String) -> String? = { null }, private val needApp: Boolean = false, private val key: (String) -> String) {
    private val money = Regex("\\b(pay|payment|upi|transfer|checkout|buy|recharge)\\b", RegexOption.IGNORE_CASE)
    // Names that nearly every app has. Alone they say nothing about which app is meant, so the app's name must be said too.
    private val generic = setOf("profile", "my profile", "account", "my account", "settings", "home", "search", "notifications", "messages", "inbox",
        "cart", "orders", "my orders", "wishlist", "help", "history", "downloads", "favourites", "favorites", "saved", "chat", "chats", "offers", "login", "sign in", "share", "camera", "scan", "create")

    private val byKey: Map<String, HotShortcut> = items
        .filter { !money.containsMatchIn(it.label) }
        .flatMap { s -> listOfNotNull(s.label.takeUnless { needApp || it.trim().lowercase() in generic }, appName(s.pkg)?.let { "$it ${s.label}" }, appName(s.pkg)?.let { "${s.label} $it" }).map { key(it) to s } }
        .groupBy({ it.first }, { it.second })
        .filter { (k, v) -> k.length >= 4 && v.distinctBy { it.uri }.size == 1 }
        .mapValues { it.value.first() }

    /** [spoken] must be the whole name; no partial or fuzzy match. */
    fun find(spoken: String): HotShortcut? = byKey[key(spoken)]
}
