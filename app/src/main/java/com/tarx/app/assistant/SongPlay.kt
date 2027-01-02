package com.tarx.app.assistant

import android.content.Context
import android.content.Intent
import com.tarx.app.executor.NameKey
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
    private const val BRAVE = "com.brave.browser"
    @Volatile private var askedPlayer: String? = null

    /** "Tarx direct": audio from the background player only, no other app is opened. */
    fun direct(ctx: Context) = android.provider.Settings.canDrawOverlays(ctx)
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
    // "ye wala", "that same one": no name in it, so it is never searched for as it stands
    private val ONLY_POINTING = Regex("^(?:(?:ye|yeh|yah|wo|woh|vo|voh|wahi|vahi|that|this|same|wala|vala|one|now|ab|abhi) ?)+$")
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
    private var pendingSaavnKey = ""
    private var pendingSaavn: Deferred<String?>? = null

    private val DESCRIBED = Regex("\\b(?:that|the|a|one|some) (?:song|video song) (?:where|which|that|about|in which|when|with the)\\b|\\b(?:woh|wo|vo) (?:wala )?(?:gana|gaana|song)\\b|\\bwala (?:gana|gaana|song)\\b|\\bjis ?(?:me|mein)\\b|\\b(?:goes|sounds) like\\b|\\blyrics (?:are|go|goes)\\b")
    /** The sentence explains a song rather than naming it. */
    fun described(said: String) = DESCRIBED.containsMatchIn(Roman.of(said).lowercase())

    // "ye wala gaana nahi", "wrong song", "nahi play hua": the song that just started is not the one.
    private val REJECT = Regex(
        "\\b(?:ye|yeh|yah|wo|woh|vo|voh) (?:(?:wala|vala) )?(?:(?:gana|gaana|song) )?(?:nahi|nahin)(?=\\s*(?:$|[,.!?]|(?:hai|h|tha|chahiye|yaar|bro|dusra|doosra)\\b))" +
            "|\\b(?:wrong|galat) (?:gana|gaana|song)\\b" +
            "|\\bnot (?:this|that) (?:song|one)\\b|\\b(?:this|that)(?: is|'s) (?:not (?:the|that) (?:song|one)|(?:the )?wrong (?:song|one))\\b" +
            "|\\b(?:nahi|nahin) (?:play|chala|baja) (?:hua|hui)\\b|\\bplay (?:nahi|nahin) (?:hua|hui)\\b",
    )
    fun rejects(said: String) = REJECT.containsMatchIn(Roman.of(said).lowercase())

    /** Videos the user turned down, left out of every search for half an hour. */
    private val turnedDown = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private fun refused(id: String) = turnedDown[id]?.let { System.currentTimeMillis() - it < 1_800_000L } == true
    private val titles = java.util.concurrent.ConcurrentHashMap<String, String>()
    @Volatile private var lastQuery = ""
    @Volatile private var lastId: String? = null
    @Volatile private var lastNamed: String? = null
    @Volatile private var lastAt = 0L
    @Volatile private var skippedFor = ""

    /** The title of the video picked last, when the search gave one. */
    fun title(): String? = lastId?.let { titles[it] }

    /** Turns down the song played last: its video is forgotten and never picked for it again. */
    @Synchronized
    fun reject(ctx: Context): String? {
        val q = lastQuery.takeIf { it.isNotEmpty() && System.currentTimeMillis() - lastAt < 600_000L } ?: return null
        lastId?.let { turnedDown[it] = System.currentTimeMillis() }
        skippedFor = songKey(q)
        val k = songKey(q)
        prefs(ctx).edit().remove(q).remove(k).remove("sv:$k").apply()
        pending = null; pendingKey = ""
        pendingSaavn = null; pendingSaavnKey = ""
        return q
    }

    /** Plays the next best match for the last song. Null when there is no recent song to replace. */
    suspend fun another(ctx: Context): Boolean? {
        val q = reject(ctx) ?: return null
        return play(ctx, q, lastNamed)
    }

    /** "play X", "X play", "play X in brave", "X bajao": returns X, in whatever order it was said. */
    fun query(said: String): String? {
        if (com.tarx.app.executor.ScreenItems.parse(Roman.of(said)) != null) return null   // "play the 2nd video" is on screen, not a search
        val t = Roman.of(said).lowercase().replace(REJECT, " ").trim().trimEnd('.', '!', '?', ',', '\u0964')
        if (DefaultsTalk.newDefault(t) != null) return null   // choosing the player, not naming a song
        if (!(PLAY.containsMatchIn(t) || DefaultsTalk.wantsSong(t)) || NOT_COMMAND.containsMatchIn(t) || DefaultsTalk.aboutPlay(t) || DefaultsTalk.halts(t)) return null
        // Only words that ask for an app or another browser leave Tarx; "on youtube" and "in browser" stay inside.
        askedPlayer = when {
            Regex("\\b(?:youtube|yt) ?music\\b").containsMatchIn(t) -> "ytmusic"
            Regex("\\b(?:in|on) (?:my )?spotify\\b").containsMatchIn(t) -> "spotify"
            Regex("\\b(?:in|on) (?:my )?brave\\b").containsMatchIn(t) -> "brave"
            Regex("\\b(?:in|on) (?:my )?chrome\\b").containsMatchIn(t) -> "chrome"
            Regex("\\b(?:youtube app|yt app|(?:in|on) (?:the )?app)\\b").containsMatchIn(t) -> "youtube"
            else -> null
        }
        val q = t.replace(Regex("\\b(?:lagao|laga do|sunao|suna do)\\b"), " ").replace(FILLER, " ").replace(Regex("[,\\s]+"), " ").trim()
        return q.takeIf { it.isNotEmpty() && !ONLY_POINTING.matches(it) && !SKIP.containsMatchIn(it) && !com.tarx.app.executor.ScreenItems.unfinished(it) }
    }

    /** The spoken words with the verb and filler removed: "kesariya arijit bajao" -> "kesariya arijit". */
    fun clean(q: String) = Roman.of(q).lowercase().replace(FILLER, " ").replace(Regex("[,\\s]+"), " ").trim()

    /** Opens the TLS connection early, so the real search skips the handshake. */
    fun warm(ctx: Context? = null) {
        com.tarx.app.browser.TarxPlayer.warm(ctx)
        ping()
        keepWarm()
    }

    private fun ping() {
        scope.launch {
            runCatching { http.newCall(Request.Builder().url("https://www.youtube.com/generate_204").build()).execute().close() }
        }
    }

    @Volatile private var warmUntil = 0L
    private var keeper: Job? = null
    /** Keeps the search connection open for 10 minutes after the last use, so a search never starts with a new handshake. */
    @Synchronized private fun keepWarm() {
        warmUntil = System.currentTimeMillis() + 600_000L
        if (keeper?.isActive == true) return
        keeper = scope.launch {
            while (System.currentTimeMillis() < warmUntil) { delay(25_000L); ping() }
        }
    }

    @Volatile private var latest = ""

    /** Call with partial speech: searches and buffers in the background, silently. */
    @Synchronized
    fun prefetch(ctx: Context, said: String) {
        val q = query(said) ?: return
        if (q.length < 3) return
        latest = q
        keepWarm()
        if (outside(ctx, askedPlayer) == null && com.tarx.app.browser.TarxPlayer.saavn(ctx)) {
            val svCached = cachedSaavn(ctx, q)
            if (svCached != null) {
                com.tarx.app.browser.TarxPlayer.prepare(ctx, svCached)
                return
            }
            val directSv = com.tarx.app.browser.FastPlayer.saavnId(q)
            if (!refused(directSv)) com.tarx.app.browser.TarxPlayer.prepare(ctx, directSv)
            val svLookup = lookupSaavn(ctx, q)
            scope.launch {
                val id = svLookup.await()
                if (id != null && latest == q && id != directSv) com.tarx.app.browser.TarxPlayer.prepare(ctx, id)
            }
            if (cached(ctx, q) == null) lookup(ctx, q)
            return
        }
        val hit = cached(ctx, q)
        if (hit != null) { com.tarx.app.browser.TarxPlayer.prepare(ctx, hit); return }
        val search = lookup(ctx, q)
        scope.launch { val id = search.await(); if (id != null && latest == q) com.tarx.app.browser.TarxPlayer.prepare(ctx, id) }
    }

    /** Raised by every "stop": a song still being searched for must not start afterwards. */
    @Volatile private var stops = 0
    @Volatile var loading = 0; private set
    fun halt() { stops++ }
    /** The last song asked for, so a bare "play" works even when nothing is loaded. */
    fun last(ctx: Context): String? = prefs(ctx).getString("last song query", null)

    /** The other app songs go to, or null for Tarx's own player. An app named in the sentence beats the saved choice. */
    fun outside(ctx: Context, named: String?): String? = (named ?: Defaults.music(ctx))?.takeIf { it != "internal" && it != "exo" }

    private fun openOutside(ctx: Context, app: String, q: String, id: String?): Boolean {
        val words = android.net.Uri.encode(q)
        val url = when {
            app == "spotify" -> "spotify:search:$words"
            app == "ytmusic" -> "https://music.youtube.com/" + (if (id != null) "watch?v=$id" else "search?q=$words")
            id != null -> "https://www.youtube.com/watch?v=$id"
            else -> "https://www.youtube.com/results?search_query=$words"
        }
        return packages(app).any { pkg ->
            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        }
    }

    /** Call with the final speech result. Plays in the app named in the sentence, else the saved choice. */
    suspend fun play(ctx: Context, q: String, named: String? = askedPlayer): Boolean {
        val t0 = android.os.SystemClock.elapsedRealtime()
        val stopped = stops
        // Asked again for the same words a little later: the last pick was wrong, so move to the next one.
        if (songKey(q) == songKey(lastQuery) && System.currentTimeMillis() - lastAt in 15_000L..180_000L) reject(ctx)
        prefs(ctx).edit().putString("last song query", q).apply()
        loading++
        var hit: String? = null
        val other = outside(ctx, named)
        val id = try {
            val useSaavn = other == null && com.tarx.app.browser.TarxPlayer.saavn(ctx)
            val knownSaavn = if (useSaavn) cachedSaavn(ctx, q) else null
            val knownYt = cached(ctx, q)
            if (knownSaavn != null) {
                hit = knownSaavn
                knownSaavn
            } else if (!useSaavn) {
                hit = knownYt
                knownYt ?: lookup(ctx, q).await()
            } else {
                // Reuse in-flight Saavn prefetch and race YouTube in parallel: never stall 2+ seconds on a slow Saavn mirror.
                val saavn = lookupSaavn(ctx, q)
                val youtube = if (knownYt == null) lookup(ctx, q) else null
                hit = withTimeoutOrNull(750L) { saavn.await() } ?: knownYt
                hit ?: youtube?.await() ?: withTimeoutOrNull(1_200L) { saavn.await() }
            }
        } finally { loading-- }
        if (stopped != stops) return true   // "stop" was said while searching
        lastQuery = q; lastId = id; lastNamed = named; lastAt = System.currentTimeMillis()
        // Nothing else was found: a bare search page would only start the refused video again.
        if (id == null && skippedFor == songKey(q)) return false
        Perf.log("song.id", android.os.SystemClock.elapsedRealtime() - t0, if (hit != null) "cached" else "searched")
        var ok = if (other == null) com.tarx.app.browser.TarxPlayer.play(ctx, id, q) || com.tarx.app.browser.TarxPlayer.startedLate(ctx, id, q)
        else withContext(Dispatchers.Main) { com.tarx.app.browser.TarxPlayer.stop(); openOutside(ctx, other, q, id) }
        var tried = id
        var tries = 0
        while (!ok && other == null && tried != null && tries++ < 2 && stopped == stops) {
            turnedDown[tried] = System.currentTimeMillis()
            val k = songKey(q)
            if (tried.startsWith("sv:")) {
                prefs(ctx).edit().remove("sv:$k").apply()
                pendingSaavn = null; pendingSaavnKey = ""
            } else {
                prefs(ctx).edit().remove(q).remove(k).apply()
                pending = null; pendingKey = ""
            }
            val next = cached(ctx, q)?.takeUnless { it == tried } ?: lookup(ctx, q).await()
            if (next == null || refused(next) || stopped != stops) break
            tried = next; lastId = next
            ok = com.tarx.app.browser.TarxPlayer.play(ctx, next, q) || com.tarx.app.browser.TarxPlayer.startedLate(ctx, next, q)
        }
        if (!ok) {
            val k = songKey(q)
            prefs(ctx).edit().remove(q).remove(k).remove("sv:$k").apply()   // never keep an id that did not play: search afresh next time
        }
        Perf.log("song.sound", android.os.SystemClock.elapsedRealtime() - t0, if (ok) "playing" else "failed")
        return ok
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("song_ids_v6", Context.MODE_PRIVATE)
    /** One entry however the name was spaced, punctuated or scripted: "Tum Hi Ho" and "tumhiho" are the same song. */
    private fun songKey(q: String) = NameKey.squash(NameKey.of(Roman.of(q))).ifEmpty { q }
    private fun cached(ctx: Context, q: String): String? = prefs(ctx).let { it.getString(songKey(q), null) ?: it.getString(q, null) }?.takeUnless { refused(it) }
    private fun cachedSaavn(ctx: Context, q: String): String? = prefs(ctx).getString("sv:${songKey(q)}", null)?.takeUnless { refused(it) }
    /** This song has been looked up before. */
    fun known(ctx: Context, q: String): Boolean = cached(ctx, q) != null || cachedSaavn(ctx, q) != null

    @Synchronized
    private fun lookupSaavn(ctx: Context, q: String): Deferred<String?> {
        val k = songKey(q)
        pendingSaavn?.let { if (pendingSaavnKey == k && !(it.isCompleted && cachedSaavn(ctx, q) == null)) return it }
        pendingSaavnKey = k
        return scope.async {
            val found = runCatching { com.tarx.app.browser.FastPlayer.findSaavn(ctx, q)?.takeUnless { refused(it) } }.getOrNull()
            if (found != null) prefs(ctx).edit().putString("sv:$k", found).apply()
            found
        }.also { pendingSaavn = it }
    }

    @Synchronized
    private fun lookup(ctx: Context, q: String): Deferred<String?> {
        pending?.let { if (pendingKey == q && !(it.isCompleted && cached(ctx, q) == null)) return it }
        pendingKey = q
        return race(ctx, q).also { pending = it }
    }

    /** The search API first; the results page joins after 0.5 s if there is still no id. First answer wins. */
    private fun race(ctx: Context, q: String): Deferred<String?> {
        val out = CompletableDeferred<String?>()
        val left = java.util.concurrent.atomic.AtomicInteger(2)
        fun source(wait: Long, find: () -> String?) = scope.launch {
            delay(wait)
            if (!out.isCompleted) runCatching(find).getOrNull()?.let {
                if (out.complete(it)) prefs(ctx).edit().putString(songKey(q), it).apply()   // a late answer must not replace the pick
            }
            if (left.decrementAndGet() == 0) out.complete(null)
        }
        // The API reads several results and picks; the bare results page only steps in if that is slow or finds nothing.
        val api = source(0L) { search((if (skippedFor == songKey(q)) identify(q) else null) ?: q, slow) }
        // the unranked page search starts at the same time, but gives the ranked one 0.6 s to answer before it is used
        scope.launch {
            val page = runCatching { searchHtml(q) }.getOrNull()
            if (page != null) {
                withTimeoutOrNull(600L) { api.join() }
                if (out.complete(page)) prefs(ctx).edit().putString(songKey(q), page).apply()
            }
            if (left.decrementAndGet() == 0) out.complete(null)
        }
        return out
    }

    private val slow = http.newBuilder().callTimeout(5, TimeUnit.SECONDS).build()

    private fun search(q: String, client: OkHttpClient = http): String? {
        val who = JSONObject().put("clientName", "WEB").put("clientVersion", "2.20261201.00.00")
            .put("hl", "en").put("gl", "IN")
        val body = JSONObject().put("context", JSONObject().put("client", who))
            .put("query", SongPick.term(q)).put("params", "EgIQAQ==") // videos only
        val req = Request.Builder().url("https://www.youtube.com/youtubei/v1/search?prettyPrint=false")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        return client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) null else best(q, JSONObject(r.body?.string().orEmpty()))
        }
    }

    /** For a remembered line: ask which song "<line> lyrics" is, and return that title. Null keeps the words as said. */
    private fun identify(q: String): String? = runCatching {
        if (q.split(' ').size < 4) return null
        val who = JSONObject().put("clientName", "WEB").put("clientVersion", "2.20261201.00.00").put("hl", "en").put("gl", "IN")
        val body = JSONObject().put("context", JSONObject().put("client", who)).put("query", "$q lyrics").put("params", "EgIQAQ==")
        val req = Request.Builder().url("https://www.youtube.com/youtubei/v1/search?prettyPrint=false")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val text = http.newCall(req).execute().use { it.body?.string().orEmpty() }
        var title: String? = null
        fun walk(n: Any?) {
            if (title != null) return
            if (n is JSONObject) {
                title = n.optJSONObject("videoRenderer")?.optJSONObject("title")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
                n.keys().forEach { walk(n.opt(it)) }
            } else if (n is JSONArray) for (i in 0 until n.length()) walk(n.opt(i))
        }
        walk(JSONObject(text).opt("contents"))
        Roman.of(title.orEmpty()).split('|', '-', '(', '[', ':').map {
            it.replace(Regex("(?i)\\b(lyrics?|lyrical|full|song|video|official|audio)\\b"), " ").replace(Regex("\\s+"), " ").trim()
        }.filter { it.isNotEmpty() }.take(2).joinToString(" ").takeIf { it.length > 2 }
    }.getOrNull()

    /** Second source: the first video in YouTube's own results page, read from its HTML. */
    private fun searchHtml(q: String): String? {
        val req = Request.Builder().url("https://www.youtube.com/results?sp=EgIQAQ%3D%3D&search_query=" + android.net.Uri.encode(SongPick.term(q)))
            .header("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/124.0 Safari/537.36")
            .header("Cookie", "SOCS=CAI")
            .header("Accept-Language", "en-IN,en;q=0.8").build()
        val html = slow.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null } ?: return null
        return Regex("\"videoRenderer\":\\{\"videoId\":\"([\\w-]{11})\"").findAll(html).map { it.groupValues[1] }.firstOrNull { !refused(it) }
    }

    /** Reads the first 12 videos; [SongPick] chooses among them. */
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
        fun plain(v: JSONObject, k: String) = v.optJSONObject(k)?.optString("simpleText").orEmpty()
        return SongPick.best(q, found.mapNotNull { v ->
            val id = v.optString("videoId")
            if (id.isBlank() || refused(id)) return@mapNotNull null
            titles[id] = text(v, "title")
            SongPick.Video(
                id, text(v, "title"), text(v, "ownerText"),
                plain(v, "viewCountText").filter { it.isDigit() }.toLongOrNull() ?: 0L,
                plain(v, "lengthText").split(':').fold(0) { t, p -> t * 60 + (p.toIntOrNull() ?: 0) },
                v.optJSONArray("ownerBadges")?.toString()?.contains("VERIFIED") == true,
            )
        })
    }
}
