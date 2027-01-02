package com.tarx.app.executor

import com.tarx.app.data.InputTemplate
import com.tarx.app.data.SpeedLog
import com.tarx.app.data.Step
import com.tarx.app.data.StepType
import com.tarx.app.data.Target
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// Split out of StepExecutor.kt.

/** Picks the best visible scrollable container for [dir] (or containing [target] if specified). */
internal suspend fun StepExecutor.mainScrollable(root: UiNode, dir: String = "down", target: com.tarx.app.data.Target? = null): UiNode? {
    val (w, h) = driver.screenSize()
    val scrollables = root.walk().filter { it.scrollable && it.visible && it.bounds.clip(w, h).area > 0 }.toList()
    if (target.isSet()) {
        val m = NodeFinder.find(root, target!!, w to h)
        if (m != null) {
            val containing = scrollables.filter { it.bounds.l <= m.x && m.x <= it.bounds.r && it.bounds.t <= m.y && m.y <= it.bounds.b }
                .minByOrNull { it.bounds.area }
            if (containing != null) return containing
        }
    }
    val canDir = scrollables.filter {
        when (dir) {
            "down" -> it.canScrollDown; "up" -> it.canScrollUp
            "right" -> it.canScrollRight; "left" -> it.canScrollLeft
            else -> true
        }
    }
    val pool = canDir.ifEmpty {
        if (dir == "left" || dir == "right") {
            scrollables.filter { (it.bounds.r - it.bounds.l) >= (it.bounds.b - it.bounds.t) }.ifEmpty { scrollables }
        } else scrollables
    }
    return pool.maxByOrNull { it.bounds.clip(w, h).area }
}

/** A full-screen short-video pager is open: Instagram Reels, YouTube Shorts (also patched YouTube apps), TikTok, Facebook Reels, Snapchat Spotlight. */
internal fun StepExecutor.reelFeed(root: UiNode?, pkg: String, w: Int, h: Int): Boolean {
    if (root == null) return false
    val shortApp = pkg.contains("instagram") || pkg.contains("youtube") || pkg.contains("musically") || pkg.contains("trill") || pkg.contains("tiktok") || pkg.contains("facebook") || pkg.contains("snapchat")
    if (!shortApp) return false
    return root.walk().any { n ->
        val id = n.viewId?.substringAfter(":id/")?.lowercase().orEmpty()
        val d = (n.contentDesc ?: "").trim().lowercase()
        val big = (n.bounds.r - n.bounds.l) >= w * 0.8f && (n.bounds.b - n.bounds.t) >= h * 0.6f
        id.startsWith("clips_viewer") || id.startsWith("reel_recycler") || id.startsWith("reel_player") || id.startsWith("shorts_player") || id.startsWith("shorts_pager") ||
            (big && (d.startsWith("reel by") || d.startsWith("reel ") || d.startsWith("short ")))
    }
}

