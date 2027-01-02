package com.tarx.app.executor

import android.accessibilityservice.AccessibilityService
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.view.Display
import com.tarx.app.TarxApp
import com.tarx.app.data.Step
import com.tarx.app.data.StepType
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/**
 * Fallback helpers that make automation survive apps with poor accessibility trees.
 * Ported from the "whole fix" project into the com.tarx.app executor.
 */

/** Opens URLs and web searches straight through Intents, skipping the browser's address bar entirely. */
object IntentBypass {
    private val DIRECT = Regex("(?i)^(https?|mailto|tel|sms|smsto|geo):.*", RegexOption.DOT_MATCHES_ALL)
    private fun normalize(url: String) = url.trim().let { if (DIRECT.matches(it)) it else "https://$it" }

    /** YouTube links go to the Morphe build when installed, unless another app was asked for. */
    fun youtubePkg(ctx: Context, url: String, pkg: String?): String? {
        val host = Uri.parse(url).host?.lowercase() ?: return pkg
        val isYoutube = host == "youtu.be" || host == "youtube.com" || host == "www.youtube.com" || host == "m.youtube.com"
        if (!isYoutube || (pkg != null && pkg != "com.google.android.youtube")) return pkg
        val morphe = "app.morphe.android.youtube"
        return if (ctx.packageManager.getLaunchIntentForPackage(morphe) != null) morphe else pkg
    }

