package com.tarx.app.assistant

import com.tarx.app.TarxApp
import com.tarx.app.data.*
import com.tarx.app.executor.*
import com.tarx.app.executor.HotFrame
import com.tarx.app.executor.LiveTap
import com.tarx.app.executor.ScreenIndex
import com.tarx.app.executor.TarxAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The longest song name the user says: once that many words are heard there is nothing left to wait for. */
private const val SONG_WORDS = 4
/** A button's name said alone waits briefly so multi-word sentences never trigger accidental taps mid-speech. */
private const val BARE_SETTLE_MS = 60L
private const val BARE_WHOLE_MS = 0L
/** Shorter song names wait briefly so partial words finish arriving before launching playback. */
private const val SONG_SETTLE_MS = 80L
/** First words of a longer command, question, or negation: never taken as a bare button tap mid-sentence. */
private val NOT_BARE = setOf(
    "open", "launch", "start", "search", "play", "watch", "send", "type", "write", "tell", "read",
    "no", "not", "don't", "dont", "stop", "wait", "ruko", "mat", "nahi", "nahin", "actually", "cancel",
    "how", "what", "why", "when", "where", "who", "can", "could", "please", "if", "agar", "jab", "i", "my", "the"
)
private val PARTIAL_NEGATION = Regex("\\b(?:don't|dont|do not|never|cancel|avoid|mat|nahi|nahin|na kar|band kar)\\b")
internal fun songWait(q: String): Long = if (SongPlay.clean(q).split(' ').size >= SONG_WORDS) 0L else SONG_SETTLE_MS

/**
 * Instant mode, Android side. Wraps the pure [StreamEngine]: whoever hears speech (Gemini's transcript, Android's recogniser,
 * the on-device streaming model) feeds it text; every command that becomes complete is queued and run IN ORDER by one worker,
 * so the listener never waits for a command and commands never overlap.
 *
 * Everything runs through intents, global actions and accessibility nodes: nothing here reads the screen, takes a screenshot
 * or runs OCR. Opening an app is one startActivity; "search X" is one Intent URL for the app that is open.
 */
class InstantDriver(private val app: TarxApp, private val live: LiveSession) {
    private data class QueuedStep(val gen: Long, val step: InstantStep)
    private val queue = Channel<QueuedStep>(Channel.UNLIMITED)
    private var worker: Job? = null
    @Volatile private var lastPkg: String? = null
    @Volatile private var lastPkgAt = 0L

    /** Called on the listener's thread the moment a step is found, before it runs (Gemini mode uses it to silence the model's duplicate answer). */
    @Volatile var onFound: ((InstantStep) -> Unit)? = null
    /** Called after a step ran. On a failure: why, and the queued steps that were not run because of it (Gemini mode hands all of it to the model). */
    @Volatile var onDone: ((InstantStep, Boolean, String, List<InstantStep>) -> Unit)? = null
    /** What the failed tool answered; for a saved action it names the step that failed and how to resume. */
    private var why = ""

    /** Unified lock-free generation counter: AI overrides bump this so stale queued local steps are skipped without blocking. */
    private val genSeq = java.util.concurrent.atomic.AtomicLong(0L)
    @Volatile private var leftToAi = false

    private fun enqueue(step: InstantStep) {
        queue.trySend(QueuedStep(genSeq.get(), step))
    }

    /** Bumps generation, cancels pending settle timers, and drains any stale queued steps. */
    fun flushQueue(): List<InstantStep> {
        genSeq.incrementAndGet()
        bareSettle?.cancel(); moveSettle?.cancel(); songSettle?.cancel()
        val dropped = ArrayList<InstantStep>()
        while (true) {
            val next = queue.tryReceive().getOrNull() ?: break
            dropped.add(next.step)
        }
        return dropped
    }

    /** Injects AI recovery/override steps directly into the unified execution queue, superseding stale local steps. */
    fun injectOverride(steps: List<InstantStep>) {
        flushQueue()
        val g = genSeq.get()
        for (s in steps) queue.trySend(QueuedStep(g, s))
    }

    val engine: StreamEngine<InstantStep> = StreamEngine(InstantGrammar { lexicon() }, Roman::of) { step -> found(step) }