internal suspend fun StepExecutor.scrollOnce(dir: String, amount: Float?, fast: Boolean, container: com.tarx.app.data.Target? = null, slow: Boolean = false): Boolean {
    lastScrollPct = -1
    lastPager = false
    val root0 = driver.root(); val t0 = textSet(root0)
    val vertical = dir == "up" || dir == "down"
    val (sw, sh) = driver.screenSize()
    val pos0 = textPos(root0, vertical)
    val pkg0 = (driver.currentPackage() ?: "").lowercase()
    val web = ScreenIndex.hasWebView || pkg0.contains("chrome") || pkg0.contains("browser") || pkg0.contains("firefox") || pkg0.contains("brave") || pkg0.contains("edge") || pkg0.contains("opera") || pkg0.contains("webview")
    val thumb0 = if (web && !runCatching { driver.visionBlocked() }.getOrDefault(true)) runCatching { driver.regionThumb(sw / 2, sh / 2) }.getOrNull() else null
    val moved = scrollOnceRaw(dir, amount, fast, container, slow)
    if (lastPager) { if (moved) scrollSettle(400); return moved }   // short-video feed: the page swipe already checked that the reel changed
    if (!moved) {
        // A web page often scrolls without its tree changing: the picture decides.
        if (thumb0 != null) {
            driver.pause(150)
            val now = runCatching { driver.regionThumb(sw / 2, sh / 2) }.getOrNull()
            if (now != null && !RegionThumb.same(thumb0, now)) return true
        }
        return false
    }
    if (root0 == null) return true
    if (!fast) scrollSettle()   // the list is still gliding when the first change shows: taps and reads must wait until it has stopped
    val root1 = driver.root()
    val dim = if (vertical) sh else sw
    val pos1 = textPos(root1, vertical)
    val shifts = pos0.keys.filter { it in pos1 }.map { kotlin.math.abs(pos1.getValue(it) - pos0.getValue(it)) }.filter { it >= 4 }.sorted()
    val sameText = sameContent(t0, textSet(root1))
    if (shifts.size >= 2) lastScrollPct = (shifts[shifts.size / 2] * 100 / dim.coerceAtLeast(1)).coerceIn(0, 100)
    else if (pos0.size >= 3 && !sameText && pos0.keys.none { it in pos1 }) lastScrollPct = 100
    // A clock, an ad rotator or a loader changes the tree without scrolling anything: nearly the same visible texts and nothing shifted = the end of the list.
    return amount != null || shifts.any { it >= dim * 0.04 } || !sameText
}