    fun openUrl(ctx: Context, url: String, preferredPackage: String? = null): Boolean {
        val target = normalize(url)
        val ruled = ruledApp(ctx, target)
        val asked = ruled ?: preferredPackage?.takeIf { it.isNotBlank() }
        var pkg = youtubePkg(ctx, target, asked ?: taughtAppFor(ctx, target))
        // YouTube and Spotify links always go to their app, never to a browser.
        val host = Uri.parse(target).host?.lowercase().orEmpty()
        val media = when {
            host == "music.youtube.com" -> "ytmusic"
            host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com") -> "youtube"
            host == "open.spotify.com" -> "spotify"
            else -> null
        }
        if (media == "spotify" || media == "ytmusic") {
            val u = Uri.parse(target)
            val q = u.getQueryParameter("q") ?: if (u.pathSegments.firstOrNull() == "search") u.lastPathSegment else null
            val id = if (media == "ytmusic") u.getQueryParameter("v") else null
            // A song link plays in Tarx's player; one that names no song is refused, never handed to another app.
            if (q == null && id == null) return false
            com.tarx.app.browser.TarxPlayer.playAsync(ctx, id, q ?: "Music")
            return true
        }
        if (media == "youtube" && com.tarx.app.assistant.SongPlay.direct(ctx)) {
            val u = Uri.parse(target)
            val id = if (host == "youtu.be") u.lastPathSegment else u.getQueryParameter("v")
            val q = u.getQueryParameter("search_query")
            if (id != null || q != null) {
                com.tarx.app.browser.TarxPlayer.playAsync(ctx, id, q ?: "YouTube")
                return true
            }
        }
        // YouTube plays inside Tarx unless an app or browser was asked for.
        if (media == "youtube" && (asked == null || asked == ctx.packageName)) pkg = null
        else if (media != null && (pkg == null || pkg == CHROME)) {
            pkg = com.tarx.app.assistant.SongPlay.packages(media).firstOrNull { ctx.packageManager.getLaunchIntentForPackage(it) != null } ?: pkg
        }
        // A web link goes to the browser the user named, else the one in front, else the system default.
        if (target.startsWith("http", true) && pkg == null)
            pkg = com.tarx.app.assistant.OwnApps.named(ctx)?.takeIf { it.isNotEmpty() && ctx.packageManager.getLaunchIntentForPackage(it) != null } ?: AppActions.frontBrowser()
        return try {
            val compose = target.startsWith("mailto:", true) || target.startsWith("smsto:", true) || target.startsWith("sms:", true)
            val i = Intent(if (compose) Intent.ACTION_SENDTO else Intent.ACTION_VIEW, Uri.parse(target)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (pkg != null) i.setPackage(pkg)
            ctx.startActivity(i)
            true
        } catch (e: ActivityNotFoundException) {
            // Retry with the system default only when the wanted app is not installed. An installed app that cannot open
            // the link must not be silently replaced by another one.
            if (asked != null && ctx.packageManager.getLaunchIntentForPackage(asked) == null) openUrl(ctx, target, null) else false
        } catch (e: Exception) { false }
    }

    private fun ruledApp(ctx: Context, url: String): String? {
        val host = Uri.parse(url).host?.lowercase() ?: return null
        if (host != "youtu.be" && host != "youtube.com" && host != "www.youtube.com" && host != "m.youtube.com") return null
        val rules = runCatching { TarxApp.get(ctx).settings.userRulesCache }.getOrDefault(emptyList())
        val want = com.tarx.app.assistant.RuleGuard.youtubeTarget(rules) ?: return null
        val tries = if (want == com.tarx.app.assistant.RuleGuard.NOT_CHROME) listOf("app.morphe.android.youtube", "com.google.android.youtube") else listOf(want)
        return tries.firstOrNull { ctx.packageManager.getLaunchIntentForPackage(it) != null }
    }

    /** The app the user taught for this site: "youtube" for YouTube links, "spotify" for Spotify links, and so on. */
    private fun taughtAppFor(ctx: Context, url: String): String? {
        val host = Uri.parse(url).host?.lowercase() ?: return null
        val names = when {
            host == "music.youtube.com" -> listOf("youtube music", "yt music")
            host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com") -> listOf("youtube", "yt")
            else -> {
                val p = host.split('.')
                val i = if (p.size >= 3 && p[p.size - 2] in setOf("co", "com")) p.size - 3 else p.size - 2
                listOfNotNull(p.getOrNull(i)?.takeIf { it != "google" })
            }
        }
        return names.firstNotNullOfOrNull { com.tarx.app.assistant.ContactBook.findApp(ctx, it) }
            ?.takeIf { ctx.packageManager.getLaunchIntentForPackage(it) != null }
    }

    /** A link that follows "open app X" (or belongs to an action of app X) is opened in X when X can handle it. */
    fun bind(ctx: Context, steps: List<Step>, owner: String?): List<Step> {
        var cur = owner
        return steps.map { s ->
            if (s.type == StepType.LAUNCH) {
                cur = s.value
                s
            } else if (s.type == StepType.OPEN_URL && s.appPkg.isNullOrBlank()) {
                val p = cur
                val u = s.value
                if (p != null && u != null && !isBrowser(p) && canOpen(ctx, u, p)) s.copy(appPkg = p) else s
            } else s
        }
    }

    private fun isBrowser(p: String) = listOf("chrome", "browser", "firefox", "brave", "emmx", "opera").any { p.contains(it, true) }

    private fun canOpen(ctx: Context, url: String, pkg: String): Boolean = runCatching {
        ctx.packageManager.resolveActivity(Intent(Intent.ACTION_VIEW, Uri.parse(normalize(url))).setPackage(pkg), 0) != null
    }.getOrDefault(false)

    /** Web search in the user's default browser (plain https URL, no Google app or Google API). */
    fun searchWeb(ctx: Context, query: String, preferredPackage: String? = null): Boolean {
        val wantChrome = runCatching { TarxApp.get(ctx).latestPrefs.searchBrowser }.getOrDefault("default") != "default"
        val pkg = preferredPackage ?: if (wantChrome) CHROME else null
        return openUrl(ctx, "https://www.google.com/search?q=" + Uri.encode(com.tarx.app.assistant.CommonSense.searchQuery(query)), pkg)
    }

    /** Chrome. When it is missing, openUrl retries with the default browser. */
    const val CHROME = "com.android.chrome"
}

/** Clipboard helper used when ACTION_SET_TEXT is refused by a field. The text is never logged. */
object ClipboardPaste {
    fun copy(ctx: Context, text: String): Boolean = try {
        (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("tarx_input", text)) != null
    } catch (e: Exception) { false }
}

/** Screenshot + on-device OCR so a tap can still find text that has no accessibility node. Needs Android 11+. */
object ScreenOcr {
    private val executor = Executors.newSingleThreadExecutor()
    /** One warm recogniser for the whole process: creating and closing one per call reloads the model every time. */
    private val sharedRecognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val hindiRecognizer by lazy {
        TextRecognition.getClient(com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions.Builder().build())
    }

