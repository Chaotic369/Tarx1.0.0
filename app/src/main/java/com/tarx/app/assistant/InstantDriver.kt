package com.tarx.app.assistant

import com.tarx.app.TarxApp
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
        if (!live.localMode && (leftToAi || step is InstantStep.Search)) { leftToAi = true; return }
        WordTimer.action("matched", step.toString().take(60)); onFound?.invoke(step); queue.trySend(step)
    }

    private fun lexicon(): Lexicon = InstantControls.lexicon(app, app.repo.appsNow(), app.repo.actionsNow())

    fun on(): Boolean = InstantControls.instantOn(app)

    fun start() {
        if (worker?.isActive == true) return
        worker = live.scope.launch(Dispatchers.Default) {
            for (s in queue) {
                why = ""
                val ok = runCatching { run(s) }.getOrDefault(false)
                WordTimer.action(if (ok) "done" else "failed", s.toString().take(60))
                val notRun = ArrayList<InstantStep>()
                // Gemini Live: the next steps would act on the wrong screen, so they go to the model together with the failed one.
                if (!ok && !live.localMode) { leftToAi = true; while (true) notRun += queue.tryReceive().getOrNull() ?: break }
                onDone?.invoke(s, ok, why, notRun)
                if (ok) Beep.ack(live.scope)
            }
        }
    }

    fun stop() {
        worker?.cancel(); worker = null
        while (queue.tryReceive().isSuccess) { }
        engine.reset()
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

    private suspend fun run(s: InstantStep): Boolean = when (s) {
        is InstantStep.Open -> {
            lastPkg = s.app.packageName; lastPkgAt = System.currentTimeMillis()
            if (!live.isOffScreen() && InstantControls.launch(app, s.app.packageName)) true
            else tool("launch_app", buildJsonObject { put("appName", s.app.label); put("fast", "true") })
        }
        is InstantStep.Ctl -> tool(s.control.tool, buildJsonObject { s.control.args.forEach { (k, v) -> put(k, v) } })
        is InstantStep.Act -> tool("run_skill", buildJsonObject { put("name", s.action.name) })
                is InstantStep.Tap -> {
                    if (live.isOffScreen()) {
                        if (s.nodeIdx < 0) tool("tap_element", buildJsonObject { put("query", s.query) })
                        else tool("tap_node", buildJsonObject { put("index", s.nodeIdx) })
                    } else {
                        val svc = TarxAccessibilityService.instance
                        if (svc == null) tool("tap_element", buildJsonObject { put("query", s.query) })
                        else {
                            // The step may have waited in the queue: look the element up again, never reuse old coordinates or numbers.
                            // Cache first, then a one-element lookup, then the slower full read and screenshot.
                            var hit = ScreenIndex.findLocal(s.query) ?: ScreenMapper.find(s.query)
                            var ok = hit == null && LiveTap.click(svc, s.query)
                            if (!ok) {
                                if (hit == null) { svc.refreshNow(); hit = ScreenIndex.findLocal(s.query) ?: ScreenMapper.find(s.query) }
                                if (hit == null) { HotFrame.capture(svc); hit = ScreenIndex.findLocal(s.query) }
                                ok = hit != null && svc.tapHotPoint(hit!!.cx, hit!!.cy)
                            }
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
            if (s.play && (s.target == null || s.target == "youtube" || s.target == "browser" || named != null) && !live.isOffScreen()) {
                val song = SongPlay.clean(s.query).ifBlank { s.query }
                val ask = Defaults.question(app, song, named)
                if (ask != null) { why = ask; live.addEntry("tarx", ask); false }
                else SongPlay.play(app, song, named).also { ok ->
                    if (ok) { lastPkg = app.packageName; lastPkgAt = System.currentTimeMillis() }
                    else why = "The music app could not be opened."
                }
            }
            else if (route != null && !live.isOffScreen() && InstantControls.view(app, route.url, route.pkg)) {
                route.pkg?.let { lastPkg = it; lastPkgAt = System.currentTimeMillis() }
                true
            } else tool("web_search", buildJsonObject { put("query", s.query) }).also { if (it && live.localMode) live.local.sayFetched() }
        }
    }
}
