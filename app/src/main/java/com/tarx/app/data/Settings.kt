package com.tarx.app.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.store by preferencesDataStore("tarx_settings")

/** AES-GCM with a non-exportable Android Keystore key. Secrets are never logged. */
object SecretBox {
    private const val ALIAS = "tarx_secret_key"
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return g.generateKey()
    }
    fun encrypt(plain: String): String {
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(c.iv + c.doFinal(plain.toByteArray()), Base64.NO_WRAP)
    }
    fun decrypt(blob: String): String? = runCatching {
        val b = Base64.decode(blob, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, b.copyOfRange(0, 12))) }
        String(c.doFinal(b.copyOfRange(12, b.size)))
    }.getOrNull()
}

const val DEFAULT_CHAT_MODEL = "gemini-4-live"
const val DEFAULT_LIVE_MODEL = "gemini-live-1"

/** Gemini Live models offered in Settings (they are not returned by ListModels, so the list is fixed). */
val LIVE_MODELS = listOf(
    "gemini-live-duplex-1" to "Gemini Live Duplex 1: talks and listens at once (English works best)",
    "gemini-live-1" to "Gemini Live 1: voice and typed chat",
    "gemini-4-live" to "Gemini 4 Live: works with a free key",
    "gemini-3.8-live" to "Gemini 3.8 Live",
    "gemini-3.8-live-extended-thinking" to "Gemini 3.8 Live with extended thinking (slower, reasons more)",
    "gemini-2.5-flash-native-audio-preview-12-2025" to "Gemini 2.5 Flash native audio (older, previous default)",
)

data class Prefs(
    val silenceSec: Float = 0.8f,
    val model: String = DEFAULT_CHAT_MODEL,
    val volumeDoubleDown: Boolean = true,
    val volumeUpDown: Boolean = false,
    val floatingButton: Boolean = false,
    val confirmRisky: Boolean = true,
    val hasGeminiKey: Boolean = false,
        val externalTriggers: Boolean = false,
            val liveModel: String = DEFAULT_LIVE_MODEL,
    /** Live-mode overlay look (Settings > Overlay). */
    val overlayOpacity: Int = 96,
    val overlayBg: String = "auto",
    val overlayText: Float = 14.5f,
    val overlayRadius: Int = 20,
    val overlayOrb: Int = 48,
    val overlayOutline: Boolean = false,
    /** Where Live-mode speech plays: "speaker" (loudspeaker) or "earpiece" (phone-call speaker). */
    val voiceOutput: String = "speaker",
    /** Save every successful Live-mode task as a draft Action automatically. */
    val autoSaveTasks: Boolean = false,
    /** Accent colour for the UI, orb and overlay (#RRGGBB). */
    val accent: String = "#71717A",
    /** Live engine: "cloud" = Gemini Live (audio streamed to Google), "local" = on-device Android speech recognition + Android TTS. */
    val liveEngine: String = "cloud",
    /** Local live: read Tarx's replies aloud with the phone's text-to-speech. */
    val localSpeak: Boolean = true,
    /** Local live: never call Gemini; only saved actions, "open <app>" and "call <contact>" work. */
    val localOffline: Boolean = false,
    /** Ask once before sending a WhatsApp / Gmail message, even when the user clearly asked. Off = a clear request goes straight through. */
    val askBeforeSend: Boolean = false,
    /** Read the screen before the model is asked, but only when the request points at it ("this", "here", tap, scroll). Off = never; the model calls read_screen when it needs the screen. */
    val autoReadScreen: Boolean = true,
    /** Browser for web searches: "chrome" (Google in Chrome, falls back to the default browser) or "default". */
    val searchBrowser: String = "default",
    /** Tarx stays on but only acts when the sentence starts with "Tarx". */
    val tarxFirst: Boolean = true,
    /** Turbo steps: cut the short pauses between action steps and skip waiting for the screen to settle. Faster, but taps can land before a screen is ready. */
    val turboSteps: Boolean = true,
    /** Permanently skip payment/PIN confirmations and auto-enter saved PIN until turned off by the user. */
    val autoPinPay: Boolean = false,
    /** True when an encrypted PIN or password is saved on this device. */
    val hasSavedPin: Boolean = false,
    /** Persistent instructions/preferences the user asked Tarx to remember across sessions. */
    val userRules: List<String> = emptyList(),
        /** Look of the timer, blackout, music card and caption widgets, as JSON (Settings > Widgets). */
        val widgets: String = "{}",
        /** Gemini instant mode: "live" (Gemini 4 Live thinks) or "transcribe" (3.5 Transcribe Live, the app acts). */
        val instantModel: String = "live",
        /** Gemini Live prebuilt voice name. */
        val liveVoice: String = "Puck",
        /** Humour setting in percent, 0 (off) to 100 (extreme), see Humour.kt. */
        val humour: Int = 25,
    )