internal suspend fun StepExecutor.scrollOnceRaw(dir: String, amount: Float?, fast: Boolean, container: com.tarx.app.data.Target? = null, slow: Boolean = false): Boolean {
    // Scrolling up is a downward finger drag: at the top of a browser page that reloads it.
    if (dir == "up" && BrowserGuard.isBrowser(driver.currentPackage())) {
        val page = driver.root()
        if (BrowserGuard.atTop(page)) return page?.let { mainScrollable(it, dir, container) }?.scrollDir(dir) == true
    }
    if (container == null) GestureTeach.find("scroll ${dir.lowercase()}")?.let { return GestureTeach.play(it) }
    val root = driver.root()
    val (w, h) = driver.screenSize()
    val pkg = (driver.currentPackage() ?: "").lowercase()
    val isWebUi = ScreenIndex.hasWebView || pkg.contains("chrome") || pkg.contains("browser") || pkg.contains("firefox") || pkg.contains("brave") || pkg.contains("edge") || pkg.contains("opera") || pkg.contains("webview")
    val sc = root?.let { mainScrollable(it, dir, container) }
    val before = root?.signature()
    val fwd = dir == "down" || dir == "right"
    if (!slow && container == null && (dir == "up" || dir == "down") && reelFeed(root, pkg, w, h)) {
        // Reels / Shorts: one quick full-page flick = one video. Judge by the reel's own texts changing, not by how far a list "moved".
        lastPager = true
        val t0r = textSet(root)
        var ok = reelPage(dir, w, h, strong = amount != null)
        driver.pause(420)
        var r1 = driver.root()
        var changed = ok && r1?.signature() != before && !sameContent(t0r, textSet(r1))
        if (!changed) {
            ok = reelPage(dir, w, h, strong = true)
            driver.pause(420)
            r1 = driver.root()
            changed = ok && r1?.signature() != before && !sameContent(t0r, textSet(r1))
        }
        return changed
    }
    if (sc != null && amount == null && !fast && !slow && !isWebUi) {
        val evScroll = driver.lastUiEventMs()
        if (sc.scrollDir(dir)) {
            if (waitFor(600) { driver.root()?.signature() != before } != null) return true
            if (driver.lastUiEventMs() != evScroll) return true   // the app reacted: a swipe now would scroll twice
        }
    }
    val ignoreThinWebStrip = isWebUi && container == null && (dir == "up" || dir == "down") && sc != null && (sc.bounds.b - sc.bounds.t) < h * 0.35f
    val targetBounds = if (sc != null && !ignoreThinWebStrip) sc.bounds.clip(w, h)
    else if (container.isSet() && root != null) NodeFinder.find(root, container!!, w to h)?.node?.bounds?.clip(w, h)
    else null
    val b = targetBounds?.takeIf { (it.r - it.l) > w * 0.15f && (it.b - it.t) > h * 0.12f }
        ?: Bounds((w * 0.10).toInt(), (h * 0.18).toInt(), (w * 0.90).toInt(), (h * 0.84).toInt())
    // Intensity: slow = a long controlled drag that stops where the finger stops; normal = a flick; fast = two chained hard flings.
    val power = ScrollPower.of(if (fast) "fast" else if (slow) "slow" else null, amount)
    val frac = power.frac
    val dur = power.ms
    val kbTop = driver.keyboardTop()
    fun cl(v: Int, lo: Int, hi: Int) = v.coerceIn(lo, hi.coerceAtLeast(lo))
    suspend fun swipeOnce(): Boolean = if (dir == "up" || dir == "down") {
        // Wider safe area than before (about 8% from the top, 6% from the bottom of the list) so one scroll travels further.
        val topSafe = maxOf(b.t + ((b.b - b.t) * 0.08).toInt(), (h * 0.12).toInt())
        val rawBot = minOf(b.b - ((b.b - b.t) * 0.06).toInt(), (h * 0.90).toInt())
        val botSafe = if (kbTop < h) minOf(rawBot, (kbTop - (h * 0.04).toInt()).coerceAtLeast(topSafe + 40)) else rawBot
        val span = ((botSafe - topSafe) * frac).toInt().coerceAtLeast((h * 0.12).toInt())
        val cy = (topSafe + botSafe) / 2
        val yLo = cl(cy - span / 2, topSafe, botSafe)
        val yHi = cl(cy + span / 2, topSafe, botSafe)
        // Keep downward finger drag (scroll up) below the top 28% of screen so pull-to-refresh isn't triggered accidentally.
        val y1 = if (fwd) yHi else maxOf(yLo, (h * 0.28).toInt().coerceAtMost(botSafe))
        val y2 = if (fwd) yLo else yHi
        driver.swipeBy(b.cx, y1, b.cx, y2, dur) || driver.swipe(if (fwd) "up" else "down", gentle = true)
    } else {
        // Stay away from Android's left/right system edge-back gesture zones (14%..86%) and above any open keyboard.
        val leftSafe = maxOf(b.l + ((b.r - b.l) * 0.08).toInt(), (w * 0.14).toInt())
        val rightSafe = minOf(b.r - ((b.r - b.l) * 0.08).toInt(), (w * 0.86).toInt())
        val span = ((rightSafe - leftSafe) * frac).toInt().coerceAtLeast((w * 0.20).toInt())
        val cx = (leftSafe + rightSafe) / 2
        val xLo = cl(cx - span / 2, leftSafe, rightSafe)
        val xHi = cl(cx + span / 2, leftSafe, rightSafe)
        val x1 = if (fwd) xHi else xLo; val x2 = if (fwd) xLo else xHi
        val safeY = if (kbTop < h) b.cy.coerceAtMost((kbTop - (h * 0.06).toInt()).coerceAtLeast((h * 0.15).toInt())) else b.cy
        driver.swipeBy(x1, safeY, x2, safeY, dur) || driver.swipe(if (fwd) "left" else "right", gentle = true)
    }
    var ok = false
    for (i in 0 until power.flings) {
        val r = swipeOnce()
        if (i == 0) ok = r else if (!r) break
        if (i < power.flings - 1) driver.pause(35)   // the second fling lands while the list is still moving, which stacks the speed
    }
    if (!ok && sc != null && sc.scrollDir(dir)) {
        // The swipe was refused by the system: the app's own scroll action still moves the list.
        ok = true
    }
    if (!ok) throw StepFailure("Nothing could be scrolled $dir")
    if (root == null) { react(350); return true }
    return waitFor(if (fast) 900 else if (slow) 1500 else 1100) { driver.root()?.signature() != before } != null
}

