package com.tarx.app.browser

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Sends a message to Gemini, Claude or ChatGPT in the Tarx browser and returns the complete new reply.
 * There is no fixed wait: it ends when the page stops generating and the reply stops changing.
 * Blocking, so call it off the main thread. One exchange at a time.
 */
object BrowserRelay {
    private const val PART = 12_000      // longer messages go in numbered parts
    private const val POLL = 250L
    private const val SILENCE = 180_000L // give up after this long with no change at all
    private const val LIMIT = 900_000L
    private val main = Handler(Looper.getMainLooper())

    @Synchronized
    fun ask(site: String, message: String, newChat: Boolean): String {
        check(Looper.myLooper() != Looper.getMainLooper()) { "Relay must not run on the main thread." }
        // Switching to another app pauses the job instead of failing it.
        until(600_000, "Tarx was not on screen for 10 minutes.") { onMain { BrowserVoice.space?.isOnScreen() == true } }
        val pane = onMain {
            val space = BrowserVoice.space?.takeIf { it.isOnScreen() } ?: error("Open Tarx and keep it on screen.")
            if (space.mode == "hidden") space.set("half")
            val p = space.paneFor(site)
            p.show(site)
            if (newChat) p.newChat()
            p
        }
        if (newChat) Thread.sleep(800)   // let the old page go before looking at the new one
        until(45_000, "The $site page did not become ready. Are you signed in?") {
            val s = probe(pane)
            s != null && s.getBoolean("ready") && !s.getBoolean("busy") && (!newChat || s.getInt("old") == 0)
        }
        val parts = split(message)
        var reply = ""
        parts.forEachIndexed { i, part ->
            val text = if (parts.size == 1) part else
                "PART ${i + 1} of ${parts.size}. " +
                (if (i < parts.lastIndex) "More follows: reply only OK.\n" else "This is the last part: now answer the whole message.\n") + part
            reply = exchange(pane, text)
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

    private fun exchange(pane: AiPane, text: String): String {
        val put = run(pane, "compose", JSONObject().put("text", text))
        check(put == "ok") { put }
        until(10_000, "The send button did not become active.") { run(pane, "submit") == "ok" }
        // Never pressed twice: a second press could send the message again.
        until(20_000, "The message was not sent.") {
            val s = probe(pane)
            s != null && (s.getInt("left") == 0 || s.getBoolean("busy"))
        }
        val start = SystemClock.elapsedRealtime()
        var changed = start
        var sig = ""
        var sawBusy = false
        var continues = 0
        while (true) {
            Thread.sleep(POLL)
            val now = SystemClock.elapsedRealtime()
            check(now - start < LIMIT) { "The reply took more than 15 minutes." }
            val s = probe(pane) ?: continue
            val busy = s.getBoolean("busy")
            if (busy) sawBusy = true
            if (s.getString("sig") != sig) { sig = s.getString("sig"); changed = now }
            check(now - changed < SILENCE) { "Nothing changed for 3 minutes." }
            val quiet = if (sawBusy) 1_200L else 4_000L   // longer when the page never showed a stop button
            if (busy || s.getInt("n") == 0 || now - changed < quiet) continue
            if (s.getBoolean("more") && continues < 5) { run(pane, "continue"); continues++; changed = now; continue }
            return run(pane, "answer").also { check(it.isNotBlank() && !it.startsWith("error:")) { "Could not read the reply." } }
        }
    }

    private fun until(ms: Long, problem: String, ok: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + ms
        while (!ok()) {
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
