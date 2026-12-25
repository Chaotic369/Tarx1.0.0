package com.tarx.app.browser

import kotlinx.coroutines.launch
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.util.Base64
import android.view.*
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import com.tarx.app.TarxApp
import com.tarx.app.executor.OrbView
import com.tarx.app.executor.SvgIconView
import com.tarx.app.executor.uiFont
import androidx.core.graphics.ColorUtils
import org.json.JSONObject
import java.net.URL

/** A small browser floating over any app: live page, pictures and answer. Main thread only. */
object FloatingBrowser {
    private var root: FrameLayout? = null
    private var panel: View? = null
    private var startScale = 1f
    private var moved = false
    private var words: TextView? = null
    private var ready = false
    private var keepUntil = 0L
    private var wm: WindowManager? = null
    private var lp: WindowManager.LayoutParams? = null
    private var web: WebView? = null
    var agent: DomAgent? = null; private set
    var url = ""; private set
    private lateinit var title: TextView
    private lateinit var body: LinearLayout
    private lateinit var info: LinearLayout
    private lateinit var page: FrameLayout
    private lateinit var cover: FrameLayout
    private var big = false
    private var orb: OrbView? = null
    private val ease = android.view.animation.DecelerateInterpolator(1.8f)
    private var generation = 0

    private fun Context.dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun box(color: String, r: Float) = GradientDrawable().apply { setColor(Color.parseColor(color)); cornerRadius = r }
    private fun width43(c: Context) = minOf(c.dp(264), c.resources.displayMetrics.widthPixels - c.dp(24)) * 3 / 4 - c.dp(64)
    private fun accent(c: Context) = runCatching { Color.parseColor(TarxApp.get(c).latestPrefs.accent) }.getOrDefault(Color.parseColor("#6C72F5"))
    /** The same surface, opacity and ink as the voice overlay, including the person's overlay settings. */
    private class Skin(c: Context) {
        val style = com.tarx.app.executor.OverlayStyle.from(TarxApp.get(c).latestPrefs)
        private val base = Color.parseColor(com.tarx.app.data.ThemeMode.surface(c, style.bg))
        val light = ColorUtils.calculateLuminance(base) > 0.35
        private fun hex(v: Int) = String.format("#%08X", v)
        val panel = hex(ColorUtils.setAlphaComponent(base, style.opacity.coerceIn(0, 100) * 255 / 100))
        val pill = hex(ColorUtils.blendARGB(base, if (light) Color.BLACK else Color.WHITE, 0.06f))
        val ink = if (light) "#111827" else "#F2F4F8"
        val mute = if (light) "#4B5263" else "#A7AFC2"
        val radius = if (style.radius == 20) 28 else style.radius.coerceIn(0, 34)
    }
    private fun tint(c: Context, r: Int) = box(Skin(c).pill, c.dp(r).toFloat())
    private fun text(c: Context, s: String, size: Float, color: String = Skin(c).ink) = TextView(c).apply {
        text = s; textSize = size; setTextColor(Color.parseColor(color)); typeface = uiFont(c, size >= 13f); includeFontPadding = false
    }

    /** False when Tarx has no permission to draw over other apps. */
    fun open(ctx: Context, heading: String): Boolean {
        val (c, type) = TarxApp.get(ctx).overlay.floatingHost() ?: return false
        if (root == null) { com.tarx.app.executor.FileManagerOverlay.close(); if (!build(c, type)) return false }
        generation++
        root?.removeCallbacks(dismiss)
        ready = false; keepUntil = 0L; words?.text = ""
        web?.onResume(); web?.alpha = 0f; orb?.liveActive = true
        title.text = heading
        info.removeAllViews()
        cover.visibility = View.VISIBLE
        info.orientation = LinearLayout.VERTICAL
        // pulsing placeholders while the hidden page loads
        for (h in intArrayOf(70, 12, 28)) info.addView(View(c).apply {
            background = tint(c, 20)
            animate().alpha(0.4f).setDuration(700L).withEndAction { animate().alpha(1f).setDuration(700L).start() }.start()
        }, LinearLayout.LayoutParams(-1, c.dp(h)).apply { topMargin = c.dp(10) })
        return true
    }

