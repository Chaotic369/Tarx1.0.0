package com.tarx.app.executor

import com.tarx.app.ui.MainActivity
import android.util.Log
import android.os.SystemClock
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.tarx.app.TarxApp
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/** Wraps AccessibilityNodeInfo as UiNode. Children are read lazily. */
class RealNode(private val n: AccessibilityNodeInfo, private val ctx: Context? = null) : UiNode {
    override val viewId get() = n.viewIdResourceName
    override val text get() = n.text?.toString()
    override val contentDesc get() = n.contentDescription?.toString()
    override val hint: String? get() = (if (Build.VERSION.SDK_INT >= 26) n.hintText?.toString() else null)?.takeIf { it.isNotBlank() }
        ?: if (Build.VERSION.SDK_INT >= 28) n.tooltipText?.toString() else null
    override val bounds: Bounds get() { val r = Rect(); n.getBoundsInScreen(r); return SafeArea.visiblePart(Bounds(r.left, r.top, r.right, r.bottom)) }
    override val editable get() = n.isEditable
    override val password get() = n.isPassword
    override val scrollable get() = n.isScrollable
    // Read once per snapshot: every getChild() is a call into the other app, and one step walks the tree many times.
    override val children: List<UiNode> by lazy(LazyThreadSafetyMode.PUBLICATION) { (0 until n.childCount).mapNotNull { n.getChild(it)?.let { c -> RealNode(c, ctx) } } }
    override val className get() = n.className?.toString()
    override val clickable get() = n.isClickable
    override val longClickable get() = n.isLongClickable
    override val checked: Boolean? get() = if (n.isCheckable) n.isChecked else null
    override val selected get() = n.isSelected
    override val focused get() = n.isFocused
    override val enabled get() = n.isEnabled
    override val visible get() = n.isVisibleToUser
    override val showingHint get() = Build.VERSION.SDK_INT >= 26 && n.isShowingHintText
    override val canScrollFwd get() = n.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD }
    override val canScrollBack get() = n.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD }
    override val canScrollUp get() = n.actionList.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id || it.id == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD }
    override val canScrollDown get() = n.actionList.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id || it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD }
    override val canScrollLeft get() = n.actionList.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id }
    override val canScrollRight get() = n.actionList.any { it.id == AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id }
    override fun selectRange(start: Int, end: Int): Boolean {
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return n.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, start); putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, end)
        })
    }
    override fun fresh(): UiNode? = if (n.refresh()) RealNode(n, ctx) else null
    override fun copy() = n.performAction(AccessibilityNodeInfo.ACTION_COPY)
    override fun cut() = n.performAction(AccessibilityNodeInfo.ACTION_CUT).also { if (it) ScreenIndex.invalidate() }
    override fun paste() = n.performAction(AccessibilityNodeInfo.ACTION_PASTE).also { if (it) ScreenIndex.invalidate() }
    private fun clickableAncestor(): AccessibilityNodeInfo? {
        var c: AccessibilityNodeInfo? = n
        var depth = 0
        while (c != null && !c.isClickable && c.actionList.none { it.id == AccessibilityNodeInfo.ACTION_CLICK } && depth++ < 4) c = c.parent
        val anc = c?.takeIf { (it.isClickable || it.actionList.any { a -> a.id == AccessibilityNodeInfo.ACTION_CLICK }) && (it == n || !it.isScrollable) }
            ?: return null
        if (anc == n) return anc
        // Guard against clicking a large parent card/row (e.g. YouTube card or Settings row with separate toggle/3-dot controls):
        // only promote to ancestor ACTION_CLICK if its area is tightly bound to the matched child and has no sibling click targets.
        val nr = Rect(); n.getBoundsInScreen(nr)
        val ar = Rect(); anc.getBoundsInScreen(ar)
        val nArea = (nr.width().coerceAtLeast(1).toLong() * nr.height().coerceAtLeast(1).toLong())
        val aArea = (ar.width().coerceAtLeast(1).toLong() * ar.height().coerceAtLeast(1).toLong())
        if (aArea > maxOf(nArea * 5L / 2L, 140_000L)) return null
        var clickableChildren = 0
        for (i in 0 until anc.childCount) {
            val ch = anc.getChild(i) ?: continue
            if (ch.isVisibleToUser && (ch.isClickable || ch.isCheckable)) clickableChildren++
            if (clickableChildren > 1) return null
        }
        return anc
    }
    override val hasClickableAncestor: Boolean get() = clickableAncestor() != null
    private fun longClickableAncestor(): AccessibilityNodeInfo? {
        var c: AccessibilityNodeInfo? = n
        while (c != null && !c.isLongClickable && c.actionList.none { it.id == AccessibilityNodeInfo.ACTION_LONG_CLICK }) c = c.parent
        return c
    }
    override fun click() = (clickableAncestor()?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false).also { if (it) { mark(false); ScreenIndex.invalidate() } }
    override fun longClick() = run { ScreenItemsRun.noteHold(); true } && ((longClickableAncestor() ?: n).performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)).also { if (it) { mark(true); ScreenIndex.invalidate() } }
    private fun mark(long: Boolean) { runCatching { val b = bounds; TapMarker.show(b.cx, b.cy, long) } }
    override fun setText(value: String): Boolean {
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val b = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        if (n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) {
            ScreenIndex.invalidate()
            return true
        }
        if ((ctx as? TarxAccessibilityService)?.commitViaIme(value, replaceExisting = true) == true) return true
        val c = ctx ?: return false
        if (!ClipboardPaste.copy(c, value)) return false
        n.refresh()   // select all of what is in the field now, not what was there when it was read
        if (!showingHint && n.text?.toString() == value) return true
        n.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, n.text?.length ?: 0)
        })
        return n.performAction(AccessibilityNodeInfo.ACTION_PASTE).also { if (it) ScreenIndex.invalidate() }
    }
    override fun pasteText(value: String): Boolean {
        val c = ctx ?: return false
        if (!ClipboardPaste.copy(c, value)) return false
        n.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        n.refresh()   // the text may have changed since this node was read: an old length leaves text behind
        if (!showingHint && n.text?.toString() == value) return true   // already typed, the screen was just slow to show it
        val len = if (showingHint) 0 else (n.text?.length ?: 0)
        if (len > 0) {
            n.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, Bundle().apply {
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, len)
            })
        }
        return n.performAction(AccessibilityNodeInfo.ACTION_PASTE).also { if (it) ScreenIndex.invalidate() }
    }
    override fun imeEnter(): Boolean =
        ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) ||
            (ctx as? TarxAccessibilityService)?.submitViaIme() == true)
            .also { if (it) ScreenIndex.invalidate() }
    override fun scroll(forward: Boolean) =
        n.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
            .also { if (it) ScreenIndex.invalidate() }
    override fun scrollDir(direction: String): Boolean {
        if (GestureTeach.find("scroll ${direction.lowercase()}") != null) return false   // the taught swipe runs instead of the app's own scroll
        val specific = when (direction.lowercase()) {
            "down" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_DOWN.id
            "up" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id
            "right" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT.id
            "left" -> AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT.id
            else -> 0
        }
        if (specific != 0 && n.performAction(specific)) {
            ScreenIndex.invalidate()
            return true
        }
        return scroll(direction.equals("down", true) || direction.equals("right", true))
    }
}