/** A hex colour, or "auto" to follow the theme. */
private fun cleanBg(v: String): String = if (Regex("#[0-9A-Fa-f]{6}").matches(v)) v else "auto"

/** The blackout screen is always dark, so old light text colours are read as light-on-dark. */
private fun darkWidgets(json: String): String = runCatching {
    val o = org.json.JSONObject(json.ifBlank { "{}" }).put("bdark", true)
    for ((key, fix) in listOf("time" to "#FFFFFF", "label" to "#787E8A", "cap" to "#F2F4F8")) {
        if (o.optString(key).uppercase() in setOf("#111827", "#64748B")) o.put(key, fix)
    }
    o.toString()
}.getOrDefault(json)

/**
 * Two clean modes only — zero legacy presets or conflicting switches:
 *  - "instant": Instant Live (fastest & most accurate instantaneously: <50 ms local HotCache + Gemini Live 540px vision & zero-stall takeover)
 *  - "offline": Godspeed Offline (100% pure local offline bare-metal speed: Vosk + HotCache + OfflineBrain + local skills, zero cloud calls)
 */
object SpeedMode {
    const val INSTANT = "instant"
    const val OFFLINE = "offline"

    /** Legacy Accuracy preset removed — accuracy guards are built directly into Instant Live without slowing it down. */
    fun accurate(c: android.content.Context): Boolean = false

    fun of(p: Prefs): String = if (p.liveEngine == "local" || p.localOffline) OFFLINE else INSTANT

    fun isOffline(c: android.content.Context): Boolean =
        (c.applicationContext as? com.tarx.app.TarxApp)?.let { of(it.latestPrefs) == OFFLINE } ?: false
}

class SettingsRepo(private val ctx: Context) {
    private object K {
        val silence = floatPreferencesKey("silence"); val model = stringPreferencesKey("model_v3")
        val wake = booleanPreferencesKey("wake"); val sens = floatPreferencesKey("sens")
        val volDD = booleanPreferencesKey("voldd"); val volUD = booleanPreferencesKey("volud")
        val float = booleanPreferencesKey("float"); val confirm = booleanPreferencesKey("confirm")
        val gKey = stringPreferencesKey("gemini_key_enc"); val pKey = stringPreferencesKey("pico_key_enc")
        val liveModel = stringPreferencesKey("live_model_v5")
                val ext = booleanPreferencesKey("ext_triggers")
        val oOpacity = intPreferencesKey("ov_opacity_v2"); val oBg = stringPreferencesKey("ov_bg_v3"); val oText = floatPreferencesKey("ov_text")
        val oRadius = intPreferencesKey("ov_radius"); val oOrb = intPreferencesKey("ov_orb_v2"); val oOutline = booleanPreferencesKey("ov_outline"); val voiceOut = stringPreferencesKey("voice_output"); val autoSave = booleanPreferencesKey("auto_save_tasks"); val accent = stringPreferencesKey("accent_v3")
        val tarxFirst = booleanPreferencesKey("tarx_first"); val turbo = booleanPreferencesKey("turbo_steps")
        val liveEngine = stringPreferencesKey("live_engine"); val localSpeak = booleanPreferencesKey("local_speak"); val localOffline = booleanPreferencesKey("local_offline"); val liveVoice = stringPreferencesKey("live_voice"); val askSend = booleanPreferencesKey("ask_before_send"); val autoRead = booleanPreferencesKey("auto_read_screen"); val searchBrowser = stringPreferencesKey("search_browser")
        val autoPinPay = booleanPreferencesKey("auto_pin_pay"); val vaultPw = stringPreferencesKey("vault_pw_enc"); val userRules = stringPreferencesKey("user_rules_json")
                val widgets = stringPreferencesKey("widget_style"); val instantModel = stringPreferencesKey("instant_model")
                val humour = intPreferencesKey("humour_level"); val humourPct = intPreferencesKey("humour_pct")
    }
    @Volatile var autoPinPayNow: Boolean = false
        private set
    @Volatile var userRulesCache: List<String> = emptyList()
        private set
    private fun decodeRules(raw: String?): List<String> =
        raw?.let { runCatching { AppJson.decodeFromString<List<String>>(it) }.getOrNull() }.orEmpty().filter { it.isNotBlank() }

