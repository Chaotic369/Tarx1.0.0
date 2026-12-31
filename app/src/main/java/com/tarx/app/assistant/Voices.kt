package com.tarx.app.assistant

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/** Gemini Live voices: the 30 standard ones, plus Google's voice library on models that have it. */
object Voices {
    data class Voice(val id: String, val info: String)

    const val DEFAULT = "Puck"
    val STANDARD = ("Zephyr Puck Charon Kore Fenrir Leda Orus Aoede Callirrhoe Autonoe Enceladus Iapetus Umbriel Algieba Despina " +
        "Erinome Algenib Rasalgethi Laomedeia Achernar Alnilam Schedar Gacrux Pulcherrima Achird Zubenelgenubi Vindemiatrix " +
        "Sadachbia Sadaltager Sulafat").split(" ")

    @Volatile private var library: List<Voice> = emptyList()
    private val http = OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build()

    fun hasLibrary(model: String) = model == "gemini-4-live" || model == "gemini-live-1" || model == "gemini-live-duplex-1"

    /** Old saved values ("Buddy", "Alfred") were never real Gemini voices. */
    fun clean(saved: String?) = saved?.takeIf { it.isNotBlank() && it != "Buddy" && it != "Alfred" } ?: DEFAULT

    fun forModel(voice: String, model: String) = if (voice in STANDARD || hasLibrary(model)) voice else DEFAULT

    /** Standard voices, plus the library (fetched once) when the model supports it. */
    suspend fun available(key: String, model: String): List<Voice> {
        val standard = STANDARD.map { Voice(it, it) }
        if (!hasLibrary(model) || key.isBlank()) return standard
        if (library.isEmpty()) library = withContext(Dispatchers.IO) { runCatching { fetch(key) }.getOrDefault(emptyList()) }
        return (standard + library).distinctBy { it.id }
    }

    private fun fetch(key: String): List<Voice> {
        val out = ArrayList<Voice>()
        var page = ""
        var pages = 0
        do {
            val url = "https://generativelanguage.googleapis.com/v1beta/voices?type=prebuilt&page_size=1000" +
                if (page.isEmpty()) "" else "&page_token=" + java.net.URLEncoder.encode(page, "UTF-8")
            val body = http.newCall(Request.Builder().url(url).header("x-goog-api-key", key).build()).execute()
                .use { if (it.isSuccessful) it.body?.string() else null } ?: break
            val json = JSONObject(body)
            val list = json.optJSONArray("voices") ?: break
            for (i in 0 until list.length()) {
                val v = list.getJSONObject(i)
                val id = v.optString("id")
                if (id.isEmpty()) continue
                val info = listOf("display_name", "displayName", "language_code", "languageCode", "accent", "gender", "pitch", "persona", "description")
                    .joinToString(" ") { v.optString(it) }
                out.add(Voice(id, "$id $info"))
            }
            page = json.optString("next_page_token", json.optString("nextPageToken"))
        } while (page.isNotEmpty() && ++pages < 30)
        return out
    }

    private val FEMALE = "Zephyr Kore Leda Aoede Callirrhoe Autonoe Despina Erinome Laomedeia Achernar Gacrux Pulcherrima Vindemiatrix Sulafat".split(" ")
    private val ACCENT = Regex("(?i)\\b(japanese|british|american|indian|french|german|korean|russian|italian|spanish|australian|anime|storyteller)\\b")

    /** The accents or styles named in [wanted]. They are not voices: they go into the session instructions. */
    fun styleOf(wanted: String): String = ACCENT.findAll(wanted).joinToString(" ") { it.value.lowercase() }

    /** "girl", "female", "boy" or "male" to a standard voice of that kind, or null. */
    fun byGender(wanted: String, current: String): String? {
        val w = wanted.lowercase()
        val list = when {
            Regex("\\b(female|girl|woman|ladki)\\b").containsMatchIn(w) -> FEMALE
            Regex("\\b(male|boy|man|ladka)\\b").containsMatchIn(w) -> STANDARD - FEMALE.toSet()
            else -> return null
        }
        return list.filter { it != current }.randomOrNull()
    }

    /** A name, a description such as "British female", or "another". Null when nothing matches. */
    fun pick(wanted: String, current: String, voices: List<Voice>): String? {
        val w = wanted.trim().lowercase()
        voices.firstOrNull { it.id.lowercase() == w }?.let { return it.id }
        if (w in setOf("", "next", "another", "different", "random", "change")) return voices.filter { it.id != current }.randomOrNull()?.id
        val split = Regex("[^\\p{L}\\p{N}-]+")
        val terms = w.split(split).filter { it.isNotBlank() && it !in setOf("a", "an", "the", "voice", "accent") }
        if (terms.isEmpty()) return null
        val hits = voices.filter { v -> val words = v.info.lowercase().split(split).toSet(); terms.all { it in words } }
        return (hits.filter { it.id != current }.ifEmpty { hits }).randomOrNull()?.id
    }
}
