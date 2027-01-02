package com.tarx.app.executor

import com.tarx.app.data.Target

/** One numbered element from the last screen description. Lets the AI say "tap #7" instead of guessing text. */
data class IndexedNode(
    val idx: Int,
    val target: Target,
    val cx: Int,
    val cy: Int,
    val label: String,
    val editable: Boolean,
    val bounds: Bounds = Bounds(cx, cy, cx, cy),
    val clickable: Boolean = false,
    val print: Fingerprint? = null,
    val aliases: List<String> = emptyList(),
    /** The element itself, so it can be re-checked and clicked after the screen has moved. */
    val handle: UiNode? = null,
    /** Unique spoken name when the label is shared or missing. Holds only until the screen changes. */
    val numbered: String? = null,
    /** Words read from the picture inside an unnamed control. */
    val seen: String? = null,
)

/** Atomic RAM snapshot shared by both Local Instant path and Gemini Live path. */
data class HotSnapshot(
    val pkg: String = "",
    val updatedAt: Long = 0L,
    val nodes: List<IndexedNode> = emptyList(),
    val byIdx: Map<Int, IndexedNode> = emptyMap(),
    /** Positions in [nodes] by name. */
    val names: ElementIndex = ElementIndex(emptyList()),
    /** Every element was listed, so a name that is unique here is unique on screen. */
    val complete: Boolean = false,
    val description: String = "",
    val hasWebView: Boolean = false,
    val hasLoader: Boolean = false,
    val mark: ScreenStamp.Mark = ScreenStamp.Mark(),
)

/** A line of text read from a screenshot, centre in screen pixels. */
data class OcrHit(val text: String, val cx: Int, val cy: Int)
data class OcrLayer(val lines: List<OcrHit> = emptyList(), val mark: ScreenStamp.Mark = ScreenStamp.Mark(), val at: Long = 0L)

object ScreenIndex {
    @Volatile var ocr: OcrLayer = OcrLayer()
    private const val OCR_DIRTY_MS = 2_000L

    /** OCR lines that still describe the screen: nothing changed since the screenshot was taken. */
    fun ocrNow(): List<OcrHit> = ocr.let {
        // a ticking clock or an animation "changes" the screen all the time; a scroll or new window is what moves text
        val age = System.currentTimeMillis() - it.at
        if (!stamp.moved(it.mark) && (!stamp.dirty(it.mark) || age <= OCR_DIRTY_MS)) it.lines else emptyList()
    }

    /** The accessibility tree first; the screenshot text only when the tree has nothing by that name. */
    /** Accuracy mode: no near-miss guesses, only what is really written. */
    @Volatile var strict = false

    private val PRIVATE_TAB = Regex("(?i)incognito|private tab")

    fun findLocal(rawQuery: String): IndexedNode? =
        findAny(rawQuery)?.takeUnless { PRIVATE_TAB.containsMatchIn(it.label) && !PRIVATE_TAB.containsMatchIn(rawQuery) }

