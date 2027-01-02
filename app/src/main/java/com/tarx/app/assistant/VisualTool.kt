package com.tarx.app.assistant

import kotlinx.serialization.json.*

internal object VisualTool {
    val DECLARATION = buildJsonObject {
        put("name", "show_visual")
        put("description", "Show a looked-up answer on screen. Only when the user asked for information; never for phone tasks or commands. kind: number (value | note), steps (one per line), table (header line, then rows), list (name | summary | facts; use for places and things to see), progress (label | percent), chart (label | number), graph (from | to), error (message).")
        putJsonObject("parameters") {
            put("type", "OBJECT")
            putJsonObject("properties") {
                listOf("kind", "title", "items").forEach { n -> putJsonObject(n) { put("type", "STRING") } }
            }
            putJsonArray("required") { add("kind"); add("title"); add("items") }
        }
    }
}
