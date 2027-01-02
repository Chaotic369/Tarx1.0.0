package com.tarx.app.browser

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Sends a message to Gemini, Claude or ChatGPT in the Tarx browser and returns the complete new reply.
 * Auto-scrolls while streaming and captures immediately once generation ends and @@END_OF_REPLY arrives.
 * Blocking, so call it off the main thread. One exchange at a time.
 */
object BrowserRelay {
    private const val PART = 14_000       // stays below inline-paste attachment limits
    private const val POLL = 120L
    private const val BLANK = 90_000L     // no reply and no Stop button at all
    private const val LIMIT = 480_000L    // one attempt; DevLoop retries
    private const val STALE = 60_000L     // reply unchanged this long: the Stop button is not trusted
    private const val STALL = 120_000L    // nothing moves at all: give up this attempt
    private const val OFFSCREEN = 600_000L
    private val main = Handler(Looper.getMainLooper())
    /** "reread" or "resend", asked for by the user or Tarx while a reply is awaited. */
    @Volatile private var nudge = ""
    /** What the wait sees right now; empty when no reply is awaited. */
    @Volatile var state = ""
        private set

    fun nudge(what: String): Boolean {
        if (state.isEmpty()) return false
        nudge = what
        return true
    }
    private val AI_SITES = setOf("Gemini", "Claude", "ChatGPT")
    /** Address of the conversation that gave the latest reply. */
    @Volatile var lastUrl = ""
        private set
    /** The page that holds the latest conversation. */
    @Volatile var lastSite = ""
        private set

    @Synchronized
    fun ask(site: String, message: String, newChat: Boolean, allowFallback: Boolean = false, marked: Boolean = false,
            note: (String) -> Unit = {}, resume: String? = null): String {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Relay must not run on the main thread." }
        until(600_000, "Tarx was not on screen for 10 minutes.") { onMain { BrowserVoice.space?.isOnScreen() == true } }
        val active = onMain { BrowserVoice.space?.top?.current?.takeIf { it in AI_SITES } }
        // A new job starts on the chosen AI; a follow-up stays with the page that has the conversation.
        val first = if (newChat) listOf(site, active) else listOf(active, site)
        val candidates = if (allowFallback) (first + listOf("Gemini", "Claude", "ChatGPT")).filterNotNull().distinct() else listOf(site)
        var chosen: AiPane? = null
        var chosenSite = candidates.first()
        for ((idx, cand) in candidates.withIndex()) {
            val p = onMain {
                val space = BrowserVoice.space?.takeIf { it.isOnScreen() } ?: error("Open Tarx and keep it on screen.")
                if (space.mode == "hidden") space.set("half")
                space.paneFor(cand).also { it.show(cand) }
            }
            Thread.sleep(250)
            val pre = probe(p)
            android.util.Log.i("TarxDev", "Relay candidate=$cand pre=$pre newChat=$newChat")
            if (resume != null) {
                if (onMain { p.url } != resume) { onMain { p.go(resume) }; Thread.sleep(3_500) }   // let the old messages load
            } else if (newChat) { onMain { p.newChat() }; Thread.sleep(1_400) }
            val waitMs = if (idx < candidates.lastIndex) 12_000L else 45_000L
            val ok = runCatching {
                until(waitMs, "not ready") {
                    val s = probe(p)
                    s != null && s.getBoolean("ready") && !s.getBoolean("busy") && (!newChat || s.getInt("old") == 0)
                }
                true
            }.getOrDefault(false)
            if (ok) { chosen = p; chosenSite = cand; break }
        }
        val pane = chosen ?: error("The $chosenSite page did not become ready. Are you signed in?")
        if (resume != null) {
            val id = android.net.Uri.parse(resume).lastPathSegment.orEmpty()
            check(onMain { pane.url }.contains(id)) { "The earlier chat could not be opened." }
        }
        lastSite = chosenSite
        val parts = split(message)
        var reply = ""
        parts.forEachIndexed { i, part ->
            val text = if (parts.size == 1) part else
                "PART ${i + 1} of ${parts.size}. " +
                (if (i < parts.lastIndex) "More follows: reply only OK.\n" else "This is the last part: now answer the whole message.\n") + part
            reply = try { exchange(pane, text, marked && i == parts.lastIndex, note) } finally { state = ""; nudge = "" }
        }
        lastUrl = runCatching { onMain { pane.url } }.getOrDefault("")
        return reply
    }

    /** Cuts at line breaks where it can. Nothing is dropped: the parts join back to the message. */
    private fun split(message: String): List<String> {
        val out = ArrayList<String>()
        var from = 0
        while (message.length - from > PART) {
            val line = message.lastIndexOf('\n', from + PART - 1)
            var to = if (line > from + PART / 2) line + 1 else from + PART
            if (message[to - 1].isHighSurrogate()) to--
            out.add(message.substring(from, to))
            from = to
        }
        out.add(message.substring(from))
        return out
    }

    private fun send(pane: AiPane, text: String) {
        var put = ""
        for (attempt in 0..2) {
            // Stop at the first success: composing again pasted the same message (or attachment) a second and third time.
            put = run(pane, "compose", JSONObject().put("text", text))
            if (put == "ok") break
            Thread.sleep(250)
        }
        android.util.Log.i("TarxDev", "compose=$put len=${text.length}"); check(put == "ok") { put }
        until(10_000, "The send button did not become active.") { run(pane, "submit") == "ok" }
        until(20_000, "The message was not sent.") {
            val s = probe(pane)
            s != null && (s.getInt("left") == 0 || s.getBoolean("busy") || s.getInt("n") > 0)
        }
    }