    /** Unified optimistic streaming: every parsed local token executes immediately without waiting for AI mode gates. */
    private fun found(step: InstantStep) {
        leftToAi = false
        if (step is InstantStep.Tap) {   // revised partial text can spell the same tap again
            val now = System.currentTimeMillis()
            val before = localTaps.put(key(step), now)
            if (before != null && now - before < 1_200L) return
        }
        val at = earlyTaps.remove(key(step))
        if (at != null && System.currentTimeMillis() - at < 6_000L) { onRepeat?.invoke(); return }
        if (byVosk(step)) return
        if (direct(step) || step is InstantStep.Open) mainRan[key(step)] = System.currentTimeMillis()
        otherRan[key(step)] = System.currentTimeMillis()
        WordTimer.action("matched", step.toString().take(60)); onFound?.invoke(step); enqueue(step)
    }

    // ---- Vosk command mode: whichever recogniser is first runs the command, the other one's copy is dropped ----
    private val voskRan = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val otherRan = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val voskSaid = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun byVosk(step: InstantStep): Boolean {
        val at = voskRan.remove(key(step)) ?: return false
        return System.currentTimeMillis() - at < 2_500L
    }
    /** Vosk already ran what these final words say. */
    fun voskDid(said: String): Boolean {
        val at = voskSaid.remove(InstantControls.core(said)) ?: return false
        return System.currentTimeMillis() - at < 4_000L
    }
    /** A fixed phrase from Vosk: looked up and fired at once. Calls, messages and risky actions are left alone. */
    fun voskFire(said: String) {
        val hit = runCatching { InstantControls.find(app, said, app.repo.appsNow(), actions = app.repo.actionsNow()) }.getOrNull() ?: return
        val step = when (hit) {
            is InstantControls.Hit.Open -> InstantStep.Open(hit.app)
            is InstantControls.Hit.Ctl -> if (LocalControls.earlyDelayMs(said, hit.control) == null) return else InstantStep.Ctl(hit.control)
            is InstantControls.Hit.Action -> if (hit.action.risky || SkillStore.isDisabled(app, hit.action.id)) return else InstantStep.Act(hit.action)
        }
        val now = System.currentTimeMillis()
        val other = otherRan.remove(key(step))
        if (other != null && now - other < 2_500L) return
        if (listOfNotNull(earlyTaps[key(step)], mainRan[key(step)]).any { now - it < 2_500L }) return
        voskRan[key(step)] = now
        voskSaid[InstantControls.core(said)] = now
        WordTimer.action("vosk", step.toString().take(60)); onFound?.invoke(step); enqueue(step)
    }

    /** Instant partial-ASR tap on a verified visible ElementIndex label, with full duplicate suppression. */
    fun voskFireTap(label: String, said: String) {
        if (label.isBlank() || com.tarx.app.executor.LabelMatch.risky(label)) return
        val hit = com.tarx.app.executor.ScreenIndex.findLocal(label)
        val step = if (hit != null) InstantStep.Tap(label, hit.idx, hit.cx, hit.cy, hit.label) else InstantStep.Tap(label, -1, 0, 0, label)
        val now = System.currentTimeMillis()
        val k = key(step)
        val other = otherRan.remove(k)
        if (other != null && now - other < 2_500L) return
        if (listOfNotNull(earlyTaps[k], mainRan[k], localTaps[k]).any { now - it < 2_000L }) return
        voskRan[k] = now
        voskSaid[InstantControls.core(said)] = now
        voskSaid[InstantControls.core(label)] = now
        WordTimer.action("vosk.tap", label.take(60)); onFound?.invoke(step); enqueue(step)
    }

    private val localTaps = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var partialAt = 0L
    /** Local mode's partial text. A missing final must not leave the last command's position behind. */
    fun partial(words: String) {
        val now = System.currentTimeMillis()
        engine.caption(words, now - partialAt > 1_500L)
        partialAt = now
        if (typeNow(words)) return
        song(words)
        bare(words)
        settle(words, engine)
    }

    @Volatile private var typedNow: String? = null
    /** "type X press enter" is complete the moment "enter" is heard: do not wait for the end of speech. */
    private fun typeNow(words: String): Boolean {
        val t = TypeCommand.parse(TarxGate.strip(words) ?: words)?.takeIf { it.submit } ?: return false
        moveSettle?.cancel(); bareSettle?.cancel()
        engine.swallow(words)
        if (t.text == typedNow) return true   // the same sentence, heard again
        typedNow = t.text
        if (worker?.isActive == true) enqueue(InstantStep.Macro("type", t.text))   // in order: after an app that is still opening
        else live.scope.launch { live.runLocalTool("type_text", buildJsonObject { put("text", t.text); put("submit", "true") }) }
        return true
    }

