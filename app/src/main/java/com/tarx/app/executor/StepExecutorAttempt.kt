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

internal suspend fun StepExecutor.attemptStep(
    step: Step,
    vars: MutableMap<String, String>,
    onSetSkipNext: (Boolean) -> Unit,
    onSetErrorPolicy: (String) -> Unit,
): String = when (step.type) {
    StepType.LAUNCH -> {
        val pkg = step.value ?: throw StepFailure("No package given")
        if (pkg.startsWith("shortcut:")) {
            if (!driver.launch(pkg)) throw StepFailure("Could not open this app shortcut. Add the shortcut again.")
            settleWait()
            "Opened shortcut"
        } else {
            if (!driver.launch(pkg)) throw StepFailure("Could not launch $pkg (not installed or has no launcher activity)")
            val first = minOf(step.timeoutMs, 2500L)
            val up = waitFor(first) { driver.currentPackage() == pkg } != null ||
                (driver.launchAlt(pkg) && waitFor(maxOf(step.timeoutMs - first, 3000L)) { driver.currentPackage() == pkg } != null)
            if (!up) throw StepFailure("$pkg did not come to the foreground (tried two ways). Tell the user it did not open; do not claim success.")
            if (step.mode != "nosettle") settleWait()   // nosettle: plain "open X" needs no wait for the UI to go still
            "Opened $pkg"
        }
    }
    StepType.TAP, StepType.LONG_PRESS, StepType.HOLD -> {
        var m = SpeedLog.measure(SpeedLog.Stage.RESOLVE) { locate(step) }
        // If a non-input target is hidden behind an open soft keyboard, dismiss the keyboard first and re-locate so the tap never hits a key.
        val kbTop = driver.keyboardTop()
        val (_, sh) = driver.screenSize()
        val named = !step.target?.text.isNullOrBlank() || !step.target?.contentDesc.isNullOrBlank() || !step.target?.viewId.isNullOrBlank()
        if (named && kbTop < sh && m.y >= kbTop && m.node?.editable != true) {
            if (driver.back()) {
                react(350)
                m = runCatching { locate(step) }.getOrDefault(m)
            }
        }
        onResolved?.invoke(step, m)
        val rootNow = SpeedLog.measure(SpeedLog.Stage.TREE_READ) { driver.root() }   // F10: the screen as it is right now: the hit test and the "before" fingerprint use this one read
        val before = rootNow?.signature()
        val pkgBefore = driver.currentPackage()
        val kbBefore = driver.keyboardTop()
        val isDouble = step.type == StepType.TAP && step.mode.equals("double", true)
        val isWebUi = ScreenIndex.hasWebView || (pkgBefore ?: "").lowercase().let {
            it.contains("chrome") || it.contains("browser") || it.contains("firefox") || it.contains("brave") || it.contains("edge") || it.contains("opera") || it.contains("webview")
        }
        val screen = driver.screenSize()
        val exactTap = step.type == StepType.TAP && step.mode.equals("exact", true)   // tap_coordinates: the point asked for, never moved onto a neighbouring button
        val (ax, ay) = TapPlan.aim(rootNow, m, screen, kbBefore, snap = !exactTap)
        SpeedLog.measure(SpeedLog.Stage.HIT_TEST, { r: String? -> if (r != null) "BLOCKED" else null }) { TapPlan.hitTest(rootNow, step.target, m, ax, ay, screen) }?.let { throw StepFailure(it) }
        val tGesture = System.nanoTime()
        val nodeFirst = step.type == StepType.TAP && !isDouble && TapPlan.method(isWebUi, m) == TapPlan.Method.NODE_CLICK
        var viaNodeFirst = false
        var usedNodeClick = false
        val ok = when {
            isDouble -> driver.doubleTapAt(ax, ay)
            step.type == StepType.TAP -> {
                val (w, h) = screen
                val node = m.node?.takeIf { it.bounds.r > it.bounds.l }
                val onScreen = ax in 1 until w && ay in 1 until h
                if (nodeFirst && node != null && node.click()) { viaNodeFirst = true; usedNodeClick = true; true }
                else if (onScreen) {
                    if (driver.tapAt(ax, ay)) true
                    else { usedNodeClick = true; node?.click() ?: false }
                } else { usedNodeClick = true; node?.click() ?: false }
            }
            step.type == StepType.LONG_PRESS -> {
                val (w, h) = screen
                val onScreen = ax in 1 until w && ay in 1 until h
                if (onScreen) driver.longPressAt(ax, ay) || (m.node?.longClick() ?: false)
                else (m.node?.longClick() ?: false) || driver.longPressAt(ax, ay)
            }
            step.type == StepType.HOLD -> driver.holdAt(ax, ay, step.holdMs.coerceIn(200, 10_000)) || (m.node?.longClick() ?: false)
            else -> false
        }
        SpeedLog.record(SpeedLog.Stage.GESTURE, (System.nanoTime() - tGesture) / 1_000_000, if (ok) null else "FAILED")
        if (!ok) throw StepFailure("The system rejected the ${step.type.label.lowercase()} at ($ax, $ay)")
        lastTap = m.x to m.y
        val cheapFast = laneProfile?.cheapVerify == true
        val checkLimit = minOf(step.timeoutMs, laneProfile?.stepTimeoutMs ?: 1500L)
        val webNoEffect = laneProfile?.webNoEffectMs ?: 700L
        // Fast lane never retries inside the lane; any no-effect stops and downshifts to Slow instead.
        val canEscalateTap = !cheapFast && !exactTap && !isWebUi && !isDouble && step.type == StepType.TAP && !usedNodeClick && m.node != null && (m.how != "position" || m.node.clickable)
        val canEscalateHold = !cheapFast && !isWebUi && (step.type == StepType.LONG_PRESS || step.type == StepType.HOLD) && m.node != null && (m.how != "position" || m.node.longClickable)
        fun moved(now: UiNode?) = now?.signature() != before
        // Web pages get one short look. A page that is still sending UI events gets more time (in Slow).
        val firstLook = when {
            isWebUi -> minOf(checkLimit, webNoEffect)
            canEscalateTap || canEscalateHold || viaNodeFirst -> minOf(checkLimit, 850L)
            m.how == "position" -> minOf(checkLimit, 350L)   // a tap at a point on a drawn surface (board, game, canvas) often changes nothing the tree can see: do not stand and wait
            else -> checkLimit
        }
        val tVerify = System.nanoTime()
        val evBefore = driver.lastUiEventMs()
        val safeForAdaptiveRetry = !cheapFast && !isDouble && step.type == StepType.TAP && !usedNodeClick &&
            !LabelMatch.risky(Guards.labelOf(m.node)) &&
            !LabelMatch.risky(step.target?.text.orEmpty()) &&
            !LabelMatch.risky(step.target?.contentDesc.orEmpty())
        var readEv = -1L; var readAt = 0L
        suspend fun pollChange(budgetMs: Long) = waitFor(budgetMs) {
            val ev = driver.lastUiEventMs(); val now = System.currentTimeMillis()
            if (ev == readEv && now - readAt < 90L) return@waitFor false
            readEv = ev; readAt = now
            driver.currentPackage() != pkgBefore || driver.keyboardTop() != kbBefore || moved(driver.root())
        }
        val initialWindow = if (safeForAdaptiveRetry && firstLook > 200L) 180L else firstLook
        var changed = pollChange(initialWindow)
        // Tier-3 Pure-Android Adaptive Fallback: if a crisp 28 ms tap produced zero UI events and zero tree change
        // within 180 ms (common on Unity/Flutter/custom touch filters), fire ONE 75 ms + 2 px micro-nudge retry locally.
        if (changed == null && safeForAdaptiveRetry) {
            if (driver.lastUiEventMs() == evBefore) {
                val (sw, sh) = screen
                val nx = (ax + 2).coerceIn(1, (sw - 2).coerceAtLeast(1))
                val ny = (ay + 2).coerceIn(1, (sh - 2).coerceAtLeast(1))
                driver.tapAtDuration(nx, ny, 75L)
            }
            val rem = (firstLook - initialWindow).coerceAtLeast(160L)
            changed = pollChange(rem)
        }
        if (changed == null && !cheapFast && isWebUi && driver.lastUiEventMs() != evBefore) {
            // On browsers/WebViews, wait longer for the real touch to render instead of firing a second ACTION_CLICK/LONG_CLICK on a parent link.
            changed = waitFor(minOf(checkLimit, 900L)) { moved(driver.root()) || driver.currentPackage() != pkgBefore || driver.keyboardTop() != kbBefore }
        }
        // Escalation ladder: on native apps (Slow lane / Live mode), if a coordinate tap/hold had no effect, try accessibility action once.
        // A tap is pressed once only. "Nothing seemed to change" (next song, like, a slow app) must never press it again.
        if (changed == null && canEscalateHold) {
            if (m.node!!.longClick()) {
                changed = waitFor(minOf(checkLimit, 900L)) { driver.root()?.signature() != before || driver.currentPackage() != pkgBefore || driver.keyboardTop() != kbBefore }
            }
        }
        SpeedLog.record(SpeedLog.Stage.VERIFY, (System.nanoTime() - tVerify) / 1_000_000, if (changed != null) "CONFIRMED" else "UNCONFIRMED")
        if (changed == null && failOnNoEffect) throw StepFailure("${step.type.label} on ${step.target?.describe()} had no visible effect", acted = true)
        // F19: in Fast lane, if the expected app/text postcondition is already rendered, skip the extra trailing settle wait.
        val fastPostAlreadyMet = cheapFast && changed != null && step.toggleOn == null &&
            (!step.pkgAfter.isNullOrBlank() || !step.expect.isNullOrBlank()) &&
            (step.pkgAfter.isNullOrBlank() || driver.currentPackage() == step.pkgAfter) &&
            (step.expect.isNullOrBlank() || Expect.holds(driver.root(), step.expect, screen))
        if (changed != null && !fastPostAlreadyMet) settleWait()
        val wantOn = step.toggleOn
        if (wantOn != null && !isDouble && step.type == StepType.TAP &&
            waitFor(800) { AlreadyDone.switchState(driver.root(), step.target, screen) == wantOn } == null)
            throw StepFailure("The switch did not end up ${if (wantOn) "ON" else "OFF"} after the tap.", acted = true)
        val lbl = if (isDouble) "Double-tap" else step.type.label
        "$lbl on ${Guards.labelOf(m.node)} via ${m.how}" + if (changed == null) (if (m.how == "position") " (screen ${Outcome.NO_CHANGE} - ${Outcome.NOT_CONFIRMED}. Boards, games and drawn views never report a change even when the tap worked, so judge from the attached screen; do not repeat the same tap blindly)" else " (screen ${Outcome.NO_CHANGE} - ${Outcome.NOT_CONFIRMED}: do not tell the user it worked; check the attached screen or try another element/tap_coordinates)") else ""
    }
    StepType.IF, StepType.ELSE, StepType.END_IF, StepType.LOOP, StepType.END_LOOP, StepType.END, StepType.SET_VAR -> "Control step"
    StepType.SUBMIT -> {
        val before = driver.root()?.signature(); val pkgBefore = driver.currentPackage(); val kbBefore = driver.keyboardTop()
        if (!driver.submit()) throw StepFailure("Nothing was pressed: Enter is only for search boxes and no Send or Search button was found. Tap the button you need")
        var changed = waitFor(minOf(step.timeoutMs, 1000)) { driver.root()?.signature() != before || driver.currentPackage() != pkgBefore || driver.keyboardTop() != kbBefore }
        if (changed == null && laneProfile?.fast != true && driver.submitFallback()) {
            changed = waitFor(minOf(step.timeoutMs, 1200)) { driver.root()?.signature() != before || driver.currentPackage() != pkgBefore || driver.keyboardTop() != kbBefore }
        }
        if (changed == null) throw StepFailure("Enter/Search had no visible effect", acted = true)
        settleWait(if (laneProfile?.fast == true) 600L else 2200L)
        "Pressed Send/Search"
    }
    StepType.OPEN_URL -> {
        val url = step.value?.takeIf { it.isNotBlank() } ?: throw StepFailure("Open URL needs an address")
        val before = driver.root()?.signature(); val pkgBefore = driver.currentPackage(); val evBefore = driver.lastUiEventMs()
        val wanted = step.appPkg?.takeIf { it.isNotBlank() }
        if (!driver.openUrl(url, wanted)) throw StepFailure(if (wanted != null) "$wanted could not open $url directly. Open that app with launch_app and search inside it; do not use another app." else "No app could open $url")
        val changed = waitFor(minOf(step.timeoutMs, 3000)) {
            driver.currentPackage() != pkgBefore || driver.root()?.signature() != before || (evBefore > 0L && driver.lastUiEventMs() != evBefore)
        }
        val notInFront = wanted != null && waitFor(3000L) { driver.currentPackage() == wanted } == null
        val hidden = notInFront && driver.screenCovered()
        if (notInFront && !hidden) throw StepFailure("The link did not open in $wanted. Do not claim success.", acted = true)
        if (changed != null && step.mode != "nosettle") settleWait(if (laneProfile?.fast == true) 600L else 2200L)
        val curPkg = (driver.currentPackage() ?: "").lowercase()
        val inBrowser = curPkg.contains("chrome") || curPkg.contains("browser") || curPkg.contains("firefox") || curPkg.contains("brave") || curPkg.contains("edge") || curPkg.contains("opera")
        if (changed == null && !inBrowser && failOnNoEffect) throw StepFailure("Opening $url had no visible effect", acted = true)
        when {
            hidden -> "UNCONFIRMED: sent $url to $wanted, but one of Tarx's own screens (file manager or Blackout) is covering the display, so I cannot see whether it loaded. Do NOT open it again. Tell the user, and offer to close the cover."
            changed != null -> "Opened $url"
            inBrowser -> "Opened $url in browser (still loading; do NOT call open_url or web_search again — wait_until settled and inspect the attached screen)"
            else -> "Opened $url (screen did not visibly change - NOT confirmed: do not tell the user it opened; check the attached screen)"
        }
    }
    StepType.WEB_SEARCH -> {
        val q = step.value?.takeIf { it.isNotBlank() } ?: throw StepFailure("Web search needs a query")
        val before = driver.root()?.signature(); val pkgBefore = driver.currentPackage(); val evBefore = driver.lastUiEventMs()
        if (!driver.webSearch(q, step.appPkg)) throw StepFailure("No browser could run the search")
        val changed = waitFor(minOf(step.timeoutMs, 3000)) {
            driver.currentPackage() != pkgBefore || driver.root()?.signature() != before || (evBefore > 0L && driver.lastUiEventMs() != evBefore)
        }
        if (changed != null && step.mode != "nosettle") settleWait(2200)
        val curPkg = (driver.currentPackage() ?: "").lowercase()
        val inBrowser = curPkg.contains("chrome") || curPkg.contains("browser") || curPkg.contains("firefox") || curPkg.contains("brave") || curPkg.contains("edge") || curPkg.contains("opera")
        if (changed == null && !inBrowser && failOnNoEffect) throw StepFailure("Web search for \"$q\" had no visible effect", acted = true)
        when {
            changed != null -> "Searched the web for \"$q\""
            inBrowser -> "Searched the web for \"$q\" in browser (still loading; do NOT search again — wait_until settled and read ONLY visible results)"
            else -> "Searched the web for \"$q\" (screen did not visibly change - NOT confirmed: do not invent search results; check the attached screen)"
        }
    }
    StepType.SET_TEXT -> run typing@{
        val value = step.value ?: ""
        val append = step.mode.equals("append", true)
        // A calculator is typed on its own buttons, all in one go, instead of one AI call per button.
        tapCalculator(value, append)?.let { return@typing it }
        var used: UiNode? = null
        var tappedFocus = false
        var activatedWrapper = false
        var ambiguousFields: String? = null
        var barRefused = false
        var barWasFocused = false
        val barRequested = Guards.AddressBar.requested(step.target)
        val hasExplicitTarget = step.target.isSet()
        val hasSemanticTarget = step.target != null && (!step.target.viewId.isNullOrBlank() || !step.target.text.isNullOrBlank() || !step.target.contentDesc.isNullOrBlank())
        val maxWait = if (laneProfile?.fast == true) minOf(step.timeoutMs, laneProfile.stepTimeoutMs) else maxOf(step.timeoutMs, 4000)
        if (hasExplicitTarget && !hasSemanticTarget && step.target != checkedElement && driver.visionBlocked())
            throw HandOver("A remembered position is never used for typing here.")
        var polls = 0
        var refitted = false
        // Re-find, focus, set (with clipboard-paste fallback for React/WebView forms) and verify non-hint readback on every poll.
        val emptyReads = ScreenReadiness.NullStreak()
        val ok = waitFor(maxWait) {
            val root = driver.root().also { if (emptyReads.seen(it != null, clock())) throw unreadableError() } ?: return@waitFor null
            val size = driver.screenSize()
            val allowPos = !hasSemanticTarget || (!strict && (polls * effectivePollMs) >= minOf(maxWait / 2, 2000L))
            polls++
            val byPosition = allowPos && !(hasSemanticTarget && step.target?.relX != null && driver.visionBlocked())
            val m = step.target.takeIf { it.isSet() }?.let { NodeFinder.find(root, it, size, allowPosition = byPosition) }
            var n: UiNode? = m?.node?.takeIf { it.editable }
                ?: m?.node?.walk()?.firstOrNull { it.editable && !it.password && it.visible }
            if (n == null && hasExplicitTarget && m != null && !activatedWrapper) {
                // Target may be a clickable search pill/wrapper that reveals an EditText once tapped.
                activatedWrapper = true
                barWasFocused = root.walk().any { it.focused && Guards.AddressBar.matches(it) }
                val tapped = driver.tapAt(m.x, m.y) || (m.node?.click() ?: false)
                if (tapped) { react(250); return@waitFor null }
            }
            // A zoom can push the field off screen: put the page back once, then look again.
            if (n == null && m == null && polls > 1 && !refitted && zoomWanted) { refitted = true; repairZoom(doubleTap = false) }
            // The address bar counts only when the step named it, never as a stand-in for a missing field.
            // A search box on a browser's start page hands its typing to the address bar once tapped.
            val barRevealed = activatedWrapper && !barWasFocused &&
                root.walk().any { it.focused && Guards.AddressBar.matches(it) }
            val barAllowed = barRequested || barRevealed
            val namedBar = barAllowed || (n != null && m != null && (!hasSemanticTarget || m.how != "position"))
            if (n != null && Guards.AddressBar.matches(n) && !namedBar) n = null
            if (n == null && (!hasExplicitTarget || activatedWrapper || !strict)) {
                val barFocused = root.walk().any { it.editable && it.focused && Guards.AddressBar.matches(it) }
                // No field was named and the cursor is in the address bar: do not guess another field either.
                if (!(barFocused && !hasExplicitTarget)) {
                    fun usable(f: UiNode) = f.editable && !f.password && (barAllowed || !Guards.AddressBar.matches(f))
                    n = if (strict) when (val c = Guards.FieldPicker.pick(root, barAllowed)) {
                        is Guards.FieldPicker.Choice.One -> c.node
                        is Guards.FieldPicker.Choice.Many -> { ambiguousFields = c.message; null }
                        Guards.FieldPicker.Choice.None -> null
                    } else root.walk().firstOrNull { usable(it) && it.focused }
                        ?: root.walk().firstOrNull { usable(it) && it.visible }
                }
                barRefused = n == null && !barAllowed &&
                    root.walk().any { it.editable && it.visible && Guards.AddressBar.matches(it) }
            }
            val targetNode = n ?: return@waitFor null
            if (targetNode.password) throw StepFailure("Refusing to set text in a password field")
            if (!targetNode.focused && !tappedFocus && targetNode.bounds.area > 0) {
                tappedFocus = true
                val c = targetNode.bounds.clip(size.first, size.second)
                runCatching { driver.tapAt(c.cx, c.cy) }
                react(150)
            }
            val existing = if (append && !targetNode.showingHint) (targetNode.text ?: "") else ""
            val full = existing + value
            val wantNorm = Guards.norm(full)
            val valNorm = Guards.norm(value)
            suspend fun verified(): Boolean {
                val fresh = driver.root() ?: return false
                val fields = fresh.walk().filter {
                    it.editable && !it.password && it.visible &&
                        (Guards.AddressBar.matches(targetNode) || !Guards.AddressBar.matches(it))
                }.toList()
                if (full.isEmpty()) {
                    val hit = fields.firstOrNull { it.focused }
                        ?: fields.firstOrNull { it.viewId != null && it.viewId == targetNode.viewId }
                        ?: fields.firstOrNull()
                    return hit != null && (hit.showingHint || hit.text.isNullOrEmpty())
                }
                return fields.any { f ->
                    if (f.showingHint) return@any false
                    val cur = Guards.norm(f.text)
                    if (cur.isEmpty()) return@any false
                    // Accuracy mode: exact. A number may only be re-spaced or grouped by the field.
                    fun bare(s: String) = s.filterNot { it in " -()," }
                    if (AccuracyFlag.on) return@any cur == wantNorm || (wantNorm.none { it.isLetter() } && bare(cur) == bare(wantNorm)) ||
                        (Guards.AddressBar.matches(f) && cur.startsWith(wantNorm))
                    cur == wantNorm || (append && cur.contains(valNorm)) ||
                        // The address bar adds its own autocomplete after what was typed.
                        (Guards.AddressBar.matches(f) && cur.startsWith(wantNorm)) || (valNorm.length >= 2 && cur.contains(valNorm) && cur.length <= wantNorm.length + 4)
                }
            }
            val setOk = targetNode.setText(full)
            if (setOk) {
                if (waitFor(260L) { if (verified()) true else null } != null) { used = targetNode; return@waitFor true }
            }
            // Fallback for JS/React/WebView inputs that ignore ACTION_SET_TEXT or silently discard it.
            if (targetNode.pasteText(full)) {
                if (waitFor(280L) { if (verified()) true else null } != null) { used = targetNode; return@waitFor true }
            }
            null
        } ?: throw StepFailure(ambiguousFields ?: if (barRefused) Guards.AddressBar.REFUSAL else if (hasExplicitTarget && !activatedWrapper) "Could not find editable field ${step.target?.describe()}" else "Text was not accepted by the field")
        BrowserGuard.remember(driver.currentPackage(), driver.root(), value)
        used?.let { onResolved?.invoke(step, Match(it, it.bounds.cx, it.bounds.cy, "text field")) }
        // The user's keyboard rule, done by the phone so it does not depend on the model remembering it.
        if (com.tarx.app.assistant.RuleGuard.closeKeyboard(ScreenRules.provider()) && driver.keyboardTop() < driver.screenSize().second) {
            driver.back(); react(250)
        }
        "Text set (${value.length} chars) in field ${Guards.fieldLabel(used)}, read back from the field"
    }
    StepType.ENTER_PIN -> enterPinStep(step)
    StepType.SCROLL -> scrollStep(step)
    StepType.PINCH -> pinchStep(step)
    StepType.SELECT_TEXT -> selectTextStep(step)
    StepType.GLOBAL -> {
        val a = step.value?.trim().orEmpty()
        if (!driver.global(a)) throw StepFailure("System action \"$a\" was rejected (unknown or not supported on this Android version)")
        react(600); "System action: $a"
    }
    StepType.SYSTEM -> {
        val raw = step.value?.trim().orEmpty()
        val k = raw.substringBefore('=').trim(); val v = if (raw.contains('=')) raw.substringAfter('=') else ""
        if (k.isEmpty()) throw StepFailure("SYSTEM needs key=value")
        driver.system(k, v)
    }
    StepType.SWIPE -> if (step.value == "down" && BrowserGuard.isBrowser(driver.currentPackage()) && BrowserGuard.atTop(driver.root()))
        "Already at the top of the page: did not swipe down, because that would reload it"
    else {
        val before = driver.root()?.signature()
        if (!driver.swipe(step.value ?: "up")) throw StepFailure("Swipe gesture was rejected")
        val changed = waitFor(minOf(step.timeoutMs, 1500L)) { driver.root()?.signature() != before }
        if (changed == null && failOnNoEffect) throw StepFailure("Swipe had no visible effect", acted = true)
        "Swiped ${step.value}" + if (changed == null) " (screen did not visibly change - NOT confirmed: do not tell the user it worked)" else ""
    }
    StepType.BACK -> {
        val before = driver.root()?.signature(); val pkg = driver.currentPackage()
        if (!driver.back()) throw StepFailure("Back was rejected")
        val changed = waitFor(minOf(step.timeoutMs, 1500L)) { driver.root()?.signature() != before || driver.currentPackage() != pkg }
        if (changed == null && failOnNoEffect) throw StepFailure("Back had no visible effect", acted = true)
        "Back" + if (changed == null) " (screen did not visibly change - NOT confirmed: do not tell the user it worked)" else ""
    }
    StepType.WAIT -> {
        val ms = step.value?.toLongOrNull() ?: throw StepFailure("Wait needs a number of milliseconds")
        driver.pause(ms.coerceIn(0, 60_000)); "Waited $ms ms"
    }
    StepType.WAIT_UNTIL -> {
        val cond = step.value?.trim().orEmpty()
        if (cond.isEmpty()) throw StepFailure("WAIT_UNTIL needs a condition or text")
        if (cond.equals("settled", true)) {
            settleWait(step.timeoutMs.coerceIn(500, 30_000))
            val note = lastSettleNote
            when {
                driver.root() == null -> "UNCONFIRMED: the screen cannot be read after waiting (still loading, or a system sheet is on top). It is NOT settled: wait again, then read_screen."
                note != null && note.startsWith("loader still visible") -> "UNCONFIRMED: NOT settled, $note. Wait again before the next step."
                else -> "UI settled" + (note?.let { " ($it)" } ?: "")
            }
        } else {
            val emptyReads = ScreenReadiness.NullStreak()
            val found = waitFor(step.timeoutMs.coerceIn(500, 30_000)) {
                val root = driver.root().also { if (emptyReads.seen(it != null, clock())) throw unreadableError() } ?: return@waitFor null
                val matched = root.walk().any { n ->
                    (n.text?.contains(cond, true) == true) || (n.contentDesc?.contains(cond, true) == true)
                }
                if (matched) true else null
            }
            if (found == null) throw StepFailure("Timed out waiting for \"$cond\" within ${step.timeoutMs} ms")
            vars["last_matched"] = cond
            "Found \"$cond\""
        }
    }
    StepType.IF_PRESENT -> {
        val query = step.value?.trim().orEmpty()
        awaitReadableScreen()   // F1: an unreadable screen must not look like "not present"
        val root = driver.root()
        val present = query.isNotEmpty() && root != null && root.walk().any { n ->
            (n.text?.contains(query, true) == true) || (n.contentDesc?.contains(query, true) == true)
        }
        if (!present && step.elseAction.equals("skip_next", true)) {
            onSetSkipNext(true)
        }
        "Condition \"$query\" -> $present"
    }
    StepType.ON_ERROR -> {
        val mode = step.value?.trim()?.lowercase() ?: "abort"
        if (mode !in setOf("abort", "continue", "skip_next")) throw StepFailure("ON_ERROR mode must be abort, continue, or skip_next")
        onSetErrorPolicy(mode)
        "Error policy: $mode"
    }
    StepType.AI_STEP -> {
        val goal = step.value?.trim()?.takeIf { it.isNotEmpty() } ?: throw StepFailure("AI_STEP needs a goal")
        val runner = aiStepRunner ?: throw StepFailure("AI_STEP unavailable in this context")
        val snap = driver.snapshot()
        val ok = runner(goal, snap)
        if (!ok) throw StepFailure("AI_STEP failed for goal: $goal")
        settleWait()
        "AI_STEP completed: $goal"
    }
}

