package com.tarx.app.assistant

import android.content.Context
import android.net.Uri
import com.tarx.app.data.ActionDef
import com.tarx.app.data.AppDef
import com.tarx.app.data.ContactAlias
import com.tarx.app.data.Step
import com.tarx.app.data.StepType
import com.tarx.app.data.Target
import java.util.concurrent.ConcurrentHashMap

/**
 * Zero-round-trip offline multistep compiler (English + Hinglish/Hindi).
 *
 * Compiles single and multistep natural-language commands directly into verified [Step] lists
 * covering top 85+ global/Indian apps, websites, in-app deep links, full screen navigation,
 * clipboard, media, timers, notifications, and Android system controls — with zero cloud latency.
 */
object OfflineBrain {

    data class CompiledPlan(
        val title: String,
        val steps: List<Step>,
        val fromCache: Boolean = false,
    )

    private val recipeCache = ConcurrentHashMap<String, CompiledPlan>()

    /** Cache a verified plan (including Hybrid-mode AI plans) for instant 0ms offline replay next time. */
    fun remember(command: String, title: String, steps: List<Step>) {
        val key = normKey(command)
        if (key.isNotBlank() && steps.isNotEmpty() && steps.none { it.type == StepType.AI_STEP }) {
            recipeCache[key] = CompiledPlan(title, steps, fromCache = true)
        }
    }

    /** Top global & Indian daily apps: canonical name/aliases -> primary Android package name. */
    private val TOP_APPS: Map<String, String> = mapOf(
        // Messaging & Social
        "whatsapp" to "com.whatsapp", "wa" to "com.whatsapp", "whats app" to "com.whatsapp",
        "whatsapp business" to "com.whatsapp.w4b",
        "instagram" to "com.instagram.android", "insta" to "com.instagram.android", "ig" to "com.instagram.android",
        "telegram" to "org.telegram.messenger", "tg" to "org.telegram.messenger",
        "facebook" to "com.facebook.katana", "fb" to "com.facebook.katana",
        "messenger" to "com.facebook.orca",
        "snapchat" to "com.snapchat.android", "snap" to "com.snapchat.android",
        "twitter" to "com.twitter.android", "x" to "com.twitter.android",
        "threads" to "com.instagram.barcelona",
        "tiktok" to "com.zhiliaoapp.musically",
        "linkedin" to "com.linkedin.android",
        "reddit" to "com.reddit.frontpage",
        "discord" to "com.discord",
        "pinterest" to "com.pinterest",
        "quora" to "com.quora.android",
        "signal" to "org.thoughtcrime.securesms",
        "truecaller" to "com.truecaller",
        // Video, Music & Entertainment
        "youtube" to "com.google.android.youtube", "yt" to "com.google.android.youtube",
        "youtube music" to "com.google.android.apps.youtube.music", "yt music" to "com.google.android.apps.youtube.music",
        "spotify" to "com.spotify.music",
        "netflix" to "com.netflix.mediaclient",
        "prime video" to "com.amazon.avod.thirdpartyclient", "amazon prime" to "com.amazon.avod.thirdpartyclient",
        "hotstar" to "in.startv.hotstar", "jiohotstar" to "in.startv.hotstar", "disney" to "in.startv.hotstar",
        "jiocinema" to "com.jio.media.ondemand",
        "sonyliv" to "com.sonyliv",
        "zee5" to "com.graymatrix.did",
        "jiosaavn" to "com.jio.media.jiobeats", "saavn" to "com.jio.media.jiobeats",
        "wynk" to "com.bsbportal.music",
        "gaana" to "com.gaana",
        "apple music" to "com.apple.android.music",
        "twitch" to "tv.twitch.android.app",
        "vlc" to "org.videolan.vlc",
        "mx player" to "com.mxtech.videoplayer.ad",
        // Shopping, Food & Travel
        "amazon" to "in.amazon.mShop.android.shopping",
        "flipkart" to "com.flipkart.android",
        "myntra" to "com.myntra.android",
        "meesho" to "com.meesho.supply",
        "ajio" to "com.ril.ajio",
        "nykaa" to "com.fsn.nykaa",
        "swiggy" to "in.swiggy.android",
        "zomato" to "com.application.zomato",
        "blinkit" to "com.grofers.customerapp",
        "zepto" to "com.zeptoconsumerapp",
        "bigbasket" to "com.bigbasket.mobileapp",
        "uber" to "com.ubercab",
        "ola" to "com.olacabs.customer",
        "rapido" to "com.rapido.passenger",
        "makemytrip" to "com.makemytrip", "mmt" to "com.makemytrip",
        "irctc" to "cris.org.in.prs.ima",
        "booking" to "com.booking",
        "airbnb" to "com.airbnb.android",
        // Payments & Finance
        "phonepe" to "com.phonepe.app", "phone pe" to "com.phonepe.app",
        "gpay" to "com.google.android.apps.nbu.paisa.user", "google pay" to "com.google.android.apps.nbu.paisa.user",
        "paytm" to "net.one97.paytm",
        "bhim" to "in.org.npci.upiapp",
        "cred" to "com.dreamplug.androidapp",
        "groww" to "com.nextbillion.groww",
        "zerodha" to "com.zerodha.kite3", "kite" to "com.zerodha.kite3",
        "paypal" to "com.paypal.android.p2pmobile",
        // Browsers, Google, Productivity & Work
        "chrome" to "com.android.chrome",
        "brave" to "com.brave.browser",
        "firefox" to "org.mozilla.firefox",
        "gmail" to "com.google.android.gm", "mail" to "com.google.android.gm",
        "maps" to "com.google.android.apps.maps", "google maps" to "com.google.android.apps.maps",
        "drive" to "com.google.android.apps.docs", "google drive" to "com.google.android.apps.docs",
        "photos" to "com.google.android.apps.photos", "google photos" to "com.google.android.apps.photos",
        "calendar" to "com.google.android.calendar",
        "contacts" to "com.google.android.contacts",
        "phone" to "com.google.android.dialer", "dialer" to "com.google.android.dialer",
        "messages" to "com.google.android.apps.messaging", "sms" to "com.google.android.apps.messaging",
        "clock" to "com.google.android.deskclock",
        "calculator" to "com.google.android.calculator",
        "camera" to "com.android.camera2",
        "settings" to "com.android.settings",
        "play store" to "com.android.vending", "playstore" to "com.android.vending",
        "files" to "com.google.android.apps.nbu.files",
        "keep" to "com.google.android.keep", "notes" to "com.google.android.keep",
        "docs" to "com.google.android.apps.docs.editors.docs",
        "sheets" to "com.google.android.apps.docs.editors.sheets",
        "slides" to "com.google.android.apps.docs.editors.slides",
        "zoom" to "us.zoom.videomeetings",
        "meet" to "com.google.android.apps.meetings", "google meet" to "com.google.android.apps.meetings",
        "teams" to "com.microsoft.teams",
        "slack" to "com.Slack",
        "notion" to "notion.id",
        "outlook" to "com.microsoft.office.outlook",
        "github" to "com.github.android",
        "chatgpt" to "com.openai.chatgpt",
        "perplexity" to "ai.perplexity.app.android",
        "canva" to "com.canva.editor",
        "capcut" to "com.lemon.lvoverseas",
        "duolingo" to "com.duolingo",
        "kindle" to "com.amazon.kindle",
        "digilocker" to "com.digilocker.android",
        "termux" to "com.termux",
    )