    private var moveSettle: Job? = null
    /** Item positions and scrolls run once the words stop for a moment, not at the end of speech. */
    private fun settle(words: String, target: StreamEngine<InstantStep>) {
        moveSettle?.cancel()
        val said = StreamText.words(words).dropWhile { it in InstantGrammar.SKIP }.joinToString(" ")
        if (PARTIAL_NEGATION.containsMatchIn(said)) return   // negated phrase: never fire early on partial speech
        val moves = !(com.tarx.app.executor.ScreenItems.parse(said) == null && GestureWords.parse(said) == null && !said.startsWith("scroll ") &&
            PhraseBook.canon(said).let { it == null || it.startsWith("search ") || it.startsWith("play ") })
        // looked up once for both checks
        val hit = runCatching { InstantControls.find(app, said, app.repo.appsNow(), actions = app.repo.actionsNow()) }.getOrNull()
        if (actionNow(hit, words, target)) return
        val wait = commandWait(said, hit) ?: if (moves) (if (InstantControls.noWait(app)) 30L else 60L) else return
        moveSettle = live.scope.launch(Dispatchers.Default) { kotlinx.coroutines.delay(wait); target.flush() }
    }

    /** No wait: a saved action the grammar does not know by name runs the moment it matches, not at the end of speech. */
    private fun actionNow(found: InstantControls.Hit?, words: String, target: StreamEngine<InstantStep>): Boolean {
        if (!InstantControls.noWait(app) || target.firedSoFar() > 0) return false
        if (!live.localMode && (captionMuted || live.modelWorking || Shortcuts.aiFirst(app))) return false
        val hit = found as? InstantControls.Hit.Action ?: return false
        if (hit.action.risky || SkillStore.isDisabled(app, hit.action.id)) return false
        target.swallow(words)
        val step = InstantStep.Act(hit.action)
        if (byVosk(step)) return true
        if (!live.localMode) {
            val fromCaptions = target !== engine
            val other = if (fromCaptions) mainRan else earlyTaps
            val at = other.remove(key(step))
            if (at != null && System.currentTimeMillis() - at < 6_000L) return true
            (if (fromCaptions) earlyTaps else mainRan)[key(step)] = System.currentTimeMillis()
        }
        if (live.localMode) otherRan[key(step)] = System.currentTimeMillis()
        WordTimer.action("matched", step.toString().take(60)); onFound?.invoke(step); enqueue(step)
        return true
    }

    /** No wait: 0 as soon as a command has formed; null = not something to run before the end of speech (calls, messages, alarms). */
    private fun commandWait(said: String, hit: InstantControls.Hit?): Long? {
        if (hit == null) return null
        if (hit.waitMs != 0L && !InstantControls.noWait(app)) return null
        return when (hit) {
            is InstantControls.Hit.Open -> 0L
            is InstantControls.Hit.Ctl -> LocalControls.earlyDelayMs(said, hit.control)?.let { 0L }
            is InstantControls.Hit.Action -> null
        }
    }

    private var bareSettle: Job? = null
    /** A button's name alone ("downloads", "new tab"): run once the words stop changing, not at the end of speech. */
    private fun bare(words: String, target: StreamEngine<InstantStep> = engine) {
        bareSettle?.cancel()
        val said = StreamText.words(words).dropWhile { it in InstantGrammar.SKIP }
        if (said.size !in 1..4 || target.firedSoFar() > 0 || said[0] in NOT_BARE) return
        if (PARTIAL_NEGATION.containsMatchIn(said.joinToString(" "))) return
        bareSettle = live.scope.launch(Dispatchers.Default) {
            val name = said.joinToString(" ")
            kotlinx.coroutines.delay(if (wholeName(name)) BARE_WHOLE_MS else BARE_SETTLE_MS)
            if (lexicon().bareScreenTarget(name) != null) target.flush()
        }
    }

    /** No wait is on, [said] is a whole name on screen, and nothing on screen carries on from it. */
    private fun wholeName(said: String): Boolean {
        if (!InstantControls.noWait(app)) return false
        val key = ScreenIndex.normalizeKey(said)
        val screen = ScreenIndex.snapshot.names
        return screen.find(said, sameNameOnly = true) >= 0 && !screen.longer(key) && !ScreenMapper.longer(key) &&
            ScreenIndex.ocrNow().none { com.tarx.app.executor.LabelMatch.key(it.text).startsWith("$key ") }
    }