    private fun findAny(rawQuery: String): IndexedNode? {
        val snap = snapshot
        val key = normalizeKey(rawQuery)
        // a number like "like 2" points somewhere else once anything changes: never guess it from an old read
        if (snap.names.isNumbered(rawQuery) && stamp.dirty(snap.mark)) return null
        // coordinates are only usable while nothing has scrolled or switched
        val usable = snap.nodes.isNotEmpty() && !stamp.moved(snap.mark) &&
            (!stamp.dirty(snap.mark) || System.currentTimeMillis() - snap.updatedAt <= TREE_MAX_AGE_MS)
        if (usable) {
            val at = snap.names.find(rawQuery)
            if (at >= 0) return snap.nodes[at]
            if (at == ElementIndex.AMBIGUOUS) return null   // two different elements fit: do not guess
        } else if (snap.names.countHolding(key) > 1) return null
        val lines = ocrNow()
        // Text that IS the name beats a button that only contains its letters ("play" against "Playlists").
        var line = lines.indices.filter { key.length >= 2 && normalizeKey(lines[it].text) == key }.singleOrNull()
        if (line == null && usable) snap.names.partial(rawQuery).let { if (it >= 0) return snap.nodes[it] }
        if (line == null) line = LabelMatch.pick(lines.map { it.text }, rawQuery)
        // OCR mixes up look-alike letters (rn/m, 0/o, l/i/1). One line only, never for numbers or risky words.
        if (line == null && key.length >= 4 && key.none { it.isDigit() } && !LabelMatch.risky(rawQuery)) {
            val want = fold(key)
            line = lines.indices.filter { fold(normalizeKey(lines[it].text)) == want }.singleOrNull()
        }
        if (line == null) {
            // the word was said a little differently from what is written
            if (!strict && !stamp.moved(snap.mark)) snap.names.loose(rawQuery).let { if (it >= 0) return snap.nodes[it] }
            line = (if (strict) null else looseLine(lines, rawQuery)) ?: return null
        }
        val hit = lines[line]
        return IndexedNode(-1, Target(text = hit.text), hit.cx, hit.cy, hit.text, false, clickable = true)
    }
    private const val TREE_MAX_AGE_MS = 2_500L
    private fun fold(s: String) = s.replace(" ", "").replace("rn", "m").replace('0', 'o').replace('1', 'l').replace('i', 'l').replace('5', 's')
    @Volatile private var preparedLines: Pair<List<OcrHit>, LabelMatch.Loose>? = null
    private fun looseLine(lines: List<OcrHit>, query: String): Int? {
        if (lines.isEmpty()) return null
        val ready = preparedLines?.takeIf { it.first === lines }
            ?: (lines to LabelMatch.Loose(lines.map { it.text })).also { preparedLines = it }
        return ready.second.find(query)
    }

    @Volatile var last: List<IndexedNode> = emptyList()
    @Volatile var hasWebView: Boolean = false
    @Volatile var hasLoader: Boolean = false
    @Volatile var snapshot: HotSnapshot = HotSnapshot()
    val stamp = ScreenStamp()
    /** True when the UI changed (or an action fired) after the snapshot's tree walk began. */
    val dirty: Boolean get() = stamp.dirty(snapshot.mark)

    /** The cache just changed: a command heard a moment ago may be on screen now. */
    @Volatile var onCache: (() -> Unit)? = null

    /** Told about every screen read (app package + its numbered elements). Tarx uses it to learn each app's nodes for the task editor search. */
    @Volatile var onRead: ((String, List<IndexedNode>) -> Unit)? = null

    fun normalizeKey(s: String?): String = NameKey.of(s)

    /** When the screen last scrolled or switched; a stream frame older than this is not used. */
    @Volatile var movedAt = 0L
    fun invalidate(moved: Boolean = false) { if (moved) movedAt = android.os.SystemClock.elapsedRealtime(); stamp.touch(moved) }

    private val verSeq = java.util.concurrent.atomic.AtomicLong(0L)
    /** Monotonic version bumped whenever publish() or HotCache.patch() updates RAM. Lets multi-step chains react instantly. */
    val version = kotlinx.coroutines.flow.MutableStateFlow(0L)
    fun bumpVersion() { version.value = verSeq.incrementAndGet() }

    /** O(1) RAM PIN/password check using the live HotCache snapshot (zero Binder IPC). */
    fun isPinFast(): Boolean = "[password]" in snapshot.description || SecureScreen.asksPin(snapshot.nodes.map { it.label })

    /** O(1) lookup by #index for tap_node / drag_node. */
    fun get(i: Int): IndexedNode? = snapshot.byIdx[i] ?: last.firstOrNull { it.idx == i }

