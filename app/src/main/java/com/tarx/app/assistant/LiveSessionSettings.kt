package com.tarx.app.assistant

import android.content.Intent
import com.tarx.app.TarxApp
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Base64
import com.tarx.app.data.*
import com.tarx.app.data.Target
import com.tarx.app.executor.*
import com.tarx.app.executor.StepExecutor
import com.tarx.app.executor.StepFailure
import com.tarx.app.executor.TarxAccessibilityService
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

// Reading and changing Tarx settings by voice. Split out of LiveSession.kt.

internal suspend fun LiveSession.handleTarxSettingImpl(action: String, rawKey: String, rawValue: String): String {
    val s = app.settings
    val p = s.prefsNow()
    val wObj = runCatching { org.json.JSONObject(p.widgets.ifBlank { "{}" }) }.getOrDefault(org.json.JSONObject())

    suspend fun saveWidget(mut: (org.json.JSONObject) -> Unit) {
        mut(wObj)
        s.setWidgets(wObj.toString())
        app.overlay.applyPrefs(s.prefsNow())
    }
    fun parseColor(v: String): String? = LiveSession.themeColorHex(v)
    fun parseNum(v: String): Double? = Regex("-?\\d+(?:\\.\\d+)?").find(v)?.value?.toDoubleOrNull()
    fun adjustInt(cur: Int, raw: String, step: Int, minV: Int, maxV: Int, smallV: Int = minV, medV: Int = (minV + maxV) / 2, largeV: Int = maxV): Int? {
        val l = raw.trim().lowercase()
        return when {
            l in setOf("bigger", "larger", "increase", "up", "more", "wider", "darker") -> (cur + step).coerceIn(minV, maxV)
            l in setOf("smaller", "decrease", "down", "less", "narrower", "lighter") -> (cur - step).coerceIn(minV, maxV)
            l in setOf("small", "tiny", "min", "minimum") -> smallV.coerceIn(minV, maxV)
            l in setOf("medium", "normal", "default") -> medV.coerceIn(minV, maxV)
            l in setOf("large", "big", "max", "maximum") -> largeV.coerceIn(minV, maxV)
            else -> parseNum(l)?.toInt()?.coerceIn(minV, maxV)
        }
    }
    fun adjustFloat(cur: Float, raw: String, step: Float, minV: Float, maxV: Float): Float? {
        val l = raw.trim().lowercase()
        return when {
            l in setOf("bigger", "larger", "increase", "up", "more") -> (cur + step).coerceIn(minV, maxV)
            l in setOf("smaller", "decrease", "down", "less") -> (cur - step).coerceIn(minV, maxV)
            l == "instant" -> minV
            else -> parseNum(l)?.toFloat()?.coerceIn(minV, maxV)
        }
    }

    if (action == "list" || (action == "get" && rawKey.isBlank())) {
        return "liveEngine=${p.liveEngine}, geminiVoice=${p.liveVoice}, humour=${Humour.name(p.humour)}, localOffline=${p.localOffline}, localSpeak=${p.localSpeak}, voiceOutput=${p.voiceOutput}, " +
            "silenceSec=${p.silenceSec}, tarxFirst=${p.tarxFirst}, autoReadScreen=${p.autoReadScreen}, askBeforeSend=${p.askBeforeSend}, " +
            "autoSaveTasks=${p.autoSaveTasks}, autoPinPay=${p.autoPinPay}, confirmRisky=${p.confirmRisky}, turboSteps=${p.turboSteps}, " +
            "floatingButton=${p.floatingButton}, searchBrowser=${p.searchBrowser}, " +
            "accent=${p.accent}, overlayOpacity=${p.overlayOpacity}, overlayBg=${p.overlayBg}, overlayText=${p.overlayText}, " +
            "overlayRadius=${p.overlayRadius}, overlayOrb=${p.overlayOrb}, overlayOutline=${p.overlayOutline}, " +
            "timerColor=${wObj.optString("time", "#FF453A")}, timerLabelColor=${wObj.optString("label", "#FFFFFF")}, timerSize=${wObj.optInt("size", 34)}, " +
            "captionColor=${wObj.optString("cap", "#111827")}, blackoutDim=${wObj.optInt("dim", 100)}, blackoutOrb=${wObj.optBoolean("orb", true)}, " +
            "musicCard=${wObj.optBoolean("music", true)}, " +
            "model=${p.model}, liveModel=${p.liveModel}"
    }

    val k = rawKey.lowercase().replace("_", "").replace("-", "").replace(" ", "")
    if (action == "get") {
        val v = when (k) {
            "liveengine", "engine", "mode" -> p.liveEngine
            "localoffline", "offline", "offlineonly", "hardoffline", "hardofflinemode" -> p.localOffline.toString()
            "localspeak", "speak", "tts" -> p.localSpeak.toString()
            "geminivoice", "voicename", "voice" -> p.liveVoice
            "humour", "humor", "humourlevel", "humorlevel", "jokelevel", "funnylevel", "comedylevel", "humoursetting", "humorsetting", "humourpercent", "humorpercent", "mazak" -> "${p.humour} percent, ${Humour.name(p.humour)}"
            "voiceoutput", "speaker", "audiooutput" -> p.voiceOutput
            "silencesec", "silence" -> p.silenceSec.toString()
            "tarxfirst", "alwayson" -> p.tarxFirst.toString()
            "autoreadscreen", "readscreen" -> p.autoReadScreen.toString()
            "askbeforesend" -> p.askBeforeSend.toString()
            "noisecancel", "noisecancellation", "micclean", "echocancel", "echocancellation", "noise" -> MicFx.levelName()
            "autosavetasks", "autosave" -> p.autoSaveTasks.toString()
            "autopinpay", "autopin" -> p.autoPinPay.toString()
            "confirmrisky" -> p.confirmRisky.toString()
            "turbosteps", "turbo" -> p.turboSteps.toString()
            "floatingbutton", "float" -> p.floatingButton.toString()
            "volumedoubledown" -> p.volumeDoubleDown.toString()
            "volumeupdown" -> p.volumeUpDown.toString()
            "externaltriggers" -> p.externalTriggers.toString()
            "searchbrowser", "browser" -> p.searchBrowser
            "accent", "themecolor", "color" -> p.accent
            "overlayopacity", "opacity" -> p.overlayOpacity.toString()
            "overlaybg", "overlaybackground", "backgroundcolor", "overlaytheme", "overlaycolor", "overlaycolour", "overlaysurface" -> p.overlayBg
            "apptheme", "theme" -> com.tarx.app.data.ThemeMode.get(app)
            "overlaytext", "overlaytextsize", "captiontextsize", "transcriptiontextsize", "textsize" -> p.overlayText.toString()
            "overlayradius", "corners", "corner", "overlaycorners", "radius" -> p.overlayRadius.toString()
            "overlayorb", "overlaysize", "orbsize", "ordsize", "orbside", "ordside" -> p.overlayOrb.toString()
            "overlayoutline", "outline", "border" -> p.overlayOutline.toString()
            "timercolor", "timecolor", "timertextcolor", "clockcolor" -> wObj.optString("time", "#FF453A")
            "timerlabelcolor", "labelcolor" -> wObj.optString("label", "#FFFFFF")
            "timersize", "timesize", "timertextsize" -> wObj.optInt("size", 34).toString()
            "captioncolor", "transcriptioncolor", "transcriptiontextcolor", "captiontextcolor", "textcolor" -> wObj.optString("cap", "#111827")
            "blackouttheme", "blackoutdark", "blackoutcolor", "blackoutbg", "bdark" -> if (wObj.optBoolean("bdark", false)) "black" else "white"
            "blackoutdim", "blackoutdarkness", "darkness", "dim" -> wObj.optInt("dim", 100).toString()
            "blackoutorb", "showorb" -> wObj.optBoolean("orb", true).toString()
            "musiccard", "showmusic", "music" -> wObj.optBoolean("music", true).toString()
            "model" -> p.model
            "livemodel" -> p.liveModel
            else -> return "Unknown setting '$rawKey'."
        }
        return "$rawKey is $v."
    }

    val vl = rawValue.trim().lowercase()
    val boolVal = vl in setOf("true", "on", "yes", "1", "enable", "enabled", "show")
    when (k) {
        "liveengine", "engine", "mode" -> {
            val eng = if (vl.contains("local") || vl.contains("fast") || vl.contains("offline")) "local" else "cloud"
            switchEngine(eng)
            return if (eng == "local") "Switched to fastest local mode." else "Switched to Gemini intelligence mode."
        }
        "localoffline", "offline", "offlineonly", "hardoffline", "hardofflinemode" -> { s.setLocalOffline(boolVal); return "Hard offline mode set to $boolVal." }
        "localspeak", "speak", "tts" -> { s.setLocalSpeak(boolVal); return "Speak replies aloud set to $boolVal." }
        "geminivoice", "voicename", "voice" -> {
            val list = Voices.available(app.settings.geminiKey().orEmpty(), p.liveModel)
            val style = Voices.styleOf(rawValue)
            val plain = vl.contains("normal") || vl.contains("no accent") || vl.contains("default")
            val store = app.getSharedPreferences("tarx_voice", android.content.Context.MODE_PRIVATE)
            val picked = Voices.pick(rawValue, p.liveVoice, list) ?: Voices.byGender(rawValue, p.liveVoice)
            val v = picked ?: if (style.isNotEmpty() || plain) p.liveVoice
                else return "FAILED: nothing changed. No voice matches '$rawValue'. Standard voices: ${Voices.STANDARD.joinToString()}."
            val restyle = style.isNotEmpty() || plain
            if (restyle) store.edit().putString("style", style).apply()
            s.setLiveVoice(v); app.latestPrefs = app.latestPrefs.copy(liveVoice = v); voiceChanged(v, restyle)
            return if (style.isNotEmpty()) "Voice $v, now asked to speak with a $style accent or style. This is an imitation and may be subtle; say so if the user says it sounds wrong."
                else "Voice set to $v and saved. It switches in a moment."
        }
        "humour", "humor", "humourlevel", "humorlevel", "jokelevel", "funnylevel", "comedylevel", "humoursetting", "humorsetting", "humourpercent", "humorpercent", "mazak" -> {
            val n = Humour.resolve(p.humour, rawValue) ?: return "Humour must be a percent from 0 to 100, or off, mild, funny, very funny or extreme, or more / less."
            s.setHumour(n); app.latestPrefs = app.latestPrefs.copy(humour = n)   // used by the very next reply
            return "Humour set to ${Humour.name(n)}."
        }
        "voiceoutput", "speaker", "audiooutput" -> {
            val out = if (vl.contains("ear")) "earpiece" else "speaker"
            s.setVoiceOutput(out); voiceOut = out
            return "Voice output set to $out."
        }
        "silencesec", "silence" -> {
            val f = adjustFloat(p.silenceSec, rawValue, 0.3f, 0f, 10f) ?: return "Silence must be a number in seconds or instant."
            s.setSilence(f); return if (f < 0.05f) "Silence set to instant." else "Silence set to ${"%.1f".format(f)} seconds."
        }
        "tarxfirst", "alwayson" -> { s.setTarxFirst(boolVal); wakeRule = if (boolVal) TarxGate.WAKE_RULE else ""; if (boolVal && active.value) { armedChunkAt = System.currentTimeMillis(); enterStandby() } else if (!boolVal) wake(); return "Tarx-first wake gate set to $boolVal." }
        "autoreadscreen", "readscreen" -> { s.setAutoReadScreen(boolVal); return "Auto read screen set to $boolVal." }
        "askbeforesend" -> { s.setAskBeforeSend(boolVal); policy = LiveSession.sendingPolicy(boolVal); return "Ask before send set to $boolVal." }
        "noisecancel", "noisecancellation", "micclean", "echocancel", "echocancellation", "noise" -> {
            val lv = when { vl in setOf("off", "false", "no", "0", "none") -> 0; vl.contains("normal") || vl.contains("medium") || vl.contains("low") || vl == "1" -> 1
                vl in setOf("focus", "max", "maximum", "extreme", "highest", "on", "true", "yes", "3", "more", "increase") -> 3
                vl in setOf("strong", "high", "2") -> 2; else -> return "Noise and echo cleaning can be off, normal, strong or focus (only close, loud speech)." }
            MicFx.setLevel(app, lv)
            return "Noise and echo cleaning set to ${MicFx.levelName(lv)}. It applies from the next time the microphone opens."
        }
        "autosavetasks", "autosave" -> { s.setAutoSaveTasks(boolVal); return "Auto save tasks set to $boolVal." }
        "autopinpay", "autopin" -> { s.setAutoPinPay(boolVal); return "Auto PIN/pay set to $boolVal." }
        "confirmrisky" -> { s.setConfirm(boolVal); return "Confirm risky actions set to $boolVal." }
        "turbosteps", "turbo" -> { s.setTurbo(boolVal); return "Turbo steps set to $boolVal." }
        "floatingbutton", "float" -> { s.setFloat(boolVal); app.overlay.showFloatingButton(boolVal); return "Floating button set to $boolVal." }
        "volumedoubledown" -> { s.setVolDD(boolVal); return "Volume double-down trigger set to $boolVal." }
        "volumeupdown" -> { s.setVolUD(boolVal); return "Volume up-down trigger set to $boolVal." }
        "externaltriggers" -> { s.setExternal(boolVal); return "External triggers set to $boolVal." }
        "searchbrowser", "browser" -> { val br = if (vl.contains("default")) "default" else "chrome"; s.setSearchBrowser(br); return "Search browser set to $br." }
        "accent", "themecolor", "color" -> {
            val hex = ColorWords.resolve(rawValue, p.accent) ?: return "Unknown colour '$rawValue'."
            s.setAccent(hex); app.overlay.refreshAccent(hex); app.overlay.applyPrefs(s.prefsNow())
            // A white orb needs the dark theme and a black orb the light one, or it cannot be seen.
            val theme = when (hex) { "#FFFFFF" -> "dark"; "#000000" -> "light"; else -> null }
            if (theme != null) handleTarxSettingImpl("set", "theme", theme)
            return "Colour set to $hex." + (theme?.let { " Theme set to $it so it shows." } ?: "")
        }
        "overlayopacity", "opacity" -> {
            val n = adjustInt(p.overlayOpacity, rawValue, 15, 0, 100, 20, 80, 100) ?: return "Invalid opacity."
            s.setOverlayOpacity(n); app.overlay.applyPrefs(s.prefsNow())
            return "Overlay opacity set to $n percent."
        }
        "overlaybg", "overlaybackground", "backgroundcolor", "overlaytheme", "overlaycolor", "overlaycolour", "overlaysurface" -> {
            val hex = when (vl) {
                "dark", "black", "night" -> "#000000"
                "light", "white", "day" -> "#FFFFFF"
                "default", "reset", "auto" -> "auto"
                else -> parseColor(rawValue)
            } ?: return "Unknown overlay colour '$rawValue'."
            s.setOverlayBg(hex); app.overlay.applyPrefs(s.prefsNow())
            return "Overlay set to $rawValue."
        }
        "apptheme", "theme" -> {
            val mode = when {
                vl.contains("system") || vl.contains("auto") -> "system"
                vl.contains("black") || vl.contains("dark") || vl in setOf("true", "on", "yes", "1", "night") -> "dark"
                vl.contains("white") || vl.contains("light") || vl in setOf("false", "off", "no", "0", "day") -> "light"
                else -> return "Say dark, light or system."
            }
            s.setOverlayBg("auto")
            com.tarx.app.data.ThemeMode.set(app, mode)
            // A white or black orb flips with the theme, so it never disappears into it.
            val flipped = when { mode == "dark" && p.accent == "#000000" -> "#FFFFFF"; mode == "light" && p.accent == "#FFFFFF" -> "#000000"; else -> null }
            if (flipped != null) { s.setAccent(flipped); app.overlay.refreshAccent(flipped) }
            app.overlay.applyPrefs(s.prefsNow()); app.overlay.themeChanged()
            return "Theme set to $mode."
        }
        "overlaytext", "overlaytextsize", "captiontextsize", "transcriptiontextsize", "textsize" -> {
            val f = adjustFloat(p.overlayText, rawValue, 2f, 10f, 34f) ?: return "Invalid text size."
            s.setOverlayText(f); app.overlay.applyPrefs(s.prefsNow())
            return "Overlay text size set to ${f.toInt()}."
        }
        "overlayradius", "corners", "corner", "overlaycorners", "radius" -> {
            val n = when {
                vl.contains("pixel") || vl.contains("square") || vl.contains("sharp") || vl.contains("flat") -> 0
                vl.contains("round") -> 24
                else -> adjustInt(p.overlayRadius, rawValue, 6, 0, 34, 0, 18, 28) ?: return "Say round, pixel, or a number 0 to 34."
            }
            s.setOverlayRadius(n); app.overlay.applyPrefs(s.prefsNow())
            return if (n == 0) "Overlay corners set to pixel." else "Overlay corners set to $n."
        }
        "overlayorb", "overlaysize", "orbsize", "ordsize", "orbside", "ordside" -> {
            val n = adjustInt(p.overlayOrb, rawValue, 10, 40, 100, 44, 58, 84) ?: return "Invalid overlay size."
            s.setOverlayOrb(n); app.overlay.applyPrefs(s.prefsNow())
            return "Orb size set to $n."
        }
        "overlayoutline", "outline", "border" -> {
            s.setOverlayOutline(boolVal); app.overlay.applyPrefs(s.prefsNow())
            return "Overlay outline set to $boolVal."
        }
        "timercolor", "timecolor", "timertextcolor", "clockcolor" -> {
            val hex = if (vl == "default" || vl == "reset") "#FF453A" else (parseColor(rawValue) ?: return "Unknown timer colour '$rawValue'.")
            saveWidget { it.put("time", hex) }
            return "Timer text colour set to $rawValue."
        }
        "timerlabelcolor", "labelcolor" -> {
            val hex = if (vl == "default" || vl == "reset") "#FFFFFF" else (parseColor(rawValue) ?: return "Unknown label colour '$rawValue'.")
            saveWidget { it.put("label", hex) }
            return "Timer label colour set to $rawValue."
        }
        "timersize", "timesize", "timertextsize" -> {
            val cur = wObj.optInt("size", 34)
            val n = adjustInt(cur, rawValue, 6, 18, 56, 22, 34, 48) ?: return "Invalid timer size."
            saveWidget { it.put("size", n) }
            return "Timer text size set to $n."
        }
        "captioncolor", "transcriptioncolor", "transcriptiontextcolor", "captiontextcolor", "textcolor" -> {
            val hex = if (vl == "default" || vl == "reset") "#F8F5FF" else (parseColor(rawValue) ?: return "Unknown transcription colour '$rawValue'.")
            saveWidget { it.put("cap", hex) }
            return "Transcription text colour set to $rawValue."
        }
        "blackouttheme", "blackoutdark", "blackoutcolor", "blackoutbg", "bdark" -> {
            val dark = vl.contains("black") || vl.contains("dark") || vl in setOf("true", "on", "yes", "1", "night")
            if (!dark) return handleTarxSetting("set", "theme", "light")
            saveWidget {
                it.put("bdark", dark)
                it.put("time", if (dark) "#FFFFFF" else "#111827")
                it.put("label", if (dark) "#94A3B8" else "#64748B")
                it.put("cap", if (dark) "#F1F5F9" else "#111827")
            }
            return if (dark) "Blackout mode set to black." else "Blackout mode set to white."
        }
        "blackoutdim", "blackoutdarkness", "darkness", "dim" -> {
            val cur = wObj.optInt("dim", 100)
            val n = adjustInt(cur, rawValue, 15, 40, 100, 50, 80, 100) ?: return "Invalid darkness."
            saveWidget { it.put("dim", n) }
            return "Blackout darkness set to $n percent."
        }
        "blackoutorb", "showorb" -> {
            saveWidget { it.put("orb", boolVal) }
            return "Blackout orb set to $boolVal."
        }
        "homeboth" -> {
            saveWidget { it.put("homeTodo", boolVal); it.put("homeStats", boolVal) }
            return if (boolVal) "To-do and status bar are now shown on Home." else "To-do and status bar are now hidden."
        }
        "hometodo", "todocard", "showtodo", "todo" -> {
            saveWidget { it.put("homeTodo", boolVal) }
            return if (boolVal) "To-do is now shown on Home." else "To-do is now hidden."
        }
        "homestats", "statusbar", "showstatusbar", "devicestats" -> {
            saveWidget { it.put("homeStats", boolVal) }
            return if (boolVal) "Status bar is now shown on Home." else "Status bar is now hidden."
        }
        "musiccard", "showmusic", "music" -> {
            saveWidget { it.put("music", boolVal) }
            return "Music card set to $boolVal."
        }
        "resetoverlay" -> {
            s.setOverlayOpacity(80); s.setOverlayBg("auto"); s.setOverlayText(14.5f)
            s.setOverlayRadius(24); s.setOverlayOrb(66); s.setOverlayOutline(false)
            app.overlay.applyPrefs(s.prefsNow())
            return "Overlay look reset to default."
        }
        "resetwidgets" -> {
            s.setWidgets("{}")
            app.overlay.applyPrefs(s.prefsNow())
            return "Widgets reset to default."
        }
        "model" -> { s.setModel(rawValue); return "Text model set to $rawValue." }
        "livemodel" -> {
            val m = rawValue.trim().removePrefix("models/")
            if (com.tarx.app.data.LIVE_MODELS.none { it.first == m }) return "FAILED: \"$rawValue\" is not a live model. Choose one of: " + com.tarx.app.data.LIVE_MODELS.joinToString { it.first }
            s.setLiveModel(m); return "Live model set to $m."
        }
        else -> return "Unknown setting '$rawKey'."
    }
}
