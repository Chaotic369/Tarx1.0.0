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
    private const val SILENCE = 180_000L
    private const val BLANK = 90_000L     // no reply and no Stop button at all
    private const val LIMIT = 900_000L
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
    /** The page that holds the latest conversation. */
    @Volatile var lastSite = ""
        private set

    @Synchronized
    fun ask(site: String, message: String, newChat: Boolean, allowFallback: Boolean = false, marked: Boolean = false): String {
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
            if (newChat) { onMain { p.newChat() }; Thread.sleep(1_400) }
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
        lastSite = chosenSite
        val parts = split(message)
        var reply = ""
        parts.forEachIndexed { i, part ->
            val text = if (parts.size == 1) part else
                "PART ${i + 1} of ${parts.size}. " +
                (if (i < parts.lastIndex) "More follows: reply only OK.\n" else "This is the last part: now answer the whole message.\n") + part
            reply = try { exchange(pane, text, marked && i == parts.lastIndex) } finally { state = ""; nudge = "" }
        }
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

    private fun exchange(pane: AiPane, text: String, marked: Boolean): String {
        nudge = ""
        state = "sending the message"
        send(pane, text)
        state = "waiting for the reply"
        var resent = false
        val start = SystemClock.elapsedRealtime()
        var changed = start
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
            check(now - start < LIMIT) { "The reply took more than 15 minutes." }
            com.tarx.app.dev.DevBridge.checkCancel()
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
            val busy = s.getBoolean("busy")
            if (busy) sawBusy = true
            val curSig = s.getString("sig")
            if (curSig != sig) { sig = curSig; changed = now }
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
            if (!busy && (asked == "resend" || (blank && !resent && now - changed >= BLANK / 2))) {
                resent = true
                com.tarx.app.dev.DevBridge.checkCancel()
                send(pane, text)
                changed = SystemClock.elapsedRealtime()
                sawBusy = false
                continue
            }
            if (now - changed >= if (blank) BLANK else SILENCE) {
                error("No readable reply for ${(now - changed) / 1000} seconds ($seenState ${run(pane, "diag")}).")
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