    /** Popular websites for instant offline OPEN_URL. */
    private val TOP_SITES: Map<String, String> = mapOf(
        "google" to "https://www.google.com",
        "youtube" to "https://www.youtube.com",
        "wikipedia" to "https://www.wikipedia.org", "wiki" to "https://www.wikipedia.org",
        "github" to "https://github.com",
        "reddit" to "https://www.reddit.com",
        "amazon" to "https://www.amazon.in",
        "flipkart" to "https://www.flipkart.com",
        "chatgpt" to "https://chatgpt.com",
        "gmail" to "https://mail.google.com",
        "maps" to "https://maps.google.com",
        "twitter" to "https://x.com",
        "instagram" to "https://www.instagram.com",
        "linkedin" to "https://www.linkedin.com",
        "netflix" to "https://www.netflix.com",
        "spotify" to "https://open.spotify.com",
        "render" to "https://dashboard.render.com",
        "tradingview" to "https://www.tradingview.com",
    )

    /** Verified settingsIntent pages in SystemControl.kt. */
    private val SETTINGS_PAGE_MAP: Map<String, String> = mapOf(
        "main" to "settings", "phone" to "settings",
        "wifi" to "wifi", "wi-fi" to "wifi", "internet" to "internet", "network" to "internet",
        "bluetooth" to "bluetooth", "bt" to "bluetooth",
        "airplane" to "airplane", "flight" to "airplane",
        "nfc" to "nfc",
        "location" to "location", "gps" to "location",
        "display" to "display", "screen" to "display",
        "sound" to "sound", "audio" to "sound", "volume" to "volume",
        "battery" to "battery", "power" to "battery",
        "apps" to "apps", "applications" to "apps", "default apps" to "default_apps",
        "accessibility" to "accessibility",
        "security" to "security", "privacy" to "security",
        "storage" to "storage",
        "date" to "date", "time" to "date",
        "language" to "language",
        "about" to "about", "developer" to "developer",
        "vpn" to "vpn", "data" to "data", "notifications" to "notifications",
    )

    private val FILLER_PREFIX = Regex(
        """^(?:(?:hey|ok|okay|hi|hello|bhai|yaar|bro|please|plz|kindly|can you|could you|just|ab)\s+)*(?:(?:tarx|tars|tarz)[,\s]+)?(?:(?:please|plz|can you|could you|just)\s+)*""",
        RegexOption.IGNORE_CASE
    )