    private var songSettle: Job? = null
    /** "play X": search while the name is still being said; once it stops changing, do not wait for the end of speech. */
    private fun song(words: String) {
        songSettle?.cancel()
        if (songNow(words)) return
        val q = SongPlay.query(words) ?: return
        SongPlay.prefetch(app, words)
        songSettle = live.scope.launch(Dispatchers.Default) {
            kotlinx.coroutines.delay(if (com.tarx.app.browser.TarxPlayer.saavn(app)) songWait(q) else 0L)   // YouTube: no settle wait
            engine.flush()
        }
    }

    @Volatile private var songPlayed: String? = null
    private var songNowJob: Job? = null
    private val SONG_WORDING = Regex("^play\\b|\\b(?:bajao|bjao|chalao|baja do|bja do|chala do)$")

    /**
     * No wait at all: the first words of a name start a song, and each longer or corrected version replaces it.
     * True when this text was a song request and has been dealt with.
     */
    private fun songNow(words: String, isFinal: Boolean = false): Boolean {
        if (com.tarx.app.executor.ScreenItems.parse(words) != null) return false
        val said = Roman.of(TarxGate.strip(words) ?: words).lowercase().trim().trimEnd('.', '!', '?')
        if (!SONG_WORDING.containsMatchIn(said)) return false
        val q = SongPlay.query(said) ?: return false
        if (q.startsWith("next") || q.startsWith("previous") || q.startsWith("store")) return false
        if (Defaults.question(app, q, SongPlay.named()) != null) return false   // it must ask which app first
        engine.swallow(words)
        SongPlay.prefetch(app, said)
        if (q == songPlayed && !isFinal) return true
        if (q == songPlayed && isFinal && songNowJob?.isActive != true) return true
        songPlayed = q
        val named = SongPlay.named()
        val waitMs = if (isFinal || SongPlay.known(app, q)) 0L else 220L
        songNowJob?.cancel()   // newest words win, while prefetch stays warm in background
        songNowJob = live.scope.launch(Dispatchers.Default) {
            if (waitMs > 0L) kotlinx.coroutines.delay(waitMs)
            if (SongPlay.play(app, q, named)) { lastPkg = app.packageName; lastPkgAt = System.currentTimeMillis(); Beep.ack(live.scope) }
        }
        return true
    }

    /** The recogniser's final text for an utterance, before the engine takes it. */
    fun finalText(words: String) {
        typedNow = null
        if (songPlayed != null) songNow(words, isFinal = true)
        songPlayed = null
    }

    /** A tap heard before its button was cached fires the moment the button is mapped. */
    private fun cacheChanged() {
        val heardAt = if (live.localMode) partialAt else captionAt
        if (System.currentTimeMillis() - heardAt > 4_000L) return
        live.scope.launch(Dispatchers.Default) {
            if (System.currentTimeMillis() - (if (live.localMode) partialAt else captionAt) <= 4_000L) (if (live.localMode) engine else early).again()
        }
    }
    /** The model is doing something itself: words still waiting must not also fire. */
    fun modelActs() { captionMuted = true; flushQueue() }

    private val mainRan = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun key(s: InstantStep): String = when (s) {
        is InstantStep.Tap -> StreamText.squash(s.query)
        is InstantStep.Ctl -> s.control.tool + s.control.args
        else -> s.toString()
    }
    /** Runs without the model. With AI first on, only media, volume and the usual switches do. */
    private fun direct(s: InstantStep): Boolean = when (s) {
        is InstantStep.Tap -> !Shortcuts.aiFirst(app) && safeTap(s)
        is InstantStep.Macro -> !Shortcuts.aiFirst(app)
        // screen gestures change nothing by themselves: no need to wait for the model
        is InstantStep.Ctl -> !Shortcuts.aiFirst(app) && (s.control.tool in setOf("scroll", "pinch", "global_action") ||
                (s.control.tool == "drag" && s.control.args["toQuery"] == null) ||
                (s.control.tool == "hold_element" && !com.tarx.app.executor.LabelMatch.risky(s.control.args["query"].orEmpty()))) &&
            RuleGuard.blocked(app.settings.userRulesCache, "${s.control.tool} ${s.control.args}") == null ||
            s.control.tool == "system_action" &&
            s.control.args["key"] in setOf("media", "volume", "mute", "brightness", "flashlight", "wifi", "bluetooth", "hotspot", "dnd", "rotation", "battery_saver", "dark_mode", "location") &&
            RuleGuard.blocked(app.settings.userRulesCache, "system_action ${s.control.args}") == null
        else -> false
    }