/** Merges multiple visible non-Tarx windows (e.g. popup dialog / dropdown / split screen over the app) into one UiNode tree. */
private class WindowCompositeNode(override val children: List<UiNode>, w: Int, h: Int) : WindowStack {
    override val viewId: String? = null
    override val text: String? = null
    override val contentDesc: String? = null
    override val bounds = Bounds(0, 0, w, h)
    override val editable = false
    override val password = false
    override val scrollable = false
    override fun click() = false
    override fun longClick() = false
    override fun setText(value: String) = false
    override fun scroll(forward: Boolean) = false
}

private const val HOLD_PRESS_MS = 710L

class TarxAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var instance: TarxAccessibilityService? = null
        val connected get() = instance != null
        private const val IDLE_MAX_AGE_MS = 5_000L
        private const val SHOT_SETTLE_MS = 15L
        private const val IDLE_SHOT_GAP_MS = 1_000L   // Live off, screen changing non-stop: not more often than this
    }
    private var lastDown = 0L
    private var lastUpDownCombo = 0L
    @Volatile var lastUiEventMs: Long = 0L
    private var lastBeatMs = 0L
    @Volatile var recorder: ((AccessibilityEvent) -> Unit)? = null

    private val hotScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val hotDriver: ScreenDriver by lazy { driver() }
    private var hotJob: Job? = null
    private var eyeJob: Job? = null
    private val hotRequests = Channel<Long>(Channel.UNLIMITED)
    private val hotLearn = AtomicBoolean(false)
    private val urgentRefresh = AtomicBoolean(false)
    private val changed = Channel<AccessibilityNodeInfo>(16, kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    private var patchJob: Job? = null

    /** Indexes changed parts of the screen off the main thread, ahead of the full read. */
    private fun startPatchWorker() {
        if (patchJob?.isActive == true) return
        patchJob = hotScope.launch {
            for (src in changed) {
                runCatching { if (HotCache.patchInfo(src, this@TarxAccessibilityService)) ScreenIndex.onCache?.invoke() }
                    .onFailure { android.util.Log.w("HotCache", "patch failed", it) }
            }
        }
    }

    /**
     * Asks for a background refresh of ScreenIndex.snapshot within [delayMs]. Requests are merged and the earliest deadline wins,
     * so a screen that never stops changing (video, animation) cannot keep pushing the refresh back.
     * [learn] = false: keep the read in RAM only, do not add it to the per-app element catalogue on disk.
     */
    fun scheduleHotRefresh(delayMs: Long = 110L, learn: Boolean = true) {
        if (learn) hotLearn.set(true)
        val active = listening()
        // Every change is read from the picture too while a session is on (stream frames only re-read the rows that changed).
        if (AccuracyFlag.on || active) look()
        val wait = when {
            active && (urgentRefresh.get() || delayMs <= 15L) -> delayMs.coerceAtLeast(10L)
            active -> delayMs.coerceAtLeast(20L)
            else -> delayMs.coerceAtLeast(200L)
        }
        hotRequests.trySend(wait)
    }

    private fun startHotWorker() {
        if (hotJob?.isActive == true) return
        hotJob = hotScope.launch {
            while (isActive) {
                val asked = withTimeoutOrNull(900L) { hotRequests.receive() }
                val active = listening()
                val first = asked ?: if (ScreenIndex.dirty ||
                    (active && System.currentTimeMillis() - ScreenIndex.snapshot.updatedAt > 1_200L) ||
                    (!active && System.currentTimeMillis() - ScreenIndex.snapshot.updatedAt > IDLE_MAX_AGE_MS)) 0L else continue
                var due = SystemClock.uptimeMillis() + first
                while (true) {
                    val left = due - SystemClock.uptimeMillis()
                    if (left <= 0L) break
                    val next = withTimeoutOrNull(left) { hotRequests.receive() } ?: break
                    due = minOf(due, SystemClock.uptimeMillis() + next)
                }
                while (hotRequests.tryReceive().isSuccess) { }   // one read answers everything queued so far
                val urgent = urgentRefresh.getAndSet(false)
                val began = SystemClock.uptimeMillis()
                refreshNow(hotLearn.getAndSet(false))
                val took = SystemClock.uptimeMillis() - began
                delay(when {
                    active && urgent -> 10L
                    active -> took.coerceIn(15L, 55L)
                    else -> took.coerceIn(200L, 800L)
                })
                if (active) runCatching { com.tarx.app.assistant.ScreenMapper.offer(TarxApp.get(this@TarxAccessibilityService), hotScope) }
            }
        }
    }

    private var watchJob: kotlinx.coroutines.Job? = null

    /** While a session is on (and in Accuracy mode): keep reading even when Android reports no change. */
    private fun startWatch() {
        if (watchJob?.isActive == true) return
        watchJob = hotScope.launch {
            while (isActive) {
                val reading = AccuracyFlag.on || listening()
                if (reading) {
                    // Walk the tree only when it changed or is old; a picture is taken every round, for games
                    // and video that change without telling Android.
                    if (ScreenIndex.dirty || System.currentTimeMillis() - ScreenIndex.snapshot.updatedAt > 1_000L) scheduleHotRefresh(learn = false)
                    // Only run continuous background OCR when Accuracy mode is on or ScreenStream provides 0 ms RAM frames (never burn ShotGate slots in Instant mode).
                    if (AccuracyFlag.on || com.tarx.app.assistant.ScreenStream.active) look()
                }
                delay(if (reading) ShotGate.GAP_MS else 1_000L)
            }
        }
    }

    private val eyeAgain = AtomicBoolean(false)

    /** One screenshot pass at a time; a change that arrives during a pass gets another pass right after it. */
    @Synchronized private fun look() {
        if (getSystemService(android.os.PowerManager::class.java)?.isInteractive != true) return
        if (!listening() && !AccuracyFlag.on) return
        eyeAgain.set(true)
        if (HotFrame.onStreamFrame == null) {
            HotFrame.onStreamFrame = { if (AccuracyFlag.on || listening()) look() }
        }
        if (eyeJob?.isActive == true) return
        eyeJob = hotScope.launch {
            while (isActive && eyeAgain.get()) {
                val gap = if (com.tarx.app.assistant.ScreenStream.active) 220L
                    else maxOf(SHOT_SETTLE_MS, HotFrame.waitMs(if (listening()) HotFrame.MIN_GAP_MS else maxOf(IDLE_SHOT_GAP_MS, HotFrame.MIN_GAP_MS)))
                delay(gap)
                eyeAgain.set(false)
                runCatching { HotFrame.capture(this@TarxAccessibilityService) }.onFailure { if (it is CancellationException) throw it }
                if (listening()) runCatching { com.tarx.app.assistant.ScreenMapper.offer(TarxApp.get(this@TarxAccessibilityService), hotScope) }
            }
        }
    }

    private fun remember() {
        val s = ScreenIndex.snapshot
        if (com.tarx.app.assistant.ScreenMapper.isPrivate(s.pkg) || "[password]" in s.description) return
        ScreenMemory.shared.remember(s.pkg, s.nodes.filter { it.clickable || it.editable }.map { it.label })
    }

    private fun listening(): Boolean = runCatching { TarxApp.get(this).let { it.live.active.value || it.controller.state.value.listening } }.getOrDefault(false)

    /** Timing logs: what is in the hot cache right now (counts only, no screen text). */
    private fun logCache(ms: Long) {
        val s = ScreenIndex.snapshot
        val tappable = s.nodes.filter { it.clickable || it.editable }
        com.tarx.app.assistant.Perf.log("hotcache", ms, detail = "${s.nodes.size} elements, ${tappable.size} tappable, " +
            "${tappable.count { it.label.isBlank() }} unnamed, ${ScreenIndex.ocrNow().size} OCR lines")
    }

    private val refreshLock = kotlinx.coroutines.sync.Mutex()

    /** Reads the screen into the hot cache right away. */
    suspend fun refreshNow(learn: Boolean = false) {
        if (getSystemService(android.os.PowerManager::class.java)?.isInteractive != true) return
        try {
            val t0 = SystemClock.uptimeMillis()
            // One tree read at a time. A caller that had to wait reuses that read if the screen is still the same.
            val waited = !refreshLock.tryLock()
            if (waited) refreshLock.lock()
            try {
                if (waited && !learn && !ScreenIndex.dirty) return
                ScreenReader.refreshHot(hotDriver, learn = learn)
            } finally { refreshLock.unlock() }
            val took = SystemClock.uptimeMillis() - t0
            remember()
            logCache(took)
            com.tarx.app.assistant.InstantControls.warmScreens(this, ScreenIndex.snapshot.pkg)
        }
        catch (e: CancellationException) { throw e }
        catch (e: Throwable) { android.util.Log.w("HotCache", "screen read failed", e) }
    }

    /** Direct gesture tap using coordinates already indexed in RAM Hot Cache, followed by cache invalidation + warm-up. */
    suspend fun tapHotPoint(cx: Int, cy: Int): Boolean {
        val ok = hotDriver.tapAt(cx, cy)
        if (ok) {
            ScreenIndex.invalidate()
            scheduleHotRefresh(140L)
        }
        return ok
    }

    /** 0.71 to 0.80 s: long enough for every long-press menu. */
    suspend fun holdHotPoint(cx: Int, cy: Int): Boolean {
        val ok = hotDriver.holdAt(cx, cy, HOLD_PRESS_MS)
        if (ok) { ScreenIndex.invalidate(); scheduleHotRefresh(300L) }
        return ok
    }

    suspend fun doubleTapHotPoint(cx: Int, cy: Int): Boolean {
        val ok = hotDriver.doubleTapAt(cx, cy)
        if (ok) { ScreenIndex.invalidate(); scheduleHotRefresh(140L) }
        return ok
    }

    suspend fun swipeAcross(y: Int, toRight: Boolean): Boolean {
        val w = resources.displayMetrics.widthPixels
        val a = (w * 0.15f).toInt(); val b = (w * 0.85f).toInt()
        val ok = hotDriver.swipeBy(if (toRight) a else b, y, if (toRight) b else a, y, 250L)
        if (ok) { ScreenIndex.invalidate(); scheduleHotRefresh(200L) }
        return ok
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        com.tarx.app.SmallText.apply(resources)
    }

    override fun onServiceConnected() {
        com.tarx.app.SmallText.apply(resources)
        instance = this
        TarxHealth.connected(this)
        TarxApp.get(this).overlay.attach(this)
        runCatching { CoachMode.attach(this) }
        startPatchWorker()
        startHotWorker()
        startWatch()
        hotScope.launch { com.tarx.app.assistant.ScreenMapper.load(this@TarxAccessibilityService) }
        com.tarx.app.StandbyService.start(this)   // also after a reboot or a restart without the app being opened
        scheduleHotRefresh(250L)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        com.tarx.app.data.ExitLog.add("accessibility service unbound")
        hotJob?.cancel()
        watchJob?.cancel()
        HotFrame.clear()
        ScreenMemory.shared.clear()
        ScreenIndex.invalidate()
        instance = null
        CoachMode.detach()
        TarxHealth.stopped(this)
        TarxApp.get(this).overlay.detach()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        hotScope.cancel()
        ScreenIndex.invalidate()
        if (instance === this) { instance = null; CoachMode.detach() }
        TarxHealth.stopped(this)
        super.onDestroy()
    }

    override fun onInterrupt() {}

    @androidx.annotation.RequiresApi(33)
    override fun onCreateInputMethod() = object : android.accessibilityservice.InputMethod(this) {}

    /** Direct API 33+ IME commit (no clipboard). Returns true only when an active non-password editor accepted it. */
    internal fun commitViaIme(value: String, replaceExisting: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        return runCatching {
            val ime = inputMethod ?: return false
            val info = ime.currentInputEditorInfo ?: return false
            if (!ime.currentInputStarted) return false
            val type = info.inputType and (android.text.InputType.TYPE_MASK_CLASS or android.text.InputType.TYPE_MASK_VARIATION)
            if (type in setOf(0x81, 0x91, 0xe1, 0x12)) return false
            val conn = ime.currentInputConnection ?: return false
            if (replaceExisting) conn.performContextMenuAction(android.R.id.selectAll)
            conn.commitText(value, 1, null)
            ScreenIndex.invalidate()
            true
        }.getOrDefault(false)
    }

    /** Direct API 33+ IME editor action (Search / Go / Send / Done). */
    internal fun submitViaIme(): Boolean {
        if (Build.VERSION.SDK_INT < 33) return false
        return runCatching {
            val ime = inputMethod ?: return false
            val info = ime.currentInputEditorInfo ?: return false
            if (!ime.currentInputStarted) return false
            val conn = ime.currentInputConnection ?: return false
            val action = info.imeOptions and android.view.inputmethod.EditorInfo.IME_MASK_ACTION
            if (action in android.view.inputmethod.EditorInfo.IME_ACTION_GO..android.view.inputmethod.EditorInfo.IME_ACTION_PREVIOUS) {
                conn.performEditorAction(action)
                ScreenIndex.invalidate()
                return true
            }
            false
        }.getOrDefault(false)
    }

    private var windowsSig = ""
    /** True when a window other than an accessibility overlay came, went, moved or changed focus. */
    private fun otherWindowsChanged(): Boolean {
        val sig = runCatching {
            val r = android.graphics.Rect()
            windows.filter { it.type != android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
                .joinToString(";") { w -> w.getBoundsInScreen(r); "${w.id},${w.layer},${w.isFocused},${r.flattenToString()}" }
        }.getOrDefault("")
        if (sig.isEmpty()) return true   // cannot tell: treat it as a change
        return (sig != windowsSig).also { windowsSig = sig }
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        com.tarx.app.assistant.Perf.log("a11y.event")
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastBeatMs >= 30_000L) {
            lastBeatMs = nowMs
            TarxHealth.beat(this)
        }
        // Tarx's own card appearing or resizing also reports "windows changed" (with no package). That moved nothing in the app.
        if (e.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED && !otherWindowsChanged()) return
        if (e.packageName?.toString() != packageName && (e.eventType and (
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                AccessibilityEvent.TYPE_VIEW_SCROLLED or
                AccessibilityEvent.TYPE_VIEW_CLICKED or
                AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED or
                AccessibilityEvent.TYPE_WINDOWS_CHANGED
            )) != 0) {
            lastUiEventMs = System.currentTimeMillis()
            SettleTime.onUiEvent()
            ScreenIndex.invalidate(moved = (e.eventType and (
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOWS_CHANGED or
                AccessibilityEvent.TYPE_VIEW_SCROLLED
            )) != 0)
            val windowSwitch = (e.eventType and (
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOWS_CHANGED
            )) != 0
            val app = runCatching { TarxApp.get(this) }.getOrNull()
            val listeningNow = app != null && (app.live.active.value || app.controller.state.value.listening)
            if (windowSwitch) HotCache.clearPatches()
            if (listeningNow && (windowSwitch || e.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED || e.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED)) {
                runCatching { e.source }.getOrNull()?.let { startPatchWorker(); changed.trySend(it) }
            }
            if (windowSwitch) {
                if (listeningNow) urgentRefresh.set(true)
                scheduleHotRefresh(if (listeningNow) 10L else 100L)
            } else if (listeningNow) {
                scheduleHotRefresh(20L)
            } else {
                scheduleHotRefresh(300L, learn = false)   // idle: debounced refresh without starving foreground apps
            }
        }
        if (e.eventType == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED && e.packageName?.toString() != packageName) runCatching {
            val src = e.source
            if (src != null && !src.isPassword) {
                val t = src.text; val from = e.fromIndex; val to = e.toIndex
                if (t != null && from >= 0 && to > from && to <= t.length) ClipWatcher.noteSelection(t.subSequence(from, to).toString())
            }
        }
        runCatching { recorder?.invoke(e) }
    }

    /** Volume-key triggers. Power button cannot be observed by any third-party app. */
    override fun onKeyEvent(ev: KeyEvent): Boolean {
        if (ev.action != KeyEvent.ACTION_DOWN) return false
        val app = TarxApp.get(this); val p = app.latestPrefs
        val now = System.currentTimeMillis()
        if (ev.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && p.volumeDoubleDown) {
            if (now - lastDown < 450) { lastDown = 0; scheduleHotRefresh(0L); app.live.trigger("Volume Down ×2"); return true }
            lastDown = now
        }
        if (p.volumeUpDown && (ev.keyCode == KeyEvent.KEYCODE_VOLUME_UP || ev.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
            if (now - lastUpDownCombo < 350 && ev.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) { lastUpDownCombo = 0; scheduleHotRefresh(0L); app.live.trigger("Volume Up + Down"); return true }
            if (ev.keyCode == KeyEvent.KEYCODE_VOLUME_UP) lastUpDownCombo = now
        }
        return false
    }

    private fun updateSafeArea(list: List<android.view.accessibility.AccessibilityWindowInfo>, w: Int, h: Int) {
        if (list.isEmpty()) return
        SafeArea.bars = runCatching {
            list.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM }
                .map { win -> val r = Rect(); win.getBoundsInScreen(r); Bounds(r.left, r.top, r.right, r.bottom) }
                .filter { SafeArea.isNavBar(it, w, h) }
        }.getOrDefault(SafeArea.bars)
    }

    fun driver(): ScreenDriver = object : ScreenDriver {
        private fun realScreenSize(): Pair<Int, Int> {
            val wm = getSystemService(android.view.WindowManager::class.java)
            if (Build.VERSION.SDK_INT >= 30 && wm != null) {
                val b = wm.maximumWindowMetrics.bounds
                if (b.width() > 0 && b.height() > 0) return b.width() to b.height()
            }
            val dm = android.util.DisplayMetrics()
            @Suppress("DEPRECATION") wm?.defaultDisplay?.getRealMetrics(dm)
            return if (dm.widthPixels > 0 && dm.heightPixels > 0) dm.widthPixels to dm.heightPixels
            else resources.displayMetrics.let { it.widthPixels to it.heightPixels }
        }

        private fun clampPt(x: Int, y: Int, w: Int, h: Int): Pair<Float, Float> =
            x.toFloat().coerceIn(1f, (w - 2).coerceAtLeast(1).toFloat()) to y.toFloat().coerceIn(1f, (h - 2).coerceAtLeast(1).toFloat())

        // Collect all visible non-Tarx interactive windows (popups, dialogs, sheets, split-screen + app) topmost first; never drive Tarx's own UI.
        override suspend fun root(): UiNode? {
            val (w, h) = realScreenSize()
            val roots = ArrayList<AccessibilityNodeInfo>()
            val active = rootInActiveWindow
            val winList = runCatching { windows }.getOrDefault(emptyList())
            updateSafeArea(winList, w, h)
            val ordered = winList.filter { win ->
                win.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION ||
                    win.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM
            }.sortedByDescending { it.layer }
            for (win in ordered) {
                val r = runCatching {
                    if (Build.VERSION.SDK_INT >= 33) win.getRoot(AccessibilityNodeInfo.FLAG_PREFETCH_DESCENDANTS_HYBRID) else win.root
                }.getOrNull() ?: continue
                if (r.packageName?.toString() == packageName) continue
                if (win.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM) {
                    val rb = Rect(); win.getBoundsInScreen(rb)
                    val isEdgeBar = (rb.top <= 4 || rb.bottom >= h - 4) && rb.height() < h * 0.12f
                    if (isEdgeBar) continue
                }
                roots += r
            }
            if (roots.isEmpty() && active != null && active.packageName?.toString() != packageName) roots += active
            TarxHealth.window(this@TarxAccessibilityService, active != null || winList.isNotEmpty())
            return when (roots.size) {
                0 -> null
                1 -> RealNode(roots[0], this@TarxAccessibilityService)
                else -> WindowCompositeNode(roots.map { RealNode(it, this@TarxAccessibilityService) }, w, h)
            }
        }

        override suspend fun ownAppInFront(): Boolean =
            rootInActiveWindow?.packageName?.toString() == packageName && root() == null

        override suspend fun screenCovered(): Boolean = ownAppInFront()

        override suspend fun currentPackage(): String? {
            val activePkg = rootInActiveWindow?.packageName?.toString()
            if (activePkg != null && activePkg != packageName) return activePkg
            val topApp = runCatching {
                windows.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
                    .sortedByDescending { it.layer }
                    .firstNotNullOfOrNull { it.root?.packageName?.toString()?.takeIf { p -> p != packageName } }
            }.getOrNull()
            return topApp ?: activePkg
        }

        override suspend fun screenSize(): Pair<Int, Int> = realScreenSize()
        override fun lastUiEventMs(): Long = this@TarxAccessibilityService.lastUiEventMs
        override suspend fun keyboardTop(): Int {
            val kb = runCatching {
                windows.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            }.getOrNull() ?: return Int.MAX_VALUE
            val r = Rect(); kb.getBoundsInScreen(r)
            return if (r.height() > 50 && r.top > 0) r.top else Int.MAX_VALUE
        }

        @Volatile private var barsCheckedAt = 0L

        /** False when the point is on the navigation bar, using cached bounds refreshed every 1.5 s. */
        private fun clearOfBars(x: Float, y: Float, w: Int, h: Int): Boolean {
            val now = SystemClock.uptimeMillis()
            if (SafeArea.bars.isEmpty() || now - barsCheckedAt > 1_500L) {
                updateSafeArea(runCatching { windows }.getOrDefault(emptyList()), w, h)
                barsCheckedAt = now
            }
            return !SafeArea.blocked(x.toInt(), y.toInt())
        }

        override suspend fun holdPassThrough(hold: Boolean) {
            val ov = runCatching { TarxApp.get(this@TarxAccessibilityService).overlay }.getOrNull()
            if (ov?.setGesturePassThrough(hold) == true && hold) delay(12)
        }

        private fun tapPath(fx: Float, fy: Float, w: Int, h: Int): Path {
            val tx = (fx + 0.5f).coerceAtMost((w - 1).toFloat())
            val ty = (fy + 0.5f).coerceAtMost((h - 1).toFloat())
            return Path().apply { moveTo(fx, fy); lineTo(tx, ty) }
        }

        override suspend fun tapAt(x: Int, y: Int): Boolean {
            val dur = when {
                turbo -> 26L
                AccuracyFlag.on || HumanTap.userTapMs != null -> HumanTap.tapMs(HumanTap.freshSeed()).coerceAtMost(48L)
                else -> 28L
            }
            return tapAtDuration(x, y, dur)
        }

        override suspend fun tapAtDuration(x: Int, y: Int, durationMs: Long): Boolean {
            val (w, h) = realScreenSize()
            val (fx, fy) = clampPt(x, y, w, h)
            if (!clearOfBars(fx, fy, w, h)) return false
            TapMarker.show(fx.toInt(), fy.toInt())
            return gestureAt(tapPath(fx, fy, w, h), durationMs.coerceIn(20L, 180L), fx.toInt(), fy.toInt())
        }

        override suspend fun doubleTapAt(x: Int, y: Int): Boolean {
            val (w, h) = realScreenSize()
            val seed = HumanTap.freshSeed()
            val (j1x, j1y) = HumanTap.landing(x.toFloat(), y.toFloat(), seed)
            val (j2x, j2y) = HumanTap.landing(j1x, j1y, seed + 1, 2f)
            val (fx, fy) = clampPt(j1x.toInt(), j1y.toInt(), w, h)
            val (gx, gy) = clampPt(j2x.toInt(), j2y.toInt(), w, h)
            if (!clearOfBars(fx, fy, w, h)) return false
            TapMarker.show(fx.toInt(), fy.toInt())
            val tapDur = if (turbo) 28L else HumanTap.tapMs(seed).coerceAtMost(48L)
            val gap = if (turbo) 60L else HumanTap.doubleGapMs(seed).coerceAtMost(85L)
            return withPassThrough(fx.toInt(), fy.toInt()) {
                val s1 = GestureDescription.StrokeDescription(tapPath(fx, fy, w, h), 0, tapDur)
                if (!dispatchStrokesRaw(listOf(s1))) return@withPassThrough false
                delay(gap)
                val s2 = GestureDescription.StrokeDescription(tapPath(gx, gy, w, h), 0, tapDur)
                dispatchStrokesRaw(listOf(s2))
            }
        }

        override suspend fun longPressAt(x: Int, y: Int): Boolean {
            val (w, h) = realScreenSize()
            val seed = HumanTap.freshSeed()
            val (jx, jy) = HumanTap.landing(x.toFloat(), y.toFloat(), seed)
            val (fx, fy) = clampPt(jx.toInt(), jy.toInt(), w, h)
            if (!clearOfBars(fx, fy, w, h)) return false
            TapMarker.show(fx.toInt(), fy.toInt(), true)
            ScreenItemsRun.noteHold()
            return gestureAt(tapPath(fx, fy, w, h), HumanTap.longMs(HOLD_PRESS_MS, seed), fx.toInt(), fy.toInt())
        }

        override suspend fun holdAt(x: Int, y: Int, durationMs: Long): Boolean {
            if (durationMs >= 450L) ScreenItemsRun.noteHold()
            val (w, h) = realScreenSize()
            val (fx, fy) = clampPt(x, y, w, h)
            return gestureAt(tapPath(fx, fy, w, h), HumanTap.longMs(durationMs.coerceIn(200, 10_000), HumanTap.freshSeed()).coerceAtMost(10_000), fx.toInt(), fy.toInt())
        }

        override suspend fun swipe(direction: String, gentle: Boolean): Boolean {
            if (direction == "down" && BrowserGuard.isBrowser(currentPackage())) {
                val page = root()
                if (BrowserGuard.atTop(page))
                    return page?.walk()?.firstOrNull { it.visible && it.scrollable && it.canScrollUp }?.scrollDir("up") == true
            }
            GestureTeach.findScroll(direction)?.let { return GestureTeach.play(it) }
            val (w, h) = realScreenSize()
            val aUp = if (gentle) .35f else .08f; val aDown = if (gentle) .36f else .20f
            val b = if (gentle) .65f else .88f
            val hL = if (gentle) .22f else .08f; val hR = if (gentle) .78f else .92f
            return when (direction) {
                "up" -> swipeBy(w / 2, (h * b).toInt(), w / 2, (h * aUp).toInt(), 300)
                "down" -> swipeBy(w / 2, (h * aDown).toInt(), w / 2, (h * b).toInt(), 300)
                "left" -> swipeBy((w * hR).toInt(), h / 2, (w * hL).toInt(), h / 2, 300)
                else -> swipeBy((w * hL).toInt(), h / 2, (w * hR).toInt(), h / 2, 300)
            }
        }

        override suspend fun back() = performGlobalAction(GLOBAL_ACTION_BACK).also { if (it) ScreenIndex.invalidate() }

        override suspend fun swipeBy(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): Boolean {
            val (w, h) = realScreenSize()
            val a = clampPt(x1, y1, w, h); val b = clampPt(x2, y2, w, h)
            val fx1 = a.first; var fy1 = a.second; val fx2 = b.first; var fy2 = b.second
            val vertical = kotlin.math.abs(fy2 - fy1) > kotlin.math.abs(fx2 - fx1)
            if (vertical) {
                val kb = keyboardTop()
                if (kb < h) {
                    val lim = (kb - 24).toFloat()
                    val low = maxOf(fy1, fy2)
                    if (low > lim) { val up = low - lim; val top = h * 0.12f; fy1 = (fy1 - up).coerceAtLeast(top); fy2 = (fy2 - up).coerceAtLeast(top) }
                }
            }
            val dist = kotlin.math.hypot(fx2 - fx1, fy2 - fy1)
            val precise = durationMs >= 700L
            val dur = if (precise) durationMs.coerceIn(60, 3500) else minOf(durationMs.coerceAtLeast(60), HumanGesture.flickMs(dist.toDouble()))
            val dy = fy2 - fy1
            // A small swipe means "move just this much": drag there, rest, then lift, so nothing flings on.
            if (!precise && Build.VERSION.SDK_INT >= 26 && dist >= 24f && dist <= w * 0.35f) {
                val slop = android.view.ViewConfiguration.get(this@TarxAccessibilityService).scaledTouchSlop.toFloat()
                val ex = (fx2 + (fx2 - fx1) / dist * slop).coerceIn(1f, w - 1f)   // the first few pixels of a drag are ignored by Android
                val ey = (fy2 + dy / dist * slop).coerceIn(1f, h - 1f)
                return withPassThrough {
                    val move = GestureDescription.StrokeDescription(Path().apply { moveTo(fx1, fy1); lineTo(ex, ey) }, 0, 280L, true)
                    if (!dispatchFresh(listOf(move))) return@withPassThrough false
                    dispatchStrokesRaw(listOf(move.continueStroke(Path().apply { moveTo(ex, ey); lineTo(ex, ey + 0.5f) }, 0, 160L, false)))
                    true
                }
            }
            if (precise && Build.VERSION.SDK_INT >= 26 && vertical && kotlin.math.abs(dy) > 72f) {
                val t = 24f / kotlin.math.abs(dy)
                val sx = fx2 - (fx2 - fx1) * t
                val sy = fy2 - dy * t
                return withPassThrough {
                    val move = GestureDescription.StrokeDescription(Path().apply { moveTo(fx1, fy1); lineTo(sx, sy) }, 0, dur, true)
                    if (!dispatchFresh(listOf(move))) return@withPassThrough false
                    val tail = move.continueStroke(Path().apply { moveTo(sx, sy); lineTo(fx2, fy2) }, 0, 200L, false)
                    dispatchStrokesRaw(listOf(tail))
                    true
                }
            }
            val len = dist.coerceAtLeast(1f)
            val bow = minOf(10f, dist * 0.02f) * (if (((fx1.toInt() * 31 + fy1.toInt()) and 1) == 0) 1f else -1f)
            val cx = (fx1 + fx2) / 2f + (-(fy2 - fy1) / len) * bow
            val cy = (fy1 + fy2) / 2f + ((fx2 - fx1) / len) * bow
            val path = Path().apply { moveTo(fx1, fy1); if (dist >= 80f) quadTo(cx, cy, fx2, fy2) else lineTo(fx2, fy2) }
            if (dist >= 200f && dur >= 150L) return oneStroke(HumanGesture.flick(fx1, fy1, fx2, fy2, dur))
            return gesture(path, dur)
        }

        override suspend fun dragHold(x1: Int, y1: Int, x2: Int, y2: Int, holdMs: Long, moveMs: Long): Boolean =
            dragDrop(listOf(x1 to y1, x2 to y2), holdMs = holdMs, moveMs = moveMs, dropHoldMs = 220L)

        override suspend fun dragDrop(points: List<Pair<Int, Int>>, holdMs: Long, moveMs: Long, dropHoldMs: Long, fling: Boolean): Boolean {
            if (points.size < 2) return false
            val (w, h) = realScreenSize()
            val pts = points.map { (x, y) -> clampPt(x, y, w, h) }
            val dropHold = if (fling) 0L else dropHoldMs
            val moveDur = if (!fling) moveMs.coerceIn(120, 4000) else if (moveMs > 450L && moveMs != 650L) moveMs.coerceAtMost(2000L) else HumanGesture.flickMs(HumanGesture.polylineLength(pts).toDouble())
            if (holdMs <= 0L && dropHold <= 0L) {
                val travel = HumanGesture.polylineLength(pts)
                if (!fling && moveDur >= 200L && travel >= 120f)
                    return oneStroke(HumanGesture.drag(pts, HumanGesture.dragDurationMs(travel.toDouble(), moveDur)))
                val p = Path().apply { moveTo(pts[0].first, pts[0].second); for (i in 1 until pts.size) lineTo(pts[i].first, pts[i].second) }
                return gesture(p, moveDur)
            }
            val ov = runCatching { TarxApp.get(this@TarxAccessibilityService).overlay }.getOrNull()
            if (ov?.setGesturePassThrough(true) == true) delay(30)
            return try {
                val sx = pts.first().first; val sy = pts.first().second
                val ex = pts.last().first; val ey = pts.last().second
                var prev: GestureDescription.StrokeDescription? = null
                var curX = sx; var curY = sy
                if (holdMs > 0L) {
                    val hx = (sx + 0.2f).coerceAtMost((w - 2).toFloat())
                    val hold = GestureDescription.StrokeDescription(Path().apply { moveTo(sx, sy); lineTo(hx, sy) }, 0, holdMs.coerceIn(150, 5000), true)
                    if (!dispatchStrokesRaw(listOf(hold))) return false
                    prev = hold; curX = hx; curY = sy
                }
                val movePath = Path().apply {
                    moveTo(curX, curY)
                    for (i in 1 until pts.size) lineTo(pts[i].first, pts[i].second)
                }
                val keepForDrop = dropHold > 0L
                val move = if (prev != null) prev.continueStroke(movePath, 0, moveDur, keepForDrop)
                    else GestureDescription.StrokeDescription(movePath, 0, moveDur, keepForDrop)
                if (!dispatchStrokesRaw(listOf(move))) return false
                if (keepForDrop) {
                    val dx = (ex + 0.2f).coerceAtMost((w - 2).toFloat())
                    val drop = move.continueStroke(Path().apply { moveTo(ex, ey); lineTo(dx, ey) }, 0, dropHold.coerceIn(80, 2000), false)
                    if (!dispatchStrokesRaw(listOf(drop))) return false
                }
                true
            } finally {
                ov?.setGesturePassThrough(false)
            }
        }

        override suspend fun strokeRuns(runs: List<StrokeRun>): Boolean {
            if (runs.isEmpty()) return false
            val (w, h) = realScreenSize()
            return withPassThrough {
                var previous: GestureDescription.StrokeDescription? = null
                runs.withIndex().all { (i, run) ->
                    val path = Path()
                    run.points.forEachIndexed { k, (x, y) ->
                        val (px, py) = clampPt(x, y, w, h)
                        if (k == 0) path.moveTo(px, py) else path.lineTo(px, py)
                    }
                    val more = i < runs.lastIndex
                    val stroke = previous?.continueStroke(path, 0, run.ms, more) ?: GestureDescription.StrokeDescription(path, 0, run.ms, more)
                    previous = stroke
                    dispatchStrokesRaw(listOf(stroke))
                }
            }
        }

        override suspend fun pinch(zoomIn: Boolean, cx: Int, cy: Int, span: Int, durationMs: Long): Boolean {
            GestureTeach.find(if (zoomIn) "zoom in" else "zoom out")?.let { return GestureTeach.play(it) }
            val far = span / 2f; val near = (span * 0.08f).coerceAtLeast(24f)
            return if (zoomIn) pinchRadii(cx, cy, near.toInt(), far.toInt(), durationMs) else pinchRadii(cx, cy, far.toInt(), near.toInt(), durationMs)
        }

        /** F21: the two fingers stay exactly opposite and equally far from the centre (see [PinchMeasure.fit]); nothing is clamped per finger. */
        override suspend fun pinchRadii(cx: Int, cy: Int, r0: Int, r1: Int, durationMs: Long): Boolean {
            val (w, h) = screenSize()
            val f = PinchMeasure.fit(cx, cy, r0.toDouble(), r1.toDouble(), w, h)
            val (ax0, ay0) = f.startA(); val (ax1, ay1) = f.endA(); val (bx0, by0) = f.startB(); val (bx1, by1) = f.endB()
            val travel = kotlin.math.abs(f.r1 - f.r0).toDouble()
            val a = Path().apply { moveTo(ax0, ay0); lineTo(ax1, ay1) }
            val b = Path().apply { moveTo(bx0, by0); lineTo(bx1, by1) }
            // both fingers in one dispatch, so neither stops midway
            return gestureMulti(listOf(a, b), HumanGesture.pinchDurationMs(travel, durationMs).coerceIn(100, 2000))
        }

        override suspend fun global(action: String): Boolean {
            val raw = action.trim()
            val norm = raw.lowercase().replace(' ', '_')
            if (norm.startsWith("close_recent:")) {
                val appQ = raw.substringAfter(':').trim()
                return RecentsCleaner.closeApp(this@TarxAccessibilityService, this, appQ).also { if (it) ScreenIndex.invalidate() }
            }
            if (norm == "expand_notification" || norm.startsWith("expand_notification:")) {
                val q = if (raw.contains(':')) raw.substringAfter(':').trim() else ""
                return NotificationCleaner.expandInShade(this@TarxAccessibilityService, this, q).also { if (it) ScreenIndex.invalidate() }
            }
            when (norm) {
                "split_screen" -> return (performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN) || WindowOps.splitCurrent(this@TarxAccessibilityService)).also { if (it) ScreenIndex.invalidate() }
                "close_app" -> return RecentsCleaner.closeCurrent(this@TarxAccessibilityService, this).also { if (it) ScreenIndex.invalidate() }
                "clear_recents" -> return RecentsCleaner.run(this@TarxAccessibilityService).also { if (it) ScreenIndex.invalidate() }
                "expand_quick_settings" -> {
                    val ok = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
                    delay(350)
                    val (w, h) = realScreenSize()
                    swipeBy(w / 2, (h * 0.16f).toInt(), w / 2, (h * 0.72f).toInt(), 240)
                    ScreenIndex.invalidate()
                    return ok
                }
                "dismiss_shade" -> {
                    val ok = if (Build.VERSION.SDK_INT >= 31) {
                        performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE) || true
                    } else {
                        val (w, h) = realScreenSize()
                        performGlobalAction(GLOBAL_ACTION_BACK) || swipeBy(w / 2, (h * 0.90f).toInt(), w / 2, (h * 0.15f).toInt(), 220)
                    }
                    if (ok) ScreenIndex.invalidate()
                    return ok
                }
            }
            val a = when (norm) {
                "home" -> GLOBAL_ACTION_HOME; "back" -> GLOBAL_ACTION_BACK; "recents" -> GLOBAL_ACTION_RECENTS
                "notifications" -> GLOBAL_ACTION_NOTIFICATIONS; "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS; "power_dialog" -> GLOBAL_ACTION_POWER_DIALOG
                "lock_screen", "screen_off" -> if (Build.VERSION.SDK_INT >= 28) GLOBAL_ACTION_LOCK_SCREEN else return false
                "screenshot" -> if (Build.VERSION.SDK_INT >= 28) GLOBAL_ACTION_TAKE_SCREENSHOT else return false
                "all_apps" -> if (Build.VERSION.SDK_INT >= 32) GLOBAL_ACTION_ACCESSIBILITY_ALL_APPS else return false
                else -> return false
            }
            val done = performGlobalAction(a)
            return done.also { if (it) ScreenIndex.invalidate() }
        }

        override suspend fun system(key: String, value: String) = SystemControl.run(this@TarxAccessibilityService, this, key, value)
        override suspend fun ocrLines(): List<OcrLine> { val bmp = ScreenOcr.screenshot(this@TarxAccessibilityService) ?: return emptyList(); return ScreenOcr.lines(bmp) }
        override suspend fun deviceInfo(): String {
            val pm = getSystemService(android.os.PowerManager::class.java); val km = getSystemService(android.app.KeyguardManager::class.java)
            val kb = windows.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
            val bat = getSystemService(android.os.BatteryManager::class.java)?.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY)
            return "screen=${if (pm.isInteractive) "on" else "off"} locked=${if (km.isKeyguardLocked) "yes" else "no"} keyboard=${if (kb) "open" else "closed"} battery=${bat ?: "?"}%"
        }

        private fun appIntent(pkg: String): Intent? =
            if (pkg == this@TarxAccessibilityService.packageName) Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setClass(this@TarxAccessibilityService, com.tarx.app.ui.MainActivity::class.java)
            else packageManager.getLaunchIntentForPackage(pkg)

        override suspend fun launch(packageName: String): Boolean {
            if (packageName.startsWith("shortcut:")) return com.tarx.app.assistant.AppShortcuts.launch(this@TarxAccessibilityService, packageName).also { if (it) ScreenIndex.invalidate() }
            val i = appIntent(packageName) ?: return false
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            return runCatching { startActivity(i); ScreenIndex.invalidate(); true }.getOrDefault(false)
        }

        override suspend fun launchAlt(packageName: String): Boolean {
            val i = appIntent(packageName) ?: return false
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            return runCatching {
                val pi = android.app.PendingIntent.getActivity(this@TarxAccessibilityService, 0, i, android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
                if (Build.VERSION.SDK_INT >= 34) {
                    val o = android.app.ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                    pi.send(this@TarxAccessibilityService, 0, null, null, null, null, o.toBundle())
                } else pi.send()
                ScreenIndex.invalidate()
                true
            }.getOrDefault(false)
        }

        override suspend fun pause(ms: Long) = delay(ms)
        override val turbo: Boolean get() = TarxApp.get(this@TarxAccessibilityService).latestPrefs.turboSteps
        override suspend fun settle(ms: Long) {
            if (turbo) {
                SettleTime.awaitQuiet(maxWaitMs = (ms / 3).coerceIn(60L, 260L), quietMs = 55L, minWaitMs = 20L)
            } else {
                SettleTime.awaitQuiet(maxWaitMs = (ms * 7 / 10).coerceIn(110L, 650L), quietMs = SettleTime.ms, minWaitMs = 30L)
            }
        }

        /** Enter is for search (and password unlock) only. A message always goes by its Send button. */
        override suspend fun submit(): Boolean {
            val root = rootInActiveWindow
            val field = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            val enterOk = enterAllowed(field)
            if (enterOk) {
                if (field != null && RealNode(field, this@TarxAccessibilityService).imeEnter()) return true
            } else if (root != null) {
                val send = ChatVerifier.sendButton(RealNode(root, this@TarxAccessibilityService))
                if (send != null) {
                    val c = send.bounds
                    return tapAt(c.cx, c.cy) || send.click()
                }
            }
            if (root != null) for (l in listOf("Search", "Go", "Done")) {
                val hit = root.findAccessibilityNodeInfosByText(l)?.firstOrNull {
                    !it.isEditable && it.parent?.isEditable != true &&
                        (it.isClickable || it.parent?.isClickable == true) &&
                        (it.text?.toString().equals(l, true) || it.contentDescription?.toString().equals(l, true))
                }
                if (hit != null && RealNode(hit, this@TarxAccessibilityService).click()) return true
            }
            return enterOk && tapKeyboardAction()
        }

        private fun enterAllowed(field: AccessibilityNodeInfo?): Boolean {
            if (getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true) return true
            if (field == null) return false
            if (field.isPassword) return true
            var n: AccessibilityNodeInfo? = field
            repeat(3) {
                val at = n ?: return false
                val names = listOf(at.viewIdResourceName?.substringAfter('/'), at.contentDescription, at.className?.toString()?.substringAfterLast('.'),
                    if (Build.VERSION.SDK_INT >= 26) at.hintText else null)
                if (SearchField.matches(names.map { v -> v?.toString().orEmpty() })) return true
                n = at.parent
            }
            return false
        }

        override suspend fun submitFallback(): Boolean =
            enterAllowed(rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)) && tapKeyboardAction()
        override suspend fun openUrl(url: String, packageName: String?) = IntentBypass.openUrl(this@TarxAccessibilityService, url, packageName).also { if (it) ScreenIndex.invalidate() }
        override suspend fun webSearch(query: String, packageName: String?) = IntentBypass.searchWeb(this@TarxAccessibilityService, query, packageName).also { if (it) ScreenIndex.invalidate() }
        override suspend fun ocrFind(label: String) = ScreenOcr.find(this@TarxAccessibilityService, label)
        override suspend fun visionBlocked(): Boolean {
            val pkg = rootInActiveWindow?.packageName?.toString().orEmpty()
            VisionState.known(pkg)?.let { return it }
            ScreenOcr.screenshot(this@TarxAccessibilityService)
            return VisionState.known(pkg) == true
        }

        override suspend fun tellUser(message: String) {
            TarxApp.get(this@TarxAccessibilityService).overlay.updateLive("Tarx: $message")
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                android.widget.Toast.makeText(this@TarxAccessibilityService, message, android.widget.Toast.LENGTH_LONG).show()
            }
        }

        override suspend fun regionThumb(x: Int, y: Int): String? {
            val (w, h) = screenSize()
            val bmp = ScreenOcr.screenshot(this@TarxAccessibilityService) ?: return null
            return runCatching {
                val r = RegionThumb.region(x, y, w, h)
                val kx = bmp.width.toFloat() / w; val ky = bmp.height.toFloat() / h
                val cw = ((r.r - r.l) * kx).toInt().coerceAtLeast(1); val ch = ((r.b - r.t) * ky).toInt().coerceAtLeast(1)
                val crop = android.graphics.Bitmap.createBitmap(bmp, (r.l * kx).toInt().coerceIn(0, bmp.width - cw), (r.t * ky).toInt().coerceIn(0, bmp.height - ch), cw, ch)
                val small = android.graphics.Bitmap.createScaledBitmap(crop, RegionThumb.SIDE, RegionThumb.SIDE, true)
                val px = IntArray(RegionThumb.SIDE * RegionThumb.SIDE)
                small.getPixels(px, 0, RegionThumb.SIDE, 0, 0, RegionThumb.SIDE, RegionThumb.SIDE)
                RegionThumb.encode(px)
            }.getOrNull()
        }

        private suspend fun tapKeyboardAction(): Boolean {
            val kbWin = runCatching { windows.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD } }.getOrNull()
                ?: return false
            if (visionBlocked()) return false
            val kbRoot = runCatching { kbWin.root }.getOrNull()
            if (kbRoot != null) {
                val keys = listOf("Search", "Go", "Done", "Enter", "Send", "Next")
                for (k in keys) {
                    val hit = runCatching {
                        kbRoot.findAccessibilityNodeInfosByText(k)?.firstOrNull { n ->
                            n.isVisibleToUser && (n.text?.toString().equals(k, true) || n.contentDescription?.toString().equals(k, true))
                        }
                    }.getOrNull()
                    if (hit != null) {
                        val r = Rect(); hit.getBoundsInScreen(r)
                        if (r.width() > 0 && r.height() > 0 && tapAt(r.centerX(), r.centerY())) return true
                        if (RealNode(hit, this@TarxAccessibilityService).click()) return true
                    }
                }
            }
            val kbRect = Rect(); kbWin.getBoundsInScreen(kbRect)
            if (kbRect.width() > 50 && kbRect.height() > 50) {
                return tapAt((kbRect.left + kbRect.width() * 0.91f).toInt(), (kbRect.top + kbRect.height() * 0.84f).toInt())
            }
            val (w, h) = screenSize()
            return tapAt((w * 0.91f).toInt(), (h * 0.92f).toInt())
        }
    }

    /** 1 = finished, 0 = started but cut off or never reported back (it may have partly run), -1 = the system refused it (nothing ran). */
    private suspend fun dispatchOnce(strokes: List<GestureDescription.StrokeDescription>): Int {
        val longest = strokes.maxOfOrNull { it.startTime + it.duration } ?: 0L
        // A callback that never comes must not freeze the task: give up a little after the gesture should have ended.
        return kotlinx.coroutines.withTimeoutOrNull(longest + 2_500L) {
            suspendCancellableCoroutine<Int> { c ->
                val b = GestureDescription.Builder(); strokes.forEach { b.addStroke(it) }
                TouchViz.show(strokes)
                val ok = dispatchGesture(b.build(), object : GestureResultCallback() {
                    override fun onCompleted(d: GestureDescription?) {
                        ScreenIndex.invalidate()
                        if (c.isActive) c.resume(1)
                    }
                    override fun onCancelled(d: GestureDescription?) { if (c.isActive) c.resume(0) }
                }, null)
                if (!ok && c.isActive) c.resume(-1)
            }
        } ?: 0
    }

    internal suspend fun dispatchStrokesRaw(strokes: List<GestureDescription.StrokeDescription>): Boolean = dispatchOnce(strokes) == 1

    /** Sends the gesture once. It is sent again only when the system refused it outright: a gesture that was cut off may already have tapped, and a second one would tap twice. */
    internal suspend fun dispatchFresh(strokes: List<GestureDescription.StrokeDescription>): Boolean {
        val first = dispatchOnce(strokes)
        if (first != -1) return first == 1
        delay(160)
        return dispatchOnce(strokes.map { st -> GestureDescription.StrokeDescription(st.path, 0, st.duration, st.willContinue()) }) == 1
    }

    internal suspend fun withPassThrough(x: Int? = null, y: Int? = null, block: suspend () -> Boolean): Boolean {
        val ov = runCatching { TarxApp.get(this).overlay }.getOrNull()
        val needPass = ov != null && (x == null || y == null || ov.pointHitsOverlay(x, y))
        if (needPass && ov!!.setGesturePassThrough(true)) delay(12)
        return try { block() } finally { if (needPass) ov?.setGesturePassThrough(false) }
    }

    /** A recorded or eased path as one unbroken stroke, so the finger never stops midway and a cut-off gesture reports failure. */
    private suspend fun oneStroke(frames: List<HumanGesture.Frame>): Boolean {
        val pts = frames.flatMap { it.fingers[0] }
        val path = Path().apply { moveTo(pts[0].first, pts[0].second); pts.drop(1).forEach { lineTo(it.first, it.second) } }
        return gesture(path, frames.sumOf { it.ms })
    }

    private suspend fun gestureMulti(paths: List<Path>, durMs: Long): Boolean = withPassThrough {
        dispatchFresh(paths.map { GestureDescription.StrokeDescription(it, 0, durMs) })
    }

    private suspend fun gesture(path: Path, durMs: Long): Boolean = withPassThrough {
        dispatchFresh(listOf(GestureDescription.StrokeDescription(path, 0, durMs)))
    }

    private suspend fun gestureAt(path: Path, durMs: Long, x: Int, y: Int): Boolean = withPassThrough(x, y) {
        dispatchFresh(listOf(GestureDescription.StrokeDescription(path, 0, durMs)))
    }
}
