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
            background = box(look.panel, c.dp(look.radius).toFloat()).apply { if (look.style.outline) setStroke(c.dp(1), accent(c)) }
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
        if (data.optBoolean("research")) { research(c, data); return }
        fun picture() = ImageView(c).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; background = tint(c, 12); clipToOutline = true
        }
        val hero = picture()
        val thumbs = LinearLayout(c)
        val pics = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            addView(hero, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(thumbs, LinearLayout.LayoutParams(-1, c.dp(30)).apply { topMargin = c.dp(4) })
        }
        val words = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        info.addView(pics, LinearLayout.LayoutParams(0, -1, 4f).apply { marginEnd = c.dp(8) })
        info.addView(ScrollView(c).apply { addView(words); isVerticalScrollBarEnabled = false }, LinearLayout.LayoutParams(0, -1, 6f))

        val images = data.optJSONArray("images")
        val sources = (0 until minOf(images?.length() ?: 0, 4)).map { images!!.getString(it) }
        if (sources.isNotEmpty()) Thread {
            for (src in sources) {
                val bmp = runCatching {
                    val bytes = if (src.startsWith("data:")) Base64.decode(src.substringAfter(","), Base64.DEFAULT)
                        else URL(src).openConnection().apply { connectTimeout = 4000; readTimeout = 4000 }
                            .getInputStream().use { it.readNBytesCompat(3_000_000) }
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                    o.inSampleSize = maxOf(1, o.outHeight / c.dp(130)); o.inJustDecodeBounds = false
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                }.getOrNull() ?: continue
                pics.post {
                    if (gen != generation) return@post
                    if (pics.visibility == View.GONE) { pics.visibility = View.VISIBLE; hero.setImageBitmap(bmp); pics.alpha = 0f; pics.animate().alpha(1f).setDuration(450L).start() }
                    // tap a small picture to see it large
                    thumbs.addView(picture().apply { setImageBitmap(bmp); setOnClickListener { hero.setImageBitmap(bmp) } },
                        LinearLayout.LayoutParams(c.dp(30), -1).apply { marginEnd = c.dp(3) })
                }
            }
        }.start()

        fun add(v: View) = words.addView(v, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = c.dp(5) })
        fun line(t: String, size: Float, color: String = Skin(c).ink, max: Int = 2) = text(c, t, size, color).apply {
            maxLines = max; ellipsize = android.text.TextUtils.TruncateAt.END; setLineSpacing(0f, 1.15f)
        }
        val answer = data.optString("answer")
        if (answer.isNotBlank()) add(line(answer, 13f, max = 8).apply {
            setPadding(c.dp(8), c.dp(7), c.dp(8), c.dp(7)); background = tint(c, 12)
        })
        val results = data.optJSONArray("results")
        for (i in 0 until minOf(results?.length() ?: 0, 3)) {
            val r = results!!.getJSONObject(i)
            add(LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL; setPadding(c.dp(8), c.dp(5), c.dp(8), c.dp(6)); background = tint(c, 12)
                val site = line(android.net.Uri.parse(r.optString("url")).host.orEmpty().removePrefix("www."), 9f, max = 1)
                site.setTextColor(accent(c)); addView(site)
                addView(line(r.optString("title"), 11f))
                val snippet = r.optString("snippet")
                if (snippet.isNotBlank() && answer.isBlank()) addView(line(snippet, 10.5f, Skin(c).mute, 2))
                setOnClickListener { go(r.optString("url")); showPage() }
            })
        }
        val more = if (answer.isBlank() && (results?.length() ?: 0) == 0) DataCard.excerpt(data, 500).ifBlank { data.optString("text").take(500) } else ""
        if (more.isNotBlank()) add(line(more, 10.5f, max = 40).apply { setPadding(c.dp(8), c.dp(6), c.dp(8), c.dp(6)); background = tint(c, 12) })
    }

    /** Compact result panel: Glance / Sources / Photos tabs, with one-tap follow-ups underneath. */
    private fun research(c: Context, d: org.json.JSONObject) {
        info.orientation = LinearLayout.VERTICAL
        // taller for reading, without taking the keyboard away from the app underneath
        page.layoutParams.height = (c.resources.displayMetrics.heightPixels * 0.5f).toInt(); page.requestLayout()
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
                    val bytes = URL(src).openConnection().apply {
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
                    // three matching pictures side by side, then three short points; links live under Sources
                    if (images.isNotEmpty()) content.addView(LinearLayout(c).apply {
                        images.take(3).forEach { src ->
                            val v = picture(src, 92); content.removeView(v)
                            addView(v, LinearLayout.LayoutParams(0, c.dp(92), 1f).apply { marginEnd = c.dp(4) })
                        }
                    }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = c.dp(8) })
                    val points = if (facts.isNotEmpty()) facts.map { it.optString("text") to it.optString("url") }
                        else results.map { it.optString("snippet").replace('\n', ' ').take(160) to it.optString("url") }
                    points.filter { it.first.isNotBlank() }.take(3).forEach { (words, url) -> block("", words, url, 3) }
                }
                1 -> results.forEach { block(host(it.optString("url")), it.optString("title"), it.optString("url"), 2) }
                else -> images.forEach { picture(it, 150) }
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