    internal fun publish(
        pkg: String,
        nodes: List<IndexedNode>,
        description: String,
        webFound: Boolean,
        loaderFound: Boolean,
        mark: ScreenStamp.Mark,
        complete: Boolean = false,
    ) {
        if (mark.content < snapshot.mark.content) return   // a slower, older read must not replace a newer one
        val byIdx = HashMap<Int, IndexedNode>(nodes.size * 2)
        val named = nodes.map { n ->
            byIdx[n.idx] = n
            val id = n.target.viewId?.substringAfter(":id/")?.replace('_', ' ')
            Named(n.label, listOfNotNull(n.label, n.target.text, n.target.contentDesc, id) + n.aliases, n.clickable || n.editable, n.bounds, n.numbered)
        }
        // same elements as last time (animations, video): keep the index that is already built
        val old = snapshot
        val same = old.nodes.size == nodes.size && nodes.indices.all { i ->
            val a = nodes[i]; val b = old.nodes[i]
            a.label == b.label && a.aliases == b.aliases && a.bounds == b.bounds && a.clickable == b.clickable &&
                a.editable == b.editable && a.numbered == b.numbered && a.target.viewId == b.target.viewId &&
                a.target.text == b.target.text && a.target.contentDesc == b.target.contentDesc
        }
        snapshot = HotSnapshot(
            pkg = pkg,
            updatedAt = System.currentTimeMillis(),
            nodes = nodes,
            byIdx = byIdx,
            names = if (same) old.names else ElementIndex(named),
            complete = complete,
            description = description,
            hasWebView = webFound,
            hasLoader = loaderFound,
            mark = mark,
        )
        last = nodes
        hasWebView = webFound
        hasLoader = loaderFound
        bumpVersion()
        onCache?.invoke()
    }
}

/**
 * Turns the accessibility tree into a short, numbered list the model can act on:
 * `#7 [btn] "Send" id=send @0.92,0.93 focused`. Coordinates are normalised 0..1 (same as tap_coordinates).
 * Invisible nodes are skipped, clickable containers without text take their children's text,
 * password fields never show their content.
 */
object ScreenReader {
    private const val MAX_VISIT = 1800
    /** The hot cache holds this many; the AI's text still lists only maxOut, to stay short and quick. */
    private const val MAX_CACHE = 300
    private const val MAX_OUT = 180
    private const val MAX_CHARS = 12000
    private const val CACHE_FRESH_MS = 600L

    private val WHITESPACE = Regex("\\s+")
    private fun clean(s: String?) = if (s.isNullOrEmpty()) "" else s.replace(WHITESPACE, " ").trim()
    /** Always 3-decimal precision (0.001 = ~1-2 px) so tight toolbar icons never suffer rounding drift. */
    private fun frac(v: Float): String {
        val m = Math.round(v.coerceIn(0f, 1f) * 1000f)
        return "${m / 1000}." + (m % 1000).toString().padStart(3, '0')
    }
    private fun own(n: UiNode): String {
        val t = clean(n.text)
        val d = clean(n.contentDesc)
        if (t.isEmpty() && d.isEmpty()) return clean(n.hint).take(90)
        return when {
            t.isEmpty() -> d.take(90)
            d.isEmpty() || t.equals(d, true) || t.contains(d, true) -> t.take(90)
            d.contains(t, true) -> d.take(90)
            else -> "$t ($d)".take(90)
        }
    }

    private fun isLoaderNode(n: UiNode, cls: String, label: String): Boolean {
        if (cls.contains("Seek", true) || cls.contains("Slider", true)) return false
        if (cls.contains("ProgressBar", true)) return true
        if (!n.editable && !n.clickable) {
            val l = label.lowercase()
            if (l == "loading" || l == "loading..." || l == "please wait" || l == "please wait..." || l == "searching..." || l == "fetching...") return true
        }
        return false
    }