    // ---- taps straight from the fast captions, ahead of Gemini Live's own transcript ----
    private val earlyTaps = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val early: StreamEngine<InstantStep> = StreamEngine(InstantGrammar { lexicon() }, Roman::of) { step -> fromCaption(step) }
    @Volatile private var captionHeld = false
    /** The model is handling this sentence: captions stay quiet until it ends. */
    @Volatile private var captionMuted = false
    @Volatile private var captionSeenAt = 0L
    private fun touchesScreen(s: InstantStep) = s is InstantStep.Tap || s is InstantStep.Open || s is InstantStep.Act || s is InstantStep.Macro ||
        (s is InstantStep.Ctl && s.control.tool in setOf("scroll", "pinch", "global_action", "drag", "hold_element"))
    private fun fromCaption(step: InstantStep) {
        captionHeld = false
        if (captionMuted) return
        if (byVosk(step)) return
        val done = mainRan.remove(key(step))
        if (done != null && System.currentTimeMillis() - done < 3_000L) return
        val now = System.currentTimeMillis()
        // a revised caption can spell out the same command again: that is not a second request
        val before = captionRan.put(key(step), now)
        if (before != null && now - before < 1_500L) return
        earlyTaps[key(step)] = now
        WordTimer.action("matched", step.toString().take(60)); onFound?.invoke(step); enqueue(step)
    }
    /** The main transcript reached a tap that the captions already did. */
    @Volatile var onRepeat: (() -> Unit)? = null

    private val captionRan = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var captionAt = 0L
    fun caption(words: String, last: Boolean) {
        val now = System.currentTimeMillis()
        if (now - captionSeenAt > 1_500L) captionMuted = false
        captionSeenAt = now
        early.caption(words, now - captionAt > 1_500L)
        captionAt = now
        if (last) { bareSettle?.cancel(); early.end(); captionMuted = false }
        else { bare(words, early); settle(words, early) }   // Gemini Live: a button's name alone taps without waiting for the end of speech
    }
    /** The caption's utterance is over but its words must not run. */
    fun captionDropped() { bareSettle?.cancel(); early.reset(); captionMuted = false }

    private fun safeTap(s: InstantStep.Tap): Boolean =
        !com.tarx.app.executor.LabelMatch.risky(s.query) && !com.tarx.app.executor.LabelMatch.risky(s.label) &&
            RuleGuard.blocked(app.settings.userRulesCache, "tap_element ${s.query}") == null && AskRules.matching(app.settings.userRulesCache, "tap_element", s.query) == null

    private fun lexicon(): Lexicon = InstantControls.lexicon(app, app.repo.appsNow(), app.repo.actionsNow())

    fun on(): Boolean = InstantControls.instantOn(app)

    fun start() {
        ScreenIndex.onCache = { cacheChanged() }
        if (worker?.isActive == true) return
        worker = live.scope.launch(Dispatchers.Default) {
            for (item in queue) {
                if (item.gen != genSeq.get()) continue   // stale step from an older utterance or superseded chain
                val s = item.step
                why = ""
                val ok = try { run(s) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                    android.util.Log.w("InstantDriver", "step failed: $s", e)
                    why = "That step hit an error."
                    false
                }
                WordTimer.action(if (ok) "done" else "failed", s.toString().take(60))
                val notRun = if (ok) emptyList() else flushQueue()
                runCatching { onDone?.invoke(s, ok, why, notRun) }.onFailure { android.util.Log.w("InstantDriver", "onDone failed", it) }
                if (ok) { stepDoneAt = System.currentTimeMillis(); runCatching { Beep.ack(live.scope) } }
            }
        }
    }

    fun stop() {
        ScreenIndex.onCache = null
        worker?.cancel(); worker = null
        while (queue.tryReceive().isSuccess) { }
        songPlayed = null; songSettle?.cancel(); bareSettle?.cancel(); moveSettle?.cancel(); engine.reset(); early.reset(); earlyTaps.clear(); mainRan.clear(); captionRan.clear(); localTaps.clear()
    }

    /**
     * The app a search belongs to. An app Tarx opened a moment ago wins (the window may not have switched yet);
     * after that the app really in front wins, so opening Play Store or YouTube yourself is understood too.
     */
    private fun contextPkg(): String? {
        val age = System.currentTimeMillis() - lastPkgAt
        if (age < 3_000L) lastPkg?.let { return it }
        return SearchRoute.frontPackage() ?: lastPkg?.takeIf { age < 15_000L }
    }

