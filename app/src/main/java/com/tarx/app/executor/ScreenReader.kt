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
)

/** Atomic RAM snapshot shared by both Local Instant path and Gemini Live path. */
data class HotSnapshot(
    val pkg: String = "",
    val updatedAt: Long = 0L,
    val nodes: List<IndexedNode> = emptyList(),
    val byIdx: Map<Int, IndexedNode> = emptyMap(),
    val byLabel: Map<String, List<IndexedNode>> = emptyMap(),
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
    private const val OCR_MAX_AGE_MS = 5_000L
    private const val OCR_DIRTY_MS = 2_000L

    /** OCR lines that still describe the screen: nothing changed since the screenshot was taken. */
    fun ocrNow(): List<OcrHit> = ocr.let {
        // a ticking clock or an animation "changes" the screen all the time; a scroll or new window is what moves text
        val age = System.currentTimeMillis() - it.at
        if (!stamp.moved(it.mark) && age <= (if (stamp.dirty(it.mark)) OCR_DIRTY_MS else OCR_MAX_AGE_MS)) it.lines else emptyList()
    }

    /** The accessibility tree first; the screenshot text only when the tree has nothing by that name. */
    fun findLocal(rawQuery: String): IndexedNode? {
        findInTree(rawQuery)?.let { return it }
        val key = normalizeKey(rawQuery)
        ElementNames.withoutKind(key)?.let { short -> findInTree(short)?.let { return it } }
        // two buttons fit: do not guess. Plain text that merely mentions the word must not hide what OCR can see.
        if (snapshot.nodes.count { (it.clickable || it.editable) && " $key " in " ${normalizeKey(it.label)} " } > 1) return null
        val lines = ocrNow()
        val exact = LabelMatch.pick(lines.map { it.text }, rawQuery)
        if (exact == null) {
            // the word was said a little differently from what is written
            val snap = snapshot
            if (!stamp.moved(snap.mark)) {
                val tappable = snap.nodes.filter { it.clickable || it.editable }
                LabelMatch.loose(tappable.map { it.label }, rawQuery)?.let { return tappable[it] }
            }
        }
        val hit = lines[exact ?: LabelMatch.loose(lines.map { it.text }, rawQuery) ?: return null]
        return IndexedNode(-1, Target(text = hit.text), hit.cx, hit.cy, hit.text, false, clickable = true)
    }
    private val NON_WORD = Regex("[^\\p{L}\\p{N} ]")
    private val SPACES = Regex("\\s+")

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

    fun normalizeKey(s: String?): String =
        (s ?: "").lowercase().replace(NON_WORD, " ").replace(SPACES, " ").trim()

    fun invalidate(moved: Boolean = false) { stamp.touch(moved) }

    /** O(1) lookup by #index for tap_node / drag_node. */
    fun get(i: Int): IndexedNode? = snapshot.byIdx[i] ?: last.firstOrNull { it.idx == i }

    /**
     * Sub-millisecond RAM lookup for Local Instant taps ("tap send", "click allow").
     * Returns null when stale or ambiguous (2+ clickable matches), so Gemini Live can handle it safely.
     */
    private fun findInTree(rawQuery: String, maxAgeMs: Long = 2_500L): IndexedNode? {
        val snap = snapshot
        if (snap.nodes.isEmpty() || (stamp.dirty(snap.mark) && System.currentTimeMillis() - snap.updatedAt > maxAgeMs)) return null
        if (stamp.moved(snap.mark)) return null   // switched window or scrolled since: those coordinates are wrong
        val key = normalizeKey(rawQuery)
        if (key.length < 2) return null

        // 1. Exact O(1) match on label, contentDesc, or viewId
        snap.byLabel[key]?.let { hits ->
            if (hits.size == 1) return hits[0]
            val taps = hits.filter { it.clickable || it.editable }
            if (taps.size == 1) return taps[0]
            return null // Ambiguous: hand off to Gemini Live
        }

        // 2. Single unambiguous partial/word match among interactive nodes only
        val interactive = snap.nodes.filter { it.clickable || it.editable }
        val wordHits = interactive.filter { n ->
            val k = normalizeKey(n.label)
            k.isNotEmpty() && (k.startsWith("$key ") || k.endsWith(" $key") || k.contains(" $key "))
        }
        if (wordHits.size == 1) return wordHits[0]
        if (wordHits.size > 1) return null

        if (key.length >= 4) {
            val subHits = interactive.filter { normalizeKey(it.label).contains(key) }
            if (subHits.size == 1) return subHits[0]
        }
        return null
    }

    internal fun publish(
        pkg: String,
        nodes: List<IndexedNode>,
        description: String,
        webFound: Boolean,
        loaderFound: Boolean,
        mark: ScreenStamp.Mark,
    ) {
        if (mark.content < snapshot.mark.content) return   // a slower, older read must not replace a newer one
        val byIdx = HashMap<Int, IndexedNode>(nodes.size * 2)
        val byLabel = HashMap<String, MutableList<IndexedNode>>(nodes.size * 2)
        fun indexKey(raw: String?, node: IndexedNode) {
            val k = normalizeKey(raw)
            if (k.isNotEmpty()) {
                val list = byLabel.getOrPut(k) { ArrayList(2) }
                if (list.none { it.idx == node.idx }) list.add(node)
            }
        }
        for (n in nodes) {
            byIdx[n.idx] = n
            indexKey(n.label, n)
            indexKey(n.target.text, n)
            indexKey(n.target.contentDesc, n)
            n.target.viewId?.substringAfter(":id/")?.replace('_', ' ')?.let { indexKey(it, n) }
            n.aliases.forEach { indexKey(it, n) }
        }
        snapshot = HotSnapshot(
            pkg = pkg,
            updatedAt = System.currentTimeMillis(),
            nodes = nodes,
            byIdx = byIdx,
            byLabel = byLabel,
            description = description,
            hasWebView = webFound,
            hasLoader = loaderFound,
            mark = mark,
        )
        last = nodes
        hasWebView = webFound
        hasLoader = loaderFound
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
    private const val MAX_VISIT = 3000
    private const val MAX_OUT = 220
    private const val MAX_CHARS = 12000
    private const val CACHE_FRESH_MS = 450L

    private fun clean(s: String?) = (s ?: "").replace(Regex("\\s+"), " ").trim()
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

    private fun isLoaderNode(n: UiNode, cls: String): Boolean {
        if (cls.contains("Seek", true) || cls.contains("Slider", true)) return false
        if (cls.contains("ProgressBar", true)) return true
        if (!n.editable && !n.clickable) {
            val l = own(n).lowercase()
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

    /** Fast background refresh for Hot Cache (skips heavy Fingerprint computation). */
    suspend fun refreshHot(d: ScreenDriver, maxOut: Int = MAX_OUT, learn: Boolean = true) {
        describe(d, maxOut = maxOut, allowCache = false, withFingerprints = false, learn = learn)
    }

    suspend fun describe(
        d: ScreenDriver,
        maxOut: Int = MAX_OUT,
        allowCache: Boolean = true,
        withFingerprints: Boolean = true,
        learn: Boolean = true,
    ): String {
        val pkg = d.currentPackage() ?: "?"
        if (allowCache && !ScreenIndex.dirty) {
            val snap = ScreenIndex.snapshot
            if (snap.description.isNotEmpty() &&
                snap.pkg == pkg &&
                System.currentTimeMillis() - snap.updatedAt <= CACHE_FRESH_MS
            ) {
                return snap.description
            }
        }

        val mark = ScreenIndex.stamp.mark()
        val root = d.root()
        val (w, h) = d.screenSize()
        val info = d.deviceInfo()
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
            if (rawVisited++ > MAX_VISIT * 2) return
            if (!n.visible) { for (c in n.children) visit(c); return }
            if (visited++ > MAX_VISIT) return
            val cls = n.className?.substringAfterLast('.') ?: ""
            if (cls.contains("WebView", true)) webFound = true
            val (label, mergedKids) = labelOf(n)
            val isImg = cls.contains("Image")
            val interactive = n.clickable || n.longClickable || n.editable || n.scrollable || n.checked != null
            val rawB = n.bounds
            val onScreen = rawB.r > rawB.l && rawB.b > rawB.t && rawB.r > 0 && rawB.l < w && rawB.b > 0 && rawB.t < h
            if (onScreen && isLoaderNode(n, cls)) loaderFound = true
            val b = if (onScreen) rawB.clip(w, h) else rawB
            val dupKey = if (!n.editable && label.isNotEmpty()) "${b.l / 4},${b.t / 4},${b.r / 4},${b.b / 4}|${label.lowercase()}" else null
            val skipDup = dupKey != null && !seen.add(dupKey)
            if (!skipDup && (label.isNotEmpty() || interactive || (isImg && b.area >= 3600)) && onScreen) {
                if (out.size >= maxOut) omitted++ else {
                    val idx = out.size + 1
                    val nx = "%.2f".format(b.cx.toFloat() / w); val ny = "%.2f".format(b.cy.toFloat() / h)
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
                        sb.append(" %.2fx%.2f".format((b.r - b.l).toFloat() / w, (b.b - b.t).toFloat() / h))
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
                        print = if (withFingerprints) Fingerprint.of(n, flat, h) else null,
                        aliases = if (n.password) emptyList() else ElementNames.of(n.viewId, n.hint, n.editable, shown),
                        handle = n,
                    )
                }
            }
            if (!mergedKids) for (c in n.children) visit(c)
        }

        visit(root)
        val foot = buildString {
            if (omitted > 0) append("(+$omitted more elements not listed; scroll or ask for a narrower look)\n")
            if (out.size < 5) append("(few elements readable: this screen may be a canvas, video, game or image. Call look_screen.)\n")
        }
        val extraHead = buildString {
            if (focusLabel.isNotEmpty()) append(" focus=\"$focusLabel\"")
            if (webFound) append(" webview=true")
            if (loaderFound) append(" loading=true")
        }
        val rawText = head + extraHead + "\n" + sb + foot
        val finalText = if (rawText.length <= MAX_CHARS) rawText else rawText.take(MAX_CHARS) + "\n(truncated)"

        ScreenIndex.publish(pkg, out, finalText, webFound, loaderFound, mark)
        if (learn) ScreenIndex.onRead?.let { cb -> val snap = out.toList(); runCatching { cb(pkg, snap) } }
        return finalText
    }
}