private val CALC_KEYS = mapOf(
    '+' to setOf("+", "plus", "add", "addition"),
    '-' to setOf("-", "\u2212", "minus", "subtract", "subtraction"),
    '*' to setOf("*", "\u00d7", "x", "multiply", "times", "multiplication"),
    '/' to setOf("/", "\u00f7", "divide", "division"),
    '.' to setOf(".", "point", "decimal", "decimal point", "dot"),
    '=' to setOf("=", "equals", "equal"),
    '%' to setOf("%", "percent", "percentage"),
)

/** Taps [value] on a calculator's buttons. Null (nothing tapped) when this is not a calculator or any key is missing. */
internal suspend fun StepExecutor.tapCalculator(value: String, append: Boolean): String? {
    if (driver.currentPackage()?.contains("calc", true) != true) return null
    // spoken words become keys: "25 plus 3 into 2"
    val spoken = value.lowercase().replace("multiplied by", "*").replace("divided by", "/").replace(Regex("\\b(?:plus)\\b"), "+")
        .replace(Regex("\\bminus\\b"), "-").replace(Regex("\\b(?:times|into|x)\\b"), "*").replace(Regex("\\bpoint\\b"), ".")
        .replace(Regex("\\bpercent\\b"), "%").replace(Regex("\\bequals?\\b"), "=")
    val expr = spoken.filterNot { it.isWhitespace() || it == ',' }
        .replace('\u00d7', '*').replace('\u00f7', '/').replace('\u2212', '-')
    if (expr.isEmpty() || expr.any { !it.isDigit() && it !in CALC_KEYS }) return null
    val root = driver.root() ?: return null
    val buttons = root.walk().filter { it.visible && it.enabled && it.clickable }.toList()
    fun key(names: Set<String>) = buttons.firstOrNull { b ->
        listOfNotNull(b.text, b.contentDesc).any { it.trim().lowercase() in names }
    }
    val keys = expr.map { ch -> key(CALC_KEYS[ch] ?: setOf(ch.toString())) ?: return null }
    val size = driver.screenSize()
    val clear = if (append) null else key(setOf("ac", "c", "clr", "clear", "all clear"))
    for (k in listOfNotNull(clear) + keys) {
        // the button is clicked directly (no finger gesture, no pause); a gesture only if the app refuses that
        if (k.click()) continue
        val c = k.bounds.clip(size.first, size.second)
        if (!driver.tapAt(c.cx, c.cy)) throw StepFailure("A calculator button could not be tapped; the entry is incomplete", true)
    }
    return "Tapped $expr on the calculator buttons; read the display to confirm the result"
}
