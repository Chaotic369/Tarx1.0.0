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

/** User-taught gestures: record on a sleek overlay completely by voice or touch, save offline, replay exactly. */
object GestureTeach {
    /** points are x, y, ms-from-gesture-start */
    class Stroke(val pts: MutableList<FloatArray> = mutableListOf())

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.Main)
    private var overlay: View? = null
    private val oneAtATime = kotlinx.coroutines.sync.Mutex()   // two gestures must never overlap

    /** Live UI hooks so voice commands can control the open recording/naming popup hands-free. */
    private var closePanel: (() -> Unit)? = null
    private var finishCapture: (() -> Unit)? = null
    private var toggleMultiUi: ((Boolean) -> Unit)? = null
    private var clearStrokesUi: (() -> Unit)? = null
    private var updateStatusUi: ((String) -> Unit)? = null
    private var testDraftUi: (() -> Unit)? = null

    /** All gestures taught before this version are removed once; teaching starts clean. */
    private fun prefs(c: Context) = c.getSharedPreferences("taught_gestures", Context.MODE_PRIVATE).also { p ->
        val flags = c.getSharedPreferences("gesture_flags", Context.MODE_PRIVATE)
        if (!flags.getBoolean("wiped_v2", false)) { p.edit().clear().apply(); flags.edit().putBoolean("wiped_v2", true).apply() }
    }
    private const val ONCE_MS = 3_000L
    private val heard = HashMap<String, Long>()
    private val voiceRan = java.util.concurrent.ConcurrentHashMap<String, Long>()
    @Volatile private var playing: String? = null
    private fun now() = android.os.SystemClock.elapsedRealtime()
    /** True only the first time [name] is heard; partial and final copies of the same words keep it shut. */
    @Synchronized private fun first(name: String): Boolean = heard.put(name, now()).let { it == null || now() - it >= ONCE_MS }

    private fun key(name: String) = norm(name)

    /** What happened recently, kept on disk so the AI knows it in later turns and sessions. */
    private fun logPrefs(c: Context) = c.getSharedPreferences("gesture_log", Context.MODE_PRIVATE)
    @Synchronized private fun log(c: Context, what: String) {
        val at = java.text.SimpleDateFormat("d MMM HH:mm", java.util.Locale.US).format(java.util.Date())
        val lines = logPrefs(c).getString("lines", "").orEmpty().lines().filter { it.isNotBlank() } + "$at $what"
        logPrefs(c).edit().putString("lines", lines.takeLast(15).joinToString("\n")).apply()
    }
    fun history(c: Context): String = logPrefs(c).getString("lines", "").orEmpty()

    /** Every taught gesture, app-specific ones marked with their app. */
    fun list(c: Context): List<String> = prefs(c).all.keys.map { k ->
        val app = k.substringBefore('|'); val about = info(c).getString(k, "").orEmpty()
        k.substringAfter('|') + (if (about.isEmpty()) "" else " = $about") + if (app.isEmpty()) "" else " (only in $app)"
    }.sorted()

    private fun strokesOf(o: JSONObject): List<List<FloatArray>> = o.getJSONArray("s").let { s ->
        (0 until s.length()).map { i -> s.getJSONArray(i).let { a -> (0 until a.length()).map { j ->
            a.getJSONArray(j).let { floatArrayOf(it.getDouble(0).toFloat(), it.getDouble(1).toFloat(), it.getDouble(2).toFloat()) } } } }
    }

    /** Every gesture with its app, the user's explanation and what was drawn, so none is mistaken for another. */
    fun catalog(c: Context): String = prefs(c).all.entries.sortedBy { it.key }.joinToString("\n") { (k, v) ->
        val app = k.substringBefore('|'); val about = info(c).getString(k, "").orEmpty()
        val drawn = runCatching { JSONObject(v as String).let { GestureMatch.shape(strokesOf(it), it.getDouble("w").toFloat(), it.getDouble("h").toFloat()) } }.getOrDefault("")
        "- \"${k.substringAfter('|')}\"" + (if (app.isEmpty()) "" else " (only in $app)") + (if (about.isEmpty()) "" else ": $about") + " [drawn: $drawn]"
    }

    /** Names only, for the speech recogniser. */
    fun names(c: Context): List<String> = prefs(c).all.keys.map { it.substringAfter('|') }.distinct()

    private fun usable(c: Context): List<String> {
        val app = pkg()
        return prefs(c).all.keys.filter { it.substringBefore('|').let { a -> a.isEmpty() || a == app } }.map { it.substringAfter('|') }.distinct()
    }

    /** The AI's play request. Plays only a certain match; otherwise the message says what to ask. */
    suspend fun playNamed(c: Context, said: String): Pair<Boolean, String> {
        val r = GestureMatch.resolve(key(said), usable(c), strict = false)
        val name = r.name ?: return false to (
            if (r.choices.isNotEmpty()) "Not played. '$said' could mean: ${r.choices.joinToString()}. Ask the user which one."
            else "Not played. No gesture '$said' works on this screen. All saved:\n" + catalog(c).ifEmpty { "none" })
        val json = find(name) ?: return false to "Not played. '$name' is not available."
        val ok = play(json)
        log(c, (if (ok) "AI played" else "AI FAILED to play") + " '$name'")
        return ok to (if (ok) "Played '$name' once, exactly as recorded. Do not repeat." else "The gesture '$name' did not play.")
    }

    /** Every taught gesture with its exact points (x, y, ms), keyed "app|name" ("|name" works everywhere). */
    fun exportAll(c: Context): String {
        val out = JSONObject()
        prefs(c).all.forEach { (k, v) -> out.put(k, JSONObject().put("about", info(c).getString(k, "")).put("data", JSONObject(v as String))) }
        return out.toString(1)
    }

    /** Replaces all taught gestures with [json]. Everything is checked first: one bad entry changes nothing. */
    fun importAll(c: Context, json: String) {
        val o = JSONObject(json)
        val rows = o.keys().asSequence().toList().map { k ->
            require('|' in k && k.substringAfter('|').isNotBlank()) { "Bad name: $k" }
            val g = o.getJSONObject(k); val d = g.getJSONObject("data")
            require(d.getDouble("w") > 0 && d.getDouble("h") > 0) { "Bad screen size: $k" }
            val s = d.getJSONArray("s"); require(s.length() > 0) { "No strokes: $k" }
            for (i in 0 until s.length()) {
                val a = s.getJSONArray(i); require(a.length() > 0) { "Empty stroke: $k" }
                for (j in 0 until a.length()) for (n in 0..2) require(a.getJSONArray(j).getDouble(n) >= 0) { "Bad point: $k" }
            }
            Triple(k, g.optString("about"), d.toString())
        }
        val p = prefs(c).edit().clear(); val q = info(c).edit().clear()
        rows.forEach { (k, about, data) -> p.putString(k, data); q.putString(k, about) }
        p.apply(); q.apply()
    }

    fun forgetAll(c: Context) {
        prefs(c).edit().clear().apply()
        info(c).edit().clear().apply()
        com.tarx.app.assistant.LocalActivity.recordQuick("Gesture", "Deleted all gestures", true)
    }

    fun forgetNamed(c: Context, name: String): Boolean {
        val p = prefs(c); val q = info(c); val n = key(name)
        val keys = p.all.keys.filter { it.substringAfter('|') == n }
        p.edit().apply { keys.forEach { remove(it) } }.apply()
        q.edit().apply { keys.forEach { remove(it) } }.apply()
        if (keys.isNotEmpty()) com.tarx.app.assistant.LocalActivity.recordQuick("Gesture", "Deleted gesture $n", true)
        return keys.isNotEmpty()
    }

    /** For the AI's instructions. */
    fun note(c: Context): String = "\n\nTAUGHT GESTURES (the user's own recorded touches; use tarx_gesture to play, teach, list or delete them):\n" +
        catalog(c).ifEmpty { "none yet" } + "\nRECENT GESTURE HISTORY (facts; before saying something was not done, call op=list and check):\n" + history(c).ifEmpty { "nothing yet" } +
        "\nWhen the user says a gesture's name, or asks for what its explanation says, call op=play with that exact saved name, once per request. Do not replace it with your own swipe or tap. " +
        "The [drawn] part only describes it; playing always replays the recording. If two gestures could fit, ask which. If the name is not listed above, call op=list first: the user may have added it just now. " +
        "If a result says it was played, never repeat it. A gesture is NOT an action or skill: never use save_skill, rename_skill or screen recording for it. To teach: op=teach, the user draws, then op=save with name and about (ask what it does if not told). op=describe changes the explanation."

    /** Why [name] cannot be used, or null. Scroll, swipe and zoom names replace the built-in move on purpose. */
    private fun clash(c: Context, name: String): String? {
        if (Regex("^(scroll|swipe|zoom) (up|down|left|right|in|out)$").matches(name)) return null
        val repo = com.tarx.app.TarxApp.get(c).repo
        return when {
            com.tarx.app.assistant.LocalControls.match(name) != null -> "built-in command"
            repo.appsNow().any { norm(it.label) == name || "open " + norm(it.label) == name } -> "app name"
            repo.actionsNow().any { a -> (a.phrases + a.name).any { norm(it) == name } } -> "saved action"
            else -> null
        }
    }

    /** The name of an already saved gesture that draws the same path, so one movement is not stored twice. */
    private fun twin(c: Context, data: String, key: String): String? {
        fun shape(json: String): List<List<Pair<Double, Double>>> {
            val o = JSONObject(json); val w = o.getDouble("w"); val h = o.getDouble("h"); val s = o.getJSONArray("s")
            return (0 until s.length()).map { i ->
                val a = s.getJSONArray(i)
                (0..8).map { k -> a.getJSONArray((a.length() - 1) * k / 8).let { it.getDouble(0) / w to it.getDouble(1) / h } }
            }
        }
        fun times(json: String) = strokesOf(JSONObject(json)).flatMap { listOf(it.first()[2], it.last()[2]) }
        val mine = shape(data); val myTimes = times(data); val scope = key.substringBefore('|')
        return prefs(c).all.entries.firstOrNull { (k, v) ->
            k != key && k.substringBefore('|') == scope && runCatching {
                val other = shape(v as String)
                other.size == mine.size && times(v).zip(myTimes).all { (a, b) -> kotlin.math.abs(a - b) <= maxOf(80f, b * 0.25f) } && mine.indices.all { i -> (0..8).all { j -> kotlin.math.hypot(mine[i][j].first - other[i][j].first, mine[i][j].second - other[i][j].second) < 0.03 } }
            }.getOrDefault(false)
        }?.key?.substringAfter('|')
    }

    fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{M}\\p{N} ]"), " ").trim().replace(Regex("\\s+"), " ")
    private fun pkg() = TarxAccessibilityService.instance?.rootInActiveWindow?.packageName?.toString().orEmpty()

    /** App-specific (special case) wins over global, so the two never conflict. */
    fun find(name: String): String? {
        val s = TarxAccessibilityService.instance ?: return null
        val n = key(name)
        return prefs(s).getString("${pkg()}|$n", null) ?: prefs(s).getString("|$n", null)
    }

    fun forget(c: Context, name: String) {
        val p = prefs(c); val q = info(c); val n = key(name)
        val special = "${pkg()}|$n"
        val target = if (p.contains(special)) special else "|$n"
        p.edit().remove(target).apply()
        q.edit().remove(target).apply()
        com.tarx.app.assistant.LocalActivity.recordQuick("Gesture", "Deleted gesture $n", true)
    }

    fun findScroll(dir: String): String? {
        val s = TarxAccessibilityService.instance ?: return null
        val home = s.packageManager.resolveActivity(android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        val app = pkg()
        if (app == home || app == "com.android.systemui") return prefs(s).getString("$app|swipe $dir", null)
        return find("swipe $dir")
    }

    suspend fun play(json: String): Boolean {
        if (voiceRan[json]?.let { now() - it < ONCE_MS } == true || playing == json) return true
        return playNow(json)
    }

    private suspend fun playNow(json: String): Boolean {
        val s = TarxAccessibilityService.instance ?: return false
        val o = JSONObject(json); val m = s.resources.displayMetrics
        val size = Point().also { s.getSystemService(WindowManager::class.java).defaultDisplay.getRealSize(it) }
        val (sx, sy) = GestureMatch.scale(o.optDouble("w", m.widthPixels.toDouble()).toFloat(), o.optDouble("h", m.heightPixels.toDouble()).toFloat(),
            size.x.toFloat(), size.y.toFloat(), o.optInt("v") >= 2)
        val arr = o.getJSONArray("s")
        val strokes = (0 until arr.length()).map { i ->
            val a = arr.getJSONArray(i)
            Stroke(MutableList(a.length()) { j -> a.getJSONArray(j).let { floatArrayOf(it.getDouble(0).toFloat() * sx, it.getDouble(1).toFloat() * sy, it.getDouble(2).toFloat()) } })
        }
        oneAtATime.lock()
        playing = json
        return try { s.withPassThrough { replay(s, strokes) } } finally { playing = null; oneAtATime.unlock() }
    }

    /** Timeline replay: cut at every speed change, pause, finger down and finger up, then chain the pieces. */
    private suspend fun replay(s: TarxAccessibilityService, raw: List<Stroke>): Boolean {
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

    fun fire(json: String) {
        if (playing == json) return
        voiceRan[json] = now()
        scope.launch {
            val ok = playNow(json)
            val s = TarxAccessibilityService.instance ?: return@launch
            if (!ok) { voiceRan.remove(json); log(s, "voice gesture FAILED"); Toast.makeText(s, "Gesture did not play", Toast.LENGTH_SHORT).show() }
        }
    }

    /** A drawn but unsaved gesture. Holds optional pre-spoken name, description, and app-only scope for pure voice saving. */
    private class Draft(
        val data: String,
        val app: String,
        val shape: String = "",
        var pendingName: String = "",
        var pendingAbout: String = "",
        var onlyApp: Boolean = false,
    )
    @Volatile private var draft: Draft? = null
    @Volatile private var preSpokenName: String = ""
    @Volatile private var preSpokenOnlyApp: Boolean = false
    private fun info(c: Context) = c.getSharedPreferences("gesture_info", Context.MODE_PRIVATE)
    fun pending() = draft != null || overlay != null
    fun hasDraft() = draft != null

    fun describe(c: Context, name: String, about: String): Boolean {
        val keys = prefs(c).all.keys.filter { it.substringAfter('|') == key(name) }
        info(c).edit().apply { keys.forEach { putString(it, about.trim()) } }.apply()
        return keys.isNotEmpty()
    }

    /** Saves the drawn gesture (from the panel or completely by voice). Returns why it was refused, or null. */
    fun saveDraft(c: Context, name: String, about: String, onlyApp: Boolean = false, replace: Boolean = false): String? =
        trySave(c, name, about, onlyApp, replace).also { err ->
            val cleanName = key(name)
            log(c, if (err == null) "saved '$cleanName'" else "NOT saved '$cleanName': $err")
            if (err == null) {
                val scopeTag = if (onlyApp) " (this app only)" else ""
                com.tarx.app.assistant.LocalActivity.recordQuick("Gesture", "Saved \"$cleanName\"$scopeTag", true, about.take(80))
            }
        }

    private fun trySave(c: Context, name: String, about: String, onlyApp: Boolean, replace: Boolean): String? {
        val d = draft ?: return "Draw the gesture first."
        val n = key(name)
        if (n.isEmpty()) return "Say a name first (e.g. \"save as next reel\")."
        clash(c, n)?.let { return "'$n' clashes with $it. Say a different name." }
        val k = (if (onlyApp) d.app else "") + "|" + n
        if (prefs(c).contains(k) && !replace) return "'$n' already exists. Say \"replace\" to overwrite."
        twin(c, d.data, k)?.let { return "Same gesture is already saved as '$it'." }
        val finalAbout = about.trim().ifEmpty { d.pendingAbout.trim() }.ifEmpty { d.shape }
        prefs(c).edit().putString(k, d.data).apply()
        info(c).edit().putString(k, finalAbout).apply()
        draft = null; preSpokenName = ""; preSpokenOnlyApp = false
        main.post { closePanel?.invoke() }
        return null
    }

    /** Voice / text entry. Works fully offline in both Local Mode and Live Online (zero typing required!). */
    fun voice(text: String): Pair<String, () -> Unit>? {
        val s = TarxAccessibilityService.instance ?: return null
        val t = norm(text)
        if (t.isEmpty()) return null

        // ---- 1. Active recording / naming popup voice controls (hands-free!) ----
        if (overlay != null || draft != null) {
            if (Regex("^(?:cancel|close|band karo|baad mein|later|dismiss)(?: gesture| panel)?$").matches(t)) {
                return "Gesture panel closed." to { main.post { closePanel?.invoke() } }
            }
            if (Regex("^(?:redo|dobara|try again|draw again|clear|reset)$").matches(t)) {
                return "Draw the gesture again." to {
                    val keepName = draft?.pendingName.orEmpty().ifBlank { preSpokenName }
                    draft = null
                    main.post { closePanel?.invoke(); open(keepName) }
                }
            }
            // While drawing on canvas (before draft is finalized)
            if (overlay != null && draft == null) {
                if (Regex("^(?:done|finish|finished|ho gaya|complete|stop recording)$").matches(t)) {
                    return "Gesture captured. Say 'save as' and a name, or say 'test'." to { main.post { finishCapture?.invoke() } }
                }
                if (Regex("^(?:multi|multi stroke|multiple)(?: mode)? (?:on|enable|chalu)$").matches(t)) {
                    return "Multi-stroke on." to { main.post { toggleMultiUi?.invoke(true) } }
                }
                if (Regex("^(?:multi|multi stroke|multiple)(?: mode)? (?:off|disable|band)$").matches(t)) {
                    return "Multi-stroke off." to { main.post { toggleMultiUi?.invoke(false) } }
                }
            }
            // With a recorded draft ready to test / configure / save by voice
            val d = draft
            if (d != null) {
                if (Regex("^(?:test|test it|try|try it|play|preview|chalao)$").matches(t)) {
                    return "Testing gesture." to { main.post { testDraftUi?.invoke() ?: scope.launch { playNow(d.data) } } }
                }
                if (Regex("^(?:only (?:in )?this app|this app only|sirf is app mein|sirf is app)$").matches(t)) {
                    d.onlyApp = true
                    return "Set to this app only. Say 'save as' and a name." to { main.post { updateStatusUi?.invoke("Scope: this app only · Say \"save as <name>\"") } }
                }
                if (Regex("^(?:everywhere|all apps|har jagah|global)$").matches(t)) {
                    d.onlyApp = false
                    return "Set to all apps." to { main.post { updateStatusUi?.invoke("Scope: all apps · Say \"save as <name>\"") } }
                }
                Regex("^(?:describe|description|about|it does|yeh karta hai)\\s+(.+)$").find(t)?.let { m ->
                    val desc = m.groupValues[1].trim()
                    d.pendingAbout = desc
                    return "Noted: $desc. Say 'save as' and a name." to { main.post { updateStatusUi?.invoke("About: $desc · Say \"save as <name>\"") } }
                }
                // "replace" / "overwrite" confirms replacing an existing name
                if (Regex("^(?:replace|overwrite|replace it|dobara save|yes replace)$").matches(t) && d.pendingName.isNotBlank()) {
                    val nm = d.pendingName
                    return "Replacing $nm." to {
                        val err = saveDraft(s, nm, d.pendingAbout, d.onlyApp, replace = true)
                        main.post {
                            if (err == null) Toast.makeText(s, "Saved '$nm'", Toast.LENGTH_SHORT).show()
                            else updateStatusUi?.invoke(err)
                        }
                    }
                }
                // Plain "save" when name was pre-spoken ("record gesture next reel" -> draw -> "save")
                if (Regex("^(?:save|save it|save karo|save kar do)$").matches(t) && d.pendingName.isNotBlank()) {
                    val nm = d.pendingName
                    val err = saveDraft(s, nm, d.pendingAbout, d.onlyApp, replace = false)
                    return if (err == null) ("Saved gesture $nm." to { }) else (err to { main.post { updateStatusUi?.invoke(err) } })
                }
                // "save as <name> [for <desc>] [only in this app]" / "name it <name>" / "call it <name>" / "<name> naam se save karo"
                val saveRx1 = Regex("^(?:save(?: (?:it |this )?(?:as|with name))?|name(?: it| this)?|call(?: it| this)?|naam(?: rakho| do)?)\\s+(.+)$")
                val saveRx2 = Regex("^(.+?)\\s+(?:naam se |ke naam se )?save(?: karo| kar do)?$")
                val rawPayload = (saveRx1.find(t)?.groupValues?.get(1) ?: saveRx2.find(t)?.groupValues?.get(1))?.trim()
                if (!rawPayload.isNullOrBlank()) {
                    var payload = rawPayload
                    var onlyHere = d.onlyApp
                    val onlyRx = Regex("\\b(?:only (?:in |for )?this app|this app only|sirf is app(?: mein)?)\\b")
                    if (onlyRx.containsMatchIn(payload)) {
                        onlyHere = true
                        payload = onlyRx.replace(payload, "").trim()
                    }
                    var about = d.pendingAbout
                    val descSplit = Regex("\\s+(?:for|to|about|jo)\\s+").split(payload, 2)
                    val chosenName = descSplit[0].trim()
                    if (descSplit.size > 1 && descSplit[1].isNotBlank()) about = descSplit[1].trim()
                    if (chosenName.isNotBlank()) {
                        d.pendingName = chosenName
                        d.pendingAbout = about
                        d.onlyApp = onlyHere
                        val err = saveDraft(s, chosenName, about, onlyHere, replace = false)
                        return if (err == null) {
                            ("Saved gesture $chosenName." to { main.post { Toast.makeText(s, "Saved '$chosenName'", Toast.LENGTH_SHORT).show() } })
                        } else {
                            (err to { main.post { updateStatusUi?.invoke(err) } })
                        }
                    }
                }
            }
        }

        // ---- 2. Global gesture management & playback commands ----
        fun run(name: String, json: String): Pair<String, () -> Unit> = name to { if (first(name)) { log(s, "voice played '$name'"); fire(json) } }
        find(t)?.let { return run(t, it) }
        if (Regex("(hide|remove|band|chhupa\\w*|hata\\w*).*touch|touch.*(off|hide|band|hata|chhupa)").containsMatchIn(t))
            return "Touches hidden." to { TouchViz.set(s, false) }
        if (Regex("(show|dikha\\w*).*touch|touch.*(on|show|dikha)\\b").containsMatchIn(t))
            return "Touches shown." to { TouchViz.set(s, true) }
        if (Regex("^(?:(?:delete|remove|forget|clear|hata\\w*) (?:all|saare|sare|sab) (?:the |past )?gestures?|(?:saare|sare|sab) gestures? (?:delete|hata|mita|remove)\\w*(?: karo| do| kar do)?)$").matches(t))
            return "All gestures deleted." to { forgetAll(s) }
        if (Regex("^(?:(?:list|show) (?:my )?gestures|gestures? (?:list|dikhao|batao))$").matches(t))
            return (list(s).joinToString(", ").ifEmpty { "No saved gestures yet." }) to { }
        if (Regex("^(?:(?:close|band karo) gesture(?: mode| panel)?|gesture(?: mode| panel)? (?:off|band|close)(?: karo| kar do| kardo)?)$").matches(t))
            return "Gesture panel closed." to { closePanel?.let { f -> main.post { f() } } }

        // Open gesture recorder by voice — with optional pre-spoken name ("record gesture next reel", "teach new gesture", "naya gesture banao")
        Regex("^(?:(?:record|teach|create|make|add|new|naya) (?:a )?(?:new |naya )?gesture(?: (?:named|called|as|for))?(?: (.+?))?(?: (?:banao|record karo))?|gesture (?:record karo|banao|sikhao))$").find(t)?.let { m ->
            var pre = m.groupValues[1].trim()
            var onlyApp = false
            val onlyRx = Regex("\\b(?:only (?:in |for )?this app|this app only|sirf is app(?: mein)?)\\b")
            if (onlyRx.containsMatchIn(pre)) { onlyApp = true; pre = onlyRx.replace(pre, "").trim() }
            if (pre in setOf("banao", "record", "karo", "mode", "panel")) pre = ""
            val reply = if (pre.isNotBlank()) "Draw the gesture for $pre now." else "Draw your gesture now, then say 'save as' and a name."
            return reply to {
                if (first("#new")) {
                    draft = null; preSpokenName = pre; preSpokenOnlyApp = onlyApp
                    closePanel?.let { f -> main.post { f() } }
                    open(pre, onlyApp)
                }
            }
        }

        Regex("^(?:forget|delete gesture|remove gesture) (.+)$").find(t)?.let { m ->
            val n = m.groupValues[1]
            if (find(n) != null) return "Deleted gesture $n." to { forget(s, n) }
        }
        val r = GestureMatch.resolve(t, usable(s), strict = true)
        r.name?.let { n -> find(n)?.let { return run(n, it) } }
        if (r.choices.isNotEmpty()) return "Which gesture: ${r.choices.joinToString(" or ")}?" to { }
        val n = GestureMatch.resolve(t, names(s), strict = true).name ?: return null
        if (Regex("^(scroll|swipe|zoom) .+").matches(n)) return null
        val app = prefs(s).all.keys.first { it.substringAfter('|') == n }.substringBefore('|')
        return "'$n' only runs in $app." to { }
    }

    fun open(initialName: String = "", initialOnlyApp: Boolean = false): Boolean = main.post {
        val s = TarxAccessibilityService.instance ?: return@post
        if (overlay != null && overlay?.context === s) return@post
        overlay = null
        if (initialName.isNotBlank()) preSpokenName = initialName
        if (initialOnlyApp) preSpokenOnlyApp = true
        val wm = s.getSystemService(WindowManager::class.java)
        val k = com.tarx.app.browser.Kit(s)
        val app = pkg()
        val strokes = mutableListOf<Stroke>()
        val live = HashMap<Int, Stroke>()
        var t0 = 0L
        var multi = false
        var naming = false
        lateinit var root: FrameLayout

        val panelBg = android.graphics.drawable.GradientDrawable().apply {
            setColor(Color.parseColor("#F0111111"))
            cornerRadius = k.dp(18).toFloat()
            setStroke(maxOf(1, k.dp(1)), Color.parseColor("#2AFFFFFF"))
        }
        val bar = k.column().apply {
            background = panelBg
            setPadding(k.dp(14), k.dp(12), k.dp(14), k.dp(12))
            isClickable = true
        }
        val title = k.text("Draw gesture", 14.5f, Color.WHITE, bold = true).apply { gravity = Gravity.CENTER }
        val sub = k.text("Draw on screen · Voice ready", 11.5f, Color.parseColor("#A1A1AA"), false, 2).apply {
            gravity = Gravity.CENTER
            setPadding(0, k.dp(2), 0, k.dp(6))
        }

        fun close() {
            main.removeCallbacksAndMessages(strokes)
            runCatching { wm.removeView(root) }
            overlay = null; closePanel = null; finishCapture = null
            toggleMultiUi = null; clearStrokesUi = null; updateStatusUi = null; testDraftUi = null
        }

        fun button(t: String, accent: Boolean = false, f: (TextView) -> Unit) = k.text(t, 12.5f, if (accent) Color.BLACK else Color.WHITE, true, 1).apply {
            gravity = Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(if (accent) Color.WHITE else Color.parseColor("#242428"))
                cornerRadius = k.dp(11).toFloat()
            }
            minHeight = k.dp(36)
            setOnClickListener { f(this) }
        }

        fun row(vararg items: View) = k.row().also { r ->
            items.forEach { r.addView(it, LinearLayout.LayoutParams(0, k.dp(36), 1f).apply { setMargins(k.dp(3), k.dp(3), k.dp(3), k.dp(3)) }) }
            bar.addView(r, LinearLayout.LayoutParams(-1, -2))
        }

        val lp = WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT)
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            lp.fitInsetsTypes = 0
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }

        fun setFocusable(on: Boolean) {
            lp.flags = if (on) lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
            else lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            runCatching { wm.updateViewLayout(root, lp) }
        }

        fun showNaming() {
            main.removeCallbacksAndMessages(strokes)
            val d = draft ?: return
            naming = true
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT
            // Keep NOT_FOCUSABLE by default so voice naming works immediately without the keyboard popping up!
            lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
            lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            root.setBackgroundColor(Color.TRANSPARENT)
            bar.removeAllViews()

            fun field(h: String, prefill: String = "") = EditText(s).apply {
                hint = h; setText(prefill); textSize = 13f
                setTextColor(Color.WHITE); setHintTextColor(Color.parseColor("#71717A"))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(Color.parseColor("#1D1D21")); cornerRadius = k.dp(10).toFloat()
                }
                setPadding(k.dp(10), k.dp(7), k.dp(10), k.dp(7))
                setOnTouchListener { _, _ -> setFocusable(true); false }
                bar.addView(this, LinearLayout.LayoutParams(-1, -2).apply { setMargins(k.dp(3), k.dp(3), k.dp(3), k.dp(2)) })
            }

            title.text = if (d.pendingName.isNotBlank()) "Ready to save \"${d.pendingName}\"" else "Save gesture by voice"
            val shapeHint = d.shape.ifBlank { "Captured" }
            sub.text = "$shapeHint · Say \"save as <name>\", \"test\", or \"redo\""
            bar.addView(title)
            bar.addView(sub)

            val name = field("Or tap to type name (optional)", d.pendingName)
            val about = field("What it does (optional, auto-filled)", d.pendingAbout)
            val only = CheckBox(s).apply {
                text = "Only in this app"
                isChecked = d.onlyApp
                setTextColor(Color.parseColor("#D4D4D8"))
                textSize = 12f
                setOnCheckedChangeListener { _, chk -> d.onlyApp = chk }
            }
            bar.addView(only)

            var confirmed = ""
            var testing = false
            fun runTest() {
                if (testing) return
                testing = true
                runCatching { wm.removeView(root) }
                scope.launch {
                    delay(450); playNow(d.data); delay(650)
                    testing = false
                    if (overlay === root) runCatching { wm.addView(root, lp) }.onFailure { overlay = null }
                }
            }
            testDraftUi = ::runTest
            updateStatusUi = { msg -> sub.text = msg; only.isChecked = d.onlyApp }

            row(button("Test") { runTest() }, button("Redo") { draft = null; close(); open(d.pendingName, d.onlyApp) })
            row(button("Close") { close() }, button("Save", true) {
                val n = name.text.toString().ifBlank { d.pendingName }
                val why = saveDraft(s, n, about.text.toString(), only.isChecked, confirmed == key(n))
                if (why == null) Toast.makeText(s, "Gesture saved", Toast.LENGTH_SHORT).show()
                else { sub.text = why; if ("Replace" in why || "replace" in why) confirmed = key(n) }
            })
            runCatching { wm.updateViewLayout(root, lp) }
        }

        fun finish() {
            if (strokes.isEmpty()) return
            val screen = Point().also { wm.defaultDisplay.getRealSize(it) }
            val shapeTxt = runCatching { GestureMatch.shape(strokes.map { it.pts }, screen.x.toFloat(), screen.y.toFloat()) }.getOrDefault("")
            val json = JSONObject().put("v", 2).put("w", screen.x).put("h", screen.y)
                .put("s", JSONArray(strokes.map { st -> JSONArray(st.pts.map { JSONArray(listOf(it[0], it[1], it[2])) }) })).toString()
            draft = Draft(
                data = json,
                app = app,
                shape = shapeTxt,
                pendingName = preSpokenName,
                pendingAbout = "",
                onlyApp = preSpokenOnlyApp,
            )
            strokes.clear(); root.invalidate()
            showNaming()
        }

        root = object : FrameLayout(s) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; strokeWidth = 10f; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
            override fun dispatchDraw(c: Canvas) {
                val o = IntArray(2); getLocationOnScreen(o)
                strokes.forEach { st -> st.pts.forEachIndexed { i, p -> val q = st.pts[maxOf(0, i - 1)]; c.drawLine(q[0] - o[0], q[1] - o[1], p[0] - o[0], p[1] - o[1], paint) } }
                super.dispatchDraw(c)
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                if (naming) return false
                val dx = e.rawX - e.getX(0); val dy = e.rawY - e.getY(0)
                fun add(i: Int) { live[e.getPointerId(i)]?.pts?.add(floatArrayOf(e.getX(i) + dx, e.getY(i) + dy, (e.eventTime - t0).toFloat())) }
                val a = e.actionMasked; val idx = e.actionIndex
                when (a) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                        main.removeCallbacksAndMessages(strokes)
                        if (strokes.isEmpty()) t0 = e.eventTime
                        Stroke().also { strokes.add(it); live[e.getPointerId(idx)] = it }; add(idx)
                        sub.text = "Recording (${strokes.size} stroke${if (strokes.size == 1) "" else "s"})…"
                    }
                    MotionEvent.ACTION_MOVE -> for (i in 0 until e.pointerCount) {
                        for (h in 0 until e.historySize) live[e.getPointerId(i)]?.pts?.add(floatArrayOf(e.getHistoricalX(i, h) + dx, e.getHistoricalY(i, h) + dy, (e.getHistoricalEventTime(h) - t0).toFloat()))
                        add(i)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                        add(idx); live.remove(e.getPointerId(idx))
                        if (a == MotionEvent.ACTION_UP && !multi) {
                            sub.text = "Captured · Opening save…"
                            main.postAtTime({ finish() }, strokes, android.os.SystemClock.uptimeMillis() + 900)
                        } else if (a == MotionEvent.ACTION_UP && multi) {
                            sub.text = "${strokes.size} strokes · Draw more or say \"done\""
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> { strokes.clear(); live.clear() }
                }
                invalidate(); return true
            }
        }
        root.isMotionEventSplittingEnabled = false
        root.setBackgroundColor(0x55000000)
        root.addView(bar, FrameLayout.LayoutParams(minOf(k.dp(300), s.resources.displayMetrics.widthPixels - k.dp(24)), -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = k.dp(42) })

        var multiBtnRef: TextView? = null
        if (draft == null) {
            if (preSpokenName.isNotBlank()) {
                title.text = "Draw: \"$preSpokenName\""
                sub.text = "Draw on screen · Then say \"save\" or \"test\""
            }
            bar.addView(title)
            bar.addView(sub)
            val mBtn = button("Multi: OFF") { multi = !multi; main.removeCallbacksAndMessages(strokes); it.text = "Multi: " + if (multi) "ON" else "OFF" }
            multiBtnRef = mBtn
            row(mBtn, button("Done", true) { finish() }, button("Close") { close() })
        }

        finishCapture = ::finish
        toggleMultiUi = { on -> multi = on; main.removeCallbacksAndMessages(strokes); multiBtnRef?.text = "Multi: " + if (on) "ON" else "OFF" }
        clearStrokesUi = { strokes.clear(); live.clear(); root.invalidate(); sub.text = "Cleared · Draw again" }
        updateStatusUi = { msg -> sub.text = msg }

        runCatching { wm.addView(root, lp); overlay = root; closePanel = ::close; if (draft != null) showNaming() }
            .onSuccess { log(s, "draw panel opened") }.onFailure { log(s, "draw panel FAILED to open: ${it.message}") }
    }
}