    val prefs: Flow<Prefs> = ctx.store.data.map { p ->
        val rules = decodeRules(p[K.userRules])
        val ap = p[K.autoPinPay] ?: false
        autoPinPayNow = ap
        userRulesCache = rules
        val offline = (p[K.liveEngine] == "local" || p[K.liveEngine] == "system" || p[K.localOffline] == true)
        Prefs(0f, p[K.model] ?: DEFAULT_CHAT_MODEL,
            p[K.volDD] ?: true, p[K.volUD] ?: false, p[K.float] ?: false, p[K.confirm] ?: true,
            p[K.gKey] != null, p[K.ext] ?: false, p[K.liveModel] ?: DEFAULT_LIVE_MODEL,
            p[K.oOpacity] ?: 96, cleanBg(p[K.oBg] ?: p[stringPreferencesKey("ov_bg_v2")]?.takeIf { it.lowercase() !in setOf("#000000", "#ffffff", "#061a10") } ?: "auto"), p[K.oText] ?: 14.5f, p[K.oRadius] ?: 20, p[K.oOrb] ?: 48, p[K.oOutline] ?: false, p[K.voiceOut] ?: "speaker", p[K.autoSave] ?: false, "#71717A",
            if (offline) "local" else "cloud", p[K.localSpeak] ?: true, offline, p[K.askSend] ?: false, false, p[K.searchBrowser] ?: "default", p[K.tarxFirst] ?: true, true,
            ap, p[K.vaultPw] != null, rules, darkWidgets(p[K.widgets] ?: "{}"), p[K.instantModel] ?: "live", com.tarx.app.assistant.Voices.clean(p[K.liveVoice]), (p[K.humourPct] ?: p[K.humour]?.let { com.tarx.app.assistant.Humour.fromLegacy(it) } ?: 25).coerceIn(0, 100))
    }
    suspend fun edit(f: (MutablePreferences) -> Unit) { ctx.store.edit { f(it) } }
    suspend fun setSpeedMode(mode: String) {
        val m = mode.trim().lowercase()
        val offline = m in setOf("offline", "local", "godspeed", "godspeed_offline", "system")
        edit {
            it[K.liveEngine] = if (offline) "local" else "cloud"
            it[K.localOffline] = offline
            it[K.silence] = 0f
            it[K.turbo] = true
            it[K.autoRead] = false
        }
    }
    suspend fun setSilence(v: Float) = edit { it[K.silence] = v.coerceIn(0f, 10f) }
    suspend fun setModel(v: String) = edit { it[K.model] = v }
        suspend fun liveModelNow(): String = prefs.first().liveModel.let { m -> if (LIVE_MODELS.any { it.first == m }) m else DEFAULT_LIVE_MODEL }
        suspend fun prefsNow(): Prefs = prefs.first()
        suspend fun setOverlayOpacity(v: Int) = edit { it[K.oOpacity] = v.coerceIn(0, 100) }
        suspend fun setOverlayBg(v: String) = edit { it[K.oBg] = cleanBg(v) }
        suspend fun setOverlayText(v: Float) = edit { it[K.oText] = v.coerceIn(10f, 34f) }
        suspend fun setOverlayRadius(v: Int) = edit { it[K.oRadius] = v.coerceIn(0, 34) }
        suspend fun setOverlayOrb(v: Int) = edit { it[K.oOrb] = v.coerceIn(40, 100) }
        suspend fun setOverlayOutline(v: Boolean) = edit { it[K.oOutline] = v }
        suspend fun setAutoSaveTasks(v: Boolean) = edit { it[K.autoSave] = v }
        suspend fun setAccent(v: String) = edit { it[K.accent] = "#71717A" }
        suspend fun setVoiceOutput(v: String) = edit { it[K.voiceOut] = if (v == "earpiece") "earpiece" else "speaker" }
        suspend fun setLiveModel(v: String) = edit { it[K.liveModel] = v.trim().removePrefix("models/") }
    suspend fun setLiveEngine(v: String) {
        val offline = v.lowercase() in setOf("local", "system", "offline", "godspeed")
        edit { it[K.liveEngine] = if (offline) "local" else "cloud"; it[K.localOffline] = offline }
    }
    suspend fun setLocalSpeak(v: Boolean) = edit { it[K.localSpeak] = v }
    suspend fun setLocalOffline(v: Boolean) = edit {
        it[K.localOffline] = v
        it[K.liveEngine] = if (v) "local" else "cloud"
    }
    suspend fun setLiveVoice(v: String) = edit { it[K.liveVoice] = v.trim() }
    suspend fun setHumour(v: Int) = edit { it[K.humourPct] = v.coerceIn(0, 100) }
    suspend fun setInstantModel(v: String) = edit { it[K.instantModel] = if (v == "transcribe") "transcribe" else "live" }
    suspend fun setWidgets(v: String) = edit { it[K.widgets] = v.take(2000) }
    suspend fun setAskBeforeSend(v: Boolean) = edit { it[K.askSend] = v }
    suspend fun setAutoReadScreen(v: Boolean) = edit { it[K.autoRead] = v }
    suspend fun setSearchBrowser(v: String) = edit { it[K.searchBrowser] = if (v == "default") "default" else "chrome" }
    suspend fun setVolDD(v: Boolean) = edit { it[K.volDD] = v }
    suspend fun setVolUD(v: Boolean) = edit { it[K.volUD] = v }
    suspend fun setFloat(v: Boolean) = edit { it[K.float] = v }
    suspend fun setConfirm(v: Boolean) = edit { it[K.confirm] = v }
    suspend fun setTarxFirst(v: Boolean) = edit { it[K.tarxFirst] = v }
    suspend fun setTurbo(v: Boolean) = edit { it[K.turbo] = v }
        suspend fun setExternal(v: Boolean) = edit { it[K.ext] = v }
    suspend fun saveGeminiKey(k: String) = edit { it[K.gKey] = SecretBox.encrypt(k.trim()) }
    suspend fun geminiKey(): String? = ctx.store.data.first()[K.gKey]?.let(SecretBox::decrypt)
    suspend fun savePassword(pw: String) {
        require(GitToken.find(pw) == null) { "That is a GitHub token, not a PIN or password." }
        edit { it[K.vaultPw] = SecretBox.encrypt(pw.trim()) }
    }
    suspend fun clearPassword() = edit { it.remove(K.vaultPw) }
    private val appVault get() = ctx.getSharedPreferences("tarx_app_vault", android.content.Context.MODE_PRIVATE)
    fun setAppPassword(pkg: String, pw: String) { appVault.edit().putString(pkg, SecretBox.encrypt(pw.trim())).apply() }