internal suspend fun StepExecutor.scrollStep(step: Step): String {
    val dir = (step.value ?: "down").lowercase()
    val container = if (step.mode.equals("until", true)) null else step.target
    val mode = ScrollPower.norm(step.mode)
    when (mode) {
        "top", "bottom" -> {
            val d = if (mode == "top") "up" else "down"; var stuck = 0; var n = 0
            // Each pass is two hard flings over about 94% of the list, so even a long feed gets there in a few passes.
            while (n < 40 && stuck < 2) { n++; if (scrollOnce(d, null, true, container)) stuck = 0 else stuck++ }
            return "Reached the ${if (d == "up") "top" else "bottom"} after $n scrolls"
        }
        "until" -> {
            val q = step.target?.text?.takeIf { it.isNotBlank() } ?: step.target?.contentDesc?.takeIf { it.isNotBlank() } ?: throw StepFailure("Scroll until needs the text to look for")
            suspend fun search(d: String): String? {
                var stuck = 0
                for (n in 0..25) {
                    val curRoot = driver.root()
                    val sparse = curRoot == null || ScreenIndex.last.size < 6
                    if (visibleText(curRoot, q) || (laneProfile?.allowOcr != false && sparse && driver.ocrFind(q) != null)) return "Found \"$q\"" + if (n > 0) " after $n scrolls" else ""
                    if (scrollOnce(d, step.amount, false, null)) stuck = 0 else if (++stuck >= 2) break
                }
                return null
            }
            search(dir)?.let { return it }
            // Not that way: look back the other way (the target may be behind the start point).
            search(when (dir) { "down" -> "up"; "up" -> "down"; "left" -> "right"; else -> "left" })?.let { return it }
            throw StepFailure("Did not find \"$q\" while scrolling $dir (reached the end)")
        }
        else -> {
            var moved = scrollOnce(dir, step.amount, mode == "fast", container, slow = mode == "slow")
            val pager = lastPager
            if (pager) {
                // Reels / Shorts: scrollOnce already tried a normal and a strong full-page flick. Say plainly what happened.
                val streakP = ScrollGuard.note(dir, moved, System.currentTimeMillis())
                if (!moved) throw StepFailure("The reel did not change after two full-page swipes (it may still be loading, or a comment sheet, ad or dialog is open). Do NOT say it worked: call read_screen first.")
                if (streakP >= 8) return "Moved to the next reel, but that is $streakP in a row. Stop and ask the user if they want more."
                return "Moved to the ${if (dir == "up") "previous" else "next"} reel (one full-page swipe, checked). Do not scroll again unless the user asks."
            }
            // Nothing moved on a plain scroll: one stronger try before calling it the end of the list.
            if (!moved && step.amount == null && mode == null) moved = scrollOnce(dir, 0.92f, false, container)
            val pct = lastScrollPct
            val howFar = when {
                pct < 0 -> ""
                pct >= 100 -> " That moved a full screen or more, so content may have been skipped: scroll back a little if you need it, and next time use amount=0.4 or mode=slow."
                pct in 1..15 -> " That was only a small move (about $pct% of the screen): use amount=0.9 or mode=fast for more."
                else -> " (about $pct% of the screen)"
            }
            val fwd = dir == "down" || dir == "right"
            val streak = ScrollGuard.note(dir, moved, System.currentTimeMillis())
            if (moved && streak >= 8) return "Scrolled $dir, but that is $streak scrolls in a row. If what you need is not visible yet, STOP scrolling and tell the user, or search for it instead."
            if (!moved && streak >= 2) return "End of the list: nothing new appeared after $streak scroll attempts $dir. Do NOT call scroll $dir again; tell the user it is the end, or scroll the other way."
            return if (moved) "Scrolled $dir$howFar" else "Already at the ${if (fwd) "end" else "start"}; nothing more to scroll $dir"
        }
    }
}

