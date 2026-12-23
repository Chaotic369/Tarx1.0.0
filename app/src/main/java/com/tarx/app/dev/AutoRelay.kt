package com.tarx.app.dev

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import com.tarx.app.executor.ScreenDriver
import com.tarx.app.executor.TarxAccessibilityService
import com.tarx.app.executor.UiNode
import com.tarx.app.executor.signature
import com.tarx.app.executor.walk
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.thread

/**
 * Carries one message to the AI app and brings the reply back: paste, send, wait, copy.
 * Any step it cannot confirm stops the automation and hands that message to the user; the job keeps waiting.
 * It only types or taps while the chosen AI app is the app in front.
 */
object AutoRelay {
    private class Stop(why: String) : Exception(why)
    private class Gone : Exception()

    fun ready(c: Context) = DevLoop.cfg(c).getBoolean("auto", true) && TarxAccessibilityService.connected

    fun start(c: Context, app: AiApp, m: DevBridge.Message) {
        DevBridge.sent = true   // the screen must not send it a second time
        thread(name = "tarx-relay") {
            try {
                runBlocking { Run(c.applicationContext, app, m).go() }
            } catch (e: Gone) {
                // answered or cancelled meanwhile
            } catch (e: Exception) {
                if (DevBridge.pending !== m) return@thread
                val copied = runCatching {
                    c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Tarx Dev", m.text))
                }.isSuccess
                DevService.ask(c, "Auto mode stopped: ${e.message}. " +
                    (if (copied) "The message is copied. " else "") +
                    "If it was not sent, paste it in ${app.name}. Then copy the reply and tap here.")
            }
        }
    }

    /** Types one message into a new chat and sends it. Returns only after the send is confirmed. Call off the main thread. */
    fun sendOnly(c: Context, app: AiApp, text: String): Result<Unit> =
        runCatching { runBlocking { Run(c.applicationContext, app, null).prompt(text) } }

    private class Run(val c: Context, val app: AiApp, val m: DevBridge.Message?) {
        private val service = TarxAccessibilityService.instance ?: throw Stop("accessibility is off")
        private val drv: ScreenDriver = service.driver()

        suspend fun prompt(text: String) {
            open()
            tap(AiApps.NEW_CHAT); delay(1200)
            send(text)
        }

        suspend fun go() {
            val m = m ?: return
            open()
            if (m.newChat) { tap(AiApps.NEW_CHAT); delay(1200) }
            send(m.text)
            waitForReply()
            if (collect()) return
            // A cut-off reply: ask for it again in smaller form, once.
            DevBridge.clearParts()
            send("I could not read a complete reply. Send it again as ONE code block fenced with four backticks, " +
                "with fewer commands, ending with @@END_OF_REPLY ${m.id}")
            waitForReply()
            if (!collect()) throw Stop("the reply could not be copied")
        }

        private fun alive() { if (m != null && DevBridge.pending !== m) throw Gone() }

        private suspend fun inFront() = drv.currentPackage() == app.pkg

        private suspend fun open() {
            val i = c.packageManager.getLaunchIntentForPackage(app.pkg) ?: throw Stop("${app.name} is not installed")
            repeat(3) {
                alive()
                service.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                repeat(10) { delay(500); if (inFront()) { delay(800); return } }
            }
            throw Stop("${app.name} did not open (is the phone locked?)")
        }

        private suspend fun nodes(): List<UiNode> {
            alive()
            if (!inFront()) throw Stop("${app.name} is no longer on screen")
            return drv.root()?.walk()?.filter { it.visible }?.toList() ?: emptyList()
        }

        private fun UiNode.says(labels: List<String>) =
            labels.any { text?.trim().equals(it, true) || contentDesc?.trim().equals(it, true) }

        private fun List<UiNode>.shows(rx: Regex) = any { n ->
            listOfNotNull(n.text, n.contentDesc).any { it.length < 90 && rx.matches(it.trim()) }
        }

        private suspend fun tap(labels: List<String>): Boolean {
            val n = nodes().filter { it.says(labels) }.maxByOrNull { it.bounds.cy } ?: return false
            return n.click() || drv.tapAt(n.bounds.cx, n.bounds.cy)
        }