    /** Bilingual Hinglish/Hindi -> canonical English phrase repairs before clause splitting. */
    private val HINGLISH_REPAIRS: List<Pair<Regex, String>> = listOf(
        Regex("""\buske\s+baad\b|\bfir\b|\bphir\b""", RegexOption.IGNORE_CASE) to " then ",
        Regex("""\baur\b""", RegexOption.IGNORE_CASE) to " and ",
        Regex("""\bkholo\b|\bkhol\s+do\b|\bkhol\s+de\b|\bopen\s+karo\b|\bopen\s+kar\b|\bchalu\s+karo\b""", RegexOption.IGNORE_CASE) to "open",
        Regex("""\bband\s+karo\b|\bband\s+kar\b|\boff\s+karo\b|\boff\s+kar\b""", RegexOption.IGNORE_CASE) to "turn off",
        Regex("""\bon\s+karo\b|\bon\s+kar\b|\bchalu\s+kar\b""", RegexOption.IGNORE_CASE) to "turn on",
        Regex("""\bneeche\s+scroll\s+karo\b|\bneeche\s+jao\b|\bscroll\s+neeche\b""", RegexOption.IGNORE_CASE) to "scroll down",
        Regex("""\bupar\s+scroll\s+karo\b|\bupar\s+jao\b|\bscroll\s+upar\b""", RegexOption.IGNORE_CASE) to "scroll up",
        Regex("""\bpeeche\s+jao\b|\bwapas\s+jao\b|\bback\s+jao\b|\bback\s+karo\b""", RegexOption.IGNORE_CASE) to "go back",
        Regex("""\bhome\s+jao\b|\bhome\s+screen\s+jao\b""", RegexOption.IGNORE_CASE) to "go home",
        Regex("""\bsearch\s+karo\b|\bdhundo\b|\bdhundho\b""", RegexOption.IGNORE_CASE) to "search",
        Regex("""\blikho\b|\blikh\s+do\b|\btype\s+karo\b""", RegexOption.IGNORE_CASE) to "type",
        Regex("""\bdabao\b|\btap\s+karo\b|\bclick\s+karo\b""", RegexOption.IGNORE_CASE) to "tap",
        Regex("""\bscreenshot\s+lo\b|\bscreenshot\s+le\s+lo\b""", RegexOption.IGNORE_CASE) to "take screenshot",
        Regex("""\bawaaz\s+badhao\b|\bvolume\s+badhao\b""", RegexOption.IGNORE_CASE) to "volume up",
        Regex("""\bawaaz\s+kam\s+karo\b|\bvolume\s+kam\s+karo\b""", RegexOption.IGNORE_CASE) to "volume down",
        Regex("""\bawaaz\s+band\s+karo\b|\bmute\s+karo\b""", RegexOption.IGNORE_CASE) to "mute volume",
        Regex("""\bunmute\s+karo\b|\bawaaz\s+chalu\s+karo\b""", RegexOption.IGNORE_CASE) to "unmute volume",
        Regex("""\bbrightness\s+badhao\b|\broshni\s+badhao\b""", RegexOption.IGNORE_CASE) to "brightness up",
        Regex("""\bbrightness\s+kam\s+karo\b|\broshni\s+kam\s+karo\b""", RegexOption.IGNORE_CASE) to "brightness down",
        Regex("""\btorch\s+jalao\b|\bflashlight\s+jalao\b""", RegexOption.IGNORE_CASE) to "turn on flashlight",
        Regex("""\btorch\s+band\s+karo\b|\bflashlight\s+band\s+karo\b""", RegexOption.IGNORE_CASE) to "turn off flashlight",
        Regex("""\bcopy\s+karo\b""", RegexOption.IGNORE_CASE) to "copy",
        Regex("""\bpaste\s+karo\b""", RegexOption.IGNORE_CASE) to "paste",
        Regex("""\bnotifications?\s+(?:saaf|clear)\s+karo\b""", RegexOption.IGNORE_CASE) to "clear notifications",
        Regex("""\bnotifications?\s+(?:dikhao|kholo)\b""", RegexOption.IGNORE_CASE) to "open notifications",
        Regex("""\bgaana\s+roko\b|\bpause\s+karo\b|\bmusic\s+band\s+karo\b""", RegexOption.IGNORE_CASE) to "pause music",
        Regex("""\bgaana\s+chalao\b|\bplay\s+karo\b|\bresume\s+karo\b""", RegexOption.IGNORE_CASE) to "resume music",
        Regex("""\bagla\s+gaana\b|\bnext\s+karo\b""", RegexOption.IGNORE_CASE) to "next track",
        Regex("""\bpichla\s+gaana\b|\bprevious\s+karo\b""", RegexOption.IGNORE_CASE) to "previous track",
        Regex("""\bphone\s+lock\s+karo\b|\bscreen\s+lock\s+karo\b""", RegexOption.IGNORE_CASE) to "lock screen",
        Regex("""\bselfie\s+lo\b|\bfront\s+camera\b""", RegexOption.IGNORE_CASE) to "open selfie camera",
    )

    private val CLAUSE_SPLIT = Regex(
        """\s*(?:,\s*(?:and\s+)?(?:then\s+)?|\band\s+then\b|\bafter\s+that\b|\bthen\b|\band\b)\s*""",
        RegexOption.IGNORE_CASE
    )

    private fun normKey(s: String): String =
        s.lowercase().replace(Regex("[^\\p{L}\\p{N}\\s]"), " ").replace(Regex("\\s+"), " ").trim()

    private fun normalize(raw: String): String {
        var s = raw.trim()
        if (Understand.hasDevanagari(s)) {
            s = Understand.toRoman(s)
        }
        s = s.replace(FILLER_PREFIX, "").trim()
        for ((rx, rep) in HINGLISH_REPAIRS) {
            s = rx.replace(s, rep)
        }
        // Repair SOV Hinglish order like "youtube open" -> "open youtube", "wifi turn on" -> "turn on wifi"
        Regex("""^([a-z0-9][a-z0-9 ._-]{1,32})\s+(open|turn on|turn off)$""", RegexOption.IGNORE_CASE).find(s)?.let { m ->
            s = "${m.groupValues[2]} ${m.groupValues[1]}"
        }
        return s.replace(Regex("\\s+"), " ").trim()
    }

    /**
     * Compile a single or multistep command into an executable [CompiledPlan] with zero AI round trips.
     * Returns null if any clause cannot be deterministically understood (allowing Hybrid mode to ask Gemini).
     */
    private val CONVO_GUARD = Regex(
        """^(?:what|why|how|who|when|where|which|explain|tell\s+me|define|meaning\s+of|can\s+you\s+explain|kya|kyun|kaise|kaun|batao|samjhao)""",
        RegexOption.IGNORE_CASE
    )
    private val CONVO_FALSE_POSITIVE = Regex(
        """^(?:hit\s+me|select\s+a\s+|press\s+on\s+with|hold\s+on|wait\s+a\s+minute|back\s+to\s+our)""",
        RegexOption.IGNORE_CASE
    )

    fun compile(
        ctx: Context,
        rawCommand: String,
        installedApps: List<AppDef>,
        actions: List<ActionDef> = emptyList(),
        aliases: List<ContactAlias> = emptyList(),
        strictForLive: Boolean = false,
    ): CompiledPlan? {
        val rawTrim = rawCommand.trim()
        if (rawTrim.isBlank()) return null
        if (strictForLive) {
            if (rawTrim.endsWith("?") || CONVO_GUARD.containsMatchIn(rawTrim) || CONVO_FALSE_POSITIVE.containsMatchIn(rawTrim)) {
                return null
            }
        }
        val key = normKey(rawCommand)
        recipeCache[key]?.let { return it }

        val cleaned = normalize(rawCommand)
        if (cleaned.isBlank()) return null
        if (strictForLive && (CONVO_GUARD.containsMatchIn(cleaned) || CONVO_FALSE_POSITIVE.containsMatchIn(cleaned))) {
            return null
        }

        // Check high-value compound deep-link recipes first (zero UI hunting)
        compileSmartCompound(cleaned, installedApps, aliases)?.let { return it }

        // Split into clauses for deterministic multistep compilation
        val clauses = splitClauses(cleaned)
        if (clauses.isEmpty()) return null

        val allSteps = mutableListOf<Step>()
        var lastPkg: String? = null
        for (clause in clauses) {
            val steps = compileSingleClause(ctx, clause, installedApps, actions, aliases, lastPkg) ?: return null
            allSteps.addAll(steps)
            steps.lastOrNull { it.type == StepType.LAUNCH }?.value?.let { lastPkg = it }
        }
        if (allSteps.isEmpty()) return null

        val title = cleaned.replaceFirstChar { it.uppercase() }.take(72)
        return CompiledPlan(title, allSteps)
    }

