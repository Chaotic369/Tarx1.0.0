package com.tarx.app.assistant

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.media.AudioAttributes
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.tarx.app.TarxApp
import com.tarx.app.executor.OverlayManager
import com.tarx.app.executor.TarxAccessibilityService
import com.tarx.app.gemini.FnCall
import com.tarx.app.gemini.GeminiException
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.json.JSONObject
import java.io.File
import java.text.DecimalFormat
import java.util.Locale
import kotlin.math.abs

// Split out of LocalLive.kt.

// ---------------------------------------------------------------- Instant Live mode switching & Tarx settings
internal suspend fun LocalLive.tryWindowCommand(norm: String): Boolean {
    suspend fun runWin(action: String, app1: String = "", app2: String = "", pos: String = "", name: String = ""): Boolean {
        val (_, note) = live.runLocalTool("window_manage", buildJsonObject {
            put("action", action)
            if (app1.isNotBlank()) put("app1", app1)
            if (app2.isNotBlank()) put("app2", app2)
            if (pos.isNotBlank()) put("position", pos)
            if (name.isNotBlank()) put("name", name)
        })
        val clean = note.replace(Regex("^(VERIFIED|UNCONFIRMED|FAILED|ALREADY):\\s*"), "")
        Log.i(LocalLive.TAG, "Fast-path window_manage($action): $clean")
        say(clean)
        return true
    }

    // 1. Save split pair: "save split youtube and notes [as study]" or "save this split as study"
    Regex("^save\\s+(?:this\\s+|current\\s+)?split(?:\\s+(?:screen|mode|pair))?(?:\\s+as\\s+(.+))?$").find(norm)?.let { m ->
        return runWin("save_split", name = m.groupValues[1].trim())
    }
    Regex("^save\\s+(?:split\\s+)?(.+?)\\s+(?:and|with|\\+)\\s+(.+?)(?:\\s+in\\s+split(?:\\s+(?:screen|mode))?)?(?:\\s+as\\s+(.+))?$").find(norm)?.let { m ->
        if (norm.contains("split")) {
            return runWin("save_split", app1 = m.groupValues[1].trim(), app2 = m.groupValues[2].trim(), name = m.groupValues[3].trim())
        }
    }

    // 2. List / Delete / Open saved split pairs
    if (Regex("\\b(list|show)\\b.*\\bsaved\\s+split").containsMatchIn(norm)) {
        return runWin("list_splits")
    }
    Regex("^(?:delete|remove|forget)\\s+(?:saved\\s+)?split(?:\\s+pair)?\\s+(.+)$").find(norm)?.let { m ->
        return runWin("delete_split", name = m.groupValues[1].trim())
    }
    Regex("^(?:open|launch|start)\\s+saved\\s+split(?:\\s+pair)?\\s+(.+)$").find(norm)?.let { m ->
        return runWin("open_saved_split", name = m.groupValues[1].trim())
    }

    // 3. Replace split app in its position
    Regex("^replace\\s+(top|upper|above|bottom|lower|below)(?:\\s+(?:split|app|window))?\\s+(?:with|by)\\s+(.+)$").find(norm)?.let { m ->
        return runWin("replace", app2 = m.groupValues[2].trim(), pos = m.groupValues[1].trim())
    }
    Regex("^replace\\s+(.+?)\\s+(?:with|by)\\s+(.+?)(?:\\s+in\\s+(?:its\\s+)?(?:position|split|place))?$").find(norm)?.let { m ->
        return runWin("replace", app1 = m.groupValues[1].trim(), app2 = m.groupValues[2].trim())
    }

    // 4. Swap or shift above / below
    if (Regex("\\b(swap|flip|switch)\\b.*\\b(split|top and bottom|bottom and top|apps|above and below)\\b").containsMatchIn(norm)) {
        return runWin("swap")
    }
    Regex("^(?:shift|move|put|send)\\s+(.+?)\\s+(?:to\\s+(?:the\\s+)?)?(above|top|up|upper|below|bottom|down|lower)(?:\\s+(?:split|half|side))?$").find(norm)?.let { m ->
        return runWin("shift", app1 = m.groupValues[1].trim(), pos = m.groupValues[2].trim())
    }

    // 5. Open app in bottom split
    Regex("^(?:open|launch|put|add)\\s+(.+?)\\s+(?:in|on|at)\\s+(?:the\\s+)?(?:current\\s+split\\s+(?:screen\\s+)?)?(?:bottom|below|lower)(?:\\s+split(?:\\s+screen)?)?$").find(norm)?.let { m ->
        return runWin("open_bottom", app1 = m.groupValues[1].trim())
    }
    Regex("^(?:open|launch)\\s+(.+?)\\s+(?:in\\s+)?split(?:\\s+screen)?\\s+(?:at\\s+(?:the\\s+)?)?(?:bottom|below)$").find(norm)?.let { m ->
        return runWin("open_bottom", app1 = m.groupValues[1].trim())
    }

    // 6. Open any app directly in floating mode
    Regex("^(?:open|launch|start)\\s+(.+?)\\s+(?:in|as|on)\\s+(?:a\\s+)?(?:floating|float|freeform|popup|pop up)(?:\\s+(?:mode|window))?$").find(norm)?.let { m ->
        return runWin("open_floating", app1 = m.groupValues[1].trim())
    }
    Regex("^(?:float|floating)\\s+(.+)$").find(norm)?.let { m ->
        return runWin("open_floating", app1 = m.groupValues[1].trim())
    }

    // 7. Open two apps directly in split mode
    Regex("^(?:open|launch|start|split)\\s+(.+?)\\s+(?:and|with|\\+)\\s+(.+?)\\s+(?:in\\s+)?split(?:\\s+(?:screen|mode))?$").find(norm)?.let { m ->
        return runWin("open_split", app1 = m.groupValues[1].trim(), app2 = m.groupValues[2].trim())
    }
    Regex("^split\\s+(?:screen\\s+)?(.+?)\\s+(?:and|with|\\+)\\s+(.+)$").find(norm)?.let { m ->
        return runWin("open_split", app1 = m.groupValues[1].trim(), app2 = m.groupValues[2].trim())
    }

    return false
}