    /** Only the items written in Devanagari; English stays with the faster Latin reader. */
    suspend fun hindiItems(bmp: Bitmap): List<OcrLine> = suspendCancellableCoroutine { c ->
        hindiRecognizer.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { text ->
                val out = text.textBlocks.flatMap { it.lines }.flatMap { l ->
                    OcrSplit.items(l.elements.mapNotNull { e -> e.boundingBox?.let { OcrSplit.Word(e.text, it.left, it.top, it.right, it.bottom) } })
                }.filter { line -> line.text.any { it in '\u0900'..'\u097F' } }
                if (c.isActive) c.resume(out)
            }
            .addOnFailureListener { if (c.isActive) c.resume(emptyList()) }
    }
    /** Runs one tiny recognition in the background at start, so the first real OCR (first sparse / web screen) does not load the model. */
    suspend fun warm() { runCatching { lines(Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)) } }

    /**
     * The app's own window, without Tarx's card (or anything else) drawn over it, placed where it sits on the screen.
     * Only when one app window fills most of the screen and no keyboard is up; [windowShotId] is null otherwise.
     */
    fun windowShotId(service: AccessibilityService): Int? = runCatching {
        if (Build.VERSION.SDK_INT < 34) return@runCatching null
        val all = service.windows
        if (all.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }) return@runCatching null
        val w = all.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }.singleOrNull() ?: return@runCatching null
        val r = Rect().also { w.getBoundsInScreen(it) }
        val m = service.resources.displayMetrics
        w.id.takeIf { r.width() >= m.widthPixels * 0.95f && r.height() >= m.heightPixels * 0.8f }
    }.getOrNull()

    @androidx.annotation.RequiresApi(34)
    suspend fun windowShot(service: AccessibilityService, id: Int): Bitmap? {
        val r = Rect().also { rect -> service.windows.firstOrNull { it.id == id }?.getBoundsInScreen(rect) ?: return null }
        ShotGate.claim()
        val shot: Bitmap = suspendCancellableCoroutine<Bitmap?> { c ->
            try {
                service.takeScreenshotOfWindow(id, executor, object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        val bmp = try {
                            Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                        } catch (e: Exception) { null } finally { runCatching { result.hardwareBuffer.close() } }
                        if (c.isActive) c.resume(bmp)
                    }
                    override fun onFailure(errorCode: Int) { if (c.isActive) c.resume(null) }
                })
            } catch (e: Exception) { if (c.isActive) c.resume(null) }
        } ?: return null
        if (SecureScreen.blocked(blank(service, shot), shot.getPixel(shot.width / 2, shot.height / 2))) return null
        if (r.left == 0 && r.top == 0) return shot
        // keep screen coordinates: everything read from the picture is tapped on the screen
        val full = Bitmap.createBitmap(r.left + shot.width, r.top + shot.height, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(full).drawBitmap(shot, r.left.toFloat(), r.top.toFloat(), null)
        return full
    }

    private suspend fun takeRaw(service: AccessibilityService): Pair<Bitmap?, Int> = com.tarx.app.assistant.Perf.span("shot.api", "takeScreenshot") { takeRawX(service) }

    private suspend fun takeRawX(service: AccessibilityService): Pair<Bitmap?, Int> {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null to -1
            ShotGate.claim()
            return suspendCancellableCoroutine { c ->
                try {
                    service.takeScreenshot(Display.DEFAULT_DISPLAY, executor, object : AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                            val bmp = try {
                                Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                            } catch (e: Exception) { null } finally { runCatching { result.hardwareBuffer.close() } }
                            if (c.isActive) c.resume(bmp to 0)
                        }
                        override fun onFailure(errorCode: Int) { if (c.isActive) c.resume(null to errorCode) }
                    })
                } catch (e: Exception) { if (c.isActive) c.resume(null to -1) }
            }
        }

        /** F24: true when the app area (no status / navigation bar, no keyboard) is black or one flat colour. */
        private fun blank(service: AccessibilityService, bmp: Bitmap): Boolean = runCatching {
            val kbTop = service.windows.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                ?.let { w -> Rect().also { w.getBoundsInScreen(it) }.top } ?: bmp.height
            val top = bmp.height / 10
            val bottom = minOf(bmp.height * 9 / 10, kbTop).coerceAtLeast(top + 1)
            val cols = 48; val rows = 96
            SecureScreen.uniform(IntArray(cols * rows) { i ->
                bmp.getPixel((i % cols) * (bmp.width - 1) / (cols - 1), top + (i / cols) * (bottom - top - 1) / (rows - 1))
            })
        }.getOrDefault(false)

        /**
         * F23: a screenshot for drawing checks, plus whether the app blocks it. Unlike [screenshot], a flat white picture is kept,
         * because that is what an empty canvas looks like. A black or refused picture still counts as blocked.
         */
        suspend fun canvasShot(service: AccessibilityService): Pair<Bitmap?, Boolean> {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null to false
            val ov = runCatching { TarxApp.get(service).overlay }.getOrNull()
            delay(ShotGate.waitMs())
            ov?.setHiddenForCapture(true)
            return try {
                delay(45)
                var (shot, code) = takeRaw(service)
                var tries = 0
                while (shot == null && code == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT && tries++ < 3) {
                    delay(400)
                    val again = takeRaw(service); shot = again.first; code = again.second
                }
                val secure = shot?.let { blank(service, it) && it.getPixel(it.width / 2, it.height / 2) and 0x00F0F0F0 == 0 } ?: (code == 6)
                (shot.takeUnless { secure }) to secure
            } finally {
                ov?.setHiddenForCapture(false)
            }
        }

        /** For the hot cache: no overlay hiding and no retry. Null for a secure or blank screen. */
        suspend fun quietShot(service: AccessibilityService): Bitmap? {
            val shot = takeRaw(service).first ?: return null
            return shot.takeUnless { SecureScreen.blocked(blank(service, it), it.getPixel(it.width / 2, it.height / 2)) }
        }

        /** Null when no picture can be had, including a secure screen (F24), which is also noted in [VisionState]. */
        suspend fun screenshot(service: AccessibilityService): Bitmap? = com.tarx.app.assistant.Perf.span("shot.capture", "incl. overlay hide + settle") { screenshotRaw(service) }

        suspend fun screenshotRaw(service: AccessibilityService): Bitmap? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
            val ov = runCatching { TarxApp.get(service).overlay }.getOrNull()
            delay(ShotGate.waitMs())
            ov?.setHiddenForCapture(true)
            return try {
                delay(45)
                var (shot, code) = takeRaw(service)
                var tries = 0   // the hot cache may have just taken one: wait out the system's minimum gap
                while (shot == null && code == AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT && tries++ < 3) {
                    delay(400)
                    val again = takeRaw(service); shot = again.first; code = again.second
                }
                val pkg = service.rootInActiveWindow?.packageName?.toString().orEmpty()
                val secure = shot?.let { SecureScreen.blocked(blank(service, it), it.getPixel(it.width / 2, it.height / 2)) } ?: (code == 6)   // 6 = ERROR_TAKE_SCREENSHOT_SECURE_WINDOW (API 34)
                if (shot != null || secure) VisionState.mark(pkg, secure)
                shot.takeUnless { secure }
            } finally {
                ov?.setHiddenForCapture(false)
            }
        }

        /**
         * Draws Set-of-Mark numbered bounding boxes (#1, #2...) and subtle 0.0..1.0 edge coordinate rulers on a scaled copy
         * so multimodal Gemini models can tap numbered nodes OR pinpoint exact coordinates on canvas/WebView/game UIs.
         */
        fun annotate(bmp: Bitmap, nodes: List<IndexedNode>, screenW: Int, screenH: Int, maxSide: Int = 960): Bitmap = com.tarx.app.assistant.Perf.span("shot.annotate", "boxes+rulers") { annotateRaw(bmp, nodes, screenW, screenH, maxSide) }

        fun annotateRaw(bmp: Bitmap, nodes: List<IndexedNode>, screenW: Int, screenH: Int, maxSide: Int = 960): Bitmap {
            val k = minOf(1f, maxSide.toFloat() / maxOf(bmp.width, bmp.height))
            val out = (if (k < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt().coerceAtLeast(1), (bmp.height * k).toInt().coerceAtLeast(1), true) else bmp)
                .copy(Bitmap.Config.ARGB_8888, true)
            val canvas = Canvas(out)
            val sx = out.width.toFloat() / screenW.coerceAtLeast(1)
            val sy = out.height.toFloat() / screenH.coerceAtLeast(1)

            // Subtle 0.2..0.8 coordinate ticks along top and left edges for raw coordinate grounding.
            val rulerBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xAA000000.toInt(); style = Paint.Style.FILL }
            val rulerTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = (out.width * 0.022f).coerceIn(14f, 22f); typeface = Typeface.DEFAULT_BOLD }
            val gridLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x26FFFFFF; strokeWidth = 1f }
            val fine = maxSide > 960   // accuracy mode
            for (step in if (fine) (1..9).toList() else listOf(2, 4, 6, 8)) {
                val f = step / 10f
                val tx = out.width * f; val ty = out.height * f
                canvas.drawLine(tx, 0f, tx, if (fine) out.height.toFloat() else 14f, gridLine)
                canvas.drawLine(0f, ty, if (fine) out.width.toFloat() else 14f, ty, gridLine)
                val lbl = "0.$step"
                val tw = rulerTxt.measureText(lbl)
                canvas.drawRoundRect(RectF(tx - tw / 2f - 4f, 2f, tx + tw / 2f + 4f, rulerTxt.textSize + 6f), 4f, 4f, rulerBg)
                canvas.drawText(lbl, tx - tw / 2f, rulerTxt.textSize + 2f, rulerTxt)
                canvas.drawRoundRect(RectF(2f, ty - rulerTxt.textSize / 2f - 3f, tw + 10f, ty + rulerTxt.textSize / 2f + 3f), 4f, 4f, rulerBg)
                canvas.drawText(lbl, 6f, ty + rulerTxt.textSize / 2f - 2f, rulerTxt)
            }

            // Skip full-screen background wrappers and prioritize inputs, large image/card targets, and interactive controls.
            val fullArea = screenW.toLong() * screenH.toLong()
            val usable = nodes.filter { it.bounds.area > 0 && it.bounds.area < (fullArea * 0.82).toLong() }
            fun icon(n: IndexedNode) = n.clickable && !n.editable && n.label.isBlank() && n.bounds.r - n.bounds.l < screenW / 5 && n.bounds.b - n.bounds.t < screenW / 5
            val picked = (
                usable.filter { it.editable } +
                usable.filter { icon(it) } +
                usable.filter { !it.editable && it.clickable && it.bounds.area >= 12000 } +
                usable.filter { !it.editable && it.clickable && it.bounds.area < 12000 } +
                usable.filter { n -> !n.editable && !n.clickable && !(fine && usable.any { c -> c.clickable &&
                    n.bounds.l >= c.bounds.l && n.bounds.t >= c.bounds.t && n.bounds.r <= c.bounds.r && n.bounds.b <= c.bounds.b }) }
            ).distinct().take(if (fine) 220 else 100)
            val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.5f }
            val tagBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            val tagTxt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = (out.width * 0.026f).coerceIn(16f, 26f); typeface = Typeface.DEFAULT_BOLD }
            val usedBadges = ArrayList<RectF>()

            for (n in picked) {
                val l = (n.bounds.l * sx).coerceIn(0f, out.width - 2f)
                val t = (n.bounds.t * sy).coerceIn(0f, out.height - 2f)
                val r = (n.bounds.r * sx).coerceIn(l + 2f, out.width.toFloat())
                val b = (n.bounds.b * sy).coerceIn(t + 2f, out.height.toFloat())
                val accent = when {
                    n.editable -> Color.parseColor("#F59E0B")
                    n.clickable -> Color.parseColor("#22D3EE")
                    else -> Color.parseColor("#E879F9")
                }
                boxPaint.color = (accent and 0x00FFFFFF) or 0xAA000000.toInt()
                canvas.drawRect(l, t, r, b, boxPaint)

                val label = n.idx.toString()
                val bw = tagTxt.measureText(label) + 10f
                val bh = tagTxt.textSize + 6f
                val maxX = (out.width - bw - 2f).coerceAtLeast(2f)
                val maxY = (out.height - bh - 2f).coerceAtLeast(2f)
                val beside = listOf(
                    l.coerceIn(2f, maxX) to (t - bh).coerceIn(2f, maxY), l.coerceIn(2f, maxX) to b.coerceIn(2f, maxY),
                    (l - bw).coerceIn(2f, maxX) to t.coerceIn(2f, maxY), r.coerceIn(2f, maxX) to t.coerceIn(2f, maxY),
                )
                val spots = (if (icon(n)) beside else emptyList()) + listOf(
                    l.coerceIn(2f, maxX) to t.coerceIn(2f, maxY),
                    (r - bw).coerceIn(2f, maxX) to t.coerceIn(2f, maxY),
                    l.coerceIn(2f, maxX) to (b - bh).coerceIn(2f, maxY),
                    (r - bw).coerceIn(2f, maxX) to (b - bh).coerceIn(2f, maxY),
                ) + if (!fine) emptyList() else listOf(
                    l.coerceIn(2f, maxX) to (t - bh).coerceIn(2f, maxY),
                    l.coerceIn(2f, maxX) to b.coerceIn(2f, maxY),
                    (l - bw).coerceIn(2f, maxX) to t.coerceIn(2f, maxY),
                    r.coerceIn(2f, maxX) to t.coerceIn(2f, maxY),
                    ((l + r - bw) / 2f).coerceIn(2f, maxX) to ((t + b - bh) / 2f).coerceIn(2f, maxY),
                )
                val badge = spots.map { (bx, by) -> RectF(bx, by, bx + bw, by + bh) }
                    .firstOrNull { cand -> usedBadges.none { RectF.intersects(it, cand) } }
                    ?: if (fine) continue   // no clear place: leave it to the text list rather than cover another number
                    else RectF(spots[0].first, spots[0].second, spots[0].first + bw, spots[0].second + bh)
                usedBadges += badge
                tagBg.color = 0xDD000000.toInt()
                canvas.drawRoundRect(badge, 5f, 5f, tagBg)
                boxPaint.color = accent
                canvas.drawRoundRect(badge, 5f, 5f, boxPaint)
                canvas.drawText(label, badge.left + 5f, badge.bottom - 5f, tagTxt)
            }
            return out
        }

    /** Every recognised text line with its centre in screen pixels (reading order). */
    /** For the hot cache: one entry per separate item on screen, not per printed row. */
    suspend fun items(bmp: Bitmap, max: Int = 250): List<OcrLine> = suspendCancellableCoroutine { c ->
        sharedRecognizer.process(InputImage.fromBitmap(bmp, 0))
            .addOnSuccessListener { text ->
                val out = text.textBlocks.flatMap { it.lines }.flatMap { l ->
                    OcrSplit.items(l.elements.mapNotNull { e -> e.boundingBox?.let { OcrSplit.Word(e.text, it.left, it.top, it.right, it.bottom) } })
                }
                if (c.isActive) c.resume(out.take(max))
            }
            .addOnFailureListener { if (c.isActive) c.resume(emptyList()) }
    }

    suspend fun lines(bmp: Bitmap, max: Int = 80): List<OcrLine> {
        val recognizer = sharedRecognizer
        return suspendCancellableCoroutine { c ->
            recognizer.process(InputImage.fromBitmap(bmp, 0))
                .addOnSuccessListener { text ->
                    val out = text.textBlocks.flatMap { it.lines }.mapNotNull { l -> l.boundingBox?.let { OcrLine(l.text, it.centerX(), it.centerY()) } }
                    if (c.isActive) c.resume(out.take(max))
                }
                .addOnFailureListener { if (c.isActive) c.resume(emptyList()) }
        }
    }

    /** Downscaled JPEG (base64) for sending the screen to a vision model. */
        fun jpegBase64(bmp: Bitmap, maxSide: Int = 960, quality: Int = 72): String {
            val tJ = System.nanoTime()
            val out = jpegBase64Raw(bmp, maxSide, quality)
            com.tarx.app.assistant.Perf.logUs("shot.jpeg", (System.nanoTime() - tJ) / 1000, "${out.length * 3 / 4 / 1024}KB max${maxSide}px q$quality")
            return out
        }

        fun jpegBase64Raw(bmp: Bitmap, maxSide: Int = 960, quality: Int = 72): String {
            val k = maxSide.toFloat() / maxOf(bmp.width, bmp.height)
            val small = if (k < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt(), (bmp.height * k).toInt(), true) else bmp
            val bo = java.io.ByteArrayOutputStream()
            small.compress(Bitmap.CompressFormat.JPEG, quality, bo)
            return android.util.Base64.encodeToString(bo.toByteArray(), android.util.Base64.NO_WRAP)
        }

        /** Centre of the best matching on-screen text line or word for [label], in screen pixels (exact > whole-word > substring). */
        suspend fun find(service: AccessibilityService, label: String): Pair<Int, Int>? {
            val bmp = screenshot(service) ?: return null
            val q = label.trim()
            if (q.isEmpty()) return null
            val wordRx = Regex("(?i)(?<![\\p{L}\\p{N}])" + Regex.escape(q) + "(?![\\p{L}\\p{N}])")
            val recognizer = sharedRecognizer
            return try {
                suspendCancellableCoroutine { c ->
                    recognizer.process(InputImage.fromBitmap(bmp, 0))
                        .addOnSuccessListener { text ->
                            var best: Rect? = null; var bestScore = Int.MAX_VALUE
                            var twins = false   // another place matches just as well
                            fun offer(r: Rect?, score: Int) {
                                if (r == null) return
                                val b0 = best
                                if (score < bestScore) { bestScore = score; best = r; twins = false }
                                else if (score == bestScore && b0 != null && !Rect.intersects(b0, r)) twins = true
                            }
                            for (b in text.textBlocks) for (l in b.lines) {
                                val lt = l.text.trim()
                                when {
                                    lt.equals(q, true) -> offer(l.boundingBox, 0)
                                    wordRx.containsMatchIn(lt) -> offer(l.boundingBox, 2)
                                    q.length >= 3 && lt.contains(q, true) -> offer(l.boundingBox, 4)
                                }
                                for (el in l.elements) {
                                    val et = el.text.trim()
                                    when {
                                        et.equals(q, true) -> offer(el.boundingBox, 1)
                                        q.length >= 3 && et.startsWith(q, true) -> offer(el.boundingBox, 3)
                                        q.length >= 4 && et.contains(q, true) -> offer(el.boundingBox, 5)
                                    }
                                }
                            }
                            if (c.isActive) c.resume(best?.takeUnless { twins && com.tarx.app.data.SpeedMode.accurate(service) }?.let { it.centerX() to it.centerY() })
                        }
                        .addOnFailureListener { if (c.isActive) c.resume(null) }
                }
            } finally { }
        }
}