    private fun splitClauses(text: String): List<String> {
        // Do not split on plain "and" if the whole command is a single type/search payload without explicit sequencing
        if (Regex("^(?:type|write|enter|search|google)\\s+", RegexOption.IGNORE_CASE).containsMatchIn(text) &&
            !Regex("\\b(?:and\\s+then|then|after\\s+that)\\b|,", RegexOption.IGNORE_CASE).containsMatchIn(text)
        ) {
            return listOf(text)
        }
        return CLAUSE_SPLIT.split(text).map { it.trim() }.filter { it.isNotBlank() }
    }

    /** Instant deep-link multistep recipes for top apps (0 UI hunting, 0 mistakes). */
    private fun compileSmartCompound(
        text: String,
        installedApps: List<AppDef>,
        aliases: List<ContactAlias>,
    ): CompiledPlan? {
        // YouTube search: "open youtube and search <q>" / "search <q> on youtube" / "play <q> on youtube"
        Regex("""^(?:(?:open\s+)?(?:youtube|yt)\s+(?:and\s+)?(?:search|find|play)\s+(?:for\s+)?(.+)|(?:search|find|play)\s+(.+?)\s+(?:on|in)\s+(?:youtube|yt))$""", RegexOption.IGNORE_CASE)
            .find(text)?.let { m ->
                val q = (m.groupValues[1].ifBlank { m.groupValues[2] }).trim()
                if (q.isNotBlank()) {
                    val url = "https://www.youtube.com/results?search_query=" + Uri.encode(q)
                    return CompiledPlan("YouTube: $q", listOf(Step(StepType.OPEN_URL, value = url, appPkg = "com.google.android.youtube")))
                }
            }

        // Google Maps navigation / search
        Regex("""^(?:(?:navigate|directions|route|take me)\s+to\s+(.+)|(?:open\s+)?(?:google\s+)?maps\s+(?:and\s+)?(?:search|find|navigate\s+to)\s+(.+)|(?:search|find)\s+(.+?)\s+(?:on|in)\s+(?:google\s+)?maps)$""", RegexOption.IGNORE_CASE)
            .find(text)?.let { m ->
                val place = listOf(m.groupValues[1], m.groupValues[2], m.groupValues[3]).firstOrNull { it.isNotBlank() }?.trim().orEmpty()
                if (place.isNotBlank()) {
                    val url = "https://www.google.com/maps/search/?api=1&query=" + Uri.encode(place)
                    return CompiledPlan("Maps: $place", listOf(Step(StepType.OPEN_URL, value = url, appPkg = "com.google.android.apps.maps")))
                }
            }

        // Spotify search/play
        Regex("""^(?:(?:open\s+)?spotify\s+(?:and\s+)?(?:search|play|find)\s+(?:for\s+)?(.+)|(?:search|play|find)\s+(.+?)\s+(?:on|in)\s+spotify)$""", RegexOption.IGNORE_CASE)
            .find(text)?.let { m ->
                val q = (m.groupValues[1].ifBlank { m.groupValues[2] }).trim()
                if (q.isNotBlank()) {
                    val url = "https://open.spotify.com/search/" + Uri.encode(q)
                    return CompiledPlan("Spotify: $q", listOf(Step(StepType.OPEN_URL, value = url, appPkg = "com.spotify.music")))
                }
            }

        // Amazon / Flipkart / Play Store search
        Regex("""^(?:(?:open\s+)?(amazon|flipkart|play\s?store)\s+(?:and\s+)?(?:search|find|buy|order|install)\s+(?:for\s+)?(.+)|(?:search|find|buy|order|install)\s+(.+?)\s+(?:on|in)\s+(amazon|flipkart|play\s?store))$""", RegexOption.IGNORE_CASE)
            .find(text)?.let { m ->
                val site = (m.groupValues[1].ifBlank { m.groupValues[4] }).lowercase().replace(" ", "")
                val q = (m.groupValues[2].ifBlank { m.groupValues[3] }).trim()
                if (q.isNotBlank()) {
                    return when (site) {
                        "amazon" -> CompiledPlan("Amazon: $q", listOf(Step(StepType.OPEN_URL, value = "https://www.amazon.in/s?k=" + Uri.encode(q))))
                        "flipkart" -> CompiledPlan("Flipkart: $q", listOf(Step(StepType.OPEN_URL, value = "https://www.flipkart.com/search?q=" + Uri.encode(q))))
                        else -> CompiledPlan("Play Store: $q", listOf(Step(StepType.OPEN_URL, value = "https://play.google.com/store/search?q=" + Uri.encode(q), appPkg = "com.android.vending")))
                    }
                }
            }

        // WhatsApp quick pre-filled chat for a known saved contact alias: "whatsapp <name> saying <msg>" / "open whatsapp and message <name> <msg>"
        Regex("""^(?:(?:open\s+)?whatsapp\s+(?:and\s+)?(?:message|text|send\s+to)\s+(\S+)\s+(?:saying\s+|that\s+)?(.+)|whatsapp\s+(\S+)\s+(?:saying\s+)?(.+))$""", RegexOption.IGNORE_CASE)
            .find(text)?.let { m ->
                val who = (m.groupValues[1].ifBlank { m.groupValues[3] }).trim()
                val body = (m.groupValues[2].ifBlank { m.groupValues[4] }).trim()
                val alias = aliases.firstOrNull { it.alias.equals(who, true) || it.contactName.equals(who, true) }
                if (alias != null && body.isNotBlank()) {
                    val digits = alias.number.filter { it.isDigit() }
                    if (digits.length >= 10) {
                        val waNum = if (digits.length == 10) "91$digits" else digits
                        val url = "https://wa.me/$waNum?text=" + Uri.encode(body)
                        return CompiledPlan(
                            "WhatsApp ${alias.contactName}",
                            listOf(Step(StepType.OPEN_URL, value = url, appPkg = "com.whatsapp"))
                        )
                    }
                }
            }

        return null
    }