    private fun role(n: UiNode): String {
        val c = n.className?.substringAfterLast('.') ?: ""
        return when {
            n.editable -> if (n.password) "password" else "edit"
            c.contains("Switch") || c.contains("Toggle") -> "switch"
            c.contains("CheckBox") -> "check"
            c.contains("Radio") -> "radio"
            c.contains("Button") -> "btn"
            c.contains("Image") -> "img"
            c.contains("WebView") -> "web"
            c.contains("ProgressBar") -> "loading"
            c.contains("Seek") || c.contains("Slider") -> "slider"
            n.scrollable -> "list"
            n.clickable -> "tap"
            else -> "text"
        }
    }

    /** True when a clickable wrapper contains distinct interactive/image children that must stay individually tappable. */
    private fun hasDistinctChild(n: UiNode): Boolean {
        var budget = 24
        fun go(x: UiNode): Boolean {
            if (budget-- <= 0) return false
            for (c in x.children) {
                if (!c.visible) continue
                val cls = c.className?.substringAfterLast('.') ?: ""
                if (c.clickable || c.longClickable || c.editable || c.checked != null || c.scrollable ||
                    cls.contains("Button") || cls.contains("Image") || cls.contains("Switch") || cls.contains("CheckBox")) return true
                if (go(c)) return true
            }
            return false
        }
        return go(n)
    }

    private fun descendantLabels(n: UiNode, max: Int): List<String> {
        val out = ArrayList<String>(); var budget = 25
        fun go(x: UiNode) {
            if (out.size >= max || budget-- <= 0) return
            for (c in x.children) {
                val l = own(c)
                if (l.isNotEmpty()) out += l
                go(c)
                if (out.size >= max) return
            }
        }
        go(n); return out.distinct()
    }

    /** An element's name, and whether it was taken from its children. */
    internal fun labelOf(n: UiNode): Pair<String, Boolean> {
        val label = own(n)
        if (label.isNotEmpty() || !(n.clickable || n.longClickable) || n.editable || hasDistinctChild(n)) return label to false
        val parts = descendantLabels(n, 3)
        return if (parts.isEmpty()) "" to false else parts.joinToString(" · ").take(80) to true
    }

    /** Fast RAM-only background refresh for Hot Cache (skips 12KB string formatting, O(N^2) near-text, Fingerprint & deviceInfo IPC). */
    suspend fun refreshHot(d: ScreenDriver, maxOut: Int = MAX_OUT, learn: Boolean = true) {
        describe(d, maxOut = maxOut, allowCache = false, withFingerprints = false, learn = learn, includeDeviceInfo = false, buildDescription = false)
    }

