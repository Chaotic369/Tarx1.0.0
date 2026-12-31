package com.tarx.app.executor

import com.tarx.app.data.InputTemplate
import com.tarx.app.data.SpeedLog
import com.tarx.app.data.Step
import com.tarx.app.data.StepType
import com.tarx.app.data.Target
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** [acted] = the gesture/click WAS delivered (it just had no visible effect), so it must never be repeated automatically. */
open class StepFailure(message: String, val acted: Boolean = false) : Exception(message)

/**
 * F19: per-run execution profile passed into [StepExecutor].
 * Controls polling, quiet settle windows, web no-effect timeouts, postcondition polling, and cheap-vs-full checks.
 */
data class LaneProfile(
    val fast: Boolean,
    val pollMs: Long,
    val settleQuietMs: Long,
    val settleStableMs: Long,
    val settleMaxMs: Long,
    val stepTimeoutMs: Long,
    val retries: Int,
    val webNoEffectMs: Long,
    val postCheckPollMs: Long,
    val postCheckTimeoutMs: Long,
    val thumbPollMs: Long,
    val pauseCapMs: Long,
    val cheapVerify: Boolean,
    val allowOcr: Boolean,
) {
    val label: String get() = if (fast) "fast" else "slow"

    companion object {
        val SLOW = LaneProfile(
            fast = false,
            pollMs = 60L,
            settleQuietMs = 180L,
            settleStableMs = 180L,
            settleMaxMs = 800L,
            stepTimeoutMs = 5000L,
            retries = 1,
            webNoEffectMs = 700L,
            postCheckPollMs = 80L,
            postCheckTimeoutMs = 2500L,
            thumbPollMs = 250L,
            pauseCapMs = Long.MAX_VALUE,
            cheapVerify = false,
            allowOcr = true,
        )

        val FAST = LaneProfile(
            fast = true,
            pollMs = 30L,
            settleQuietMs = 80L,
            settleStableMs = 70L,
            settleMaxMs = 400L,
            stepTimeoutMs = 1500L,
            retries = 0,
            webNoEffectMs = 600L,
            postCheckPollMs = 30L,
            postCheckTimeoutMs = 1500L,
            thumbPollMs = 100L,
            pauseCapMs = 80L,
            cheapVerify = true,
            allowOcr = false,
        )
    }
}