    private suspend fun tool(name: String, args: JsonObject): Boolean = live.runLocalTool(name, args).also { if (!it.first) why = it.second }.first

    /** A hold on a named element goes straight to that element, without the full tool run. */
    @Volatile private var stepDoneAt = 0L

    /**
     * Reactive HotCache wait for the next step of a real-time chain: wakes up the exact millisecond
     * ScreenIndex.version bumps and tries all semantic AppAtlas synonyms for the active app or website.
     */
    private suspend fun awaitTap(svc: TarxAccessibilityService, name: String, maxWaitMs: Long = 2_400L): Boolean {
        if (com.tarx.app.executor.LabelMatch.risky(name)) return false
        val ctxKey = com.tarx.app.executor.AppAtlas.contextKey(contextPkg())
        val cands = com.tarx.app.executor.AppAtlas.synonyms(ctxKey, name)
        val until = android.os.SystemClock.uptimeMillis() + maxWaitMs
        var refreshedAt = 0L
        val startGen = genSeq.get()
        while (android.os.SystemClock.uptimeMillis() < until && genSeq.get() == startGen) {
            for (c in cands) {
                if (com.tarx.app.executor.HotCache.tap(svc, c)) return true
            }
            val now = android.os.SystemClock.uptimeMillis()
            if (ScreenIndex.dirty && now - refreshedAt >= 70L) {
                refreshedAt = now
                svc.refreshNow()
                for (c in cands) {
                    if (com.tarx.app.executor.HotCache.tap(svc, c)) return true
                }
            }
            val left = until - android.os.SystemClock.uptimeMillis()
            if (left <= 0L) break
            val ver = ScreenIndex.version.value
            withTimeoutOrNull(minOf(left, 60L)) { ScreenIndex.version.first { it != ver } }
        }
        return false
    }

    private suspend fun runMacro(m: InstantStep.Macro): Boolean {
        val svc = TarxAccessibilityService.instance
        return when (m.kind) {
            "type" -> tool("type_text", buildJsonObject { put("text", m.text); put("submit", "true") })
            "open_url" -> {
                val host = com.tarx.app.executor.AppAtlas.extractHost(m.text)
                if (host != null) com.tarx.app.executor.AppAtlas.predict("web:$host")
                val front = contextPkg()
                val browserPkg = if (com.tarx.app.executor.AppAtlas.isBrowserPkg(front)) front else null
                InstantControls.view(app, m.text, browserPkg)
            }
            "comment" -> {
                if (svc == null || live.isOffScreen()) { why = "Screen is not active for commenting."; return false }
                if (m.target == "next") {
                    tool("scroll", buildJsonObject { put("direction", "down") })
                    kotlinx.coroutines.delay(220L)
                }
                val tappedComment = awaitTap(svc, "comment", maxWaitMs = 2_200L)
                if (!tappedComment) { why = "Could not find the Comment button."; return false }
                // Wait reactively for the comment input box to appear, then type without pressing Enter and tap Post/Send.
                val ver0 = ScreenIndex.version.value
                withTimeoutOrNull(650L) { ScreenIndex.version.first { it != ver0 } }
                val typed = tool("type_text", buildJsonObject { put("text", m.text); put("submit", "false") })
                if (!typed) return false
                awaitTap(svc, "post", maxWaitMs = 1_500L)
                    .also { if (!it) why = "Typed \"${m.text}\" but could not find the Post button." }
            }
            else -> false
        }
    }

    private suspend fun holdNow(s: InstantStep.Ctl): Boolean {
        if (s.control.tool != "hold_element" || live.isOffScreen()) return false
        val q = s.control.args["query"] ?: return false
        if (com.tarx.app.executor.LabelMatch.risky(q) || RuleGuard.blocked(app.settings.userRulesCache, "hold_element $q") != null) return false
        val svc = TarxAccessibilityService.instance ?: return false
        // "hold it", "hold next one": the same references that tap understands
        if (com.tarx.app.executor.TapRecall.isReference(q) && com.tarx.app.executor.TapRecall.has()) {
            if (ScreenIndex.dirty) svc.refreshNow()
            val node = com.tarx.app.executor.TapRecall.find(q) ?: return false
            val held = node.handle?.fresh()?.longClick() == true
            if (held) com.tarx.app.executor.TapRecall.note(ScreenIndex.snapshot.pkg, node)
            return held
        }
        if (com.tarx.app.executor.ScreenItems.parse(q) != null) return false
        var held = LiveTap.longClick(svc, q) || com.tarx.app.executor.HotCache.longClick(svc, q)
        if (!held) {   // no accessibility action: press where the tree or OCR shows the name
            if (ScreenIndex.dirty) svc.refreshNow()
            var hit = ScreenIndex.findLocal(q)
            if (hit == null) { HotFrame.capture(svc, sharp = com.tarx.app.data.SpeedMode.accurate(app)); hit = ScreenIndex.findLocal(q) }
            held = hit != null && svc.holdHotPoint(hit.cx, hit.cy)
        }
        if (held) showOptions(svc)
        return held
    }