    suspend fun describe(
        d: ScreenDriver,
        maxOut: Int = MAX_OUT,
        allowCache: Boolean = true,
        withFingerprints: Boolean = AccuracyFlag.on,
        learn: Boolean = true,
        includeDeviceInfo: Boolean = true,
        buildDescription: Boolean = true,
    ): String {
        val pkg = d.currentPackage() ?: "?"
        if (allowCache) {
            val snap = ScreenIndex.snapshot
            val age = System.currentTimeMillis() - snap.updatedAt
            if (snap.description.isNotEmpty() &&
                snap.pkg == pkg &&
                !ScreenIndex.dirty && !ScreenIndex.stamp.moved(snap.mark) && age <= CACHE_FRESH_MS
            ) {
                return snap.description
            }
        }

        val mark = ScreenIndex.stamp.mark()
        val root = d.root()
        val (w, h) = d.screenSize()
        val info = if (includeDeviceInfo) d.deviceInfo() else ""
        val head = "app=$pkg screen=${w}x$h $info".trim()
        if (root == null) {
            ScreenIndex.publish(pkg, emptyList(), "", false, false, mark)
            return "$head\n(no readable window content: the app blocks accessibility, is a game/canvas, Tarx itself is in front, or the screen is off/locked. Use look_screen.)"
        }

        val kbTop = d.keyboardTop()
        val out = ArrayList<IndexedNode>(); val sb = StringBuilder()
        val seen = HashSet<String>()
        var visited = 0; var rawVisited = 0; var omitted = 0; var focusLabel = ""
        // Only perform the upfront flat walk when fingerprints are actually requested
        val flat = if (withFingerprints) root.walk().filter { it.visible }.take(MAX_VISIT).toList() else emptyList()
        var webFound = false; var loaderFound = false

        fun visit(n: UiNode) {
            if (rawVisited++ > MAX_VISIT + 600) return
            if (!n.visible) { for (c in n.children) visit(c); return }
            if (visited++ > MAX_VISIT) return
            val cls = n.className?.substringAfterLast('.') ?: ""
            if (cls.contains("WebView", true)) webFound = true
            val (label, mergedKids) = labelOf(n)
            val isImg = cls.contains("Image")
            val interactive = n.clickable || n.longClickable || n.editable || n.scrollable || n.checked != null
            val rawB = n.bounds
            val onScreen = rawB.r > rawB.l && rawB.b > rawB.t && rawB.r > 0 && rawB.l < w && rawB.b > 0 && rawB.t < h
            if (onScreen && isLoaderNode(n, cls, label)) loaderFound = true
            val b = if (onScreen) rawB.clip(w, h) else rawB
            val dupKey = if (!n.editable && label.isNotEmpty()) "${b.l / 4},${b.t / 4},${b.r / 4},${b.b / 4}|${label.lowercase()}" else null
            val skipDup = dupKey != null && !seen.add(dupKey)
            if (!skipDup && (label.isNotEmpty() || interactive || (isImg && b.area >= 3600)) && onScreen) {
                if (out.size >= MAX_CACHE) omitted++ else {
                    val idx = out.size + 1
                    val nx = frac(b.cx.toFloat() / w); val ny = frac(b.cy.toFloat() / h)
                    val id = n.viewId?.substringAfter(":id/")
                    val flags = buildList {
                        if (n.focused) { add("focused"); if (n.editable) focusLabel = label.ifEmpty { "input" } }
                        if (n.selected) add("selected")
                        n.checked?.let { add(if (it) "checked" else "unchecked") }
                        if (!n.enabled) add("disabled")
                        if (n.editable && n.showingHint) add("empty")
                        if (kbTop < h && b.cy >= kbTop) add("behind_keyboard")
                        if (n.scrollable) {
                            val arrows = (if (n.canScrollUp) "↑" else "") + (if (n.canScrollDown) "↓" else "") +
                                (if (n.canScrollLeft) "←" else "") + (if (n.canScrollRight) "→" else "")
                            add("${arrows}scroll")
                        }
                    }
                    val shown = if (n.password) "" else label
                    sb.append("#$idx [${role(n)}]")
                    if (shown.isNotEmpty()) sb.append(" \"$shown\"")
                    if (!id.isNullOrBlank()) sb.append(" id=$id")
                    sb.append(" @$nx,$ny")
                    val showSize = (isImg && b.area >= 12000) || (webFound && b.area >= 30000 && b.area < (w.toLong() * h.toLong() * 0.80).toLong())
                    if (showSize) {
                        sb.append(' ').append(frac((b.r - b.l).toFloat() / w)).append('x').append(frac((b.b - b.t).toFloat() / h))
                    }
                    if (flags.isNotEmpty()) sb.append(" ").append(flags.joinToString(","))
                    sb.append('\n')
                    out += IndexedNode(
                        idx = idx,
                        target = Target(
                            viewId = n.viewId,
                            text = shown.ifEmpty { null },
                            contentDesc = n.contentDesc?.takeIf { it.isNotBlank() },
                            relX = b.cx.toFloat() / w,
                            relY = b.cy.toFloat() / h,
                        ),
                        cx = b.cx,
                        cy = b.cy,
                        label = shown,
                        editable = n.editable,
                        bounds = b,
                        clickable = n.clickable || n.longClickable || n.checked != null || isImg,
                        print = if (withFingerprints && idx <= maxOut) Fingerprint.of(n, flat, h) else null,
                        aliases = if (n.password) emptyList() else ElementNames.of(n.viewId, n.hint, n.editable, shown),
                        handle = n,
                    )
                }
            }
            if (!mergedKids) for (c in n.children) visit(c)
        }

        visit(root)
        val foot = buildString {
            if (out.size > maxOut) append("(+${out.size - maxOut} more elements known to the phone: tap them by name with tap_element)\n")
            if (omitted > 0) append("(+$omitted more elements not listed; scroll or ask for a narrower look)\n")
            if (out.size < 5) append("(few elements readable: this screen may be a canvas, video, game or image. Call look_screen.)\n")
        }
        val topHeader = out.filter { it.label.isNotBlank() && it.cy < (h * 0.18f).toInt() }
            .map { it.label }
            .distinct()
            .take(5)
            .joinToString(" > ")
            .take(90)
        val extraHead = buildString {
            if (topHeader.isNotEmpty()) append(" top_header=\"$topHeader\"")
            if (focusLabel.isNotEmpty()) append(" focus=\"$focusLabel\"")
            if (webFound) append(" webview=true")
            if (loaderFound) append(" loading=true")
        }
        // An unnamed control takes the words read inside it, only from a picture of this exact screen.
        val words = ScreenIndex.ocr.takeIf { !ScreenIndex.stamp.dirty(it.mark) }?.lines.orEmpty()
        if (words.isNotEmpty()) for (i in out.indices) {
            val n = out[i]; val b = n.bounds
            if (n.label.isNotEmpty() || !n.clickable || n.editable || b.area > w.toLong() * h / 4) continue
            val read = words.filter { it.cx >= b.l && it.cx <= b.r && it.cy >= b.t && it.cy <= b.b }
                .take(3).joinToString(" ") { it.text }.replace('"', ' ').take(60)
            if (read.isNotBlank()) out[i] = n.copy(aliases = n.aliases + read, seen = read)
        }
        val handled = ElementHandles.assign(out)
        val finalText = if (!buildDescription) "" else {
            // the AI is shown the same names the phone answers to
            // Same-named controls also carry the text beside them ("add" next to which dish).
            val texts = handled.filter { it.label.isNotEmpty() && it.numbered == null && !it.editable && it.bounds.area < w.toLong() * h / 4 }
            var told = 0
            val extra = handled.associate { n ->
                var s = ""
                n.numbered?.let { name ->
                    s += " name=\"$name\""
                    if (told++ < 40) {
                        val tall = maxOf(n.bounds.b - n.bounds.t, h / 20)
                        val near = texts.filter { it.cy >= n.bounds.t - tall * 2 && it.cy <= n.bounds.b + tall / 2 && it.label != n.label }
                            .sortedBy { kotlin.math.abs(it.cy - n.cy) * 2 + kotlin.math.abs(it.cx - n.cx) / 4 }
                            .take(2).joinToString(" | ") { it.label.replace('"', ' ').take(40) }
                        if (near.isNotEmpty()) s += " near=\"$near\""
                    }
                }
                n.seen?.let { s += " ocr=\"$it\"" }   // last: the settle check drops it
                n.idx to s
            }
            val body = sb.toString().lineSequence().filter { line ->
                (line.removePrefix("#").substringBefore(' ').toIntOrNull() ?: 0) <= maxOut
            }.joinToString("\n") { line ->
                line + line.removePrefix("#").substringBefore(' ').toIntOrNull()?.let { extra[it] }.orEmpty()
            }
            val rawText = head + extraHead + "\n" + body + foot
            if (rawText.length <= MAX_CHARS) rawText else rawText.take(MAX_CHARS) + "\n(truncated)"
        }

        ScreenIndex.publish(pkg, handled, finalText, webFound, loaderFound, mark,
            complete = omitted == 0 && visited <= MAX_VISIT && rawVisited <= MAX_VISIT + 600)
        if (learn) ScreenIndex.onRead?.let { cb -> val snap = out.toList(); runCatching { cb(pkg, snap) } }
        return finalText
    }
}
