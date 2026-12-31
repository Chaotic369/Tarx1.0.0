package com.tarx.app.executor

import com.tarx.app.data.InputTemplate
import com.tarx.app.data.SpeedLog
import com.tarx.app.data.Step
import com.tarx.app.data.StepType
import com.tarx.app.data.Target
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// Split out of StepExecutor.kt.

internal suspend fun StepExecutor.enterPinStep(step: Step): String {
    val secret = secretProvider?.invoke()?.trim()?.takeIf { it.isNotEmpty() }
        ?: throw StepFailure("No PIN or password is saved yet. Save one in Settings > Safety or tell Tarx your PIN once.")
    val allDigits = secret.all { it.isDigit() }
    val mode = step.mode?.trim()?.lowercase().orEmpty()
    val wantNoSubmit = mode == "nosubmit"
    val wantSubmit = mode == "submit" || mode == "true"

    fun findKeypadDigit(root: UiNode, digit: Char, size: Pair<Int, Int>): UiNode? {
        val (w, h) = size
        val d = digit.toString()
        val cands = root.walk().filter { n ->
            n.visible && n.enabled && !n.editable && n.bounds.area > 0 &&
                n.bounds.r > 0 && n.bounds.l < w && n.bounds.b > 0 && n.bounds.t < h &&
                (n.text?.trim() == d || n.contentDesc?.trim() == d)
        }.toList()
        return cands.minWithOrNull(compareBy(
            { if (it.bounds.cy >= (h * 0.35).toInt()) 0 else 1 },
            { if (it.clickable) 0 else 1 },
            { it.bounds.area },
        ))
    }

    fun hasKeypad(root: UiNode, size: Pair<Int, Int>): Boolean {
        if (!allDigits) return false
        var count = 0
        for (ch in '0'..'9') if (findKeypadDigit(root, ch, size) != null) count++
        return count >= 5
    }

    fun findConfirmKey(root: UiNode, size: Pair<Int, Int>): UiNode? {
        val (w, h) = size
        val exactLabels = setOf("✓", "✔", "☑", "submit", "confirm", "done", "ok", "verify", "enter", "proceed", "next", "go")
        val idHints = setOf("submit", "confirm", "tick", "done", "verify", "ok", "enter")
        val live = root.walk().filter { n ->
            n.visible && n.enabled && !n.editable && n.bounds.area > 0 &&
                n.bounds.r > 0 && n.bounds.l < w && n.bounds.b > 0 && n.bounds.t < h
        }.toList()
        val byLabel = live.filter { n ->
            val t = Guards.norm(n.text); val d = Guards.norm(n.contentDesc)
            t in exactLabels || d in exactLabels ||
                d.contains("submit") || d.contains("confirm") || d.contains("done") || d.contains("tick")
        }
        if (byLabel.isNotEmpty()) return byLabel.minWithOrNull(compareBy({ if (it.bounds.cy >= (h * 0.45).toInt()) 0 else 1 }, { if (it.clickable) 0 else 1 }, { it.bounds.area }))
        val byId = live.filter { n ->
            val id = n.viewId?.substringAfter(":id/")?.lowercase().orEmpty()
            id.split('_').any { it in idHints } && !id.contains("delete") && !id.contains("clear") && !id.contains("back")
        }
        return byId.minWithOrNull(compareBy({ if (it.bounds.cy >= (h * 0.45).toInt()) 0 else 1 }, { if (it.clickable) 0 else 1 }, { it.bounds.area }))
    }

    val started = System.currentTimeMillis()
    fun mark(what: String) = com.tarx.app.assistant.Perf.log("pin.$what", System.currentTimeMillis() - started)
    mark("called")
    val emptyReads = ScreenReadiness.NullStreak()
    val ready = waitFor(maxOf(step.timeoutMs, 4500)) {
        val root = driver.root().also { if (emptyReads.seen(it != null, clock())) throw unreadableError() } ?: return@waitFor null
        val size = driver.screenSize()
        if (hasKeypad(root, size)) return@waitFor "keypad"
        val m = step.target.takeIf { it.isSet() }?.let { NodeFinder.find(root, it, size) }
        val field = m?.node?.takeIf { it.editable }
            ?: root.walk().firstOrNull { it.editable && it.password && it.focused && it.visible }
            ?: root.walk().firstOrNull { it.editable && it.password && it.visible }
            ?: root.walk().firstOrNull { it.editable && it.focused && it.visible }
            ?: root.walk().filter { it.editable && it.visible && it.bounds.area > 0 }.toList().singleOrNull()
        if (field != null && (field.password || step.target.isSet() || AlreadyDone.pinWords(root))) "field" else null
    } ?: throw (if (driver.visionBlocked()) HandOver("No keypad or PIN field is exposed here.")
        else StepFailure("No PIN keypad or password field found on screen"))

    if (System.currentTimeMillis() - StepExecutor.lastPinAt < StepExecutor.PIN_GAP_MS)
        throw StepFailure("The PIN was entered a moment ago, so it was not typed again. Read the screen to see the result.", true)

    mark("ready")

    if (ready == "keypad") {
        val size = driver.screenSize()
        // F24: check every digit BEFORE the first tap, so a secure keypad is never left half typed.
        val keys = driver.root()
        if (secret.any { ch -> keys == null || findKeypadDigit(keys, ch, size) == null } && driver.visionBlocked())
            throw HandOver("Some keypad keys have no label. Nothing was typed.")
        StepExecutor.lastPinAt = System.currentTimeMillis()
        // Locate every digit from the one read above, then tap without re-reading the screen.
        val pinKeys = secret.map { ch -> keys?.let { findKeypadDigit(it, ch, size) } }
        val pinPkg = driver.currentPackage()
        driver.holdPassThrough(true)
        try { for ((i, ch) in secret.withIndex()) {
            if (driver.currentPackage() != pinPkg) throw StepFailure("The keypad closed while typing. The PIN is only partly entered.", true)
            val tapped = pinKeys[i]?.let { key ->
                key.bounds.clip(size.first, size.second).let { c -> driver.tapAt(c.cx, c.cy) } || key.click()
            } ?: (driver.ocrFind(ch.toString())?.let { (x, y) -> driver.tapAt(x, y) } ?: false)
            // acted = true: a half-typed PIN must never be retried from the start
            if (!tapped) throw StepFailure("Could not tap a PIN keypad digit. The PIN is only partly entered.", true)
            mark("key${i + 1}")
            driver.pause(25)
        } } finally { driver.holdPassThrough(false) }
        if (!wantNoSubmit) {
            // Leave as soon as the app submits by itself, instead of always waiting the full time.
            var r = driver.root()
            var waited = 0
            while (waited < 400 && r != null && hasKeypad(r, size)) { driver.pause(50); waited += 50; r = driver.root() }
            // Apps that auto-submit have already left the keypad: tapping a "confirm" now would hit the next screen.
            if (r != null && hasKeypad(r, size)) {
                val okBtn = findConfirmKey(r, size)
                if (okBtn != null) {
                    val c = okBtn.bounds.clip(size.first, size.second)
                    if (!(driver.tapAt(c.cx, c.cy) || okBtn.click())) driver.submit()
                } else {
                    if (driver.visionBlocked()) throw HandOver("The PIN was typed. Press the confirm key yourself.", true)
                    driver.submit()
                }
                settleWait()
            }
        }
        val after = driver.root()
        val state = when {
            after == null -> "the result could not be read"
            hasKeypad(after, size) -> "the keypad is still showing"
            else -> "the keypad closed; success is not verified"
        }
        return "Typed the saved PIN on the keypad, $state"
    }

    // Standard password / PIN EditText field
    val root = driver.root() ?: throw StepFailure("The screen could not be read")
    val size = driver.screenSize()
    val m = step.target.takeIf { it.isSet() }?.let { NodeFinder.find(root, it, size) }
    val field = m?.node?.takeIf { it.editable }
        ?: root.walk().firstOrNull { it.editable && it.password && it.focused && it.visible }
        ?: root.walk().firstOrNull { it.editable && it.password && it.visible }
        ?: root.walk().firstOrNull { it.editable && it.focused && it.visible }
        ?: root.walk().firstOrNull { it.editable && it.visible && it.bounds.area > 0 }
        ?: throw StepFailure("No password or PIN field is visible")
    if (!field.focused && field.bounds.area > 0) {
        val c = field.bounds.clip(size.first, size.second)
        runCatching { driver.tapAt(c.cx, c.cy) }
        react(150)
    }
    StepExecutor.lastPinAt = System.currentTimeMillis()
    val before = driver.root()?.signature()
    var accepted = field.setText(secret)
    if (accepted) react(200)
    val afterSet = driver.root()
    val changed = afterSet?.signature() != before || afterSet?.walk()?.any { it.editable && !it.showingHint && (it.text?.length ?: 0) >= secret.length } == true
    if (!accepted || !changed) {
        accepted = field.pasteText(secret)
        if (accepted) react(200)
    }
    if (!accepted) throw StepFailure("The PIN/password field refused the saved PIN")
    if (wantSubmit || (!wantNoSubmit && field.password)) {
        driver.pause(120)
        val r2 = driver.root()
        val okBtn = r2?.let { findConfirmKey(it, size) }
        if (okBtn != null) {
            val c = okBtn.bounds.clip(size.first, size.second)
            if (!(driver.tapAt(c.cx, c.cy) || okBtn.click())) driver.submit()
        } else {
            if (driver.visionBlocked()) throw HandOver("The PIN was typed. Press the confirm key yourself.", true)
            driver.submit()
        }
        settleWait()
    }
    return "Typed the saved PIN into the field; success is not verified"
}