/** Runs steps through a [ScreenDriver]. Cancelling the calling coroutine aborts immediately (Stop button). */
class StepExecutor(
    internal val driver: ScreenDriver,
    private val pollMs: Long = 100,
    /** How long the screen must stay unchanged after an action before the next step runs. Skill replays use less. */
    private val settleStableMs: Long = 250,
    internal val aiStepRunner: (suspend (goal: String, screenSnapshot: String) -> Boolean)? = null,
    /** Live mode sets this to false: a tap that left the screen unchanged is reported as a note, not a failure (many pages never change their accessibility tree). */
    internal val failOnNoEffect: Boolean = true,
    /** Called with the element a TAP / HOLD / SET_TEXT really hit; Live mode uses it to learn reliable targets. */
    internal val onResolved: (suspend (Step, Match) -> Unit)? = null,
    /** Live mode: refuse to guess. A partial text match that fits several different elements, or typing with no field named while several fields are visible, fails with AMBIGUOUS instead of picking one. */
    internal val strict: Boolean = false,
    /** Reads the locally encrypted PIN/password on demand for [StepType.ENTER_PIN] (works offline with zero AI). */
    internal val secretProvider: (suspend () -> String?)? = null,
    /** Skill replays: do not abort on a stale dynamic [Step.expect] when the next step's target is already visible or the last step visibly changed the screen. */
    private val softExpect: Boolean = false,
    /** F1: wall clock in ms for the "screen cannot be read" streak. Tests pass a fake one. */
    internal val clock: () -> Long = { System.nanoTime() / 1_000_000L },
    /** F14 test replay: every learned expected result must really be seen (none of the [softExpect] passes). */
    private val requireProof: Boolean = false,
    /** F19: explicit lane profile (Fast or Slow). Null preserves default non-lane behavior. */
    internal val laneProfile: LaneProfile? = null,
    /** F19/F24: notified when a secure screen (FLAG_SECURE / HandOver) is detected during execution. */
    private val onSecureScreen: (() -> Unit)? = null,
) {
    /** Where the last TAP / LONG_PRESS / HOLD landed; used to compare the learned picture of that area. */
    internal var lastTap: Pair<Int, Int>? = null
    /** F15: the next step's target during [run]; seeing it is how a PIN step knows the PIN screen is behind us. */
    private var nextUp: Target? = null
    /** Set while a step runs: the next step's target, only when it was NOT on screen before this step acted. */
    private var awaited: Target? = null

    /** @return null on success, otherwise the failure message. */
    suspend fun run(steps: List<Step>, inputs: Map<String, String>, onEvent: (StepEvent) -> Unit = {}): String? {
        val vars = inputs.toMutableMap()
        val missing = InputTemplate.missing(steps, vars)
        if (missing.isNotEmpty()) return "Missing inputs: ${missing.joinToString()}"
        var skipNextOnFalse = false
        var errorPolicy = "abort"
        // Control blocks: match every opener with its closer once before running.
        val endIfAt = HashMap<Int, Int>(); val elseAt = HashMap<Int, Int>(); val elseOwner = HashMap<Int, Int>()
        val loopEnd = HashMap<Int, Int>(); val loopStart = HashMap<Int, Int>(); val counters = HashMap<Int, Int>()
        val openers = ArrayDeque<Int>()
        steps.forEachIndexed { i, s ->
            when (s.type) {
                StepType.IF, StepType.LOOP -> openers.addLast(i)
                StepType.ELSE -> openers.lastOrNull()?.let { elseAt[it] = i; elseOwner[i] = it }
                StepType.END_IF -> openers.removeLastOrNull()?.let { endIfAt[it] = i }
                StepType.END_LOOP -> openers.removeLastOrNull()?.let { loopEnd[it] = i; loopStart[i] = it }
                else -> {}
            }
        }
        val postPoll = laneProfile?.postCheckPollMs ?: 150L
        val postLimit = laneProfile?.postCheckTimeoutMs ?: 2500L
        val thumbPoll = laneProfile?.thumbPollMs ?: 400L
        var idx = 0
        while (idx < steps.size) {
            currentCoroutineContext().ensureActive()
            val raw = steps[idx]
            if (skipNextOnFalse) {
                skipNextOnFalse = false
                idx++
                continue
            }
            when (raw.type) {
                StepType.IF -> {
                    if (ScreenReadiness.conditionReadsScreen(raw.value)) {
                        // F1: on a screen that cannot be read every "is it there?" test answers "no" (and "!text" answers "yes"): never pick a branch on that.
                        val blocked = try { awaitReadableScreen(); null } catch (e: ScreenUnreadable) { e.message }
                        if (blocked != null) {
                            onEvent(StepEvent.Failed(idx, blocked)); onEvent(StepEvent.Finished)
                            return "Step ${idx + 1} (${raw.type.label}) failed: $blocked"
                        }
                    }
                    settleWait(900)   // never choose a branch on a screen that is still changing
                    if (conditionHolds(raw.value.orEmpty(), vars)) { idx++ } else { idx = (elseAt[idx] ?: endIfAt[idx] ?: (steps.size - 1)) + 1 }
                    continue
                }
                StepType.ELSE -> { idx = (endIfAt[elseOwner[idx] ?: idx] ?: idx) + 1; continue }
                StepType.END_IF -> { idx++; continue }
                StepType.LOOP -> {
                    val done = counters.getOrDefault(idx, 0)
                    val times = (raw.value?.trim()?.toIntOrNull() ?: 1).coerceIn(0, 100)
                    if (done >= times) { counters.remove(idx); idx = (loopEnd[idx] ?: idx) + 1 }
                    else { counters[idx] = done + 1; idx++ }
                    continue
                }
                StepType.END_LOOP -> { idx = loopStart[idx] ?: (idx + 1); continue }
                StepType.END -> { onEvent(StepEvent.Finished); return null }
                StepType.SET_VAR -> {
                    val kv = raw.value.orEmpty().split("=", limit = 2)
                    if (kv.size == 2 && kv[0].isNotBlank()) vars[kv[0].trim()] = kv[1].trim()
                    idx++; continue
                }
                else -> {}
            }
            val step = InputTemplate.apply(raw, vars)
            onEvent(StepEvent.Started(idx, step, describeStep(step)))
            try {
                lastTap = null
                nextUp = steps.getOrNull(idx + 1)?.let { InputTemplate.apply(it, vars) }?.target
                val note = runStep(
                    step = step,
                    vars = vars,
                    onSetSkipNext = { nextSkip -> skipNextOnFalse = nextSkip },
                    onSetErrorPolicy = { policy -> errorPolicy = policy },
                )
                // F15: a skipped step caused nothing, so there is no learned result to wait for.
                val skipped = note.startsWith(AlreadyDone.PREFIX)
                val want = step.pkgAfter.takeUnless { skipped }
                if (!want.isNullOrBlank()) {
                    var waited = 0L
                    while (driver.currentPackage() != want && waited < postLimit) { driver.pause(postPoll); waited += postPoll }
                    val now = driver.currentPackage()
                    if (now != want) throw StepFailure("After this step $want should be in front but ${now ?: "another screen"} is. It did not end where it did when it was learned.", acted = true)
                }
                val exp = step.expect.takeUnless { skipped }
                if (!exp.isNullOrBlank()) {
                    // What this step made appear when it was learned. Not seeing it means the app did not react the same way: stop here, do not carry on blind.
                    var waited = 0L
                    while (!Expect.holds(driver.root(), exp, driver.screenSize()) && waited < postLimit) { driver.pause(postPoll); waited += postPoll }
                    if (!Expect.holds(driver.root(), exp, driver.screenSize())) {
                        val nextStep = steps.getOrNull(idx + 1)?.let { InputTemplate.apply(it, vars) }
                        val nextTarget = nextStep?.target
                        val nextReady = softExpect && !requireProof && nextTarget != null &&
                            (!nextTarget.viewId.isNullOrBlank() || !nextTarget.text.isNullOrBlank() || !nextTarget.contentDesc.isNullOrBlank()) &&
                            driver.root()?.let { NodeFinder.find(it, nextTarget, driver.screenSize(), allowPosition = false) } != null
                        val lastStepOk = softExpect && !requireProof && nextStep == null && !note.contains("NOT confirmed")
                        if (!nextReady && !lastStepOk)
                            throw StepFailure("After this step \"$exp\" should be on screen but it is not. The app did not react the way it did when this was learned.", acted = true)
                    }
                }
                var unchecked = false
                // F14: a web step learned with a picture of its result (used when there is no expected text).
                val pic = step.thumb.takeUnless { skipped }
                val at = lastTap
                if (!pic.isNullOrBlank() && exp.isNullOrBlank() && at != null) {
                    var now = driver.regionThumb(at.first, at.second); var waited = 0L
                    while ((now == null || !RegionThumb.same(now, pic)) && waited < postLimit) {
                        driver.pause(thumbPoll); waited += thumbPoll; now = driver.regionThumb(at.first, at.second)
                    }
                    if (now == null || !RegionThumb.same(now, pic)) {
                        val nextTarget = steps.getOrNull(idx + 1)?.let { InputTemplate.apply(it, vars) }?.target
                        val nextReady = softExpect && !requireProof && nextTarget != null &&
                            (!nextTarget.viewId.isNullOrBlank() || !nextTarget.text.isNullOrBlank() || !nextTarget.contentDesc.isNullOrBlank()) &&
                            driver.root()?.let { NodeFinder.find(it, nextTarget, driver.screenSize(), allowPosition = false) } != null
                        // No screenshot at all cannot prove anything wrong in a normal run; a test must not pass on it.
                        if (!nextReady && (requireProof || now != null))
                            throw StepFailure(if (now == null) "The result of this step could not be checked (no screenshot here)."
                                else "After this step the screen does not look the way it did when this was learned.", acted = true)
                        unchecked = now == null && !nextReady && driver.visionBlocked()
                        if (unchecked) {
                            SpeedLog.setScreen(SpeedLog.Screen.SECURE)
                            onSecureScreen?.invoke()
                        }
                    }
                }
                onEvent(StepEvent.Done(idx, if (unchecked) "$note (unverified)" else note))
            } catch (e: CancellationException) {
                throw e
            } catch (e: StepFailure) {
                if (e is HandOver) {
                    SpeedLog.setScreen(SpeedLog.Screen.SECURE)
                    onSecureScreen?.invoke()
                }
                val following = steps.getOrNull(idx + 1)?.let { InputTemplate.apply(it, vars) }?.target
                if (e is HandOver && userDidStep(e, InputTemplate.apply(raw, vars).expect, following)) {
                    onEvent(StepEvent.Done(idx, "done by you (unverified)"))
                    idx++
                    continue
                }
                onEvent(StepEvent.Failed(idx, e.message ?: "Step failed", e.acted))
                if (e !is ScreenUnreadable && e !is HandOver && (errorPolicy == "continue" || errorPolicy == "skip_next")) {   // F1: an unreadable screen is never "skipped": the next step would fail the same way
                    if (errorPolicy == "skip_next") skipNextOnFalse = true
                    idx++
                    continue
                }
                onEvent(StepEvent.Finished)
                return "Step ${idx + 1} (${step.type.label}) failed: ${e.message}"
            }
            idx++
        }
        onEvent(StepEvent.Finished)
        return null
    }

    /**
     * F24: after a hand-over, waits for the user and returns true only when the tree shows the expected next screen (the step's
     * expected text, or the next step's target). With nothing to check, or when it is already there, the run stops instead.
     */
    private suspend fun userDidStep(e: HandOver, expect: String?, next: com.tarx.app.data.Target?): Boolean {
        val named = next?.takeIf { !it.viewId.isNullOrBlank() || !it.text.isNullOrBlank() || !it.contentDesc.isNullOrBlank() }
        if (expect.isNullOrBlank() && named == null) return false
        suspend fun there(root: UiNode): Boolean =
            if (!expect.isNullOrBlank()) Expect.holds(root, expect, driver.screenSize())
            else SecureScreen.find(root, named!!, driver.screenSize()) != null
        val start = driver.root()
        if (start != null && there(start)) return false
        val before = start?.signature()
        driver.tellUser(e.message.orEmpty().removePrefix("FAILED: "))
        return waitFor(SecureScreen.WAIT_MS) {
            val root = driver.root()
            if (root != null && root.signature() != before && there(root)) true else null
        } != null
    }

    /** IF conditions: "text" = visible on screen, "!text" = not visible, "name=value" = variable check. */
    private suspend fun conditionHolds(cond: String, vars: Map<String, String>): Boolean {
        val c = cond.trim()
        if (c.isEmpty()) return false
        if (c.contains('=') && !c.startsWith("!")) {
            val (k, v) = c.split("=", limit = 2).map { it.trim() }
            return vars[k] == v
        }
        val neg = c.startsWith("!")
        val q = c.removePrefix("!").trim()
        val root = driver.root()
        val visible = root != null && root.walk().any { n -> (n.text?.contains(q, true) == true) || (n.contentDesc?.contains(q, true) == true) }
        return if (neg) !visible else visible
    }

    /** Runs one step and logs how long it took (type and result only, never values). Filter logcat for "TarxTiming". */
    suspend fun runStep(
        step: Step,
        vars: MutableMap<String, String> = mutableMapOf(),
        onSetSkipNext: (Boolean) -> Unit = {},
        onSetErrorPolicy: (String) -> Unit = {},
    ): String {
        val t0 = System.nanoTime()
        var ok = false
        var verdict = "FAILED"
        SpeedLog.nextStep()
        SpeedLog.setScreen(screenKind())
        try {
            return runStepUntimed(step, vars, onSetSkipNext, onSetErrorPolicy).also { if (zoomWanted) repairZoom(doubleTap = step.type != StepType.SET_TEXT) }.let { r -> zoomNote?.let { zoomNote = null; "$r ($it)" } ?: r }.also { ok = true; verdict = verdictOf(it) }
        } catch (e: ScreenUnreadable) {
            if (e.tarxInFront) SpeedLog.setScreen(SpeedLog.Screen.OWN)
            throw e
        } finally {
            awaited = null
            val ms = (System.nanoTime() - t0) / 1_000_000
            SpeedLog.record(SpeedLog.Stage.TOTAL, ms, verdict)
            println("TarxTiming step=${step.type} ms=$ms ok=$ok strict=$strict lane=${laneProfile?.label ?: "default"}")
        }
    }

    private suspend fun runStepUntimed(
        step: Step,
        vars: MutableMap<String, String>,
        onSetSkipNext: (Boolean) -> Unit,
        onSetErrorPolicy: (String) -> Unit,
    ): String {
        var last = "unknown error"
        var acted = false
        if (ScreenReadiness.needsScreen(step.type)) SpeedLog.measure(SpeedLog.Stage.PREFLIGHT) { requireReadableScreen() }   // F1: Tarx in front: fail now, before any retry or wait
        // F19/F24: secure screens are hard-locked to Always Slow; never run a Fast step on a known secure screen.
        if (laneProfile?.fast == true && ScreenReadiness.needsScreen(step.type)) {
            val pkg = driver.currentPackage()
            if (!pkg.isNullOrBlank() && VisionState.known(pkg) == true) {
                SpeedLog.setScreen(SpeedLog.Screen.SECURE)
                onSecureScreen?.invoke()
                throw StepFailure("Secure screen detected; Fast lane is locked off here", acted = false)
            }
        }
        if (ScreenReadiness.needsScreen(step.type)) {
            BrowserGuard.lost(driver.currentPackage(), driver.root())?.let { throw StepFailure(it, acted = true) }   // acted: never retried
        }
        if (ScreenReadiness.needsScreen(step.type)) ScreenRules.onSight(driver)
        zoomWanted = ScreenRules.zoomAfter(step)
        if (zoomWanted) noteNormalZoom()
        alreadyDone(step)?.let { return AlreadyDone.PREFIX + it }
        awaited = nextUp?.takeIf { t ->
            step.type in NEXT_AWARE && (!t.viewId.isNullOrBlank() || !t.text.isNullOrBlank() || !t.contentDesc.isNullOrBlank()) &&
                driver.root()?.let { NodeFinder.find(it, t, driver.screenSize(), allowPosition = false) } == null
        }
        repeat(step.retries.coerceAtLeast(0) + 1) { attempt ->
            currentCoroutineContext().ensureActive()
            try { return attemptStep(step, vars, onSetSkipNext, onSetErrorPolicy) } catch (e: ScreenUnreadable) { throw e } catch (e: HandOver) { throw e } catch (e: StepFailure) { last = e.message ?: last; acted = e.acted }
            if (acted) throw StepFailure(last, true)   // the tap/swipe/back already happened: repeating it would double-tap or go back twice
            // A pop-up or screen the user wrote an "ON <text> => TAP <label>" rule for is dealt with, then the same step runs again at once.
            if (ScreenReadiness.needsScreen(step.type) && ScreenRules.handle(driver)) {
                try { return attemptStep(step, vars, onSetSkipNext, onSetErrorPolicy) } catch (e: ScreenUnreadable) { throw e } catch (e: HandOver) { throw e } catch (e: StepFailure) { last = e.message ?: last; acted = e.acted }
                if (acted) throw StepFailure(last, true)
            }
            if (attempt < step.retries) react(400)
        }
        if (AccuracyFlag.on) recover(step, last) { attemptStep(step, vars, onSetSkipNext, onSetErrorPolicy) }?.let { return it }
        // Renamed or moved element: use the same one Tarx has seen before in this app, and save the repair.
        if (!last.startsWith("AMBIGUOUS") && !last.startsWith("FAILED")) SelfHeal.heal(driver, step, strict)?.let { return it }
        // Self-healing attempt: if targeting a missing node, search by label across all screen text
        val t = step.target
        val label = t?.text?.takeIf { it.isNotBlank() } ?: t?.contentDesc?.takeIf { it.isNotBlank() }
        // Strict (Live) mode never takes this substring fallback: locate() already searched exact, partial and OCR matches, and this would just pick the first hit.
        if (label != null && !strict && !last.startsWith("AMBIGUOUS") && !last.startsWith("FAILED")) {   // FAILED = the last-moment hit test refused: do not tap it another way
            val root = driver.root()
            val match = root?.walk()?.firstOrNull { n ->
                n.visible && n.bounds.area > 0 && ((n.text?.contains(label, true) == true) || (n.contentDesc?.contains(label, true) == true))
            }
            if (match != null) {
                val ok = when (step.type) {
                    StepType.TAP -> match.click() || driver.tapAt(match.bounds.cx, match.bounds.cy)
                    StepType.LONG_PRESS -> match.longClick() || driver.longPressAt(match.bounds.cx, match.bounds.cy)
                    else -> false
                }
                if (ok) return "${step.type.label} via self-healing fallback"
            }
        }
        throw StepFailure(last)
    }

    /** F18: the result word logged for a finished step. A tap that "did not visibly change" the screen is UNCONFIRMED, never CONFIRMED. */
    private fun verdictOf(result: String): String =
        if (result.contains("NOT confirmed", true) || result.contains("did not visibly change", true)) "UNCONFIRMED" else "CONFIRMED"

    /** F18: native / web / secure for the screen field of the timing lines. "own" is set when the step fails with ScreenUnreadable. */
    private suspend fun screenKind(): String = runCatching {
        val rawPkg = driver.currentPackage() ?: ""
        if (rawPkg.isNotBlank() && VisionState.known(rawPkg) == true) return SpeedLog.Screen.SECURE
        val pkg = rawPkg.lowercase()
        if (ScreenIndex.hasWebView || listOf("chrome", "browser", "firefox", "brave", "edge", "opera", "webview").any { pkg.contains(it) }) SpeedLog.Screen.WEB else SpeedLog.Screen.NATIVE
    }.getOrDefault(SpeedLog.Screen.NATIVE)

    /** F15: why [step] needs nothing doing, or null to run it. Only LAUNCH, OPEN_URL, toggles and ENTER_PIN can say yes. */
    private suspend fun alreadyDone(step: Step): String? = when (step.type) {
        StepType.LAUNCH -> step.value?.takeIf { !it.startsWith("shortcut:") && !driver.ownAppInFront() && driver.currentPackage() == it }
            ?.let { "$it is already open." }
        StepType.OPEN_URL -> step.value?.takeIf { url ->
            val pkg = driver.currentPackage()
            !driver.ownAppInFront() && (step.appPkg.isNullOrBlank() || step.appPkg == pkg) && AlreadyDone.urlOpen(driver.root(), url)
        }?.let { "$it is already open, so the page was not reloaded." }
        StepType.TAP -> if (step.mode.equals("double", true)) null else step.toggleOn?.let { switchDone(step, it) } ?: wordDone(step)
        StepType.ENTER_PIN -> pinDone()
        else -> null
    }

    private suspend fun switchDone(step: Step, want: Boolean): String? {
        var on: Boolean? = null
        waitForScreen(step.timeoutMs) { root -> on = AlreadyDone.switchState(root, step.target, driver.screenSize()); on }
        // Tapping a switch whose state is unknown could undo it.
        val now = on ?: throw StepFailure("FAILED: the switch could not be read, so it was not tapped (it may already be ${if (want) "ON" else "OFF"}).")
        return if (now == want) "the switch is already ${if (want) "ON" else "OFF"}. Nothing was tapped." else null
    }

    /** "Unlock editor" when the screen offers only "Lock editor". Also stops the substring match tapping "Unlock" for "Lock". */
    private suspend fun wordDone(step: Step): String? {
        val label = AlreadyDone.label(step)
        if (label.isBlank() || ToggleState.wordState(driver.root(), label, driver.screenSize()) == null) return null
        settleWait(900)
        val seen = waitFor(minOf(step.timeoutMs, 2500L)) {
            ToggleState.wordState(driver.root(), label, driver.screenSize())?.takeIf { it.offersAsked || it.offersOppositeSame != null }
        } ?: return null
        return if (seen.offersAsked) null
        else "the screen offers \"${seen.offersOppositeSame}\", so it is already ${seen.done}. Nothing was tapped."
    }

    /** Past the PIN screen: the next step's target is there and nothing is waiting for a PIN. */
    private suspend fun pinDone(): String? {
        val next = nextUp ?: return null
        var seen = 0
        repeat(3) {
            val root = driver.root() ?: return null
            if (AlreadyDone.passwordField(root) || AlreadyDone.pinWords(root) || !AlreadyDone.visible(root, next, driver.screenSize())) return null
            // A keypad whose next step is its own OK key is still the PIN screen, whatever it is titled.
            if (AlreadyDone.keypadWithOk(root, next)) return null
            seen++
            driver.pause(200)
        }
        return if (seen == 3) "no PIN is being asked for and the next step is ready. The PIN was not typed." else null
    }

    private fun hasVisibleLoader(root: UiNode?): Boolean {
        if (root == null) return false
        return root.walk().any { n ->
            if (!n.visible || n.bounds.area <= 0) return false
            val cls = n.className?.substringAfterLast('.') ?: ""
            if (cls.contains("Seek", true) || cls.contains("Slider", true)) return false
            if (cls.contains("ProgressBar", true)) return true
            if (!n.editable && !n.clickable) {
                val l = (n.text ?: n.contentDesc ?: "").trim().lowercase()
                if (l == "loading" || l == "loading..." || l == "please wait" || l == "please wait..." || l == "searching..." || l == "fetching...") return true
            }
            false
        }
    }

    /** F16: UI-event-quiet window. Continue once no UI event has arrived for this long (and the tree is stable). */
    private val quietMs: Long = 90
    /** F19: active poll step, quiet window and stable window driven by [laneProfile] when present. */
    internal val effectivePollMs: Long get() = laneProfile?.pollMs ?: minOf(pollMs, 35L)
    private val effectiveQuietMs: Long get() = SettleTime.ms   // still for 100 ms, longer after failed steps
    private val effectiveSettleStableMs: Long get() = laneProfile?.settleStableMs ?: settleStableMs
    /** F16: set when the last settleWait had to extend its allowance for a loader, so it can be reported. */
    @Volatile var lastSettleNote: String? = null
        private set

    /**
     * A pause after an action that ends as soon as the screen has reported a change and then been still for a moment.
     * [maxMs] is only the ceiling, for when nothing is reported (or the phone gives no events): then it pauses as before.
     */
    internal suspend fun react(maxMs: Long) {
        val began = System.currentTimeMillis()
        val cap = if (driver.turbo) maxOf(maxMs / 5, 20L) else maxOf(maxMs * 7 / 10, 20L)
        var waited = 0L
        while (waited < cap) {
            currentCoroutineContext().ensureActive()
            val ev = driver.lastUiEventMs()
            if (ev >= began - REACT_SLACK_MS && System.currentTimeMillis() - ev >= REACT_QUIET_MS) return
            driver.pause(10); waited += 10
        }
    }

    internal suspend fun settleWait(maxMs: Long = 900) {
        val cap = when {
            laneProfile == null -> maxMs
            maxMs <= 900L -> minOf(maxMs, laneProfile.settleMaxMs)
            laneProfile.fast -> minOf(maxMs, laneProfile.settleMaxMs * 2)
            else -> maxMs
        }
        val t0 = System.nanoTime()
        // after a failed step the longer still time must fit inside the cap
        try { settleWaitImpl(if (SettleTime.ms > 100L) maxOf(cap, SettleTime.ms * 3) else cap) } finally { SpeedLog.record(SpeedLog.Stage.WAIT, (System.nanoTime() - t0) / 1_000_000, lastSettleNote?.let { "LOADER" }) }
    }

    private suspend fun settleWaitImpl(maxMs: Long) {
        lastSettleNote = null
        if (driver.turbo && maxMs <= 900) return   // turbo steps: act on the next step at once (explicit Wait-until timeouts still apply)
        var curRoot = driver.root()
        var prev = curRoot?.signature()
        var prevEv = driver.lastUiEventMs()
        val eventsWork = prevEv > 0L   // driver exposes UI events: use the lane's quiet window instead of a fixed stable time
        var sawLoader = hasVisibleLoader(curRoot)
        var stable = 0L
        var elapsed = 0L
        var seenAt: Bounds? = null; var held = 0
        val step = effectivePollMs
        val targetQuiet = effectiveQuietMs
        val targetStable = effectiveSettleStableMs
        while (elapsed < (if (sawLoader) maxOf(maxMs, 3500L) else maxMs)) {
            currentCoroutineContext().ensureActive()
            driver.pause(step)
            elapsed += step
            curRoot = driver.root()
            val loading = hasVisibleLoader(curRoot)
            if (loading) sawLoader = true
            val cur = curRoot?.signature()
            val curEv = driver.lastUiEventMs()
            // The next thing to act on has appeared and stopped moving: no need to wait for ads or animations elsewhere.
            awaited?.let { t ->
                val at = curRoot?.let { NodeFinder.find(it, t, driver.screenSize(), allowPosition = false) }?.node?.bounds
                held = if (at != null && at == seenAt) held + 1 else 0
                seenAt = at
                if (held >= 2) return
            }
            if (!loading && cur != null && cur == prev && curEv == prevEv) {   // an unreadable screen (null) is never "stable"
                stable += step
                val quiet = if (eventsWork) (System.currentTimeMillis() - curEv) >= targetQuiet && stable >= step else stable >= targetStable
                if (quiet) { if (sawLoader) lastSettleNote = "waited ${elapsed} ms for a loader"; return }
            } else {
                stable = 0L
                prev = cur
                prevEv = curEv
            }
        }
        if (sawLoader) lastSettleNote = "loader still visible after ${elapsed} ms"
    }

    /**
     * Enters the locally saved encrypted PIN/password without AI: works on both standard Android password fields
     * and custom UPI / banking numeric keypads (0-9 + confirm/tick), never logging or returning the secret.
     */
    internal companion object {
        private val NEXT_AWARE = setOf(StepType.TAP, StepType.SUBMIT, StepType.OPEN_URL, StepType.WEB_SEARCH, StepType.LAUNCH)
        private const val REACT_SLACK_MS = 30L
        private const val REACT_QUIET_MS = 50L
        internal val BROWSER_HINTS = listOf("chrome", "browser", "firefox", "brave", "edge", "opera", "webview", "duckduckgo", "vivaldi", "samsung.android.app.sbrowser")
        /** Normal text size per site, shared because a new executor is made for each AI action. */
        @Volatile internal var zoomBaselines = PageZoom.Baselines()
        const val PIN_GAP_MS = 20_000L
        @Volatile var lastPinAt = 0L
    }

    /**
     * One scroll. Tries directional accessibility scroll first when applicable, then automatically falls back to a
     * safe-margin finger swipe (fixing WebViews, Chrome, Compose, Flutter, maps and custom lists where ACTION_SCROLL fails).
     */
    /** How far the last plain scroll really went, as a percentage of the screen (-1 = not measured, 100 = a full screen or more). */
    internal var lastScrollPct = -1
    /** True when the last scroll was a full-page swipe in a short-video feed (Reels, Shorts, TikTok), where one swipe = one video. */
    internal var lastPager = false

    /** One quick full-page flick for a short-video feed, left of the like/comment/share column, so the pager snaps to the next video instead of settling back. */
    internal suspend fun reelPage(dir: String, w: Int, h: Int, strong: Boolean): Boolean {
        val fwd = dir == "down" || dir == "right"
        val x = (w * 0.42f).toInt()
        val near = if (strong) 0.14f else 0.24f
        val far = if (strong) 0.86f else 0.78f
        val y1 = (h * (if (fwd) far else near)).toInt()
        val y2 = (h * (if (fwd) near else far)).toInt()
        return driver.swipeBy(x, y1, x, y2, if (strong) 150L else 220L)
    }

    /** Visible texts that appear once, with their centre along the scroll axis: the same text before and after shows how far the page moved. */
    internal fun textPos(root: UiNode?, vertical: Boolean): Map<String, Int> {
        val out = HashMap<String, Int>(); val dup = HashSet<String>()
        root?.walk()?.filter { it.visible }?.forEach { n ->
            val s = (n.text ?: n.contentDesc)?.trim()?.lowercase()?.takeIf { it.length in 2..80 } ?: return@forEach
            if (s in out || s in dup) { out.remove(s); dup += s } else out[s] = if (vertical) n.bounds.cy else n.bounds.cx
        }
        return out
    }

    internal fun textSet(root: UiNode?): Set<String> =
        root?.walk()?.filter { it.visible }?.mapNotNull { (it.text ?: it.contentDesc)?.trim()?.lowercase()?.takeIf { s -> s.length in 2..80 } }?.take(300)?.toSet() ?: emptySet()

    internal fun sameContent(a: Set<String>, b: Set<String>): Boolean {
        if (a.size < 4 || b.size < 4) return false   // too little text to tell (maps, canvases, video): trust the signature
        val inter = a.count { it in b }
        return inter.toDouble() / (a.size + b.size - inter) >= 0.9
    }

    /** Waits until two reads 60 ms apart agree, so the scroll animation has really ended (max [maxMs]). Uses real pauses, never the turbo shortcut. */
    internal suspend fun scrollSettle(maxMs: Long = 700) {
        var prev = driver.root()?.signature(); var waited = 0L; var calm = 0
        while (waited < maxMs) {
            currentCoroutineContext().ensureActive()
            driver.pause(60); waited += 60
            val cur = driver.root()?.signature()
            if (cur == prev) { if (++calm >= 2) return } else { calm = 0; prev = cur }
        }
    }

    internal fun visibleText(root: UiNode?, q: String) = root?.walk()?.any { n -> n.visible && ((n.text?.contains(q, true) == true) || (n.contentDesc?.contains(q, true) == true)) } == true

    // ---- F20: page zoom guard --------------------------------------------------------------------

    private var zoomNote: String? = null

    /** True while the running step has a "check zoom after" rule. Nothing about zoom is looked at otherwise. */
    internal var zoomWanted = false

    /** Before a step with a zoom rule: note the normal text size, so the page can be put back to exactly that. Only looks. */
    private suspend fun noteNormalZoom() {
        val pkg = driver.currentPackage() ?: return
        if (BROWSER_HINTS.none { pkg.lowercase().contains(it) }) return
        val root = driver.root() ?: return
        val (w, h) = driver.screenSize()
        val look = PageZoom.look(root, w, h); val site = PageZoom.siteKey(pkg, root)
        if (PageZoom.fault(look, zoomBaselines.get(site), h) == PageZoom.Fault.NONE) zoomBaselines.remember(site, look)
    }

    /** The typing field went missing on a step whose zoom the user asked to check. Never fails the step. */
    /**
     * Accuracy mode: nothing was done yet, so clear what commonly gets in the way and try the same named step again.
     * Never for guessed positions, appending text, ambiguous names or passwords.
     */
    private suspend fun recover(step: Step, why: String, again: suspend () -> String): String? {
        if (step.type !in setOf(StepType.TAP, StepType.LONG_PRESS, StepType.HOLD, StepType.SET_TEXT)) return null
        val t = step.target ?: return null
        if (t.text.isNullOrBlank() && t.contentDesc.isNullOrBlank() && t.viewId.isNullOrBlank()) return null
        if (step.mode.equals("append", true) || why.startsWith("AMBIGUOUS") || why.contains("password", true)) return null
        for (name in listOf("closed the keyboard", "reset the zoom", "scrolled down", "scrolled up")) {
            currentCoroutineContext().ensureActive()
            val fixed = when (name) {
                "closed the keyboard" -> driver.keyboardTop() < driver.screenSize().second && driver.back()
                "reset the zoom" -> { repairZoom(doubleTap = false); true }
                "scrolled down" -> scrollOnce("down", null, false)
                else -> scrollOnce("up", null, false) && scrollOnce("up", null, false)
            }
            if (!fixed) continue
            react(400)
            try { return again() + " (recovered: $name)" }
            catch (e: ScreenUnreadable) { throw e } catch (e: HandOver) { throw e }
            catch (e: StepFailure) { if (e.acted) throw e }
        }
        return null
    }

    internal suspend fun repairZoom(doubleTap: Boolean) {
        try { fixPage(doubleTap)?.let { zoomNote = it } }
        catch (e: kotlin.coroutines.cancellation.CancellationException) { throw e }
        catch (e: Exception) { /* the step's own result stands */ }
    }

    internal suspend fun tapLabel(vararg labels: String): Boolean {
        repeat(6) {
            val root = driver.root()
            val hit = root?.walk()?.firstOrNull { n -> labels.any { l -> n.text.equals(l, true) || n.contentDesc.equals(l, true) } }
            if (hit != null && (hit.click() || driver.tapAt(hit.bounds.cx, hit.bounds.cy))) return true
            driver.pause(150)
        }
        return false
    }

    /** F1: fails fast instead of waiting out the whole timeout when Tarx is in front. One cheap check, plus a short grace only if it says "Tarx". */
    private suspend fun requireReadableScreen() {
        if (ScreenReadiness.tarxStaysInFront({ driver.ownAppInFront() }, { driver.pause(it) })) throw ScreenUnreadable(ScreenReadiness.Why.TARX_IN_FRONT)
    }

    /** F1: the reason the screen could not be read, decided at the moment the empty-read streak is over. */
    internal suspend fun unreadableError(): ScreenUnreadable =
        ScreenUnreadable(if (driver.ownAppInFront()) ScreenReadiness.Why.TARX_IN_FRONT else ScreenReadiness.Why.UNREADABLE)

    /** F1: like [waitFor], but hands [check] a readable root and gives up early when the screen stays unreadable. */
    private suspend fun <T : Any> waitForScreen(timeoutMs: Long, check: suspend (UiNode) -> T?): T? {
        val emptyReads = ScreenReadiness.NullStreak()
        return waitFor(timeoutMs) {
            val root = SpeedLog.measure(SpeedLog.Stage.TREE_READ) { driver.root() }
            if (emptyReads.seen(root != null, clock())) throw unreadableError()
            if (root == null) null else check(root)
        }
    }

    /** F1: returns once a screen can be read; throws [ScreenUnreadable] if Tarx is in front or nothing readable appears. */
    internal suspend fun awaitReadableScreen() {
        requireReadableScreen()
        val emptyReads = ScreenReadiness.NullStreak()
        while (true) {
            currentCoroutineContext().ensureActive()
            if (driver.root() != null) return
            if (emptyReads.seen(false, clock())) throw unreadableError()
            driver.pause(effectivePollMs)
        }
    }

    /** F24: the "#number" element the caller has just re-checked on the current tree (label and bounds). */
    var checkedElement: com.tarx.app.data.Target? = null

    /**
     * A taught tap whose element is already cached, unchanged and exactly as learned: no new screen read.
     * Anything less certain (changed screen, repeats, risky words, strict mode) takes the careful path.
     */
    private suspend fun fromHotCache(step: Step, t: com.tarx.app.data.Target): Match? {
        if (t.nth != null || step.mode != null || (step.type != StepType.TAP && step.type != StepType.LONG_PRESS && step.type != StepType.HOLD)) return null
        val snap = ScreenIndex.snapshot
        // A ticking clock only makes the read "dirty"; a scroll or a new window makes it unusable.
        val dirty = ScreenIndex.dirty
        // Movement elsewhere (a ticker, a banner) does not reject the element: it is re-read and re-checked below.
        val changed = dirty || ScreenIndex.stamp.moved(snap.mark)
        if (!snap.complete || snap.pkg != driver.currentPackage()) return null
        // By name ("tap Send"): the RAM name index built with the snapshot answers without walking the tree. It says
        // AMBIGUOUS (negative) when two different elements fit, and the hit must really carry the words that were asked.
        val said = t.text?.takeIf { it.isNotBlank() } ?: t.contentDesc?.takeIf { it.isNotBlank() }
        val n = snap.nodes.singleOrNull {
            it.clickable && it.target.viewId == t.viewId && it.target.text == t.text && it.target.contentDesc == t.contentDesc
        } ?: said?.takeIf { t.viewId.isNullOrBlank() }?.let { q ->
            snap.nodes.getOrNull(snap.names.find(q, sameNameOnly = true))
                ?.takeIf { it.clickable && (it.label.equals(q, true) || it.target.contentDesc.equals(q, true)) }
        } ?: return null
        // Strict (Live and saved skills): the cache may only answer when no other element, tappable or not, carries the same words.
        if (strict && snap.nodes.count { o ->
                (!t.text.isNullOrBlank() && (o.target.text.equals(t.text, true) || o.target.contentDesc.equals(t.text, true))) ||
                    (!t.contentDesc.isNullOrBlank() && (o.target.contentDesc.equals(t.contentDesc, true) || o.target.text.equals(t.contentDesc, true)))
            } > 1) return null
        if (LabelMatch.risky(n.label)) return null
        if (changed) {
            val svc = TarxAccessibilityService.instance ?: return null
            if (said == null || LiveTap.ambiguous(svc, said)) return null
        }
        val node = n.handle?.fresh()?.takeIf { it.visible && it.enabled && (!changed || ScreenReader.labelOf(it).first == n.label) } ?: return null
        return Match(node, node.bounds.cx, node.bounds.cy, "hot cache")
    }

    /** A button whose exact words are in the latest screenshot text. Never for pay, send or delete buttons. */
    private fun textOnScreen(label: String): Match? {
        if (LabelMatch.risky(label)) return null
        val line = ScreenIndex.findLocal(label)?.takeIf { it.idx < 0 && ScreenIndex.normalizeKey(it.label) == ScreenIndex.normalizeKey(label) } ?: return null
        return Match(null, line.cx, line.cy, "on-screen text (OCR)")
    }

    private fun moneyOrSecret(root: UiNode, label: String?): Boolean {
        val texts = root.walk().flatMap { listOfNotNull(it.text, it.contentDesc).asSequence() }.toList()
        val money = Regex("(?i)\\b(pay|paying|payment|upi|bank|transfer|send money|checkout|recharge)\\b|₹")
        return root.walk().any { it.password } || SecureScreen.asksPin(texts) || texts.any { money.containsMatchIn(it) } ||
            (label != null && LabelMatch.risky(label))
    }

    internal suspend fun locate(step: Step): Match {
        val t = step.target ?: throw StepFailure("This step has no target")
        val hasSemantic = !t.viewId.isNullOrBlank() || !t.text.isNullOrBlank() || !t.contentDesc.isNullOrBlank()
        val ocrAllowed = laneProfile?.allowOcr != false
        if (hasSemantic) {
            fromHotCache(step, t)?.let { return it }
            val readLabel = t.text?.takeIf { it.isNotBlank() } ?: t.contentDesc?.takeIf { it.isNotBlank() }
            val began = clock()
            var popupChecked = false
            val found = try {
                waitForScreen(step.timeoutMs) { root ->
                    val hit = NodeFinder.find(root, t, driver.screenSize(), allowPosition = false)
                        // Not in the tree but already read off this screen: tap it now, not after the whole timeout.
                        ?: if (ocrAllowed && readLabel != null) textOnScreen(readLabel) else null
                    // Still missing after a moment: a pop-up may be covering it. Clear it now, not after the whole timeout.
                    if (hit == null && !popupChecked && clock() - began >= 700L) { popupChecked = true; ScreenRules.handle(driver) }
                    hit
                }
            } catch (e: ScreenUnreadable) {
                // F1: no readable window. A screenshot may still show the label, unless Tarx itself is in front or Fast lane forbids OCR.
                if (ocrAllowed && !e.tarxInFront && readLabel != null) driver.ocrFind(readLabel)?.let { (x, y) -> return Match(null, x, y, "on-screen text (OCR)") }
                if (!e.tarxInFront && driver.visionBlocked()) throw HandOver("Nothing on it can be read.")
                throw e
            }
            found?.let { m ->
                // F24: a partial or repeated label is fine to resolve from a picture, never on a screen that blocks one.
                val root0 = driver.root()
                val unique = root0?.let { SecureScreen.find(it, t, driver.screenSize()) }
                if ((unique == null || unique.bounds != m.node?.bounds) && driver.visionBlocked())
                    throw HandOver("${t.describe()} is not one clearly labelled element here, so nothing was tapped.")
                if (strict && m.how != "position") {
                    val root = driver.root()
                    if (root != null) Guards.AmbiguityGuard.partialCandidates(root, t, driver.screenSize())
                        ?.let { throw StepFailure(Guards.AmbiguityGuard.message(t.text?.takeIf { q -> q.isNotBlank() } ?: t.contentDesc.orEmpty(), it)) }
                }
                return m
            }
            // Last resort: the text may be drawn without an accessibility node (canvas, game, web view). Skipped in Fast lane (no screenshots).
            val label = t.text?.takeIf { it.isNotBlank() } ?: t.contentDesc?.takeIf { it.isNotBlank() }
            if (ocrAllowed && label != null) driver.ocrFind(label)?.let { (x, y) -> return Match(null, x, y, "on-screen text (OCR)") }
            if (driver.visionBlocked()) {
                // Do it ourselves first: the element may only be off screen.
                for (dir in listOf("down", "down", "up", "up", "up", "up")) {
                    if (!scrollOnce(dir, null, false)) continue
                    val root = driver.root() ?: continue
                    SecureScreen.find(root, t, driver.screenSize())?.let { return Match(it, it.bounds.cx, it.bounds.cy, "found by scrolling") }
                }
                // Then the taught position, except where a wrong tap costs money or exposes a secret.
                val root = driver.root()
                if (root != null && !strict && t.relX != null && t.relY != null && !moneyOrSecret(root, label)) {
                    NodeFinder.find(root, t, driver.screenSize(), allowPosition = true)?.let { return it }
                }
                throw HandOver("I could not find ${t.describe()} after scrolling.")
            }
            // Replay fallback: if a learned target's dynamic label changed (e.g. feed/video title) but coordinates were saved, use them once the screen is settled.
            if (!strict && t.relX != null && t.relY != null) {
                settleWait(1500)
                val root = driver.root()
                if (root != null) NodeFinder.find(root, t, driver.screenSize(), allowPosition = true)?.let { return it }
            }
            throw StepFailure("Could not find ${t.describe()} within ${step.timeoutMs} ms")
        }
        // F24: coordinates are a guess on a screen that cannot be seen. Only an element just re-checked on this tree passes.
        if (t != checkedElement && driver.visionBlocked()) throw HandOver("A remembered position is never tapped here.")
        // Position-only target: wait for in-flight loading/transitions to settle before tapping coordinates.
        if (!strict || softExpect) settleWait(2000)
        waitForScreen(step.timeoutMs) { root -> NodeFinder.find(root, t, driver.screenSize(), allowPosition = true) }?.let { return it }
        throw StepFailure("Could not find ${t.describe()} within ${step.timeoutMs} ms")
    }

    /** Polls [check] until it returns a non-null/true value or the timeout passes. */
    internal suspend fun <T : Any> waitFor(timeoutMs: Long, check: suspend () -> T?): T? {
        var waited = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val ev0 = driver.lastUiEventMs()
            val r = check()
            if (r != null && r != false) return r
            if (waited >= timeoutMs) return null
            // Wake as soon as the screen reports a change (min 20 ms apart), so a tap lands the moment its result has loaded.
            val st = effectivePollMs
            var slept = 0L
            while (slept < st) { driver.pause(10); slept += 10; if (slept >= 20L && ev0 > 0L && driver.lastUiEventMs() != ev0) break }
            waited += slept
        }
    }
}