    @Suppress("UNUSED_PARAMETER")
    private fun compileSingleClause(
        ctx: Context,
        clause: String,
        installedApps: List<AppDef>,
        actions: List<ActionDef>,
        aliases: List<ContactAlias>,
        lastPkg: String?,
    ): List<Step>? {
        val c = clause.trim()
        val low = c.lowercase()

        // 1. Saved user action by exact name
        actions.firstOrNull { it.isDefined && it.name.equals(c, ignoreCase = true) }?.let {
            return it.steps
        }

        // 2. Verified global actions (TarxAccessibilityService.global) & hardware/UI shortcuts
        when (low) {
            "back", "go back", "previous" -> return listOf(Step(StepType.BACK, retries = 0))
            "home", "go home", "home screen" -> return listOf(Step(StepType.GLOBAL, value = "home", retries = 0))
            "recents", "recent apps", "open recents", "app switcher" -> return listOf(Step(StepType.GLOBAL, value = "recents", retries = 0))
            "close app", "close this app", "kill app" -> return listOf(Step(StepType.GLOBAL, value = "close_app", retries = 0))
            "clear recents", "close all apps", "clear recent apps" -> return listOf(Step(StepType.GLOBAL, value = "clear_recents", retries = 0))
            "notifications", "open notifications", "show notifications", "notification shade" -> return listOf(Step(StepType.GLOBAL, value = "notifications", retries = 0))
            "close notifications", "dismiss shade", "hide notifications" -> return listOf(Step(StepType.GLOBAL, value = "dismiss_shade", retries = 0))
            "quick settings", "open quick settings", "control center" -> return listOf(Step(StepType.GLOBAL, value = "quick_settings", retries = 0))
            "all apps", "app drawer", "open app drawer" -> return listOf(Step(StepType.GLOBAL, value = "all_apps", retries = 0))
            "screenshot", "take screenshot", "take a screenshot", "capture screen" -> return listOf(Step(StepType.GLOBAL, value = "screenshot", retries = 0))
            "lock", "lock screen", "lock phone", "screen off" -> return listOf(Step(StepType.GLOBAL, value = "lock_screen", retries = 0))
            "power menu", "open power menu", "power dialog" -> return listOf(Step(StepType.GLOBAL, value = "power_dialog", retries = 0))
            "split screen", "toggle split screen" -> return listOf(Step(StepType.GLOBAL, value = "split_screen", retries = 0))
            "enter", "submit", "hit enter", "press enter", "press search" -> return listOf(Step(StepType.SUBMIT, retries = 0))
            "clear notifications", "dismiss notifications" -> return listOf(Step(StepType.SYSTEM, value = "clear_notifications=true", retries = 0))
            "zoom in" -> return listOf(Step(StepType.PINCH, value = "in", retries = 0))
            "zoom out" -> return listOf(Step(StepType.PINCH, value = "out", retries = 0))
            "select all" -> return listOf(Step(StepType.SELECT_TEXT, value = "all", retries = 0))
            "copy", "copy text" -> return listOf(Step(StepType.TAP, Target(text = "Copy", contentDesc = "Copy"), timeoutMs = 2500))
            "paste", "paste text" -> return listOf(Step(StepType.TAP, Target(text = "Paste", contentDesc = "Paste"), timeoutMs = 2500))
        }

        // 3. Verified system controls (SystemControl.run)
        compileSystemControl(low)?.let { return listOf(it) }

        // 4. Wait / pause: "wait 2 seconds"
        Regex("""^(?:wait|pause|sleep)\s+(\d+(?:\.\d+)?)\s*(?:s|sec|secs|seconds?)?$""", RegexOption.IGNORE_CASE).find(c)?.let { m ->
            val ms = ((m.groupValues[1].toDoubleOrNull() ?: 1.0) * 1000).toLong().coerceIn(100L, 15000L)
            return listOf(Step(StepType.WAIT, value = ms.toString(), retries = 0))
        }

        // 4b. Close specific app from recents: "close instagram from recent tasks", "remove youtube from recents", "close instagram"
        Regex("""^(?:close|kill|remove|dismiss|cut|clear)\s+([a-z0-9][a-z0-9 ._-]{1,30}?)(?:\s+from\s+(?:recents?|recent\s+(?:apps?|tasks?))|\s+app)?$""", RegexOption.IGNORE_CASE).find(c)?.let { m ->
            val targetApp = m.groupValues[1].trim().lowercase()
            if (targetApp !in setOf("app", "this app", "all", "all apps", "recents", "recent", "recent apps", "recent tasks", "notifications", "notification", "shade", "timer", "alarm", "panel", "gesture", "file manager")) {
                val hasRecentsWord = low.contains("recent")
                if (hasRecentsWord || resolveAppPackage(targetApp, installedApps) != null) {
                    return listOf(Step(StepType.GLOBAL, value = "close_recent:$targetApp", retries = 0))
                }
            }
        }

        // 4c. Rich notification controls & expansion (zero cloud latency)
        when (low) {
            "expand quick settings", "full quick settings", "open full quick settings", "pull down quick settings" ->
                return listOf(Step(StepType.GLOBAL, value = "expand_quick_settings", retries = 0))
            "expand notification", "expand notifications", "expand latest notification", "expand top notification" ->
                return listOf(Step(StepType.GLOBAL, value = "expand_notification", retries = 0))
            "notification count", "how many notifications", "count notifications", "kitni notifications" ->
                return listOf(Step(StepType.SYSTEM, value = "notification_count=true", retries = 0))
            "open latest notification", "open notification", "open top notification" ->
                return listOf(Step(StepType.SYSTEM, value = "open_notification=latest", retries = 0))
        }
        Regex("""^expand\s+(?:the\s+)?(.+?)\s+notifications?$""", RegexOption.IGNORE_CASE).find(c)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.isNotBlank()) return listOf(Step(StepType.GLOBAL, value = "expand_notification:$q", retries = 0))
        }
        Regex("""^(?:clear|dismiss|remove|delete)\s+(?:all\s+)?(?:the\s+)?(.+?)\s+notifications?$""", RegexOption.IGNORE_CASE).find(c)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.isNotBlank() && q.lowercase() !in setOf("all", "my", "the")) {
                return listOf(Step(StepType.SYSTEM, value = "dismiss_notification=$q", retries = 0))
            }
        }
        Regex("""^open\s+(?:the\s+)?(.+?)\s+notifications?$""", RegexOption.IGNORE_CASE).find(c)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.isNotBlank() && q.lowercase() !in setOf("my", "the", "all")) {
                return listOf(Step(StepType.SYSTEM, value = "open_notification=$q", retries = 0))
            }
        }
        Regex("""^reply\s+(?:to\s+)?(?:the\s+)?(?:(.+?)\s+)?notifications?\s+(?:saying|with|that)?\s*(.+)$""", RegexOption.IGNORE_CASE).find(c)?.let { m ->
            val q = m.groupValues[1].trim()
            val msg = m.groupValues[2].trim()
            if (msg.isNotBlank()) return listOf(Step(StepType.SYSTEM, value = "reply_notification=$q|$msg", retries = 0))
        }
        Regex("""^(?:mark\s+(?:the\s+)?(?:(.+?)\s+)?notifications?\s+(?:as\s+)?read|(archive|mute|delete)\s+(?:the\s+)?(?:(.+?)\s+)?notifications?)$""", RegexOption.IGNORE_CASE).find(c)?.let { m ->
            val act = m.groupValues[2].ifBlank { "mark as read" }.lowercase()
            val q = (m.groupValues[1].ifBlank { m.groupValues[3] }).trim()
            return listOf(Step(StepType.SYSTEM, value = "action_notification=$q|$act", retries = 0))
        }
        Regex("""^snooze\s+(?:the\s+)?(?:(.+?)\s+)?notifications?(?:\s+for\s+(\d+)\s*(?:m|min|mins|minutes?)?)?$""", RegexOption.IGNORE_CASE).find(c)?.let { m ->
            val q = m.groupValues[1].trim()
            val mins = m.groupValues[2].toIntOrNull() ?: 15
            return listOf(Step(StepType.SYSTEM, value = "snooze_notification=$q|$mins", retries = 0))
        }

        // 5. Scroll & Swipe (full screen navigation: top/bottom, fast/slow/little/half, multi-count, reels/shorts)
        Regex("""^(?:next|previous|prev)\s+(?:reel|short|video)(?:\s+(\d+|twice|thrice)\s*(?:times?)?)?$""", RegexOption.IGNORE_CASE).find(c)?.let { m ->
            val dir = if (low.startsWith("prev")) "up" else "down"
            val cnt = when (m.groupValues[1].lowercase()) {
                "twice" -> 2; "thrice" -> 3
                else -> (m.groupValues[1].toIntOrNull() ?: 1).coerceIn(1, 10)
            }
            return List(cnt) { Step(StepType.SCROLL, value = dir, retries = 0) }
        }
        Regex("""^(?:(?:go|jump)\s+(?:all\s+the\s+way\s+)?to\s+(?:the\s+)?(top|bottom)|scroll\s+(?:all\s+the\s+way\s+)?(?:to\s+)?(?:the\s+)?(top|bottom))$""", RegexOption.IGNORE_CASE).find(c)?.let { m ->
            val end = (m.groupValues[1].ifBlank { m.groupValues[2] }).lowercase()
            return listOf(Step(StepType.SCROLL, value = if (end == "top") "up" else "down", mode = end, retries = 0))
        }
        Regex("""^(?:(fast|quick|quickly|hard|slow|slowly|gentle|gently|little|half)\s+)?scroll\s+(?:(fast|quick|quickly|hard|slow|slowly|gentle|gently|a\s+little|little|half)\s+)?(up|down|left|right)(?:\s+(fast|quick|quickly|hard|slow|slowly|gentle|gently|a\s+little|little|half))?(?:\s+(?:(\d+|twice|thrice|two|three|four|five)\s*(?:times?)?))?$""", RegexOption.IGNORE_CASE).find(c)?.let { m ->
            val dir = m.groupValues[3].lowercase()
            val spd = listOf(m.groupValues[1], m.groupValues[2], m.groupValues[4]).firstOrNull { it.isNotBlank() }?.lowercase().orEmpty()
            val mode = when {
                spd in setOf("fast", "quick", "quickly", "hard") -> "fast"
                spd in setOf("slow", "slowly", "gentle", "gently") -> "slow"
                else -> null
            }
            val amt = when {
                spd.contains("little") -> 0.30f
                spd == "half" -> 0.50f
                else -> null
            }
            val cnt = when (m.groupValues[5].lowercase()) {
                "twice", "two" -> 2; "thrice", "three" -> 3; "four" -> 4; "five" -> 5
                else -> (m.groupValues[5].toIntOrNull() ?: 1).coerceIn(1, 10)
            }
            return List(cnt) { Step(StepType.SCROLL, value = dir, mode = mode, amount = amt, retries = 0) }
        }
        Regex("""^scroll\s+(?:down\s+)?(?:until|to\s+find|for)\s+(.+)$""", RegexOption.IGNORE_CASE).find(c)?.let { m ->
            val targetText = m.groupValues[1].trim()
            return listOf(Step(StepType.SCROLL, target = Target(text = targetText, contentDesc = targetText), value = "down", mode = "until", timeoutMs = 8000))
        }
        Regex("""^swipe\s+(up|down|left|right)(?:\s+(\d+|twice|thrice)\s*(?:times?)?)?$""", RegexOption.IGNORE_CASE).find(c)?.let { m ->
            val dir = m.groupValues[1].lowercase()
            val cnt = when (m.groupValues[2].lowercase()) {
                "twice" -> 2; "thrice" -> 3
                else -> (m.groupValues[2].toIntOrNull() ?: 1).coerceIn(1, 10)
            }
            return List(cnt) { Step(StepType.SWIPE, value = dir, retries = 0) }
        }

        // 6. Tap / Click / Long-press on screen
        Regex("""^(?:long\s+press|hold)\s+(?:on\s+)?(.+)$""", RegexOption.IGNORE_CASE).find(c)?.let { m ->
            val lbl = m.groupValues[1].trim()
            return listOf(Step(StepType.LONG_PRESS, Target(text = lbl, contentDesc = lbl), timeoutMs = 4500))
        }
        Regex("""^(?:tap|click|press|select|hit)\s+(?:on\s+)?(.+)$""", RegexOption.IGNORE_CASE).find(c)?.let { m ->
            val lbl = m.groupValues[1].trim()
            return listOf(Step(StepType.TAP, Target(text = lbl, contentDesc = lbl), timeoutMs = 4500))
        }

        // 7. Type / Set text
        Regex("""^(?:type|write|enter|input)\s+(.+)$""", RegexOption.IGNORE_CASE).find(c)?.let { m ->
            val txt = m.groupValues[1].trim()
            return listOf(Step(StepType.SET_TEXT, value = txt, timeoutMs = 4000))
        }

        // 8. Web search & Open URL / Websites
        Regex("""^(?:google|web\s+search|search\s+(?:the\s+web\s+for|google\s+for|online\s+for|for)?)\s+(.+)$""", RegexOption.IGNORE_CASE).find(c)?.let { m ->
            val q = m.groupValues[1].trim()
            if (q.isNotBlank()) return listOf(Step(StepType.WEB_SEARCH, value = q))
        }
        Regex("""^(?:open|go\s+to|visit)\s+(https?://\S+|www\.\S+|\S+\.(?:com|in|org|net|io|ai|dev|gov|edu)\S*)$""", RegexOption.IGNORE_CASE).find(c)?.let { m ->
            val rawUrl = m.groupValues[1].trim()
            val url = if (rawUrl.startsWith("http", true)) rawUrl else "https://$rawUrl"
            return listOf(Step(StepType.OPEN_URL, value = url))
        }

        // 9. Open / Launch App (installed apps + top 85+ global/Indian apps + websites fallback)
        Regex("""^(?:open|launch|start|switch\s+to)\s+(?:the\s+|my\s+)?(.+?)(?:\s+app)?$""", RegexOption.IGNORE_CASE).find(c)?.let { m ->
            val name = m.groupValues[1].trim().lowercase()
            resolveAppPackage(name, installedApps)?.let { pkg ->
                return listOf(Step(StepType.LAUNCH, value = pkg, mode = "nosettle"))
            }
            TOP_SITES[name]?.let { url ->
                return listOf(Step(StepType.OPEN_URL, value = url))
            }
        }

        return null
    }

    /** Verified against SystemControl.kt keys and values. */
    private fun compileSystemControl(low: String): Step? {
        // Media controls
        when (low) {
            "pause", "pause music", "pause media", "stop music", "stop media" -> return Step(StepType.SYSTEM, value = "media=pause", retries = 0)
            "play music", "resume", "resume music", "resume media" -> return Step(StepType.SYSTEM, value = "media=play", retries = 0)
            "next", "next song", "next track", "skip", "skip track" -> return Step(StepType.SYSTEM, value = "media=next", retries = 0)
            "previous song", "previous track", "prev track" -> return Step(StepType.SYSTEM, value = "media=previous", retries = 0)
            "open selfie camera", "selfie camera", "front camera" -> return Step(StepType.SYSTEM, value = "camera=selfie", retries = 0)
            "open video camera", "video camera", "record video" -> return Step(StepType.SYSTEM, value = "camera=video", retries = 0)
            "vibrate mode", "set vibrate", "vibrate" -> return Step(StepType.SYSTEM, value = "ringer=vibrate", retries = 0)
            "silent mode", "ringer silent" -> return Step(StepType.SYSTEM, value = "ringer=silent", retries = 0)
            "normal mode", "ringer normal", "ring mode" -> return Step(StepType.SYSTEM, value = "ringer=normal", retries = 0)
            "portrait mode", "portrait" -> return Step(StepType.SYSTEM, value = "rotation=portrait", retries = 0)
            "landscape mode", "landscape" -> return Step(StepType.SYSTEM, value = "rotation=landscape", retries = 0)
            "auto brightness", "turn on auto brightness" -> return Step(StepType.SYSTEM, value = "brightness=auto", retries = 0)
            "show alarms", "open alarms" -> return Step(StepType.SYSTEM, value = "show_alarms=true", retries = 0)
            "show timers", "open timers" -> return Step(StepType.SYSTEM, value = "show_timers=true", retries = 0)
            "stop timer", "cancel timer", "dismiss timer" -> return Step(StepType.SYSTEM, value = "dismiss_timer=true", retries = 0)
            "dismiss alarm", "stop alarm" -> return Step(StepType.SYSTEM, value = "dismiss_alarm=true", retries = 0)
        }

        // Quick countdown timer: "set timer for 5 minutes" / "timer 30 seconds"
        Regex("""^(?:set\s+(?:a\s+)?)?timer\s+(?:for\s+)?(\d+)\s*(s|sec|secs|seconds?|m|min|mins|minutes?|h|hr|hrs|hours?)$""").find(low)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: return null
            val mult = when (m.groupValues[2].first()) { 'h' -> 3600; 'm' -> 60; else -> 1 }
            val secs = (n * mult).coerceIn(1, 86400)
            return Step(StepType.SYSTEM, value = "timer=$secs", retries = 0)
        }

        // Toggles: Wi-Fi, Bluetooth, Flashlight, DND, Rotation, Airplane, Hotspot, Battery saver, Dark mode, Location, NFC
        val toggleRx = Regex("""^(?:turn\s+|switch\s+|set\s+|enable\s+|disable\s+)?(on|off|enable|disable)?\s*(wi-?fi|bluetooth|bt|flashlight|torch|dnd|do not disturb|auto ?rotate|rotation|airplane mode|flight mode|hotspot|battery saver|dark mode|location|gps|nfc)\s*(on|off)?$""")
        toggleRx.find(low)?.let { m ->
            val stateWord = m.groupValues[1].ifBlank { m.groupValues[3] }
            val keyRaw = m.groupValues[2]
            val on = when (stateWord) {
                "on", "enable" -> "on"
                "off", "disable" -> "off"
                else -> if (low.startsWith("enable ")) "on" else if (low.startsWith("disable ")) "off" else return null
            }
            val key = when {
                keyRaw.startsWith("wi") -> "wifi"
                keyRaw == "bt" || keyRaw == "bluetooth" -> "bluetooth"
                keyRaw == "flashlight" || keyRaw == "torch" -> "flashlight"
                keyRaw.contains("dnd") || keyRaw.contains("disturb") -> "dnd"
                keyRaw.contains("rotat") -> "rotation"
                keyRaw.contains("airplane") || keyRaw.contains("flight") -> "airplane"
                keyRaw.contains("hotspot") -> "hotspot"
                keyRaw.contains("battery") -> "battery_saver"
                keyRaw.contains("dark") -> "dark_mode"
                keyRaw == "location" || keyRaw == "gps" -> "location"
                keyRaw == "nfc" -> "nfc"
                else -> return null
            }
            return Step(StepType.SYSTEM, value = "$key=$on", retries = 0)
        }

        // Volume & Brightness (using verified SystemControl values: max/min/up/down/% and mute=on/off)
        when (low) {
            "volume up", "increase volume", "louder" -> return Step(StepType.SYSTEM, value = "volume=up", retries = 0)
            "volume down", "decrease volume", "quieter", "lower volume" -> return Step(StepType.SYSTEM, value = "volume=down", retries = 0)
            "mute", "mute volume", "silence phone" -> return Step(StepType.SYSTEM, value = "mute=on", retries = 0)
            "unmute", "unmute volume" -> return Step(StepType.SYSTEM, value = "mute=off", retries = 0)
            "max volume", "full volume" -> return Step(StepType.SYSTEM, value = "volume=max", retries = 0)
            "min volume", "lowest volume" -> return Step(StepType.SYSTEM, value = "volume=min", retries = 0)
            "brightness up", "increase brightness", "brighter" -> return Step(StepType.SYSTEM, value = "brightness=up", retries = 0)
            "brightness down", "decrease brightness", "dimmer", "lower brightness" -> return Step(StepType.SYSTEM, value = "brightness=down", retries = 0)
            "max brightness", "full brightness" -> return Step(StepType.SYSTEM, value = "brightness=max", retries = 0)
            "min brightness", "lowest brightness" -> return Step(StepType.SYSTEM, value = "brightness=min", retries = 0)
        }
        Regex("""^(?:set\s+)?(volume|brightness)\s+(?:to\s+)?(\d{1,3})\s*%?$""").find(low)?.let { m ->
            val kind = m.groupValues[1]
            val pct = (m.groupValues[2].toIntOrNull() ?: 50).coerceIn(0, 100)
            val v = if (kind == "volume") "${pct}%" else pct.toString()
            return Step(StepType.SYSTEM, value = "$kind=$v", retries = 0)
        }

        // Settings pages (validated against SETTINGS_PAGE_MAP)
        Regex("""^open\s+([a-z -]{2,20})\s+settings$""").find(low)?.let { m ->
            val mapped = SETTINGS_PAGE_MAP[m.groupValues[1].trim()]
            if (mapped != null) return Step(StepType.SYSTEM, value = "open_settings=$mapped", retries = 0)
        }

        return null
    }

    private fun resolveAppPackage(name: String, installedApps: List<AppDef>): String? {
        installedApps.firstOrNull { it.label.equals(name, ignoreCase = true) }?.let { return it.packageName }
        TOP_APPS[name]?.let { pkg ->
            if (installedApps.isEmpty() || installedApps.any { it.packageName == pkg }) return pkg
        }
        installedApps.firstOrNull { it.label.contains(name, ignoreCase = true) }?.let { return it.packageName }
        return TOP_APPS[name]
    }

    /** Feeds executed offline steps into [Understand.observe] so follow-ups ("aur badhao", "undo", "band karo") work. */
    fun observeSteps(steps: List<Step>) {
        for (s in steps) {
            runCatching {
                when (s.type) {
                    StepType.SYSTEM -> {
                        val raw = s.value.orEmpty()
                        if (raw.contains('=')) {
                            val k = raw.substringBefore('=').trim()
                            val v = raw.substringAfter('=').trim()
                            Understand.observe("system_action", mapOf("key" to k, "value" to v))
                        }
                    }
                    StepType.GLOBAL -> Understand.observe("global_action", mapOf("action" to s.value.orEmpty()))
                    StepType.SCROLL -> Understand.observe("scroll", mapOf("direction" to s.value.orEmpty()))
                    StepType.LAUNCH -> Understand.observe("launch_app", mapOf("packageName" to s.value.orEmpty()))
                    StepType.OPEN_URL -> Understand.observe("open_url", mapOf("url" to s.value.orEmpty()))
                    StepType.WEB_SEARCH -> Understand.observe("web_search", mapOf("query" to s.value.orEmpty()))
                    else -> {}
                }
            }
        }
    }
}