internal suspend fun LocalLive.tryTarxModeOrSetting(norm: String): Boolean {
    suspend fun applySetting(key: String, value: String): Boolean {
        val res = live.handleTarxSetting("set", key, value)
        Log.i(LocalLive.TAG, "Fast-path Tarx setting: $key=$value -> $res")
        say(res)
        return true
    }

    // "humour extreme", "more humour", "be serious", "no jokes": works with no Gemini and no wake delay.
    Humour.answerIfAsked(norm, app.latestPrefs.humour)?.let { say(it); return true }
    Humour.detect(norm)?.let { hv ->
        val res = live.handleTarxSetting("set", "humour", hv)
        Log.i(LocalLive.TAG, "Fast-path humour: $hv -> $res")
        say(if (res.startsWith("Humour set")) Humour.ack(app.latestPrefs.humour) else res)
        return true
    }

    // English and Hinglish mode switching between the two modes: Instant Live vs Godspeed Offline
    val toInstant = Regex("^(?:(?:tarx|ab) )*(?:(?:local|offline|godspeed)(?: mode)? se )?(?:(?:switch|change|go|shift|use|enable|turn on|start|set)(?: to)? )?" +
        "(?:instant|online|gemini|cloud|live)(?: (?:instant|online|gemini|live|mode))*(?: (?:pe|par|me|mein|main))?" +
        "(?: (?:switch|on|chalu|start))?(?: (?:karo|karlo|kar lo|kar do|kardo|jao|ja|chalo|lagao))?$").matches(norm.trim())
    if (toInstant) {
        say("Switching to Instant Live mode.")
        delay(100L)
        live.switchEngine("instant")
        return true
    }

    val wantsSwitch = Regex("\\b(switch|change|go|use|enable|turn on|start|set)\\b").containsMatchIn(norm) ||
        norm in setOf("instant live", "instant mode", "gemini", "gemini mode", "gemini live", "online mode", "godspeed", "godspeed mode", "godspeed offline", "godspeed local", "local offline", "offline mode", "local mode")

    if (wantsSwitch) {
        if (Regex("\\b(instant(?:\\s+live|\\s+mode)?|gemini(?:\\s+live|\\s+mode)?|online\\s+mode|cloud\\s+mode)\\b").containsMatchIn(norm)) {
            Log.i(LocalLive.TAG, "Fast-path mode switch -> Instant Live: $norm")
            say("Switching to Instant Live mode.")
            delay(100L)
            live.switchEngine("instant")
            return true
        }
        if (Regex("\\b(godspeed(?:\\s+local|\\s+offline|\\s+mode)?|offline\\s+mode|local\\s+offline|local\\s+mode)\\b").containsMatchIn(norm)) {
            Log.i(LocalLive.TAG, "Fast-path mode switch -> Godspeed Offline: $norm")
            confirmQuietly("Already in Godspeed Offline mode.")
            return true
        }
    }

    // Reset overlay / widgets
    if (Regex("\\breset\\b.*\\boverlay\\b").containsMatchIn(norm)) return applySetting("resetOverlay", "true")
    if (Regex("\\breset\\b.*\\bwidget").containsMatchIn(norm)) return applySetting("resetWidgets", "true")

    // "make it more red", "browner", "darker": a change to the orb colour
    if (ColorWords.isAdjust(norm)) return applySetting("accent", norm)

    // Color & theme changes for timer text, label, transcription/caption, overlay bg/theme, app theme, or accent
    val colorWords = listOf(
        "purple", "blue", "cyan", "teal", "green", "gold", "yellow", "orange", "red", "pink",
        "violet", "indigo", "sky", "lime", "magenta", "crimson", "maroon", "brown", "lavender",
        "mint", "aqua", "turquoise", "navy", "coral", "peach", "salmon", "rose", "amber",
        "silver", "white", "black", "gray", "grey", "dark", "light", "default"
    )
    val hexMatch = Regex("#[0-9a-f]{6}\\b").find(norm)?.value
    val colorHit = hexMatch ?: colorWords.firstOrNull { Regex("\\b$it\\b").containsMatchIn(norm) }
    val wantsColor = Regex("\\b(colou?r|theme|accent|tint|paint|surface)\\b").containsMatchIn(norm) ||
        (colorHit != null && Regex("\\b(change|set|make|turn|switch)\\b").containsMatchIn(norm) &&
            Regex("\\b(timer|countdown|stopwatch|clock|label|transcription|transcript|caption|subtitle|text|overlay|background|bg|card|orb|theme|accent|app|tarx|tars)\\b").containsMatchIn(norm))
    if (colorHit != null && wantsColor && !Regex("\\bblack\\s*(out|mode)\\b").containsMatchIn(norm)) {
        val targetKey = when {
            Regex("\\blabel\\b").containsMatchIn(norm) -> "timerLabelColor"
            Regex("\\b(timer|countdown|stopwatch|clock)\\b").containsMatchIn(norm) -> "timerColor"
            Regex("\\b(transcription|transcript|caption|captions|subtitle|subtitles)\\b").containsMatchIn(norm) -> "captionColor"
            Regex("\\b(overlay|background|bg|card\\s*colou?r|surface)\\b").containsMatchIn(norm) && !Regex("\\baccent\\b").containsMatchIn(norm) -> "overlayBg"
            Regex("\\bapp\\b").containsMatchIn(norm) && colorHit in setOf("dark", "light", "black", "white") -> "appTheme"
            Regex("\\btheme\\b").containsMatchIn(norm) && colorHit in setOf("dark", "light", "black", "white") && !Regex("\\baccent\\b").containsMatchIn(norm) -> "theme"
            Regex("\\btext\\b").containsMatchIn(norm) -> "captionColor"
            else -> "accent"
        }
        return applySetting(targetKey, if (targetKey == "accent") norm else colorHit)
    }

    // Corners / radius (round / pixel / square / sharp / number)
    if (Regex("\\b(corners?|radius)\\b").containsMatchIn(norm)) {
        val valStr = when {
            Regex("\\b(pixel|square|sharp|flat)\\b").containsMatchIn(norm) -> "pixel"
            Regex("\\bround(ed)?\\b").containsMatchIn(norm) -> "round"
            else -> Regex("\\d+").find(norm)?.value
        }
        if (valStr != null && !norm.contains("music")) {
            return applySetting("overlayRadius", valStr)
        }
    }

    // Numeric or relative size/opacity/width/darkness/silence controls
    fun sizeVal(s: String): String? = when {
        Regex("\\b(bigger|larger|increase|up|more|wider|darker)\\b").containsMatchIn(s) -> "bigger"
        Regex("\\b(smaller|decrease|down|less|narrower|lighter)\\b").containsMatchIn(s) -> "smaller"
        Regex("\\b(small|tiny|minimum)\\b").containsMatchIn(s) -> "small"
        Regex("\\b(medium|normal|default)\\b").containsMatchIn(s) -> "medium"
        Regex("\\b(large|big|maximum)\\b").containsMatchIn(s) -> "large"
        Regex("\\binstant\\b").containsMatchIn(s) -> "instant"
        else -> Regex("\\d+(?:\\.\\d+)?").find(s)?.value
    }

    if (Regex("\\b(orb|ord|or)\\s*(size|side|site)\\b").containsMatchIn(norm) ||
        (Regex("\\b(orb|ord)\\b").containsMatchIn(norm) && Regex("\\b(bigger|smaller|larger|small|medium|large|size|side)\\b").containsMatchIn(norm))) {
        sizeVal(norm)?.let { return applySetting("overlayOrb", it) }
    }
    if (Regex("\\b(timer|countdown|stopwatch|clock)\\b").containsMatchIn(norm) &&
        Regex("\\b(size|font|bigger|smaller|larger|small|medium|large)\\b").containsMatchIn(norm)) {
        sizeVal(norm)?.let { return applySetting("timerSize", it) }
    }
    if (Regex("\\b(transcription|transcript|caption|overlay)\\b").containsMatchIn(norm) &&
        Regex("\\b(text\\s*size|font|size|bigger|smaller|larger)\\b").containsMatchIn(norm) && !norm.contains("width")) {
        sizeVal(norm)?.let { return applySetting("overlayText", it) }
    }
    if (Regex("\\b(opacity|transparency)\\b").containsMatchIn(norm)) {
        sizeVal(norm)?.takeIf { !norm.contains("music") }?.let { return applySetting("overlayOpacity", it) }
    }
    if (Regex("\\b(black\\s*out|black\\s*mode)\\b").containsMatchIn(norm) &&
        Regex("\\b(darkness|dim|opacity)\\b").containsMatchIn(norm)) {
        sizeVal(norm)?.let { return applySetting("blackoutDim", it) }
    }
    if (Regex("\\bsilence\\b").containsMatchIn(norm) && Regex("\\b(set|change|make|instant|\\d)\\b").containsMatchIn(norm)) {
        sizeVal(norm)?.let { return applySetting("silenceSec", it) }
    }

    // Boolean toggles (all app + overlay + blackout + widget toggles)
    val on = Regex("\\b(turn on|enable|switch on|show|on karo|set .* on|set .* true)\\b").containsMatchIn(norm)
    val off = Regex("\\b(turn off|disable|switch off|hide|off karo|band karo|set .* off|set .* false)\\b").containsMatchIn(norm)
    if (on || off) {
        val v = if (on && !off) "true" else "false"
        val key = when {
            norm.contains("offline") -> "localOffline"
            norm.contains("speak replies") || norm.contains("voice replies") || norm.contains("tts") -> "localSpeak"
            norm.contains("tarx first") || norm.contains("tars first") || norm.contains("always on") -> "tarxFirst"
            norm.contains("read screen") || norm.contains("auto read") -> "autoReadScreen"
            norm.contains("ask before send") -> "askBeforeSend"
            norm.contains("auto save") -> "autoSaveTasks"
            norm.contains("auto pin") || norm.contains("auto pay") -> "autoPinPay"
            norm.contains("confirm risky") -> "confirmRisky"
            norm.contains("turbo") -> "turboSteps"
            norm.contains("floating button") -> "floatingButton"
            norm.contains("outline") || norm.contains("overlay border") -> "overlayOutline"
            norm.contains("blackout orb") || norm.contains("black mode orb") -> "blackoutOrb"
            norm.contains("music card") || norm.contains("music widget") -> "musicCard"
            norm.contains("external trigger") -> "externalTriggers"
            norm.contains("volume double") -> "volumeDoubleDown"
            norm.contains("volume up") -> "volumeUpDown"
            else -> null
        }
        if (key != null) return applySetting(key, v)
    }

    if (Regex("\\b(earpiece|ear speaker)\\b").containsMatchIn(norm) && Regex("\\b(switch|use|change|set|output|voice)\\b").containsMatchIn(norm)) {
        return applySetting("voiceOutput", "earpiece")
    }
    if (Regex("\\b(loudspeaker|speaker mode|voice output speaker)\\b").containsMatchIn(norm)) {
        return applySetting("voiceOutput", "speaker")
    }
    if (Regex("\\b(default browser|chrome)\\b").containsMatchIn(norm) && Regex("\\b(search|browser)\\b").containsMatchIn(norm) && Regex("\\b(use|set|switch|change)\\b").containsMatchIn(norm)) {
        return applySetting("searchBrowser", if (norm.contains("default")) "default" else "chrome")
    }
    return false
}

