package com.tarx.app.browser

import android.os.SystemClock
import android.view.MotionEvent
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import org.json.JSONTokener

/** Reads and drives one page. Create it before the WebView's first loadUrl. */
class DomAgent(private val web: WebView, onState: (generating: Boolean, url: String) -> Unit = { _, _ -> }) {
    private val script = HotPushManager.read(web.context, "dom_agent.js")
        .replace("__SELECTORS__", HotPushManager.read(web.context, "ai_selectors.json"))
    private val early = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

    init {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(web, "tarxBus", setOf("*")) { _, message, _, isMainFrame, _ ->
                if (isMainFrame) runCatching {
                    val o = JSONObject(message.data.orEmpty())
                    if (o.getString("type") == "state") onState(o.getInt("gen") == 1, o.getString("url"))
                }
            }
        }
        if (early) WebViewCompat.addDocumentStartJavaScript(web, script, setOf("*"))
    }

    fun onPageFinished() { if (!early) web.evaluateJavascript(script, null) }

    /** cmd: snapshot, lastReply, code, scroll, find, click, type, where. */
    fun run(cmd: String, args: JSONObject = JSONObject(), done: (String) -> Unit = {}) {
        val js = "window.__tarx?window.__tarx.run(${JSONObject.quote(cmd)},$args):'error: page not readable'"
        web.evaluateJavascript(js) { raw -> done(runCatching { JSONTokener(raw).nextValue().toString() }.getOrDefault("")) }
    }

    /** A real finger tap, for buttons that ignore a scripted click. */
    fun tap(target: String, done: (String) -> Unit = {}) = run("where", JSONObject().put("target", target)) { r ->
        val p = runCatching { JSONObject(r) }.getOrNull() ?: return@run done(r)
        val scale = web.width / p.getDouble("w")
        val x = (p.getDouble("x") * scale).toFloat()
        val y = (p.getDouble("y") * scale).toFloat()
        val t = SystemClock.uptimeMillis()
        for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val e = MotionEvent.obtain(t, SystemClock.uptimeMillis(), action, x, y, 0)
            web.dispatchTouchEvent(e)
            e.recycle()
        }
        done("ok")
    }
}