/**
 * F21: measured pinch. Centre on the target, fingers exactly opposite and equally far from the centre ([PinchMeasure.fit]),
 * read the scale back from known elements ([PinchMeasure.measure]; OCR text where the tree has none), judge it, and when it is off
 * send ONE corrected gesture sized from what the first really did. Never more than two gestures. Reports only what was measured.
 */
internal suspend fun StepExecutor.pinchStep(step: Step): String {
    val root0 = driver.root() ?: throw StepFailure("No window content available")
    val (w, h) = driver.screenSize()
    val m = step.target.takeIf { it.isSet() }?.let { NodeFinder.find(root0, it, w to h) }
    val centre = m?.let { it.x to it.y } ?: mainScrollable(root0)?.let { it.bounds.cx to it.bounds.cy } ?: (w / 2 to h / 2)
    val zoomIn = !(step.value ?: "in").trim().equals("out", true)
    val spec = PinchMeasure.Spec.of(zoomIn, step.scale, step.amount)
    var g = PinchMeasure.first(spec, w, h)
    var curRoot: UiNode = root0
    var total: Double? = 1.0; var how: PinchMeasure.Reading? = null
    var tries = 0; var shift = 0; var changed = false; var blind = false
    while (true) {
        tries++
        val f = PinchMeasure.fit(centre.first, centre.second, g.r0, g.r1, w, h)
        shift = maxOf(shift, f.shiftPx)
        val before = PinchMeasure.treeItems(curRoot, w, h, f.cx, f.cy)
        var ocrBefore: List<PinchMeasure.Item>? = null; var thumbBefore: String? = null
        if (before.size < 3 && !runCatching { driver.visionBlocked() }.getOrDefault(true)) {
            ocrBefore = runCatching { PinchMeasure.nearest(PinchMeasure.ocrItems(driver.ocrLines(), w, h, f.cx, f.cy, Int.MAX_VALUE), f.cx, f.cy) }.getOrNull()
            thumbBefore = runCatching { driver.regionThumb(f.cx, f.cy) }.getOrNull()
        }
        val sigBefore = curRoot.signature()
        if (!driver.pinchRadii(f.cx, f.cy, f.r0, f.r1, 240)) throw StepFailure("The pinch gesture was rejected (needs Android 7+ and the accessibility service)")
        waitFor(650) { driver.root()?.signature() != sigBefore }
        settleWait(450)   // let the zoom animation end before measuring
        val afterRoot = driver.root()
        var reading = afterRoot?.let { PinchMeasure.measure(before, PinchMeasure.treeItems(it, w, h, f.cx, f.cy, Int.MAX_VALUE)) }
        if (reading == null && ocrBefore != null) {
            val afterOcr = runCatching { PinchMeasure.ocrItems(driver.ocrLines(), w, h, f.cx, f.cy, Int.MAX_VALUE) }.getOrNull()
            if (afterOcr != null) reading = PinchMeasure.measure(ocrBefore, afterOcr)
        }
        changed = afterRoot?.signature() != sigBefore
        if (!changed && thumbBefore != null) { val now = runCatching { driver.regionThumb(f.cx, f.cy) }.getOrNull(); if (now != null && !RegionThumb.same(thumbBefore, now)) changed = true }
        blind = !changed && thumbBefore == null && before.size < 3   // nothing here could have shown a change
        if (reading == null) { total = null; break }
        total = (total ?: 1.0) * reading.scale; how = reading
        if (tries >= 2 || PinchMeasure.judge(spec, total) == PinchMeasure.Verdict.REACHED) break
        g = PinchMeasure.correction(spec, g, reading.scale, total) ?: break
        curRoot = afterRoot ?: break
    }
    run {
        val v = PinchMeasure.judge(spec, total)
        if (zoomIn && (v == PinchMeasure.Verdict.NO_EFFECT || (v == PinchMeasure.Verdict.UNMEASURED && !changed && !blind))) {
            // Maps, browsers and photo viewers zoom in on a double tap when they ignore a two-finger pinch.
            val sigB = driver.root()?.signature()
            driver.doubleTapAt(centre.first, centre.second)
            settleWait(700)
            if (driver.root()?.signature() != sigB) return "Zoomed in with a double tap because the pinch did not register; the screen changed but the zoom amount was not measured - NOT confirmed: read_screen before telling the user."
        }
    }
    val dir = if (zoomIn) "in" else "out"
    val asked = spec.target?.let { " (asked ${PinchMeasure.fmt(it)})" } ?: ""
    val note = (if (tries > 1) ", corrected once" else "") + (if (shift > 0) ", centre moved $shift px to keep both fingers on screen" else "")
    val unsure = " - NOT confirmed: do not tell the user it worked"
    fun bad(msg: String): String = if (failOnNoEffect) throw StepFailure(msg, acted = true) else msg + unsure
    return when (PinchMeasure.judge(spec, total)) {
        PinchMeasure.Verdict.REACHED -> "Zoomed $dir ${PinchMeasure.fmt(total!!)}$asked, measured on ${how!!.describe}$note"
        PinchMeasure.Verdict.SHORT, PinchMeasure.Verdict.OVERSHOT ->
            "Zoomed $dir ${PinchMeasure.fmt(total!!)}$asked, not what was wanted$note (the app may have reached its zoom limit)$unsure"
        PinchMeasure.Verdict.NO_EFFECT -> bad("The pinch $dir had no effect: the content stayed at ${PinchMeasure.fmt(total!!)} after $tries ${if (tries == 1) "try" else "tries"} (the page is at its zoom limit: mobile pages usually cannot zoom out below 100%. Do NOT pinch again; scroll, or find the button by its text on the screen)")
        PinchMeasure.Verdict.WRONG_WAY -> bad("The pinch $dir moved the wrong way: the content changed ${PinchMeasure.fmt(total!!)}$note")
        PinchMeasure.Verdict.UNMEASURED -> when {
            changed -> "Pinched $dir; the screen changed but the zoom amount could not be measured (no steady labelled element or text)$unsure"
            blind -> "Pinched $dir; nothing on this screen can show whether it worked$unsure"
            else -> bad("The pinch $dir had no visible effect")
        }
    }
}

