package com.tarx.app.executor

import android.accessibilityservice.GestureDescription.StrokeDescription
import android.content.Context
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.view.*
import android.widget.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

/** User-taught gestures: record on an overlay, save offline, replay exactly. */
object GestureTeach {
    /** points are x, y, ms-from-gesture-start */
    class Stroke(val pts: MutableList<FloatArray> = mutableListOf())

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.Main)
    private var overlay: View? = null
    private val oneAtATime = kotlinx.coroutines.sync.Mutex()   // two gestures must never overlap

    private fun prefs(c: Context) = c.getSharedPreferences("taught_gestures", Context.MODE_PRIVATE)
    fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{M}\\p{N} ]"), " ").trim().replace(Regex("\\s+"), " ")
    private fun pkg() = TarxAccessibilityService.instance?.rootInActiveWindow?.packageName?.toString().orEmpty()

    /** App-specific (special case) wins over global, so the two never conflict. */
    fun find(name: String): String? {
        val s = TarxAccessibilityService.instance ?: return null
        val n = norm(name)
        return prefs(s).getString("${pkg()}|$n", null) ?: prefs(s).getString("|$n", null)
    }
    fun forget(c: Context, name: String) {
        val p = prefs(c); val n = norm(name)
        val special = "${pkg()}|$n"
        p.edit().remove(if (p.contains(special)) special else "|$n").apply()
    }

    fun findScroll(dir: String): String? {
        val content = mapOf("up" to "down", "down" to "up", "left" to "right", "right" to "left")[dir]
        val s = TarxAccessibilityService.instance ?: return null
        val home = s.packageManager.resolveActivity(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        val app = pkg()
        // App drawer, recents and notifications keep their own swipes unless taught for that screen.
        if (app == home || app == "com.android.systemui")
            return prefs(s).getString("$app|swipe $dir", null) ?: prefs(s).getString("$app|scroll $content", null)
        return find("swipe $dir") ?: find("scroll $content")
    }

    suspend fun play(json: String): Boolean {
        val s = TarxAccessibilityService.instance ?: return false
        val o = JSONObject(json); val m = s.resources.displayMetrics
        val size = Point().also { s.getSystemService(WindowManager::class.java).defaultDisplay.getRealSize(it) }
        val sx = size.x / o.optDouble("w", m.widthPixels.toDouble()).toFloat()
        val sy = size.y / o.optDouble("h", m.heightPixels.toDouble()).toFloat()
        val arr = o.getJSONArray("s")
        val strokes = (0 until arr.length()).map { i ->
            val a = arr.getJSONArray(i)
            Stroke(MutableList(a.length()) { j -> a.getJSONArray(j).let { floatArrayOf(it.getDouble(0).toFloat() * sx, it.getDouble(1).toFloat() * sy, it.getDouble(2).toFloat()) } })
        }
        oneAtATime.lock()
        return try { s.withPassThrough { replay(s, strokes) } } finally { oneAtATime.unlock() }
    }

    /** Timeline replay: cut at every speed change, pause, finger down and finger up, then chain the pieces. */
    private suspend fun replay(s: TarxAccessibilityService, raw: List<Stroke>): Boolean {
        // No move events arrive while a finger rests, so put the rest back in.
        val strokes = raw.map { st ->
            val out = mutableListOf(st.pts[0])
            st.pts.zipWithNext { a, b -> if (b[2] - a[2] > 40) out.add(floatArrayOf(a[0], a[1], b[2] - 12)); out.add(b) }
            out
        }.sortedBy { it[0][2] }
        fun at(p: List<FloatArray>, t: Float): PointF {
            val j = p.indexOfFirst { it[2] >= t }
            if (j <= 0) return p[if (j == 0) 0 else p.lastIndex].let { PointF(it[0], it[1]) }
            val a = p[j - 1]; val b = p[j]; val f = (t - a[2]) / (b[2] - a[2]).coerceAtLeast(1f)
            return PointF(a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f)
        }
        fun speedCuts(p: List<FloatArray>): List<Float> {
            val cuts = mutableListOf<Float>(); var start = 0
            for (i in 2 until p.size) {
                fun v(a: FloatArray, b: FloatArray) = kotlin.math.hypot(b[0] - a[0], b[1] - a[1]) / (b[2] - a[2]).coerceAtLeast(1f)
                val avg = v(p[start], p[i - 1]); val now = v(p[i - 1], p[i])
                if (p[i - 1][2] - p[start][2] >= 32 && kotlin.math.abs(now - avg) > maxOf(0.15f, avg * 0.3f)) { cuts.add(p[i - 1][2]); start = i - 1 }
            }
            return cuts
        }
        var i = 0; var prevEnd = strokes.first()[0][2]
        while (i < strokes.size) {
            // One group = fingers that are on the screen together.
            val group = mutableListOf(strokes[i++]); var end = group[0].last()[2]
            while (i < strokes.size && strokes[i][0][2] <= end) { end = maxOf(end, strokes[i].last()[2]); group.add(strokes[i++]) }
            val begin = group[0][0][2]
            delay((begin - prevEnd).toLong().coerceAtLeast(0)); prevEnd = end
            val cuts = group.flatMap { speedCuts(it) + it[0][2] + it.last()[2] }.plus(end).distinct().sorted()
            val times = mutableListOf(begin)
            cuts.forEach { if (it - times.last() >= 16) times.add(it) }
            if (times.size == 1) times.add(begin + 1) else times[times.lastIndex] = end
            val running = HashMap<Int, Pair<StrokeDescription, PointF>>()
            val clock = android.os.SystemClock.uptimeMillis()
            for (k in 0 until times.lastIndex) {
                val a = times[k]; val b = times[k + 1]
                // Shorten a late piece so dispatch delay does not pile up.
                val late = android.os.SystemClock.uptimeMillis() - clock - (a - begin)
                val ms = (b - a - late).toLong().coerceAtLeast(((b - a) * 0.6f).toLong()).coerceAtLeast(1)
                val batch = mutableListOf<StrokeDescription>()
                group.forEachIndexed { n, p ->
                    val old = running[n]
                    val down = p[0][2]; val up = p.last()[2]
                    if (old == null && !(down < b && (down >= a || k == 0))) return@forEachIndexed
                    val from = old?.second ?: at(p, maxOf(a, down))
                    val to = at(p, minOf(b, up)); val more = up > b && k < times.lastIndex - 1
                    val path = Path().apply { moveTo(from.x.coerceAtLeast(0f), from.y.coerceAtLeast(0f)) }
                    p.filter { it[2] > a && it[2] < b }.forEach { path.lineTo(it[0].coerceAtLeast(0f), it[1].coerceAtLeast(0f)) }
                    if (PathMeasure(Path(path).apply { lineTo(to.x, to.y) }, false).length < 1f) to.x += 1f
                    path.lineTo(to.x.coerceAtLeast(0f), to.y.coerceAtLeast(0f))
                    val st = old?.first?.continueStroke(path, 0, ms, more) ?: StrokeDescription(path, 0, ms, more)
                    batch.add(st)
                    if (more) { running[n] = Pair(st, to) } else { running.remove(n) }
                    Unit
                }
                if (batch.isEmpty()) delay(ms) else if (!s.dispatchStrokesRaw(batch.take(10))) return false
            }
        }
        return true
    }

    fun fire(json: String) { scope.launch { play(json) } }

    /** Voice / text entry. Works fully offline. Returns (spoken reply, action). */
    fun voice(text: String): Pair<String, () -> Unit>? {
        val s = TarxAccessibilityService.instance ?: return null
        val t = norm(text)
        if (Regex("(hide|remove|band|chhupa\\w*|hata\\w*).*touch|touch.*(off|hide|band|hata|chhupa)").containsMatchIn(t))
            return "Touches chhupa diye." to { TouchViz.set(s, false) }
        if (Regex("(show|dikha\\w*).*touch|touch.*(on|show|dikha)\\b").containsMatchIn(t))
            return "Touches dikhenge." to { TouchViz.set(s, true) }
        val topic = "(gesture|swipe|drag|zoom|scroll|tap|control)"
        val verb = "(teach|sikha\\w*|seekh\\w*)"
        if (Regex("\\b$verb\\b.*$topic|$topic.*\\b$verb\\b").containsMatchIn(t))
            return "Theek hai, gesture karke dikhaiye." to { open() }
        Regex("^(?:forget|delete gesture) (.+)$").find(t)?.let { m ->
            val n = m.groupValues[1]
            if (find(n) != null) return "$n bhool gaya." to { forget(s, n) }
        }
        val name = t.removeSuffix(" karo").removeSuffix(" kar do").removePrefix("do ")
        val g = find(name) ?: return null
        return name to { fire(g) }
    }

    fun open(): Boolean = main.post {
        val s = TarxAccessibilityService.instance ?: return@post
        if (overlay != null) return@post
        val wm = s.getSystemService(WindowManager::class.java)
        val app = pkg()
        val strokes = mutableListOf<Stroke>()
        val live = HashMap<Int, Stroke>()
        var t0 = 0L
        var multi = false
        val label = TextView(s).apply { text = "🔴 Learning… gesture karein"; setTextColor(Color.WHITE); textSize = 16f }
        val bar = LinearLayout(s).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xEE202020.toInt()); setPadding(32, 90, 32, 24); isClickable = true }
        lateinit var root: FrameLayout
        fun close() { main.removeCallbacksAndMessages(strokes); runCatching { wm.removeView(root) }; overlay = null }
        fun button(t: String, f: (Button) -> Unit) = Button(s).apply { text = t; setOnClickListener { f(this) } }
        var naming = false
        val lp = WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT)
        fun askName() {
            main.removeCallbacksAndMessages(strokes)
            if (strokes.isEmpty()) return
            naming = true
            val size = Point(root.width, root.height)
            bar.removeAllViews()
            val input = EditText(s).apply { hint = "Naam? (e.g. scroll down)"; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY) }
            val only = CheckBox(s).apply { text = "Special case: sirf is app mein"; setTextColor(Color.WHITE) }
            var confirmed = ""
            label.text = "Is gesture ko kya bulaun?"
            bar.addView(label); bar.addView(input); bar.addView(only)
            fun json() = JSONObject().put("w", size.x).put("h", size.y)
                .put("s", JSONArray(strokes.map { st -> JSONArray(st.pts.map { JSONArray(listOf(it[0], it[1], it[2])) }) })).toString()
            var testing = false
            bar.addView(button("Test") {
                if (testing) return@button
                testing = true
                val data = json()
                runCatching { wm.removeView(root) }   // the app underneath must receive the gesture
                scope.launch {
                    delay(300); play(data); delay(1200)
                    testing = false
                    if (overlay === root) runCatching { wm.addView(root, lp) }
                }
            })
            bar.addView(button("Dobara") { close(); open() })
            bar.addView(button("Save") {
                val n = norm(input.text.toString()); if (n.isEmpty()) return@button
                val key = (if (only.isChecked) app else "") + "|" + n
                if (prefs(s).contains(key) && confirmed != key) { confirmed = key; label.text = "'$n' pehle se hai. Replace ke liye dobara Save."; return@button }
                prefs(s).edit().putString(key, json()).apply()
                Toast.makeText(s, "Seekh liya: $n", Toast.LENGTH_SHORT).show(); close()
            })
            bar.addView(button("Cancel") { close() })
        }
        root = object : FrameLayout(s) {
            val paint = Paint().apply { color = 0xFF4FC3F7.toInt(); strokeWidth = 12f; strokeCap = Paint.Cap.ROUND }
            override fun dispatchDraw(c: Canvas) {
                val o = IntArray(2); getLocationOnScreen(o)
                strokes.forEach { st -> st.pts.forEachIndexed { i, p -> val q = st.pts[maxOf(0, i - 1)]; c.drawLine(q[0] - o[0], q[1] - o[1], p[0] - o[0], p[1] - o[1], paint) } }
                super.dispatchDraw(c)
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                if (naming) return true
                val dx = e.rawX - e.getX(0); val dy = e.rawY - e.getY(0)
                fun add(i: Int) { live[e.getPointerId(i)]?.pts?.add(floatArrayOf(e.getX(i) + dx, e.getY(i) + dy, (e.eventTime - t0).toFloat())) }
                val a = e.actionMasked; val idx = e.actionIndex
                when (a) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                        main.removeCallbacksAndMessages(strokes)
                        if (strokes.isEmpty()) t0 = e.eventTime
                        Stroke().also { strokes.add(it); live[e.getPointerId(idx)] = it }; add(idx)
                    }
                    MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) {
                        for (h in 0 until e.historySize) live[e.getPointerId(i)]?.pts?.add(floatArrayOf(e.getHistoricalX(i, h) + dx, e.getHistoricalY(i, h) + dy, (e.getHistoricalEventTime(h) - t0).toFloat()))
                        add(i)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                        add(idx); live.remove(e.getPointerId(idx))
                        if (a == MotionEvent.ACTION_UP && !multi) main.postAtTime({ askName() }, strokes, android.os.SystemClock.uptimeMillis() + 1500)
                    }
                    MotionEvent.ACTION_CANCEL -> { strokes.clear(); live.clear() }
                }
                invalidate(); return true
            }
        }
        root.isMotionEventSplittingEnabled = false
        root.setBackgroundColor(0x44000000)
        bar.addView(label)
        bar.addView(button("Multi-tap / multi-step: OFF") { multi = !multi; main.removeCallbacksAndMessages(strokes); it.text = "Multi-tap / multi-step: " + if (multi) "ON" else "OFF" })
        bar.addView(button("Done") { askName() })
        bar.addView(button("Cancel") { close() })
        var startX = 0f; var startY = 0f
        label.text = "🔴 Learning…  ✥ yahan pakad kar panel khiskayein"
        label.setPadding(8, 16, 8, 16)
        label.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN) { startX = e.rawX - bar.translationX; startY = e.rawY - bar.translationY }
            else { bar.translationX = e.rawX - startX; bar.translationY = e.rawY - startY }
            true
        }
        bar.setPadding(24, 16, 24, 16)
        val width = (s.resources.displayMetrics.widthPixels * 0.7f).toInt()
        root.addView(bar, FrameLayout.LayoutParams(width, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = 100 })
        runCatching { wm.addView(root, lp); overlay = root }
    }
}
