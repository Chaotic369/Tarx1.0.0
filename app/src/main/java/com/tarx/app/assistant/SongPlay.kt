package com.tarx.app.assistant

import android.content.Context
import android.content.Intent
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** "play X": cache, then YouTube's internal (unofficial) search, then open the video. */
object SongPlay {
    private val PLAY = Regex("\\bplay\\b|\\b(?:bajao|chalao|baja do|chala do|bja do|bjao)\\b")
    // Questions and negations that merely mention "play".
    private val NOT_COMMAND = Regex("^(?:how|what|why|where|when|who|did|do|does|don't|dont|is|are|mat)\\b|\\b(?:don't|dont|mat) (?:play|bajao|chalao)\\b")
    private val FILLER = Regex("\\b(?:tarx|tars|tarz|hey|ok|okay|please|pls|can you|could you|i want to|i wanna|mujhe|zara|play|karo|kro|kar do|kr do|krdo|kardo|bajao|bjao|chalao|baja do|bja do|chala do|the song|song|gaana|gana|(?:in|on) (?:the |my )?(?:youtube music|yt music|youtube app|yt app|youtube|spotify|browser|chrome|brave|app))\\b")
    private val JUNK = listOf("reaction", "cover", "remix", "slowed", "reverb", "karaoke", "live", "status", "shorts", "8d")
    private const val BRAVE = "com.brave.browser"
    @Volatile private var askedPlayer: String? = null

    fun player(ctx: Context) = Defaults.music(ctx) ?: "ask"
    fun setPlayer(ctx: Context, p: String) = Defaults.setMusic(ctx, p)
    /** The app named in the latest "play" sentence, if any. */
    fun named(): String? = askedPlayer
    fun packages(app: String): List<String> = when (app) {
        "spotify" -> listOf("com.spotify.music")
        "ytmusic" -> listOf("com.google.android.apps.youtube.music")
        "brave" -> listOf(BRAVE)
        "chrome" -> listOf("com.android.chrome")
        else -> listOf("app.morphe.android.youtube", "com.google.android.youtube")
    }
    // Not a song name: media controls, other apps, multi-step requests.
    private val SKIP = Regex(
        "^(?:it|this|that|music|song|a song|video|the video|next|previous|again|pause|game|recording)$" +
            "|\\b(?:gaana app|wynk|jiosaavn|gallery|recording|then)\\b" +
            "|\\band (?:open|send|share|turn|set|call)\\b",
        RegexOption.IGNORE_CASE,
    )

    private val http = OkHttpClient.Builder().callTimeout(3, TimeUnit.SECONDS).build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pendingKey = ""
    private var pending: Deferred<String?>? = null

    /** "play X", "X play", "play X in brave", "X bajao": returns X, in whatever order it was said. */
    fun query(said: String): String? {
        val t = Roman.of(said).lowercase().trim().trimEnd('.', '!', '?', ',', '\u0964')
        if (!PLAY.containsMatchIn(t) || NOT_COMMAND.containsMatchIn(t) || DefaultsTalk.aboutPlay(t) || DefaultsTalk.halts(t)) return null
        // Only words that ask for an app or another browser leave Tarx; "on youtube" and "in browser" stay inside.
        askedPlayer = when {
            Regex("\\b(?:youtube|yt) ?music\\b").containsMatchIn(t) -> "ytmusic"
            Regex("\\b(?:in|on) (?:my )?spotify\\b").containsMatchIn(t) -> "spotify"
            Regex("\\b(?:in|on) (?:my )?brave\\b").containsMatchIn(t) -> "brave"
            Regex("\\b(?:in|on) (?:my )?chrome\\b").containsMatchIn(t) -> "chrome"
            Regex("\\b(?:youtube app|yt app|(?:in|on) (?:the )?app)\\b").containsMatchIn(t) -> "youtube"
            else -> null
        }
        val q = t.replace(FILLER, " ").replace(Regex("[,\\s]+"), " ").trim()
        return q.takeIf { it.isNotEmpty() && !SKIP.containsMatchIn(it) }
    }

    /** The spoken words with the verb and filler removed: "kesariya arijit bajao" -> "kesariya arijit". */
    fun clean(q: String) = Roman.of(q).lowercase().replace(FILLER, " ").replace(Regex("[,\\s]+"), " ").trim()

    /** Opens the TLS connection early, so the real search skips the handshake. */
    fun warm() {
        scope.launch {
            runCatching { http.newCall(Request.Builder().url("https://www.youtube.com/generate_204").build()).execute().close() }
        }
    }

    /** Call with partial speech: searches in the background but never plays. */
    @Synchronized
    fun prefetch(ctx: Context, said: String) {
        val q = query(said) ?: return
        if (q.length < 4 || cached(ctx, q) != null) return
        lookup(ctx, q)
    }

