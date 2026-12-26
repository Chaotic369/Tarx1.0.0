package com.tarx.app.assistant

import com.tarx.app.TarxApp
import com.tarx.app.data.*
import com.tarx.app.sound.LiveSpotter
import com.tarx.app.executor.*
import com.tarx.app.executor.HotFrame
import com.tarx.app.executor.LiveTap
import com.tarx.app.executor.ScreenIndex
import com.tarx.app.executor.TarxAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The longest song name the user says: once that many words are heard there is nothing left to wait for. */
private const val SONG_WORDS = 4
/** A button's name said alone runs once the words stop: sooner when it is a whole name that nothing on screen continues. */
private const val BARE_SETTLE_MS = 0L
private const val BARE_WHOLE_MS = 0L
/** Shorter names must stop changing this long first: partial words arrive up to about half a second apart. */
private const val SONG_SETTLE_MS = 0L
/** First words of a longer command: never taken as a button's name before the sentence ends. */
private val NOT_BARE = setOf("open", "launch", "start", "search", "play", "watch", "send", "type", "write", "tell", "read")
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
    private val queue = Channel<InstantStep>(Channel.UNLIMITED)
    private var worker: Job? = null
    @Volatile private var lastPkg: String? = null
    @Volatile private var lastPkgAt = 0L

    /** Called on the listener's thread the moment a step is found, before it runs (Gemini mode uses it to silence the model's duplicate answer). */
    @Volatile var onFound: ((InstantStep) -> Unit)? = null
    /** Called after a step ran. On a failure: why, and the queued steps that were not run because of it (Gemini mode hands all of it to the model). */
    @Volatile var onDone: ((InstantStep, Boolean, String, List<InstantStep>) -> Unit)? = null
    /** What the failed tool answered; for a saved action it names the step that failed and how to resume. */
    private var why = ""

    /** A step of this sentence was left for the model, so the ones after it are too (keeps them in order). */
    @Volatile private var leftToAi = false

    val engine: StreamEngine<InstantStep> = StreamEngine(InstantGrammar { lexicon() }) { step -> found(step) }

    /** Gemini Live: phone controls, app opening and saved actions run on the phone at once; searches and everything else are done by the AI. Local mode runs every step. */
    private fun found(step: InstantStep) {
        if (engine.firedSoFar() <= 1) leftToAi = false
        if (live.localMode && step is InstantStep.Tap) {   // revised partial text can spell the same tap again
            val now = System.currentTimeMillis()
            val before = localTaps.put(key(step), now)
            if (before != null && now - before < 1_500L) return
        }
        if (consumed(spottedMain, key(step))) { onRepeat?.invoke(); return }
        val at = earlyTaps.remove(key(step))
        if (at != null && System.currentTimeMillis() - at < 6_000L) { onRepeat?.invoke(); return }
        if (!live.localMode && (leftToAi || step is InstantStep.Search)) { leftToAi = true; return }
        // AI first: the model still handles everything except a plain, harmless tap on something that is on screen.
        if (!live.localMode && Shortcuts.aiFirst(app) && !direct(step)) { leftToAi = true; return }
        if (!live.localMode && live.modelWorking && touchesScreen(step)) { leftToAi = true; return }
        if (direct(step) || step is InstantStep.Open) mainRan[key(step)] = System.currentTimeMillis()
        WordTimer.action("matched", step.toString().take(60)); onFound?.invoke(step); queue.trySend(step)
    }

    private val localTaps = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var partialAt = 0L
    /** Local mode's partial text. A missing final must not leave the last command's position behind. */
    fun partial(words: String) {
        val now = System.currentTimeMillis()
        audioRan(words)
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
        live.scope.launch {
            live.runLocalTool("type_text", buildJsonObject { put("text", t.text); put("submit", "true") })
        }
        return true
    }

    private var moveSettle: Job? = null
    /** Item positions and scrolls run once the words stop for a moment, not at the end of speech. */
    private fun settle(words: String, target: StreamEngine<InstantStep>) {
        moveSettle?.cancel()
        val said = StreamText.words(words).dropWhile { it in InstantGrammar.SKIP }.joinToString(" ")
        val moves = !(com.tarx.app.executor.ScreenItems.parse(said) == null && GestureWords.parse(said) == null && !said.startsWith("scroll ") &&
            PhraseBook.canon(said).let { it == null || it.startsWith("search ") || it.startsWith("play ") })
        if (actionNow(said, words, target)) return
        val wait = commandWait(said) ?: if (moves) 0L else return
        moveSettle = live.scope.launch(Dispatchers.Default) { kotlinx.coroutines.delay(wait); target.flush() }
    }

    /** No wait: a saved action the grammar does not know by name runs the moment it matches, not at the end of speech. */
    private fun actionNow(said: String, words: String, target: StreamEngine<InstantStep>): Boolean {
        if (!InstantControls.noWait(app) || target.firedSoFar() > 0) return false
        if (!live.localMode && (captionMuted || live.modelWorking || Shortcuts.aiFirst(app))) return false
        val hit = runCatching { InstantControls.find(app, said, app.repo.appsNow(), actions = app.repo.actionsNow()) }.getOrNull()
            as? InstantControls.Hit.Action ?: return false
        if (hit.action.risky || SkillStore.isDisabled(app, hit.action.id)) return false
        target.swallow(words)
        val step = InstantStep.Act(hit.action)
        if (consumed(if (target === engine) spottedMain else spottedCaption, key(step))) return true
        WordTimer.action("matched", step.toString().take(60)); onFound?.invoke(step); queue.trySend(step)
        return true
    }

    /** No wait: 0 as soon as a command has formed; null = not something to run before the end of speech (calls, messages, alarms). */
    private fun commandWait(said: String): Long? {
        val hit = runCatching { InstantControls.find(app, said, app.repo.appsNow(), actions = app.repo.actionsNow()) }.getOrNull() ?: return null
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
            kotlinx.coroutines.delay(songWait(q))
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
    private fun songNow(words: String): Boolean {
        if (com.tarx.app.executor.ScreenItems.parse(words) != null) return false
        val said = Roman.of(TarxGate.strip(words) ?: words).lowercase().trim().trimEnd('.', '!', '?')
        if (!SONG_WORDING.containsMatchIn(said)) return false
        val q = SongPlay.query(said) ?: return false
        if (q.startsWith("next") || q.startsWith("previous") || q.startsWith("store")) return false
        if (Defaults.question(app, q, SongPlay.named()) != null) return false   // it must ask which app first
        engine.swallow(words)
        if (q == songPlayed) return true
        songPlayed = q
        val named = SongPlay.named()
        songNowJob?.cancel()   // the newest words win: never queued behind a half name
        songNowJob = live.scope.launch {
            if (SongPlay.play(app, q, named)) { lastPkg = app.packageName; lastPkgAt = System.currentTimeMillis(); Beep.ack(live.scope) }
        }
        return true
    }

    /** The recogniser's final text for an utterance, before the engine takes it. */
    fun finalText(words: String) {
        typedNow = null
        if (songPlayed != null) songNow(words)
        songPlayed = null
    }

    /** A tap heard before its button was cached fires the moment the button is mapped. */
    private fun cacheChanged() {
        val heardAt = if (live.localMode) partialAt else captionAt
        if (System.currentTimeMillis() - heardAt > 2_000L) return
        live.scope.launch(Dispatchers.Default) {
            if (System.currentTimeMillis() - (if (live.localMode) partialAt else captionAt) <= 2_000L) (if (live.localMode) engine else early).again()
        }
    }
    /** The model is doing something itself: words still waiting must not also fire. */
    fun modelActs() { captionMuted = true; bareSettle?.cancel(); moveSettle?.cancel() }

    private val mainRan = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun key(s: InstantStep): String = when (s) {
        is InstantStep.Tap -> StreamText.squash(s.query)
        is InstantStep.Ctl -> s.control.tool + s.control.args
        else -> s.toString()
    }
    /** Runs without the model even with AI first on: harmless taps, media, volume and the usual switches. */
    private fun direct(s: InstantStep): Boolean = when (s) {
        is InstantStep.Tap -> safeTap(s)
        // screen gestures change nothing by themselves: no need to wait for the model
        is InstantStep.Ctl -> (s.control.tool in setOf("scroll", "pinch", "global_action") ||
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
    private val early: StreamEngine<InstantStep> = StreamEngine(InstantGrammar { lexicon() }) { step -> fromCaption(step) }
    @Volatile private var captionHeld = false
    /** The model is handling this sentence: captions stay quiet until it ends. */
    @Volatile private var captionMuted = false
    @Volatile private var captionSeenAt = 0L
    private fun touchesScreen(s: InstantStep) = s is InstantStep.Tap || s is InstantStep.Open || s is InstantStep.Act ||
        (s is InstantStep.Ctl && s.control.tool in setOf("scroll", "pinch", "global_action", "drag", "hold_element"))
    private fun fromCaption(step: InstantStep) {
        if (early.firedSoFar() <= 1) captionHeld = false
        if (consumed(spottedCaption, key(step))) return
        // App opening runs from the captions too. After one step that needs the model, the later ones wait for it (keeps the order).
        val now0 = direct(step) || (step is InstantStep.Open && !Shortcuts.aiFirst(app))
        if (captionMuted || (live.modelWorking && touchesScreen(step))) return
        if (captionHeld || !now0) { captionHeld = true; return }
        val done = mainRan.remove(key(step))
        if (done != null && System.currentTimeMillis() - done < 3_000L) return
        val now = System.currentTimeMillis()
        // a revised caption can spell out the same command again: that is not a second request
        val before = captionRan.put(key(step), now)
        if (before != null && now - before < 1_500L) return
        earlyTaps[key(step)] = now
        WordTimer.action("matched", step.toString().take(60)); onFound?.invoke(step); queue.trySend(step)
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
            RuleGuard.blocked(app.settings.userRulesCache, "tap_element ${s.query}") == null

    // ---- commands heard straight from the audio, ahead of any transcript ----
    private val spottedMain = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.ConcurrentLinkedQueue<Long>>()
    private val spottedCaption = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.ConcurrentLinkedQueue<Long>>()
    private val SPOKEN = listOf("play music", "pause music", "stop music", "next song", "previous song", "volume up", "volume down",
        "go home", "go back", "scroll up", "scroll down", "recent apps", "show notifications", "take screenshot", "lock phone",
        "flash on", "flash off", "torch on", "torch off", "flashlight on", "flashlight off", "turn on flash", "turn off flash",
        "swipe left", "swipe right", "swipe up", "swipe down", "zoom in", "zoom out", "pinch in", "pinch out")

    /** True once per spotted command: the transcript of the same words must not run it again. */
    private fun consumed(map: Map<String, java.util.concurrent.ConcurrentLinkedQueue<Long>>, key: String): Boolean {
        val q = map[key] ?: return false
        while (true) { val at = q.poll() ?: return false; if (System.currentTimeMillis() - at < 6_000L) return true }
    }

    private fun sayable(s: String) = s.lowercase().replace(Regex("[^a-z' ]"), " ").trim().replace(Regex("\\s+"), " ")

    /** Everything known before listening starts: basics, control words, saved actions and every app on the phone. */
    private fun allPhrases(): List<String> {
        val pm = app.packageManager
        val installed = runCatching {
            pm.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER), 0)
                .map { it.loadLabel(pm).toString() }
        }.getOrDefault(emptyList())
        val apps = (app.repo.appsNow().map { it.label } + installed).map { "open " + sayable(it) }.filter { it != "open " }
        val mine = runCatching { com.tarx.app.sound.Controls.mine(app).map { sayable(it.first) } }.getOrDefault(emptyList())
        val saved = app.repo.actionsNow().filter { it.isDefined && !it.risky }.flatMap { listOf(it.name) + it.phrases }.map { sayable(it) }
        // one short word fires far too easily
        return SPOKEN + (mine + saved).filter { (it.contains(' ') || it.length >= 6)  } + apps
    }

    /** Element names that may fire on their own. */
    @Volatile private var bareNames: Set<String> = emptySet()
    private val tappedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** "X", "tap X", "click X", "hold X", "long press X" for every element on screen now. */
    private fun screenPhrases() {
        val names = (ScreenIndex.snapshot.nodes.map { it.label } + ScreenIndex.ocrNow().map { it.text })
            .map { sayable(it) }.filter { it.length >= 2 && it.split(' ').size <= 4 }.distinct().take(150)
        // an app's name stays with "open X", or saying that would also tap the icon
        val apps = app.repo.appsNow().map { sayable(it.label) }.toSet()
        bareNames = names.filter { it.length >= 4 && it !in apps && it !in SPOKEN }.toSet()
        LiveSpotter.onScreen(names.flatMap { listOf("tap $it", "click $it", "hold $it", "long press $it") } + bareNames)
    }

    private val actionSpoken = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** A saved action already run from the audio: its transcript must not run it again. */
    fun audioRan(words: String) {
        val at = actionSpoken[sayable(words)] ?: return
        if (System.currentTimeMillis() - at < 6_000L) engine.swallow(words)
    }

    private fun spotted(phrase: String, spokenMs: Int) {
        if (!live.spotAllowed()) return
        val said = phrase.split(' ')
        if (said.any { it in setOf("flash", "torch", "flashlight") }) {   // switched right here: no queue, no transcript
            if (RuleGuard.blocked(app.settings.userRulesCache, "system_action flashlight") != null) return
            SystemControl.spottedTorch(app, "on" in said)
            WordTimer.action("matched", "audio: $phrase")
            return
        }
        // a bare name counts only when it is all that was said, not a word inside a sentence
        val bare = phrase in bareNames
        if (bare && spokenMs > 450 * said.size + 500) return
        val action = app.repo.actionsNow().firstOrNull { a -> a.isDefined && (listOf(a.name) + a.phrases).any { sayable(it) == phrase } }
        val step = action?.let { InstantStep.Act(it) }
            ?: (if (bare) lexicon().bareScreenTarget(phrase) else null)
            ?: GestureWords.parse(phrase)?.let { InstantStep.Ctl(GestureWords.control(it)) }
            ?: (InstantGrammar { lexicon() }.look(StreamText.words(phrase), true) as? Look.Found<InstantStep>)?.step ?: return
        val allowed = when (step) {
            is InstantStep.Tap -> safeTap(step)
            is InstantStep.Act -> !step.action.risky && !SkillStore.isDisabled(app, step.action.id)
            is InstantStep.Ctl -> !com.tarx.app.executor.LabelMatch.risky(phrase) &&
                RuleGuard.blocked(app.settings.userRulesCache, "${step.control.tool} ${step.control.args}") == null
            is InstantStep.Open -> true
            is InstantStep.Search -> false
        }
        if (!allowed) return
        if (!live.localMode && (live.modelWorking && touchesScreen(step) || Shortcuts.aiFirst(app) && !direct(step))) return
        val k = key(step)
        val now = System.currentTimeMillis()
        if (step is InstantStep.Tap) {   // "X" and "tap X" heard in one breath are one tap
            val before = tappedAt.put(k, now)
            if (before != null && now - before < 1_500L) return
        }
        if (step is InstantStep.Act) actionSpoken[phrase] = now
        listOf(spottedMain, spottedCaption).forEach { it.getOrPut(k) { java.util.concurrent.ConcurrentLinkedQueue() }.add(now) }
        WordTimer.action("matched", "audio: $phrase"); onFound?.invoke(step); queue.trySend(step)
    }

    private fun lexicon(): Lexicon = InstantControls.lexicon(app, app.repo.appsNow(), app.repo.actionsNow())

    fun on(): Boolean = InstantControls.instantOn(app)

    fun start() {
        ScreenIndex.onCache = { cacheChanged(); screenPhrases() }
        if (worker?.isActive == true) return
        if (InstantControls.noWait(app)) { LiveSpotter.start(app, { allPhrases() }) { phrase, ms -> spotted(phrase, ms) }; screenPhrases() }
        worker = live.scope.launch(Dispatchers.Default) {
            for (s in queue) {
                why = ""
                val ok = try { run(s) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                    android.util.Log.w("InstantDriver", "step failed: $s", e)
                    why = "That step hit an error."
                    false
                }
                WordTimer.action(if (ok) "done" else "failed", s.toString().take(60))
                val notRun = ArrayList<InstantStep>()
                // Gemini Live: the next steps would act on the wrong screen, so they go to the model together with the failed one.
                if (!ok && !live.localMode) { leftToAi = true; while (true) notRun += queue.tryReceive().getOrNull() ?: break }
                runCatching { onDone?.invoke(s, ok, why, notRun) }.onFailure { android.util.Log.w("InstantDriver", "onDone failed", it) }
                if (ok) { stepDoneAt = System.currentTimeMillis(); runCatching { Beep.ack(live.scope) } }
            }
        }
    }

    fun stop() {
        ScreenIndex.onCache = null
        LiveSpotter.stop(); spottedMain.clear(); spottedCaption.clear(); actionSpoken.clear(); LiveSpotter.onScreen(emptyList())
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

    /** The next step of a chain: its button may still be loading. Looks again until it shows, up to 3 s. */
    private suspend fun awaitTap(svc: TarxAccessibilityService, name: String): Boolean {
        if (System.currentTimeMillis() - stepDoneAt > 4_000L || com.tarx.app.executor.LabelMatch.risky(name)) return false
        val until = android.os.SystemClock.uptimeMillis() + 3_000L
        while (android.os.SystemClock.uptimeMillis() < until) {
            kotlinx.coroutines.delay(20)
            if (com.tarx.app.executor.HotCache.tap(svc, name)) return true
        }
        return false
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
            if (hit == null) { HotFrame.capture(svc); hit = ScreenIndex.findLocal(q) }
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
            if (!live.isOffScreen() && InstantControls.launch(app, s.app.packageName)) true
            else tool("launch_app", buildJsonObject { put("appName", s.app.label); put("fast", "true") })
        }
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
                            // The step may have waited in the queue: look the element up again, never reuse old coordinates or numbers.
                            // Cache first, then a one-element lookup, then the slower full read and screenshot.
                            val t0 = System.currentTimeMillis()
                            var hit = ScreenIndex.findLocal(s.query) ?: ScreenMapper.find(s.query)
                            val cached = hit != null
                            var ok = com.tarx.app.executor.HotCache.tap(svc, s.query)   // a node click lands at once; a gesture has to press and lift
                            if (!ok && hit == null) ok = awaitTap(svc, s.query)
                            if (!ok) {
                                if (hit == null) { svc.refreshNow(); hit = ScreenIndex.findLocal(s.query) ?: ScreenMapper.find(s.query) }
                                if (hit == null) { runCatching { HotFrame.capture(svc) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }; hit = ScreenIndex.findLocal(s.query) }
                                ok = hit != null && svc.tapHotPoint(hit!!.cx, hit!!.cy)
                            }
                            if (ok) com.tarx.app.executor.TapRecall.note(ScreenIndex.snapshot.pkg, hit)
                            Perf.log("instant.tap", detail = (if (cached) "from hot cache" else "NOT in hot cache") + ", ${System.currentTimeMillis() - t0} ms")
                            ok.also { if (!it) why = "\"${s.label}\" is no longer clearly on screen." }
                        }
                    }
                }
                is InstantStep.Search -> {
            val front = contextPkg()
            // "play X" goes to the app named, else the saved default (asked once). The open app does not decide.
            val pd = Defaults.music(app)?.takeIf { it != "internal" } ?: "youtube"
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
            // A place the user named is kept: if it cannot open, say so instead of searching somewhere else.
            else if (route != null && !live.isOffScreen() && InstantControls.view(app, route.url, route.pkg, !s.play && s.target in setOf("maps", "ytmusic", "spotify", "flipkart", "playstore"))) {
                route.pkg?.let { lastPkg = it; lastPkgAt = System.currentTimeMillis() }
                true
            } else if (!s.play && s.target in setOf("maps", "ytmusic", "spotify", "flipkart", "playstore") && !live.isOffScreen()) {
                why = "${s.target} could not be opened, so nothing was searched."
                false
            } else tool("web_search", buildJsonObject { put("query", s.query) }).also { if (it && live.localMode) live.local.sayFetched() }
        }
    }
}
