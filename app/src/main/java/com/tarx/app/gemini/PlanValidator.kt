package com.tarx.app.gemini

import com.tarx.app.data.*
import com.tarx.app.data.Target

sealed interface PlanResult {
    data class Ok(val steps: List<Step>) : PlanResult
    data class Invalid(val errors: List<String>) : PlanResult
}

object PlanValidator {
    private val dirs = setOf("up", "down", "left", "right")
    private const val MAX_STEPS = 80
    private val VALID_GLOBALS = setOf(
        "home", "back", "recents", "close_app", "clear_recents", "notifications", "dismiss_shade",
        "quick_settings", "expand_quick_settings", "expand_notification",
        "all_apps", "screenshot", "lock_screen", "screen_off", "power_dialog", "split_screen"
    )
    private val GLOBAL_ALIASES = mapOf(
        "lock" to "lock_screen", "power" to "power_dialog", "power_menu" to "power_dialog"
    )
    private val VALID_SYSTEM_KEYS = setOf(
        "brightness", "volume", "mute", "media", "flashlight", "torch", "dnd", "rotation",
        "screen_timeout", "wake_screen", "timer", "alarm", "battery", "time", "date", "ringer",
        "camera", "clear_notifications", "notification_count", "dismiss_notification", "open_notification",
        "reply_notification", "action_notification", "snooze_notification", "show_alarms", "show_timers", "dpi", "font_scale",
        "say", "dismiss_timer", "dismiss_alarm", "wifi_state", "bluetooth_state", "storage",
        "current_app", "battery_saver", "hotspot", "dark_mode", "wifi", "bluetooth", "airplane",
        "nfc", "location", "open_settings", "setting_put", "setting_get"
    )
    private val VALID_SETTINGS_PAGES = setOf(
        "settings", "main", "wifi", "internet", "bluetooth", "airplane", "nfc", "location",
        "display", "sound", "volume", "battery", "battery_optimization", "apps", "default_apps",
        "accessibility", "security", "storage", "date", "language", "about", "developer",
        "vpn", "data", "notifications", "write_settings", "overlay", "dnd_access",
        "usage_access", "notification_access", "all_files"
    )

