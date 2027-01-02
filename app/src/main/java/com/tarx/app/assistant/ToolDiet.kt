package com.tarx.app.assistant

import android.content.Context
import kotlinx.serialization.json.*

/**
 * Sends Live only the tools used all the time. The others are listed by name in the instructions and reached
 * through find_tool (their inputs) and use_tool (run one). use_tool is unwrapped before any guard runs,
 * so confirmations and safety checks see the real tool.
 */
object ToolDiet {
    /** false = send every tool in full, as before. */
    const val ON = true
    private const val INSTANT_SIZE = 12
    private const val ACCURATE_SIZE = 15
    private val INSTANT_CORE = listOf(
        "run_steps", "tap_node", "tap_element", "tap_coordinates", "type_text",
        "scroll", "launch_app", "open_url", "play_song", "read_screen",
        "global_action", "system_action"
    )
    private val ALWAYS = listOf(
        "run_steps", "run_skill", "launch_app", "open_url",
        "tap_node", "tap_element", "tap_coordinates", "type_text",
        "press_key", "scroll", "read_screen", "look_screen",
        "global_action", "system_action"
    )
    /** Fill the remaining places until real use says otherwise. */
    private val DEFAULTS = listOf("web_search", "chess_play", "task_plan")
    private val HELPERS = setOf("find_tool", "use_tool")

    class Split(val tools: JsonArray, val note: String)

    private fun prefs(c: Context) = c.getSharedPreferences("tool_use", Context.MODE_PRIVATE)

    fun count(c: Context, name: String) {
        if (name in HELPERS) return
        val p = prefs(c); p.edit().putInt(name, p.getInt(name, 0) + 1).apply()
    }

    private fun JsonElement.name() = ((this as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun params(d: JsonObject) = d["parameters"] as? JsonObject
    private fun required(d: JsonObject) = (params(d)?.get("required") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

    private fun line(d: JsonObject): String {
        val need = required(d)
        val inputs = (params(d)?.get("properties") as? JsonObject)?.keys.orEmpty().joinToString(", ") { if (it in need) "$it*" else it }
        val about = (d["description"] as? JsonPrimitive)?.contentOrNull.orEmpty().substringBefore(". ").take(90)
        return "${d.name()}($inputs): $about"
    }

    private fun helper(name: String, desc: String, vararg props: Pair<String, String>) = buildJsonObject {
        put("name", name); put("description", desc)
        putJsonObject("parameters") {
            put("type", "OBJECT")
            putJsonObject("properties") { props.forEach { (k, d) -> putJsonObject(k) { put("type", "STRING"); put("description", d) } } }
            putJsonArray("required") { add(props.first().first) }
        }
    }

    fun split(c: Context, all: JsonArray): Split {
        if (!ON) return Split(all, "")
        val names = all.map { it.name() }
        val used = prefs(c).all.mapNotNull { (k, v) -> (v as? Int)?.let { k to it } }.sortedByDescending { it.second }.map { it.first }
        val accurate = com.tarx.app.data.SpeedMode.accurate(c) || Shortcuts.aiFirst(c)
        val base = if (accurate) listOf("task_plan") + ALWAYS else INSTANT_CORE
        val limit = if (accurate) ACCURATE_SIZE else INSTANT_SIZE
        val keep = (base + used + DEFAULTS).distinct().filter { it in names }.take(limit).toSet()
        val rest = all.filter { it.name() !in keep }.mapNotNull { it as? JsonObject }
        val tools = all.filter { it.name() in keep }.map { el ->
            val o = el as? JsonObject ?: return@map el
            val n = o.name()
            val d = (o["description"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            if (n == "system_action" || d.length <= 110) o
            else JsonObject(o + ("description" to JsonPrimitive(d.substringBefore(". ").take(110))))
        } +
            helper("find_tool", "Full schema of a MORE TOOLS entry.", "name" to "Tool name") +
            helper("use_tool", "Runs a MORE TOOLS entry.", "name" to "Tool name", "args" to "JSON object string, or {}")
        val note = "\n\nMORE TOOLS (run with use_tool; * = required input). Every rule that names one of these still applies. " +
            "Run it directly when the inputs are clear from its line; call find_tool only when unsure, once per tool.\n" + rest.joinToString("\n") { line(it) }
        return Split(JsonArray(tools), note)
    }

    /** The full declaration, for find_tool. */
    fun describe(all: JsonArray, name: String): String? = all.firstOrNull { it.name() == name.trim() }?.toString()

    /** The tool a use_tool call really asks for. Null when the name or inputs are not usable. */
    fun unwrap(all: JsonArray, a: JsonObject): Pair<String, JsonObject>? {
        val name = (a["name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        val d = all.firstOrNull { it.name() == name } as? JsonObject ?: return null
        val given = a["args"]
        val text = (given as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
        val args = given as? JsonObject
            ?: if (text.isEmpty()) JsonObject(emptyMap()) else runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        if (required(d).any { it !in args }) return null
        return name to args
    }
}