    private fun build(c: Context, type: Int): Boolean = runCatching {
        val w = WebView(c).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
        }
        AdBlock.install(w)
        val a = DomAgent(w)
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, u: String) { url = u; a.onPageFinished() }
            override fun doUpdateVisitedHistory(view: WebView, u: String, reload: Boolean) { url = u }
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean { FloatingBrowser.hide(); return true }
        }
        title = text(c, "", 13f).apply { maxLines = 1; setPadding(c.dp(10), 0, 0, 0) }
        fun button(path: String, label: String, tap: () -> Unit) = FrameLayout(c).apply {
            addView(SvgIconView(c, path, filled = false).apply { setColor(Color.parseColor(Skin(c).mute)) },
                FrameLayout.LayoutParams(c.dp(12), c.dp(12), Gravity.CENTER))
            contentDescription = label; setOnClickListener { tap() }
        }
        val buttons = LinearLayout(c).apply {
            addView(button("M6,12 H18", "Minimise") { body.visibility = if (body.visibility == View.VISIBLE) View.GONE else View.VISIBLE }, c.dp(28), c.dp(26))
            addView(button("M14,5 H19 V10 M19,5 L13,11 M10,19 H5 V14 M5,19 L11,13", "Resize") { if (cover.visibility == View.VISIBLE) resize(!big) else { cover.visibility = View.VISIBLE; resize(false) } }, c.dp(28), c.dp(26))
            addView(button("M7,7 L17,17 M17,7 L7,17", "Close") { hide() }, c.dp(28), c.dp(26))
        }
        val head = FrameLayout(c)
        info = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(8), 0, c.dp(8), c.dp(8)) }
        // the page loads underneath; only Tarx's own preview is seen
        cover = FrameLayout(c).apply { addView(info, -1, -1); isClickable = true }
        page = FrameLayout(c).apply { addView(w, -1, -1); addView(cover, -1, -1) }
        val said = text(c, "", 10.5f).apply {
            maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.START; gravity = Gravity.CENTER_VERTICAL
            setPadding(c.dp(12), 0, c.dp(12), c.dp(4))
        }
        words = said
        body = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            addView(page, LinearLayout.LayoutParams(-1, width43(c)))
            addView(said, -1, c.dp(32))
        }
        val card = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            val look = Skin(c)
            val glass = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(Color.parseColor(look.panel), accent(c), 0.16f), Color.alpha(Color.parseColor(look.panel)))
            background = box(String.format("#%08X", glass), c.dp(look.radius).toFloat()).apply { setStroke(c.dp(1), accent(c)) }
            clipToOutline = true; elevation = c.dp(8).toFloat()
            addView(head, -1, c.dp(44))
            addView(body, -1, -2)
        }
        // Lay the card out around the overlay orb, so the orb itself never moves.
        val dm = c.resources.displayMetrics
        val overlay = TarxApp.get(c).overlay
        val spot = overlay.orbSpot() ?: intArrayOf(dm.widthPixels / 2, c.dp(72), c.dp(40))
        val width = minOf(c.dp(264), dm.widthPixels - c.dp(16))
        val pad = c.dp(16)
        val margin = c.dp(8)
        fun inside(v: Int) = v.coerceIn(margin, maxOf(margin, dm.widthPixels - width - margin))
        // orb top left when the card fits there, otherwise the card is centred on the orb
        val wanted = spot[0] - c.dp(26)
        val left = if (inside(wanted) == wanted) wanted else inside(spot[0] - width / 2)
        val orbX = (spot[0] - left - c.dp(11)).coerceIn(c.dp(15), width - c.dp(37))
        val top = (spot[1] - c.dp(22)).coerceIn(margin, maxOf(margin, dm.heightPixels - width43(c) - c.dp(80)))
        // title and buttons go wherever the orb is not
        fun slot(x: Int, w: Int) = FrameLayout.LayoutParams(maxOf(0, w), c.dp(44)).apply { leftMargin = x }
        val buttonsLeft = orbX > width - c.dp(124)
        title.setPadding(0, 0, 0, 0); title.gravity = Gravity.CENTER_VERTICAL
        head.addView(title, when {
            buttonsLeft -> slot(c.dp(104), orbX - c.dp(112))
            orbX < c.dp(60) -> slot(orbX + c.dp(32), width - orbX - c.dp(130))
            else -> slot(c.dp(16), orbX - c.dp(24))
        })
        head.addView(buttons, FrameLayout.LayoutParams(c.dp(84), c.dp(26)).apply {
            leftMargin = if (buttonsLeft) c.dp(12) else width - c.dp(94); topMargin = c.dp(9)
        })
        val mark = OrbView(c).apply { accent = overlay.orbAccent ?: this@FloatingBrowser.accent(c); liveActive = true; onLight = Skin(c).light }
        val frame = object : FrameLayout(c) {
            // touching the card keeps it up for longer
            override fun dispatchTouchEvent(e: MotionEvent): Boolean {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) removeCallbacks(dismiss)
                if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) later(8000L)
                return super.dispatchTouchEvent(e)
            }
        }.apply {
            setPadding(pad, pad, pad, pad); clipChildren = false; clipToPadding = false
            addView(card, -1, -2)
            addView(mark, FrameLayout.LayoutParams(c.dp(22), c.dp(22)).apply { leftMargin = orbX; topMargin = c.dp(11) })
        }
        @Suppress("DEPRECATION")
        val p = WindowManager.LayoutParams(width + pad * 2, -2, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.START; x = left - pad; y = top - pad }
        var fx = 0f; var fy = 0f; var sx = 0; var sy = 0
        head.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) { fx = e.rawX; fy = e.rawY; sx = p.x; sy = p.y }
            if (e.actionMasked == MotionEvent.ACTION_MOVE) {
                if (kotlin.math.abs(e.rawX - fx) + kotlin.math.abs(e.rawY - fy) < c.dp(8)) return@setOnTouchListener true
                moved = true
                p.x = (sx + e.rawX - fx).toInt().coerceIn(-pad, maxOf(-pad, dm.widthPixels - width - pad))
                p.y = (sy + e.rawY - fy).toInt().coerceIn(-pad, dm.heightPixels - c.dp(100))
                root?.let { wm?.updateViewLayout(it, p) }
            }
            true
        }
        val manager = c.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        manager.addView(frame, p)
        // the card grows out of the orb while the orb shrinks in place: only scale and fade, no relayout
        startScale = spot[2].toFloat() / c.dp(22)
        moved = false
        card.pivotX = (orbX + c.dp(11)).toFloat(); card.pivotY = c.dp(22).toFloat()
        card.alpha = 0f; card.scaleX = 0.2f; card.scaleY = 0.2f
        mark.scaleX = startScale; mark.scaleY = startScale
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(480L).setInterpolator(ease).withLayer().start()
        mark.animate().scaleX(1f).scaleY(1f).setDuration(480L).setInterpolator(ease).start()
        root = frame; panel = card; orb = mark; wm = manager; lp = p; web = w; agent = a
        overlay.standAside(true)
        overlay.extraWindow = frame
        if (url.isNotEmpty()) w.loadUrl(url)
    }.isSuccess

    private val dismiss = Runnable { hide() }
    private fun later(ms: Long) {
        val r = root ?: return
        r.removeCallbacks(dismiss)
        val now = android.os.SystemClock.uptimeMillis()
        keepUntil = maxOf(keepUntil, now + ms)
        if (!big) r.postDelayed(dismiss, keepUntil - now)
    }
    /** What was said, by you or Tarx. The card stays up while the words keep coming. */
    fun transcript(line: String) {
        val view = words ?: return
        val you = line.startsWith("You:")
        if (!you && !line.startsWith("Tarx:")) return
        val name = if (you) "You  " else "Tarx  "
        view.text = android.text.SpannableString(name + line.substringAfter(':').trim().takeLast(90)).apply {
            setSpan(android.text.style.ForegroundColorSpan(accent(view.context)), 0, name.length, 0)
        }
        if (ready) later(4000L)
    }

    val showing get() = root != null
    fun hold(seconds: Int) = later(seconds * 1000L)

    /** Big mode takes the keyboard, so a sign-in or human check can be done right here. */
    fun resize(large: Boolean) {
        val r = root ?: return; val p = lp ?: return; val c = r.context
        big = large
        r.removeCallbacks(dismiss)
        if (large) moved = true
        body.visibility = View.VISIBLE
        page.layoutParams.height = if (large) (c.resources.displayMetrics.heightPixels * 0.55f).toInt() else width43(c)
        p.flags = if (large) p.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv() else p.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (large) p.y = c.dp(48)
        page.requestLayout()
        runCatching { wm?.updateViewLayout(r, p) }
        if (!large) later(8000L)
    }

    /** The real page, only when the person has to use it or taps a result. */
    fun showPage() { web?.onResume(); web?.alpha = 1f; cover.visibility = View.GONE; resize(true) }

    fun go(u: String) { web?.loadUrl(u) }

    /** Live research steps in place of the placeholders. */
    fun progress(lines: List<String>) {
        val c = root?.context ?: return
        if (ready) return
        info.removeAllViews()
        info.orientation = LinearLayout.VERTICAL
        for ((i, l) in lines.takeLast(7).withIndex())
            info.addView(text(c, l, 11.5f, if (i == minOf(lines.size, 7) - 1) Skin(c).ink else Skin(c).mute).apply { maxLines = 1 },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = c.dp(6) })
    }

    /** Pictures take 40% of the width, text 60%. Without pictures the text takes it all. */
    fun show(data: JSONObject) {
        val c = root?.context ?: return
        val gen = generation
        info.removeAllViews()
        info.orientation = LinearLayout.HORIZONTAL
        ready = true
        later(20_000L)   // long enough to read what was found
        orb?.liveActive = false
        web?.onPause()
        info.alpha = 0f; info.animate().alpha(1f).setDuration(450L).setInterpolator(ease).start()
        val tone = Skin(c)
        val ui = CardUi(c, Color.parseColor(tone.ink), Color.parseColor(tone.mute), Color.parseColor(tone.pill),
            { link -> runCatching { c.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(link)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); hide() } },
            { later(60_000L) })
        fun tall(height: Int) { info.orientation = LinearLayout.VERTICAL; page.layoutParams.height = c.dp(height); page.requestLayout(); later(60_000L) }
        data.optJSONObject("lyrics")?.let {
            tall(if (LyricsCard.open(c)) 380 else 96)
            info.addView(LyricsCard.build(c, it.optString("named"), Color.parseColor(tone.ink), Color.parseColor(tone.mute), accent(c),
                { hold(20) }, { shown -> tall(if (shown) 380 else 96) }), LinearLayout.LayoutParams(-1, -1))
            return
        }
        data.optJSONObject("card")?.let {
            val kind = it.getString("kind")
            tall(if (kind in listOf("calc", "currency", "ask")) 170 else if (kind == "video") 230 else if (kind.startsWith("train")) 380 else 320)
            ui.special(info, it); return
        }
        data.optJSONObject("weather")?.let { tall(320); ui.weather(info, it); return }
        tall(380)
        val app = c.applicationContext
        ui.research(info, if (data.optBoolean("research")) data else asCard(data)) { words ->
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { WebData.fetch(app, words) }
        }
    }

    /** One rich layout for price, compare, steps, news, person or place, video, calculator and currency. */
    private fun special(c: Context, k: JSONObject) {
        info.orientation = LinearLayout.VERTICAL
        val kind = k.getString("kind")
        val small = kind == "calc" || kind == "currency" || kind == "ask"
        page.layoutParams.height = c.dp(if (small) 140 else 300); page.requestLayout()
        later(60_000L)
        val gen = generation
        val list = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        info.addView(ScrollView(c).apply { addView(list); isVerticalScrollBarEnabled = false }, LinearLayout.LayoutParams(-1, -1))
        fun add(v: View, height: Int = -2) = list.addView(v, LinearLayout.LayoutParams(-1, height).apply { bottomMargin = c.dp(7) })
        fun image(src: String) = ImageView(c).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; background = tint(c, 16); clipToOutline = true
            val view = this
            if (src.startsWith("https://")) Thread {
                val bmp = runCatching { URL(src).openConnection().apply {
                    connectTimeout = 4000; readTimeout = 4000; setRequestProperty("User-Agent", "Tarx/1.0 (Android)")
                }.getInputStream().use { BitmapFactory.decodeStream(it) } }.getOrNull()
                view.post { if (gen == generation && bmp != null) view.setImageBitmap(bmp) }
            }.start()
        }
        fun open(url: String) = runCatching {
            c.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)); hide()
        }
        val rows = k.getJSONArray("rows").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        add(text(c, k.getString("title"), if (small) 12f else 15f))
        if (k.has("big")) add(text(c, k.getString("big"), 34f))
        if (k.optString("image").startsWith("https://")) add(image(k.getString("image")), c.dp(120))
        if (k.has("play")) add(text(c, "\u25b6  Play", 14f, "#FFFFFF").apply {
            gravity = Gravity.CENTER; setPadding(0, c.dp(10), 0, c.dp(10)); background = box("#FF4F55C9", c.dp(16).toFloat())
            setOnClickListener { open(k.getString("play")) }
        })
        if (kind == "compare") add(LinearLayout(c).apply {
            rows.forEach { r ->
                addView(LinearLayout(c).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(c.dp(7), c.dp(7), c.dp(7), c.dp(7)); background = tint(c, 14)
                    addView(image(r.optString("image")), LinearLayout.LayoutParams(-1, c.dp(70)))
                    addView(text(c, r.getString("top"), 12f, "#A5B4FC"))
                    addView(text(c, r.getString("body"), 11f))
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = c.dp(5) })
            }
        }) else rows.forEach { r ->
            val body = text(c, r.getString("body"), if (kind == "price") 18f else 11.5f).apply { setLineSpacing(0f, 1.18f) }
            add(LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL; setPadding(c.dp(10), c.dp(8), c.dp(10), c.dp(9)); background = tint(c, 14)
                val top = text(c, (if (kind == "steps") "\u2610  " else "") + r.getString("top"), 10f, "#A5B4FC")
                addView(top); addView(body)
                if (kind == "steps") setOnClickListener {
                    later(60_000L); isSelected = !isSelected
                    top.text = (if (isSelected) "\u2611  " else "\u2610  ") + r.getString("top"); body.alpha = if (isSelected) 0.5f else 1f
                } else if (r.optString("url").startsWith("http")) setOnClickListener { open(r.getString("url")) }
            })
        }
        k.optString("note").takeIf { it.isNotBlank() }?.let { note ->
            add(text(c, note, 9.5f, Skin(c).mute).apply { if (kind == "currency") setOnClickListener { open("https://www.exchangerate-api.com") } })
        }
    }

    private fun weather(c: Context, w: JSONObject) {
        info.orientation = LinearLayout.VERTICAL
        page.layoutParams.height = c.dp(250); page.requestLayout()
        later(60_000L)
        fun line(s: String, size: Float, color: String = Skin(c).ink) = text(c, s, size, color).apply { setPadding(c.dp(3), c.dp(3), 0, c.dp(3)) }
        val (icon, words) = Weather.look(w.getInt("code"))
        info.addView(line(w.getString("place"), 11.5f, Skin(c).mute))
        info.addView(line("$icon  ${w.getInt("temp")}\u00b0", 34f))
        info.addView(line("$words \u2022 mehsoos ${w.getInt("feels")}\u00b0", 12f))
        val hours = w.getJSONArray("hours")
        info.addView(LinearLayout(c).apply {
            background = tint(c, 14); setPadding(0, c.dp(8), 0, c.dp(8))
            for (i in 0 until hours.length()) {
                val h = hours.getJSONObject(i)
                addView(text(c, "${h.getString("time")}\n${Weather.look(h.getInt("code")).first}\n${h.getInt("temp")}\u00b0", 11f).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0, -2, 1f))
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = c.dp(8); bottomMargin = c.dp(8) })
        for ((label, key) in listOf("Aaj" to "today", "Kal" to "tomorrow")) {
            val d = w.getJSONObject(key)
            info.addView(line("$label: ${d.getInt("max")}\u00b0 / ${d.getInt("min")}\u00b0 \u2022 baarish ${d.getInt("rain")}%", 12f))
        }
        info.addView(line("Weather data by Open-Meteo.com", 9.5f, Skin(c).mute).apply {
            setOnClickListener { go("https://open-meteo.com"); showPage() }
        })
    }

    /** A page or browser result, put in the same shape as research so every search gets the same card. */
    private fun asCard(d: JSONObject): JSONObject {
        val url = d.optString("url")
        val main = d.optString("answer").ifBlank { d.optString("text").take(600) }
        val results = org.json.JSONArray()
        if (main.isNotBlank()) results.put(JSONObject().put("url", url).put("title", d.optString("title").ifBlank { url }).put("snippet", main))
        d.optJSONArray("results")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { results.put(it) } }
        return JSONObject().put("query", title.text.toString()).put("results", results).put("images", d.optJSONArray("images") ?: org.json.JSONArray())
    }

    /** Compact result panel: Glance / Sources / Photos tabs, with one-tap follow-ups underneath. */
    private fun research(c: Context, d: org.json.JSONObject) {
        info.orientation = LinearLayout.VERTICAL
        // taller for reading, without taking the keyboard away from the app underneath
        page.layoutParams.height = c.dp(300); page.requestLayout()
        later(60_000L)
        val gen = generation
        val query = d.optString("query")
        fun list(k: String) = d.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.orEmpty()
        val results = list("results")
        val facts = list("facts")
        val images = d.optJSONArray("images")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        fun host(u: String) = android.net.Uri.parse(u).host.orEmpty().removePrefix("www.")
        val content = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(c).apply { addView(content); isVerticalScrollBarEnabled = false }
        fun chip(label: String, tap: (TextView) -> Unit) = text(c, label, 11.5f).apply {
            setPadding(c.dp(11), c.dp(6), c.dp(11), c.dp(6)); background = tint(c, 14)
            setOnClickListener { later(60_000L); tap(this) }
        }
        fun row(chips: List<View>) = android.widget.HorizontalScrollView(c).apply {
            isHorizontalScrollBarEnabled = false
            addView(LinearLayout(c).apply { chips.forEach { addView(it, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = c.dp(6) }) } })
        }
        fun block(top: String, body: String, url: String, lines: Int) = content.addView(LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; setPadding(c.dp(9), c.dp(7), c.dp(9), c.dp(8)); background = tint(c, 12)
            if (top.isNotBlank()) addView(text(c, top, 9.5f).apply { setTextColor(accent(c)); maxLines = 1 })
            addView(text(c, body, 11.5f).apply { setLineSpacing(0f, 1.18f); maxLines = lines; ellipsize = android.text.TextUtils.TruncateAt.END })
            // tap expands, long press opens the page
            setOnClickListener { later(60_000L); (getChildAt(childCount - 1) as TextView).maxLines = 40 }
            setOnLongClickListener { go(url); showPage(); true }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = c.dp(6) })
        fun picture(src: String, height: Int) = ImageView(c).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; background = tint(c, 12); clipToOutline = true
            content.addView(this, LinearLayout.LayoutParams(-1, c.dp(height)).apply { bottomMargin = c.dp(6) })
            val view = this
            Thread {
                val bmp = runCatching {
                    val bytes = if (src.startsWith("data:")) Base64.decode(src.substringAfter(","), Base64.DEFAULT) else URL(src).openConnection().apply {
                        connectTimeout = 4000; readTimeout = 4000; setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14)")
                    }.getInputStream().use { it.readNBytesCompat(3_000_000) }
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                    o.inSampleSize = maxOf(1, o.outHeight / c.dp(height)); o.inJustDecodeBounds = false
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                }.getOrNull()
                view.post { if (gen == generation) { if (bmp != null) view.setImageBitmap(bmp) else view.visibility = View.GONE } }
            }.start()
        }
        val tabs = ArrayList<TextView>()
        fun open(tab: Int) {
            content.removeAllViews(); scroll.scrollTo(0, 0)
            tabs.forEachIndexed { i, t -> t.alpha = if (i == tab) 1f else 0.5f }
            when (tab) {
                0 -> {
                    // Hero: one large picture, softly shaded, with the question over it.
                    val radius = c.dp(18).toFloat()
                    val hero = android.widget.FrameLayout(c).apply { background = box("#FF2A2E63", radius); clipToOutline = true }
                    images.firstOrNull()?.let { src -> val v = picture(src, 112); content.removeView(v); v.background = null; hero.addView(v, -1, -1) }
                    hero.addView(View(c).apply {
                        background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                            intArrayOf(Color.TRANSPARENT, Color.parseColor("#D9080A18")))
                    }, android.widget.FrameLayout.LayoutParams(-1, -1))
                    hero.addView(text(c, query.replaceFirstChar { it.uppercase() }, 16f, "#FFFFFF").apply {
                        maxLines = 2; setPadding(c.dp(12), 0, c.dp(12), c.dp(10))
                    }, android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
                    content.addView(hero, LinearLayout.LayoutParams(-1, c.dp(112)).apply { bottomMargin = c.dp(8) })
                    // Structure: the answer, then numbered key points, then where it came from.
                    fun sentences(t: String) = t.replace('\n', ' ').split(Regex("(?<=[.!?।])\\s+")).map { it.trim() }.filter { it.length > 25 }
                    val first = results.firstOrNull()
                    val lead = sentences(first?.optString("snippet").orEmpty()).take(2).joinToString(" ")
                        .ifBlank { first?.optString("snippet").orEmpty() }.take(240)
                    fun label(t: String) = content.addView(text(c, t, 9.5f).apply { setTextColor(accent(c)); letterSpacing = 0.08f },
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = c.dp(4); bottomMargin = c.dp(5) })
                    if (lead.isNotBlank()) content.addView(text(c, lead, 13f).apply { setLineSpacing(0f, 1.25f); maxLines = 5; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(c.dp(3), 0, c.dp(3), 0)
                        setOnClickListener { later(60_000L); maxLines = 40 } }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = c.dp(10) })
                    val points = (facts.map { it.optString("text") to it.optString("url") } +
                        results.drop(1).map { sentences(it.optString("snippet")).firstOrNull().orEmpty().take(180) to it.optString("url") })
                        .filter { it.first.isNotBlank() && !lead.contains(it.first) }.distinctBy { it.first.lowercase() }.take(3)
                    // Each point gets its own soft colour and icon.
                    val looks = listOf(
                        "#FBBF24" to "M12,3 L14.5,9.5 L21,12 L14.5,14.5 L12,21 L9.5,14.5 L3,12 L9.5,9.5 Z",
                        "#67E8F9" to "M13,3 L5,14 H11 L10,21 L19,10 H13 Z",
                        "#C4B5FD" to "M5,13 L10,18 L19,7")
                    points.forEachIndexed { n, (words, url) ->
                        val (colour, icon) = looks[n % looks.size]
                        content.addView(LinearLayout(c).apply {
                            gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(10), c.dp(9), c.dp(10), c.dp(9))
                            background = box("#24" + colour.drop(1), c.dp(14).toFloat())
                            addView(SvgIconView(c, icon, filled = false).apply { setColor(Color.parseColor(colour)) }, LinearLayout.LayoutParams(c.dp(16), c.dp(16)).apply { marginEnd = c.dp(9) })
                            val body = text(c, words, 11.5f).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END; setLineSpacing(0f, 1.18f) }
                            addView(body, LinearLayout.LayoutParams(0, -2, 1f))
                            setOnClickListener { later(60_000L); body.maxLines = 40 }
                            setOnLongClickListener { go(url); showPage(); true }
                        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = c.dp(6) })
                    }
                    val hosts = results.map { host(it.optString("url")) }.filter { it.isNotBlank() }.distinct()
                    if (hosts.isNotEmpty()) { label("SOURCES"); content.addView(text(c, hosts.take(4).joinToString("  •  "), 10f, Skin(c).mute)) }
                }
                1 -> results.forEach { block(host(it.optString("url")), it.optString("title"), it.optString("url"), 2) }
                else -> images.forEach { picture(it, 120) }
            }
        }
        listOf("Glance", "Sources ${results.size}", "Photos ${images.size}").forEachIndexed { i, name -> tabs += chip(name) { open(i) } }
        fun again(extra: String) {
            val app = c.applicationContext
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch { WebData.fetch(app, "$query $extra") }
        }
        fun summary() = query + "\n\n" + (facts.map { it.optString("text") }.ifEmpty { results.take(3).map { it.optString("snippet") } })
            .joinToString("\n• ", "• ") + "\n\n" + results.take(3).joinToString("\n") { it.optString("url") }
        val actions = listOf(
            chip("Dig deeper") { again("explained in detail") },
            chip("Latest") { again("latest news") },
            chip("Compare") { again("vs alternatives comparison") },
            chip("Copy") {
                c.getSystemService(android.content.ClipboardManager::class.java)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Tarx", summary()))
                it.text = "Copied"
            },
            chip("Share") {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, summary())
                c.startActivity(android.content.Intent.createChooser(send, "Share").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                hide()
            },
        )
        info.addView(row(tabs), LinearLayout.LayoutParams(-1, -2))
        info.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = c.dp(7); bottomMargin = c.dp(7) })
        info.addView(row(actions), LinearLayout.LayoutParams(-1, -2))
        open(0)
    }

    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(8192)
        while (out.size() < max) { val n = read(buf); if (n < 0) break; out.write(buf, 0, n) }
        return out.toByteArray()
    }

    /** The card folds back into the orb and the normal overlay returns. The last page address is kept. */
    fun hide() {
        val r = root ?: return
        val manager = wm; val page = web; val card = panel; val mark = orb
        val overlay = TarxApp.get(r.context).overlay
        generation++
        r.removeCallbacks(dismiss)
        overlay.extraWindow = null
        root = null; words = null; ready = false; keepUntil = 0L; web = null; agent = null; orb = null; panel = null; big = false
        val done = Runnable { runCatching { manager?.removeView(r) }; page?.destroy() }
        overlay.standAside(false)
        // read the orb again once the overlay is back: it may have folded or opened meanwhile
        r.postDelayed({
            val spot = overlay.orbSpot()
            val p = r.layoutParams as? WindowManager.LayoutParams
            if (spot == null || mark == null || p == null) {
                r.animate().alpha(0f).setDuration(350L).withEndAction(done).start()
                return@postDelayed
            }
            val at = IntArray(2); mark.getLocationOnScreen(at)
            val dx = spot[0] - (at[0] + mark.width / 2); val dy = spot[1] - (at[1] + mark.height / 2)
            val x = p.x; val y = p.y
            val end = spot[2].toFloat() / mark.width.coerceAtLeast(1)
            card?.animate()?.alpha(0f)?.scaleX(0.2f)?.scaleY(0.2f)?.setDuration(420L)?.setInterpolator(ease)?.withLayer()?.start()
            mark.animate().scaleX(end).scaleY(end).setDuration(420L).setInterpolator(ease).start()
            android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 420L; interpolator = ease
                addUpdateListener {
                    val t = it.animatedValue as Float
                    p.x = x + (dx * t).toInt(); p.y = y + (dy * t).toInt()
                    runCatching { manager?.updateViewLayout(r, p) }
                }
            }.start()
            r.postDelayed(done, 460L)
        }, 48L)
    }
}