// ---------------------------------------------------------------- Smart local intelligence helpers
internal fun LocalLive.tryLocalMath(norm: String): String? {
    val df = DecimalFormat("#.####")
    Maths.eval(norm)?.let { return "That's ${df.format(it)}." }
    LocalLive.MATH_PCT_RX.matchEntire(norm)?.let { m ->
        val p = m.groupValues[1].toDoubleOrNull() ?: return null
        val b = m.groupValues[2].toDoubleOrNull() ?: return null
        return "${df.format(p)} percent of ${df.format(b)} is ${df.format(p * b / 100.0)}."
    }
    LocalLive.MATH_BIN_RX.matchEntire(norm)?.let { m ->
        val a = m.groupValues[1].toDoubleOrNull() ?: return null
        val op = m.groupValues[2].lowercase(Locale.US).replace(Regex("\\s+"), " ")
        val b = m.groupValues[3].toDoubleOrNull() ?: return null
        val res = when (op) {
            "plus", "+", "add" -> a + b
            "minus", "-" -> a - b
            "times", "x", "*", "multiplied by", "into" -> a * b
            "divided by", "divide by", "/", "over" -> if (b == 0.0) return "Cannot divide by zero." else a / b
            else -> return null
        }
        return "That's ${df.format(res)}."
    }
    return null
}