/**
 * Too big: double-tap on an empty spot, then measured pinches out. Too small: measured pinches in.
 * At most [PageZoom.MAX_TRIES] tries. Returns a note saying what happened, or null when the page was fine.
 */
internal suspend fun StepExecutor.fixPage(doubleTap: Boolean): String? {
    val pkg = driver.currentPackage() ?: return null
    if (StepExecutor.BROWSER_HINTS.none { pkg.lowercase().contains(it) }) return null
    val root = driver.root() ?: return null
    val (w, h) = driver.screenSize()
    var look = PageZoom.look(root, w, h)
    val site = PageZoom.siteKey(pkg, root); val normal = StepExecutor.zoomBaselines.get(site)
    val first = PageZoom.fault(look, normal, h)
    if (first == PageZoom.Fault.NONE) { StepExecutor.zoomBaselines.remember(site, look); return null }
    var fault = first
        for (n in 1..PageZoom.MAX_TRIES) {
            val cur = driver.root() ?: break
            val spot = if (doubleTap && n == 1 && fault == PageZoom.Fault.BIG) PageZoom.emptyPoint(cur, w, h) else null
            if (spot != null) { driver.doubleTapAt(spot.first, spot.second); settleWait(900) }
            else try {
                val big = fault == PageZoom.Fault.BIG
                val scale = if (big) PageZoom.scaleBack(look, normal) else PageZoom.scaleUp(look, normal, h)
                pinchStep(Step(StepType.PINCH, value = if (big) "out" else "in", scale = scale.toFloat(), timeoutMs = 3000, retries = 0))
            } catch (e: ScreenUnreadable) { throw e } catch (e: StepFailure) { /* counts as a failed try */ }
            val after = driver.root() ?: break
            look = PageZoom.look(after, w, h)
            fault = PageZoom.fault(look, normal, h)
            if (fault == PageZoom.Fault.NONE) {
                StepExecutor.zoomBaselines.remember(site, look)
                return "page zoom was reset first, $n ${if (n == 1) "try" else "tries"}"
            }
        }
    return "NOT confirmed: the page zoom is still wrong after ${PageZoom.MAX_TRIES} tries"
}