        private suspend fun input(): UiNode? = nodes().filter { it.editable && !it.password }.maxByOrNull { it.bounds.cy }

        private fun UiNode?.typed() = if (this == null || showingHint) "" else text.orEmpty()

        private suspend fun send(message: String) {
            var box = input()
            if (box == null) {
                delay(2000)
                box = input() ?: throw Stop(
                    if (nodes().shows(AiApps.SIGNED_OUT)) "${app.name} wants you to sign in" else "no message box was found")
            }
            val want = message.length * 9 / 10
            box.pasteText(message)
            delay(900)
            if (input().typed().length < want) { input()?.setText(message); delay(900) }
            // Some apps turn a long paste into an attached file and leave the box empty.
            val attached = nodes().any { (it.text ?: it.contentDesc).orEmpty().let { t -> t.length < 40 && (t.contains("pasted", true) || t.endsWith(".txt")) } }
            val length = input().typed().length
            if (length < want && !attached) throw Stop("the message could not be pasted completely")

            if (!tap(AiApps.SEND)) {
                // Unlabelled send icon: the right-most button level with the message box.
                val field = input() ?: throw Stop("the message box disappeared")
                val (w, h) = drv.screenSize()
                val button = nodes().filter {
                    it.clickable && !it.editable && it.bounds.cx > w * 3 / 4 &&
                        it.bounds.cy in (field.bounds.t - h / 50)..(field.bounds.b + h / 8) && it.bounds.area < w.toLong() * h / 30
                }.maxWithOrNull(compareBy<UiNode> { it.bounds.cy }.thenBy { it.bounds.cx }) ?: throw Stop("no send button was found")
                button.click()
            }
            delay(1500)
            if (length > 0 && input().typed().length >= want) throw Stop("the message did not send")
        }

        /** Done when the screen has been still for a while and there is no Stop button. */
        private suspend fun waitForReply() {
            val start = System.currentTimeMillis()
            var last = 0
            var still = 0
            var retries = 0
            while (System.currentTimeMillis() - start < 10 * 60_000) {
                delay(2000)
                val all = nodes()
                if (all.shows(AiApps.CHAT_FULL)) { DevBridge.chatFull = true; throw Stop("this chat is full, the next job turn opens a new one") }
                if (all.shows(AiApps.BUSY)) {
                    if (++retries > 3) throw Stop("${app.name} keeps reporting that it is busy")
                    delay(15_000L * retries)
                    tap(AiApps.RETRY)
                    still = 0
                    continue
                }
                if (tap(AiApps.CONTINUE)) { still = 0; continue }
                val now = drv.root()?.signature() ?: 0
                still = if (now == last && all.none { it.says(AiApps.STOP) }) still + 1 else 0
                last = now
                if (still >= 4 && System.currentTimeMillis() - start > 10_000) return
            }
            throw Stop("no finished reply after 10 minutes")
        }

        private suspend fun scroll(forward: Boolean): Boolean {
            val list = nodes().filter { it.scrollable && !it.editable }.maxByOrNull { it.bounds.area } ?: return false
            return list.scroll(forward).also { delay(500) }
        }

        /** Tries the Copy buttons from the newest upwards until a complete reply for this turn arrives. */
        private suspend fun collect(): Boolean {
            var down = 0
            while (down++ < 15 && scroll(true)) Unit
            val tried = HashSet<String>()
            repeat(6) {
                var spots = nodes().filter { it.says(AiApps.COPY) }.map { it.bounds.cx to it.bounds.cy }
                if (spots.isEmpty()) spots = drv.ocrLines().filter { line -> AiApps.COPY.any { line.text.trim().equals(it, true) } }.map { it.cx to it.cy }
                for ((x, y) in spots.sortedByDescending { it.second }) {
                    alive()
                    if (!inFront()) open()
                    if (!tried.add("$x,$y," + (drv.root()?.signature() ?: 0))) continue
                    drv.tapAt(x, y)
                    delay(500)
                    // Android lets only the app in front read the clipboard: show Tarx Dev, which picks it up.
                    service.startActivity(Intent(c, DevActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
                    delay(1500)
                    if (DevBridge.pending !== m) return true
                    open()
                }
                if (!scroll(false)) return false
            }
            return false
        }
    }
}