    private fun exchange(pane: AiPane, text: String, marked: Boolean, note: (String) -> Unit): String {
        nudge = ""
        state = "sending the message"
        send(pane, text)
        state = "waiting for the reply"
        var resent = false
        var start = SystemClock.elapsedRealtime()
        var changed = start
        var moved = start          // last time anything at all on the page changed
        var page = -1
        var last = start
        var hidden = 0L
        var sig = ""
        var sawBusy = false
        var continues = 0
        var seen = start
        var reloaded = false
        val turn = Regex("(?m)^TURN (\\d+)$").find(text)?.groupValues?.get(1)?.toInt() ?: 0
        var rescueAt = start + 5_000L
        var seenState = "the page never answered"
        while (true) {
            Thread.sleep(POLL)
            val now = SystemClock.elapsedRealtime()
            com.tarx.app.dev.DevBridge.checkCancel()
            val step = now - last
            last = now
            // Off screen the page may stop drawing the reply. Pause the clocks and say so.
            if (!runCatching { onMain { BrowserVoice.space?.isOnScreen() == true } }.getOrDefault(true)) {
                if (hidden == 0L) note("Paused: open Tarx and keep it on screen so the patch can continue.")
                hidden += step
                check(hidden < OFFSCREEN) { "Tarx was off screen for 10 minutes." }
                start += step; changed += step; moved += step; seen += step; rescueAt += step
                state = "paused, Tarx is not on screen"
                continue
            }
            hidden = 0L
            check(now - start < LIMIT) { "The reply took more than 8 minutes." }
            val s = probe(pane)
            // Fallback: if the normal reading has not finished, look for this turn's marked block in the whole page.
            if (marked && turn > 0 && now >= rescueAt) {
                rescueAt = now + 3_000L
                val found = run(pane, "rescue", JSONObject().put("turn", turn))
                if (found.startsWith("@@BEGIN")) { android.util.Log.i("TarxDev", "rescued reply for turn $turn"); return found }
            }
            if (s == null) {
                // The page script is gone (reload or crash): put it back once, then give up with a reason.
                if (!reloaded && now - seen > 15_000L) { reloaded = true; main.post { pane.agent()?.onPageFinished() } }
                check(now - seen < 60_000L) { "Tarx lost contact with the AI page for 60 seconds." }
                continue
            }
            seen = now
            seenState = "replies=" + s.optInt("n") + " writing=" + s.optBoolean("busy") + " endMarker=" + s.optBoolean("eof")
            state = "waiting ${(now - start) / 1000}s for the reply, $seenState"
            var busy = s.getBoolean("busy")
            if (busy) sawBusy = true
            val curSig = s.getString("sig")
            if (curSig != sig) { sig = curSig; changed = now; moved = now }
            val size = s.optInt("page")
            if (size != page) { page = size; moved = now }
            val idle = now - if (s.getInt("n") > 0) changed else moved
            // A Stop button that stays up over a finished reply must not hold the job.
            if (busy && s.getInt("n") > 0 && idle >= STALE) busy = false
            val blank = !busy && !sawBusy && s.getInt("n") == 0
            val asked = nudge
            nudge = ""
            if (asked == "reread") {
                val found = run(pane, "rescue", JSONObject().put("turn", turn))
                if (found.startsWith("@@BEGIN")) return found
                val shown = run(pane, "answer")
                if (Regex("@@END_OF_REPLY[ \\t]*$turn\\b").containsMatchIn(shown)) return shown
            }
            // Send again when asked, or once by itself if the page shows no sign of the message.
            if (asked == "resend" || (!busy && blank && !resent && now - changed >= BLANK / 2)) {
                resent = true
                com.tarx.app.dev.DevBridge.checkCancel()
                if (s.getBoolean("busy")) { run(pane, "stop"); Thread.sleep(500) }
                send(pane, text)
                changed = SystemClock.elapsedRealtime()
                moved = changed
                sawBusy = false
                continue
            }
            if (idle >= if (blank) BLANK else STALL) {
                error("No readable reply for ${idle / 1000} seconds ($seenState ${run(pane, "diag")}).")
            }
            val eof = s.optBoolean("eof", false)
            val quiet = com.tarx.app.dev.DevRoute.quietMs(eof, busy, sawBusy, marked)
            if (busy || s.getInt("n") == 0 || now - changed < quiet) continue
            if (!eof && s.getBoolean("more") && continues < 5) {
                run(pane, "continue")
                continues++
                changed = now
                continue
            }
            android.util.Log.i("TarxDev", "capturing answer"); return run(pane, "answer").also { check(it.isNotBlank() && !it.startsWith("error:")) { "Could not read the reply." } }
        }
    }

    private fun until(ms: Long, problem: String, ok: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + ms
        while (!ok()) {
            com.tarx.app.dev.DevBridge.checkCancel()
            check(SystemClock.elapsedRealtime() < end) { problem }
            Thread.sleep(POLL)
        }
    }

    private fun probe(pane: AiPane) = runCatching { JSONObject(run(pane, "probe")) }.getOrNull()

    private fun run(pane: AiPane, cmd: String, args: JSONObject = JSONObject()): String {
        val latch = CountDownLatch(1)
        var result = ""
        main.post {
            val agent = pane.agent()
            if (agent == null) latch.countDown() else agent.run(cmd, args) { result = it; latch.countDown() }
        }
        latch.await(10, TimeUnit.SECONDS)
        return result
    }

    private fun <T> onMain(block: () -> T): T {
        val latch = CountDownLatch(1)
        var result: Result<T>? = null
        main.post { result = runCatching(block); latch.countDown() }
        check(latch.await(10, TimeUnit.SECONDS)) { "Tarx did not respond." }
        return result!!.getOrThrow()
    }
}