    private fun showOptions(svc: TarxAccessibilityService) {
        live.scope.launch {
            val menu = com.tarx.app.executor.ScreenItemsRun.options(svc)
            if (menu.isNotEmpty()) app.overlay.updateLive(menu)
        }
    }

    private suspend fun itemNow(cmd: com.tarx.app.executor.ScreenItems.Cmd): Boolean {
        val svc = TarxAccessibilityService.instance
        if (svc == null || live.isOffScreen()) { why = "Positions on screen need the screen in front."; return false }
        if (RuleGuard.blocked(app.settings.userRulesCache, "tap_element ${cmd.kind.word}") != null) { why = "Your rules block that."; return false }
        val r = com.tarx.app.executor.ScreenItemsRun.perform(svc, cmd)
        if (!r.ok) { why = r.note; app.overlay.updateLive(r.note) }
        else if (cmd.act == com.tarx.app.executor.ScreenItems.Act.HOLD && r.note.isNotEmpty()) app.overlay.updateLive(r.note)
        return r.ok
    }

    private suspend fun run(s: InstantStep): Boolean = when (s) {
        is InstantStep.Open -> {
            lastPkg = s.app.packageName; lastPkgAt = System.currentTimeMillis()
            com.tarx.app.executor.AppAtlas.predict(s.app.packageName)
            com.tarx.app.executor.AppAtlas.checkAppVersion(app, s.app.packageName)
            if (!live.isOffScreen() && InstantControls.launch(app, s.app.packageName)) true
            else tool("launch_app", buildJsonObject { put("appName", s.app.label); put("fast", "true") })
        }
        is InstantStep.Macro -> runMacro(s)
        is InstantStep.Ctl -> s.control.args["query"]?.takeIf { s.control.tool == "hold_element" }?.let { com.tarx.app.executor.ScreenItems.parse("hold $it") }?.let { itemNow(it) }
            ?: holdNow(s) || tool(s.control.tool, buildJsonObject { s.control.args.forEach { (k, v) -> put(k, v) } })
        is InstantStep.Act -> tool("run_skill", buildJsonObject { put("name", s.action.name) })
                is InstantStep.Tap -> com.tarx.app.executor.ScreenItems.parse(s.query)?.let { itemNow(it) } ?: run {
                    if (live.isOffScreen()) {
                        if (s.nodeIdx < 0) tool("tap_element", buildJsonObject { put("query", s.query) })
                        else tool("tap_node", buildJsonObject { put("index", s.nodeIdx) })
                    } else {
                        val svc = TarxAccessibilityService.instance
                        if (svc == null) tool("tap_element", buildJsonObject { put("query", s.query) })
                        else if (com.tarx.app.executor.TapRecall.isReference(s.query)) {
                            if (ScreenIndex.dirty) svc.refreshNow()
                            val node = com.tarx.app.executor.TapRecall.find(s.query)
                            val ok = node?.handle?.fresh()?.click() == true
                            if (ok) com.tarx.app.executor.TapRecall.note(ScreenIndex.snapshot.pkg, node)
                            ok.also { if (!it) why = "I can't tell which one you mean on this screen." }
                        }
                        else {
                            val t0 = System.currentTimeMillis()
                            val exact = com.tarx.app.data.SpeedMode.accurate(app)
                            val snap = ScreenIndex.snapshot
                            val stale = ScreenIndex.dirty || ScreenIndex.stamp.moved(snap.mark) ||
                                (exact && (!snap.complete || System.currentTimeMillis() - snap.updatedAt > 1_500L))

                            val ctxKey = com.tarx.app.executor.AppAtlas.contextKey(contextPkg())
                            val synonyms = com.tarx.app.executor.AppAtlas.synonyms(ctxKey, s.query)
                            val beforeWebHost = ctxKey?.takeIf { it.startsWith("web:") }?.removePrefix("web:")

                            // 1. Live accessibility node click first across exact label + AppAtlas synonyms (zero gesture delay)
                            var ok = synonyms.any { com.tarx.app.executor.HotCache.tap(svc, it) }
                            var hit = if (ok || stale) null else (ScreenIndex.findLocal(s.query) ?: if (exact) null else ScreenMapper.find(s.query))
                            val cached = ok || hit != null

                            // 2. Non-clickable / WebView / OCR target on a confirmed fresh screen
                            if (!ok) hit?.let { ok = svc.tapHotPoint(it.cx, it.cy) }

                            // 3. Screen moved or element missed: refresh ONCE immediately (never tap stale coordinates)
                            if (!ok) {
                                svc.refreshNow()
                                ok = synonyms.any { com.tarx.app.executor.HotCache.tap(svc, it) }
                                if (!ok) {
                                    hit = ScreenIndex.findLocal(s.query) ?: if (exact) null else ScreenMapper.find(s.query)
                                    hit?.let { ok = svc.tapHotPoint(it.cx, it.cy) }
                                }
                            }

                            // 4. Transition still loading: brief poll, then single OCR fallback
                            if (!ok) ok = awaitTap(svc, s.query)
                            if (!ok) {
                                runCatching { HotFrame.capture(svc, sharp = exact) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
                                hit = ScreenIndex.findLocal(s.query)
                                ok = hit?.let { svc.tapHotPoint(it.cx, it.cy) } == true
                            }

                            if (ok) {
                                com.tarx.app.executor.TapRecall.note(ScreenIndex.snapshot.pkg, hit)
                                // Ad-redirect shield for converter/download websites: if a tap hijacks to a different domain, press Back automatically.
                                if (beforeWebHost != null && Regex("(?i)ytmp3|yt2mp3|savefrom|y2mate|ssyoutube|cobalt|mp3").containsMatchIn(beforeWebHost)) {
                                    live.scope.launch(Dispatchers.Default) {
                                        kotlinx.coroutines.delay(900L)
                                        val nowHost = com.tarx.app.executor.AppAtlas.contextKey(SearchRoute.frontPackage())?.takeIf { it.startsWith("web:") }?.removePrefix("web:")
                                        if (nowHost != null && nowHost != beforeWebHost && !nowHost.endsWith(beforeWebHost)) {
                                            svc.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                                        }
                                    }
                                }
                            }
                            Perf.log("instant.tap", detail = (if (cached) "from hot cache" else "refreshed") + ", ${System.currentTimeMillis() - t0} ms")
                            ok.also { if (!it) why = "\"${s.label}\" is no longer clearly on screen." }
                        }
                    }
                }
                is InstantStep.Search -> {
            val front = contextPkg()
            // "play X" goes to the app named, else the saved default (asked once). The open app does not decide.
            val pd = Defaults.music(app)?.takeIf { it != "internal" && it != "exo" } ?: "youtube"
            val named = s.target?.takeIf { it in DefaultsTalk.NAMES && it != "youtube" }
            val route = SearchRoute.resolve(s.query, s.target, front, s.play, pd)
            if (s.play && (s.target == null || s.target == "youtube" || s.target == "browser" || named != null)) {
                val song = SongPlay.clean(s.query).ifBlank { s.query }
                val ask = Defaults.question(app, song, named)
                if (ask != null) { why = ask; live.addEntry("tarx", ask); false }
                else SongPlay.play(app, song, named).also { ok ->
                    if (ok) { lastPkg = app.packageName; lastPkgAt = System.currentTimeMillis() }
                    else why = "The music app could not be opened."
                }
            }
            // No place named: the search box of the app in front comes first.
            else if (!s.play && s.target == null && !live.isOffScreen() && tool("app_quick", buildJsonObject { put("op", "search"); put("text", s.query) })) true
            // A place the user named is kept: if it cannot open, say so instead of searching somewhere else.
            else if (route != null && !live.isOffScreen() && InstantControls.view(app, route.url, route.pkg, !s.play && s.target in setOf("maps", "ytmusic", "spotify", "flipkart", "playstore"))) {
                route.pkg?.let { lastPkg = it; lastPkgAt = System.currentTimeMillis() }
                true
            } else if (!s.play && s.target in setOf("maps", "ytmusic", "spotify", "flipkart", "playstore") && !live.isOffScreen()) {
                why = "${s.target} could not be opened, so nothing was searched."
                false
            } else tool("web_search", buildJsonObject { put("query", s.query) })
        }
    }
}