    /** Call with the final speech result. Plays in Tarx's hidden player unless an app is named or was saved as the default. */
    suspend fun play(ctx: Context, q: String, named: String? = askedPlayer): Boolean {
        val player = named ?: Defaults.music(ctx)?.takeIf { it != "youtube" }
        if (player == null) {
            val id = cached(ctx, q) ?: lookup(ctx, q).await() ?: retry(ctx, q)
            return com.tarx.app.browser.TarxPlayer.play(ctx, id, q)
        }
        val pkg = packages(player).firstOrNull { ctx.packageManager.getLaunchIntentForPackage(it) != null } ?: return false
        com.tarx.app.browser.TarxPlayer.stop()
        fun fromSearch() = Intent(android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).setPackage(pkg)
            .putExtra(android.app.SearchManager.QUERY, q)
        fun view(url: String) = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).setPackage(pkg)
        suspend fun start(vararg tries: Intent) = withContext(Dispatchers.Main) {
            tries.any { runCatching { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess }
        }
        if (player == "spotify") return start(fromSearch(), view("spotify:search:" + android.net.Uri.encode(q)))
        // Cache, then the quick lookup, then one slower retry (second source) so a slow network still finds the video.
        val id = cached(ctx, q) ?: lookup(ctx, q).await() ?: retry(ctx, q)
        val host = if (player == "ytmusic") "https://music.youtube.com" else "https://www.youtube.com"
        val page = view(if (id != null) "$host/watch?v=$id" else "$host/results?search_query=" + android.net.Uri.encode(q))
        return if (id != null || player == "brave" || player == "chrome") start(page, fromSearch()) else start(fromSearch(), page)
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("song_ids_v3", Context.MODE_PRIVATE)
    private fun cached(ctx: Context, q: String) = prefs(ctx).getString(q, null)

    @Synchronized
    private fun lookup(ctx: Context, q: String): Deferred<String?> {
        pending?.let { if (pendingKey == q && !(it.isCompleted && cached(ctx, q) == null)) return it }
        pendingKey = q
        return scope.async {
            runCatching { search(q) }.getOrNull()?.also { prefs(ctx).edit().putString(q, it).apply() }
        }.also { pending = it }
    }

    private val slow = http.newBuilder().callTimeout(5, TimeUnit.SECONDS).build()

    private fun search(q: String, client: OkHttpClient = http): String? {
        val who = JSONObject().put("clientName", "WEB").put("clientVersion", "2.20261201.00.00")
            .put("hl", "en").put("gl", "IN")
        val body = JSONObject().put("context", JSONObject().put("client", who))
            .put("query", q).put("params", "EgIQAQ==") // videos only
        val req = Request.Builder().url("https://www.youtube.com/youtubei/v1/search?prettyPrint=false")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) null else best(q, JSONObject(r.body?.string().orEmpty()))
        }
    }

    /** Second source: the first video in YouTube's own results page, read from its HTML. */
    private fun searchHtml(q: String): String? {
        val req = Request.Builder().url("https://www.youtube.com/results?sp=EgIQAQ%3D%3D&search_query=" + android.net.Uri.encode(q))
            .header("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/124.0 Safari/537.36")
            .header("Cookie", "SOCS=CAI")
            .header("Accept-Language", "en-IN,en;q=0.8").build()
        val html = slow.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null } ?: return null
        return Regex("\"videoRenderer\":\\{\"videoId\":\"([\\w-]{11})\"").find(html)?.groupValues?.get(1)
    }

    private suspend fun retry(ctx: Context, q: String): String? = withContext(Dispatchers.IO) {
        (runCatching { search(q, slow) }.getOrNull() ?: runCatching { searchHtml(q) }.getOrNull())
            ?.also { prefs(ctx).edit().putString(q, it).apply() }
    }

    /** Best of the first 12 videos: whole-word matches, official uploads and YouTube's own order. */
    private fun best(q: String, root: JSONObject): String? {
        val found = mutableListOf<JSONObject>()
        fun walk(n: Any?) {
            if (found.size >= 12) return
            if (n is JSONObject) {
                n.optJSONObject("videoRenderer")?.let { found.add(it) }
                n.keys().forEach { walk(n.opt(it)) }
            } else if (n is JSONArray) for (i in 0 until n.length()) walk(n.opt(i))
        }
        walk(root.opt("contents"))
        // Titles in Hindi script are matched too: both sides go through the same Roman spelling.
        fun text(v: JSONObject, k: String) = Roman.of(v.optJSONObject(k)?.optJSONArray("runs")?.optJSONObject(0)?.optString("text").orEmpty())
        val split = Regex("[^\\p{L}\\p{M}\\p{N}]+")
        val words = q.lowercase().split(split).filter { it.length > 1 }
        val asked = words.toSet()
        val many = listOf("jukebox", "mashup", "nonstop", "playlist", "collection", "teaser", "trailer", "lofi", "instrumental")
        return found.withIndex().maxByOrNull { (rank, v) ->
            val title = text(v, "title").lowercase()
            val channel = text(v, "ownerText").lowercase()
            val titleWords = title.split(split).toSet()
            val channelWords = channel.split(split).toSet()
            var score = words.sumOf { w -> if (w in titleWords) 12 else if (w in channelWords) 8 else if (w in title) 4 else 0 }
            if (words.size > 1 && title.contains(words.joinToString(" "))) score += 10
            if (channel.endsWith("- topic") || "vevo" in channel || "official" in title || "official" in channel) score += 5
            score -= (JUNK + many).count { it in titleWords && it !in asked } * 10
            score - rank
        }?.value?.optString("videoId")?.ifBlank { null }
    }
}