    fun validate(plan: Plan, installed: Set<String>): PlanResult {
        val errors = mutableListOf<String>()
        if (plan.steps.isEmpty()) errors += "The plan has no steps."
        if (plan.steps.size > MAX_STEPS) errors += "The plan has more than $MAX_STEPS steps."
        val steps = plan.steps.mapIndexedNotNull { i, p ->
            val n = i + 1
            val type = runCatching { StepType.valueOf(p.type.trim().uppercase().replace(Regex("[\\s-]+"), "_").replace(Regex("[^A-Z_]"), "")) }.getOrNull()
            if (type == null) { errors += "Step $n: unknown type \"${p.type}\"."; return@mapIndexedNotNull null }
            val target = Target(viewId = p.viewId?.takeIf { it.isNotBlank() }, text = p.text?.takeIf { it.isNotBlank() }, contentDesc = p.contentDesc?.takeIf { it.isNotBlank() })
            val hasTarget = target.viewId != null || target.text != null || target.contentDesc != null
            when (type) {
                StepType.LAUNCH -> {
                    val pkg = p.packageName ?: p.value
                    if (pkg.isNullOrBlank()) errors += "Step $n: LAUNCH needs packageName."
                    else if (pkg !in installed) errors += "Step $n: $pkg is not an app Tarx knows about."
                    Step(type, value = pkg)
                }
                StepType.TAP, StepType.LONG_PRESS -> { if (!hasTarget) errors += "Step $n: ${type.name} needs a target."; Step(type, target, timeoutMs = p.timeoutMs ?: 2500) }
                                StepType.HOLD -> { if (!hasTarget) errors += "Step $n: HOLD needs a target."; Step(type, target, holdMs = (p.holdMs ?: 700).coerceIn(200, 10_000), timeoutMs = p.timeoutMs ?: 2500) }
                                StepType.SET_TEXT -> {
                                    if (p.value == null) errors += "Step $n: SET_TEXT needs value."
                                    Step(type, target, p.value, timeoutMs = p.timeoutMs ?: 2500, mode = p.mode)
                                }
                                StepType.ENTER_PIN -> Step(type, if (hasTarget) target else null, mode = p.mode, timeoutMs = p.timeoutMs ?: 6000)
                                StepType.SCROLL, StepType.SWIPE -> {
                                                    val d = p.value?.lowercase()?.replace(Regex("[^a-z]"), "")
                                                    if (d !in dirs) errors += "Step $n: direction must be up, down, left or right."
                                                    Step(type, if (hasTarget) target else null, value = d, mode = p.mode, amount = p.amount)
                                                }
                                StepType.PINCH -> Step(type, if (hasTarget) target else null, value = if (p.value?.trim()?.lowercase() == "out") "out" else "in", amount = p.amount)
                                StepType.SELECT_TEXT -> Step(type, if (hasTarget) target else null, value = p.value?.takeIf { it.isNotBlank() } ?: "all")
                                StepType.GLOBAL -> {
                                    val rawVal = p.value?.trim().orEmpty()
                                    val lowPrefix = rawVal.lowercase().replace(' ', '_')
                                    val isParamGlobal = lowPrefix.startsWith("close_recent:") || lowPrefix.startsWith("expand_notification:")
                                    val norm = if (isParamGlobal) rawVal else (GLOBAL_ALIASES[lowPrefix] ?: lowPrefix)
                                    if (!isParamGlobal && norm !in VALID_GLOBALS) errors += "Step $n: invalid GLOBAL \"$rawVal\". Valid: ${VALID_GLOBALS.joinToString(", ")}, close_recent:<app>, expand_notification:<app>."
                                    Step(type, value = norm)
                                }
                                StepType.SYSTEM -> {
                                    val raw = p.value?.trim().orEmpty()
                                    val kRaw = raw.substringBefore('=').trim().lowercase()
                                    val v = if (raw.contains('=')) raw.substringAfter('=').trim() else ""
                                    val k = if (kRaw == "autorotate" || kRaw == "auto_rotate") "rotation" else kRaw
                                    if (k == "clear_recents") {
                                        Step(StepType.GLOBAL, value = "clear_recents")
                                    } else {
                                        if (k.isEmpty() || !raw.contains('=')) errors += "Step $n: SYSTEM needs key=value (e.g. brightness=50)."
                                        else if (k !in VALID_SYSTEM_KEYS) errors += "Step $n: unknown SYSTEM key \"$k\". Valid: ${VALID_SYSTEM_KEYS.joinToString(", ")}."
                                        else if (k == "open_settings" && !v.startsWith("app:") && v.lowercase().replace(' ', '_') !in VALID_SETTINGS_PAGES)
                                            errors += "Step $n: unknown open_settings page \"$v\". Valid: ${VALID_SETTINGS_PAGES.joinToString(", ")}."
                                        Step(type, value = "$k=$v")
                                    }
                                }
                                StepType.BACK -> Step(type)
                                StepType.SUBMIT -> Step(type)
                                StepType.OPEN_URL -> { if (p.value.isNullOrBlank()) errors += "Step $n: OPEN_URL needs value (the address)."; Step(type, value = p.value, appPkg = p.packageName?.takeIf { it in installed }) }
                                StepType.WEB_SEARCH -> { if (p.value.isNullOrBlank()) errors += "Step $n: WEB_SEARCH needs value (the query)."; Step(type, value = p.value) }
                                StepType.WAIT -> { if (p.value?.toLongOrNull()?.let { it in 0..60_000 } != true) errors += "Step $n: WAIT needs 0-60000 ms."; Step(type, value = p.value) }
                                StepType.WAIT_UNTIL -> {
                                    if (p.value.isNullOrBlank()) errors += "Step $n: WAIT_UNTIL needs a condition or text."
                                    Step(type, value = p.value, timeoutMs = (p.timeoutMs ?: 4000).coerceIn(500, 30_000))
                                }
                                StepType.IF_PRESENT -> {
                                    if (p.value.isNullOrBlank()) errors += "Step $n: IF_PRESENT needs text or condition to check."
                                    Step(type, value = p.value, elseAction = p.elseAction)
                                }
                                StepType.ON_ERROR -> {
                                    val mode = p.value?.trim()?.lowercase()
                                    if (mode !in setOf("abort", "continue", "skip_next")) errors += "Step $n: ON_ERROR value must be abort, continue, or skip_next."
                                    Step(type, value = mode)
                                }
                                StepType.IF, StepType.ELSE, StepType.END_IF, StepType.LOOP, StepType.END_LOOP, StepType.END, StepType.SET_VAR -> Step(type, value = p.value, elseAction = p.elseAction)
                                                                StepType.AI_STEP -> {
                                    if (p.value.isNullOrBlank()) errors += "Step $n: AI_STEP needs a goal."
                                    Step(type, value = p.value)
                                }
            }
        }
        return if (errors.isEmpty()) PlanResult.Ok(steps) else PlanResult.Invalid(errors)
    }
}
