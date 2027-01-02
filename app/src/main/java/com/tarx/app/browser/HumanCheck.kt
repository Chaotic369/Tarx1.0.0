package com.tarx.app.browser

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import kotlin.coroutines.resume

/** Waits while the person does a human check, then hands the page back. It never touches the page. */
object HumanCheck {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    fun cancel() { job?.cancel() }

    private suspend fun ask(cmd: String): String = withTimeoutOrNull(3_000L) {
        suspendCancellableCoroutine<String> { c ->
            val agent = BrowserVoice.space?.fetch?.agent()
            if (agent == null) c.resume("") else agent.run(cmd) { if (c.isActive) c.resume(it) }
        }
    }.orEmpty()

    /** [done] gets the page after three clear reads in a row. Gives up quietly after five minutes. */
    fun watch(done: (url: String, text: String) -> Unit) {
        cancel()
        job = scope.launch {
            var clear = 0
            repeat(200) {
                delay(1_500)
                clear = if (ask("check") == "clear") clear + 1 else 0
                if (clear >= 3) {
                    val page = runCatching { JSONObject(ask("extract")) }.getOrNull() ?: return@launch
                    if (!page.optBoolean("needsUser")) done(page.optString("url"), page.optString("text"))
                    return@launch
                }
            }
        }
    }
}
