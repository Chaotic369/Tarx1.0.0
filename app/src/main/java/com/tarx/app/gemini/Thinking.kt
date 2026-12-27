package com.tarx.app.gemini

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Reasoning effort for the agent loop (Local mode `generate`). Every loop step is one model call, so thinking time is paid per step.
 * The setting is named differently per model family (Google's thinking guide):
 *   Gemini 3.x / 4   generationConfig.thinkingConfig.thinkingLevel   minimal | low | medium | high  (never together with thinkingBudget: HTTP 400)
 *   Gemini 2.5       generationConfig.thinkingConfig.thinkingBudget  token count; 0 = off (Pro cannot be switched off: its minimum is 128)
 * "minimal" exists only on Flash / Flash-Lite of 3 to 3.6; Pro and 3.7+ / 4 start at "low".
 * [options] lists what to try, best first; the last entry is always null = send nothing. If the API refuses one
 * (HTTP 400 mentioning thinking) [GeminiClient.generate] moves to the next and remembers it for that model.
 */
object Thinking {
    private val demoted = ConcurrentHashMap<String, Int>()
    private val family = Regex("gemini-(\\d+)(?:\\.(\\d+))?")

    private fun level(l: String): JsonObject = buildJsonObject { putJsonObject("thinkingConfig") { put("thinkingLevel", l) } }
    private fun budget(tokens: Int): JsonObject = buildJsonObject { putJsonObject("thinkingConfig") { put("thinkingBudget", tokens) } }

    /** Accuracy mode: reason as hard as the model allows. */
    @Volatile var deep = false

    /** generationConfig objects to try for [model], most aggressive first; the last one is null. */
    fun options(model: String): List<JsonObject?> {
        val m = model.lowercase().removePrefix("models/")
        if (listOf("live", "native-audio", "tts", "image", "embedding", "imagen", "veo").any { it in m }) return listOf(null)
        val f = family.find(m) ?: return listOf(null)
        val major = f.groupValues[1].toInt(); val minor = f.groupValues[2].toIntOrNull() ?: 0
        val pro = "pro" in m; val lite = "lite" in m
        return when {
            major == 2 && minor == 5 -> listOf(budget(if (deep) -1 else if (pro) 128 else 0), null)
            major >= 3 -> {
                val noMinimal = pro || major >= 4 || (major == 3 && minor >= 7 && !lite)
                if (deep) listOf(level("high"), level("low"), null) else if (noMinimal) listOf(level("low"), null) else listOf(level("minimal"), level("low"), null)
            }
            else -> listOf(null)
        }
    }

    /** No extra effort on hard steps: every step uses the fastest setting from [options]. */
    fun boosted(model: String): JsonObject? = null

    fun startIndex(model: String): Int = demoted["$model$deep"] ?: 0
    fun demote(model: String, to: Int) { demoted["$model$deep"] = to }

    /** A 400 that is about the thinking setting (not about the request itself). */
    fun isThinkingError(message: String?): Boolean = message?.contains("think", ignoreCase = true) == true
}