    suspend fun savedPassword(): String? {
        com.tarx.app.executor.TarxAccessibilityService.instance?.driver()?.currentPackage()
            ?.let { appVault.getString(it, null) }?.let(SecretBox::decrypt)?.let { return it }
        val v = ctx.store.data.first()[K.vaultPw]?.let(SecretBox::decrypt)
        if (GitToken.find(v) == null) return v
        clearPassword()   // saved by an older build: drop it, so the user is asked for the real PIN
        return null
    }
    suspend fun setAutoPinPay(v: Boolean) { autoPinPayNow = v; edit { it[K.autoPinPay] = v } }
    /** A rule list that cannot be read is copied aside before the next change replaces it. */
    private fun keepBadRules(p: MutablePreferences) {
        val raw = p[K.userRules] ?: return
        if (runCatching { AppJson.decodeFromString<List<String>>(raw) }.isFailure) p[stringPreferencesKey("user_rules_bad")] = raw
    }
    suspend fun userRulesNow(): List<String> = decodeRules(ctx.store.data.first()[K.userRules]).also { userRulesCache = it }
    suspend fun addUserRule(rule: String): List<String> {
        val flat = rule.trim().replace(Regex("\\s+"), " ")
        // A cut "WHEN phrase => steps" rule is broken JSON, so only plain sentences are shortened.
        val clean = if (flat.startsWith("WHEN ")) flat else flat.take(600)
        if (clean.isEmpty()) return userRulesNow()
        var out: List<String> = emptyList()
        edit { p ->
            keepBadRules(p)
            val cur = decodeRules(p[K.userRules]).filterNot { it.equals(clean, true) || (!clean.startsWith("WHEN ") && !it.startsWith("WHEN ") && !clean.startsWith("ON ") && !it.startsWith("ON ") && !clean.startsWith("SAY ") && !it.startsWith("SAY ") && !clean.contains("zoom after", true) && !it.contains("zoom after", true) && (com.tarx.app.assistant.RuleGuard.similar(it, clean) || com.tarx.app.assistant.RuleGuard.contradicts(it, clean))) }
            // Also store the runnable form, replacing an older one with the same screen text or phrase.
            val run = com.tarx.app.assistant.RuleGuard.compile(clean)
            val kept = if (run == null) cur else cur.filterNot { it.substringBefore(" => ").equals(run.substringBefore(" => "), true) }
            out = kept + listOfNotNull(clean, run)
            p[K.userRules] = AppJson.encodeToString(out)
        }
        userRulesCache = out
        return out
    }
    suspend fun removeUserRule(query: String): String? {
        val q = query.trim()
        if (q.isEmpty()) return null
        var removed: String? = null
        var out: List<String> = emptyList()
        edit { p ->
            keepBadRules(p)
            val cur = decodeRules(p[K.userRules])
            if (q.equals("all", true) || q.equals("everything", true)) {
                if (cur.isNotEmpty()) removed = "all ${cur.size} remembered rules"
                out = emptyList()
            } else {
                val hit = com.tarx.app.assistant.RuleGuard.closest(cur, q)
                if (hit != null) { removed = hit; out = cur.filterNot { it == hit || it == com.tarx.app.assistant.RuleGuard.compile(hit) || com.tarx.app.assistant.RuleGuard.compile(it) == hit } } else out = cur
            }
            p[K.userRules] = AppJson.encodeToString(out)
        }
        userRulesCache = out
        return removed
    }
}
