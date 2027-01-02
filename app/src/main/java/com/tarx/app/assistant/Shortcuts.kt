package com.tarx.app.assistant

import android.content.Context
import kotlinx.serialization.json.*
import java.io.File

/**
 * "AI first, then the phone": the steps the AI used for a sentence are saved and replayed the next time without it.
 * A replay that fails is forgotten and the AI takes over. Only steps that are safe to repeat blindly are saved.
 */
object Shortcuts {
    class Step(val tool: String, val args: JsonObject)

    private val SAFE = setOf("launch_app", "open_url", "web_search", "system_action", "global_action", "tap_element", "window_manage", "run_steps", "type_text", "press_key", "scroll")
    /** Replays that stay safe when the screen looks different from last time. */
    private val NO_SCREEN_GUESS = setOf("launch_app", "open_url", "web_search", "system_action", "global_action", "window_manage")
    /** Looking at the screen changes nothing, so it is neither saved nor a reason not to save. */
    val LOOKING = setOf("read_screen", "look_screen", "wait_until")
    // Safety limit, not a command rule: these always go through the AI and its confirmations.
    private val RISKY = Regex("\\b(?:send|pay|delete|remove|uninstall|post|publish|bhej|password|pin|status)\\b", RegexOption.IGNORE_CASE)
    // Sentences whose meaning depends on what came before cannot be replayed.
    private val NEEDS_CONTEXT = Regex("\\b(?:it|this|that|again|more|same|isko|usko|yeh|ye|woh|wo|dobara)\\b")
    private val RISKY_SAID = Regex("\\b(?:pay|payment|upi|transfer|recharge|buy|purchase|order|book|send|message|msg|text|reply|email|mail|delete|remove|erase|uninstall|post|publish|bhej|password|pin|otp)\\b")
    private const val MAX = 200

    private fun prefs(c: Context) = c.getSharedPreferences("tarx_ai", Context.MODE_PRIVATE)
    /** Off by default: commands run on the phone at once instead of waiting for the model. */
    fun aiFirst(c: Context): Boolean {
        val p = prefs(c)
        // Once: move everyone to speed first. Turning "AI first" back on in Settings still sticks.
        if (!p.getBoolean("speed_default", false)) p.edit().putBoolean("ai_first", false).putBoolean("speed_default", true).apply()
        return p.getBoolean("ai_first", false)
    }
    fun setAiFirst(c: Context, on: Boolean) = prefs(c).edit().putBoolean("ai_first", on).putBoolean("speed_default", true).apply()

    fun key(said: String) = Roman.of(said).lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().removePrefix("tarx ")

    fun replayable(tool: String, args: JsonObject) =
        tool in SAFE && "index" !in args && !RISKY.containsMatchIn(args.toString())

    private fun file(c: Context) = File(c.filesDir, "shortcuts.json")
    private fun all(c: Context): Map<String, JsonElement> =
        runCatching { Json.parseToJsonElement(file(c).readText()).jsonObject.toMap() }.getOrDefault(emptyMap())
    private fun write(c: Context, map: Map<String, JsonElement>) {
        runCatching { file(c).writeText(JsonObject(map).toString()) }
    }

    @Synchronized
    fun find(c: Context, said: String): List<Step>? = runCatching {
        all(c)[key(said)]?.jsonArray?.map { Step(it.jsonObject.getValue("tool").jsonPrimitive.content, it.jsonObject.getValue("args").jsonObject) }
    }.getOrNull()?.takeIf { steps -> steps.isNotEmpty() && (!aiFirst(c) || steps.all { it.tool in NO_SCREEN_GUESS }) }

    /** True when something new was saved. */
    @Synchronized
    fun save(c: Context, said: String, steps: List<Step>): Boolean {
        val k = key(said)
        if (k.isEmpty() || k.split(" ").size > 28 || NEEDS_CONTEXT.containsMatchIn(k) || RISKY_SAID.containsMatchIn(k) || steps.isEmpty()) return false
        val map = LinkedHashMap(all(c))
        if (k in map) return false
        map[k] = JsonArray(steps.map { s -> buildJsonObject { put("tool", s.tool); put("args", s.args) } })
        while (map.size > MAX) map.remove(map.keys.first())
        write(c, map)
        return true
    }

    @Synchronized
    fun forget(c: Context, said: String) {
        val map = LinkedHashMap(all(c))
        if (map.remove(key(said)) != null) write(c, map)
    }

    @Synchronized
    fun clear(c: Context) { file(c).delete() }
}