/** value: all | range:<text> | start | end | copy | cut | paste | clear. Works on inputs; on plain text it long-presses to open the selection toolbar. */
internal suspend fun StepExecutor.selectTextStep(step: Step): String {
    val op = (step.value ?: "all").trim()
    val root = driver.root() ?: throw StepFailure("No window content available")
    val size = driver.screenSize()
    val named = step.target.takeIf { it.isSet() }?.let { NodeFinder.find(root, it, size) }
    val field = named?.node?.takeIf { it.editable } ?: root.walk().firstOrNull { it.editable && it.focused } ?: root.walk().firstOrNull { it.editable && !it.password && it.visible }
    val lower = op.lowercase()
    fun len(n: UiNode) = if (n.showingHint) 0 else (n.text?.length ?: 0)
    return when {
        lower == "copy" -> if ((field?.copy() == true) || tapLabel("Copy")) "Copied" else throw StepFailure("Nothing selected to copy")
        lower == "cut" -> if ((field?.cut() == true) || tapLabel("Cut")) "Cut" else throw StepFailure("Nothing selected to cut")
        lower == "paste" -> if ((field?.paste() == true) || tapLabel("Paste")) "Pasted" else throw StepFailure("Could not paste (no focused input)")
        lower == "clear" -> { val f = field ?: throw StepFailure("No input field to clear"); if (!f.setText("")) throw StepFailure("The field refused to be cleared"); "Cleared the field" }
        lower == "start" || lower == "end" -> { val f = field ?: throw StepFailure("No input field"); val p = if (lower == "start") 0 else len(f); if (!f.selectRange(p, p)) throw StepFailure("Cursor move was refused"); "Cursor at the $lower" }
        lower == "all" -> {
            if (field != null && field.selectRange(0, len(field))) "Selected all text in the field"
            else {
                val t = named?.let { it.x to it.y } ?: field?.let { it.bounds.cx to it.bounds.cy } ?: throw StepFailure("Select all needs a target (text or field)")
                driver.longPressAt(t.first, t.second); react(400)
                if (tapLabel("Select all", "Select All")) "Selected all (via long-press toolbar)" else "Long-pressed; the selection toolbar did not offer Select all"
            }
        }
        lower.startsWith("range:") -> {
            val q = op.substring(6)
            val src = field ?: named?.node ?: throw StepFailure("Select range needs a field or a target text")
            val txt = src.text ?: ""; val at = txt.indexOf(q, ignoreCase = true)
            if (at < 0) throw StepFailure("\"$q\" is not in that text")
            if (src.editable && src.selectRange(at, at + q.length)) "Selected \"$q\""
            else {
                val b = src.bounds; val frac = (at + q.length / 2f) / txt.length.coerceAtLeast(1)
                driver.longPressAt((b.l + (b.r - b.l) * frac).toInt().coerceIn(b.l + 2, b.r - 2), b.cy)
                "Long-pressed near \"$q\" to select that word; adjust the handles if the whole phrase is needed"
            }
        }
        else -> throw StepFailure("select_text op must be all, range:<text>, start, end, copy, cut, paste or clear")
    }
}
