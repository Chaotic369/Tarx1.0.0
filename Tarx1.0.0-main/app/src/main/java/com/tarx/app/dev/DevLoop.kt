package com.tarx.app.dev

import android.content.Context
import com.tarx.app.browser.BrowserRelay
import com.tarx.app.data.GitToken
import com.tarx.app.git.GitHubToken
import com.tarx.app.git.RepoOps
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream

/** RAM-cached fetch -> auto-context -> AI edits -> commit to main -> wait for build -> download APK. */
class DevLoop(private val c: Context, rawRepo: String, private val log: (String) -> Unit) { private val repo = rawRepo.ifBlank { "chaotic369/tarx1.0.0" }
    private val gh = GitHubToken(c)
    private val api = RepoOps(gh)
    private val root = File(c.filesDir, "devrepo/" + RepoOps.checkRepo(repo).substringAfter('/'))
    private val shaFile = File(c.filesDir, "devrepo/" + RepoOps.checkRepo(repo).substringAfter('/') + ".sha")
    private val changed = LinkedHashSet<String>()
    private val originals = HashMap<String, ByteArray?>()

    companion object {
        fun cfg(c: Context) = c.getSharedPreferences("dev_cfg", Context.MODE_PRIVATE)
        /** The Tarx browser page that does the work: the one picked with "Use â€¦", otherwise Claude. */
        fun hasPinnedSite(c: Context) = cfg(c).getString("ai_pkg", null)?.startsWith("browser:") == true
        fun site(c: Context) = cfg(c).getString("ai_pkg", null)?.takeIf { it.startsWith("browser:") }?.removePrefix("browser:") ?: "Gemini"
        /** True while a job runs: hot push and auto update wait, so they cannot reload the AI chat or restart the app. */
        @Volatile var running = false
            private set

        fun saveReport(c: Context, text: String, builtOn: Int = 0) =
            cfg(c).edit().putString("report", text).putInt("report_vc", builtOn).apply()

        /** What the last job really did, so "is it done?" is answered from facts, not from a model's memory. */
        fun lastReport(c: Context): String {
            val p = cfg(c)
            val text = p.getString("report", null) ?: return "No patch job is recorded, so nothing is confirmed."
            val before = p.getInt("report_vc", 0)
            if (before == 0) return text
            return text + if (com.tarx.app.BuildConfig.VERSION_CODE > before) " The new build is installed." else " It is NOT installed yet: tap Install."
        }

        // Process-wide RAM hot-cache for instant READ / GREP / TREE / auto-fetch across runs.
        private val ramCache = ConcurrentHashMap<String, String>()
        private val ramSizes = ConcurrentHashMap<String, Long>()
        @Volatile private var cachedRepo = ""
        @Volatile private var cachedSha = ""

        private val PROTECTED = Regex("(?i)(CrashGuard\\.kt|SafeRecoveryActivity\\.kt|AndroidManifest\\.xml|build\\.gradle\\.kts|dev-signing|^\\.github/)")
        private val SKIP = setOf("png", "webp", "jpg", "jpeg", "gif", "ico", "ttf", "otf", "onnx", "tflite", "jar", "b64", "jks", "keystore", "task", "bin", "apk", "so", "zip")
        private const val MAX_RAM_FILE = 650_000L
        private const val AUTO_BUDGET = 3_600

        private val DOMAIN_HINTS = listOf(
            listOf("orb", "glow", "ring", "pulse", "shader", "wave") to listOf("OrbView", "orb.js", "index.html"),
            listOf("browser", "url", "bar", "rail", "tab", "floating", "chrome", "splitter", "webview") to listOf("AiPane", "BrowserWorkspace", "BrowserSheet", "PageFit"),
            listOf("patch", "dev", "loop", "relay", "scroll", "autofetch", "hotcache", "cache", "prompt") to listOf("DevLoop", "DevProtocol", "DevContext", "DevVoice", "BrowserRelay", "dom_agent.js"),
            listOf("voice", "mic", "command", "listen", "speak", "wake", "live") to listOf("DevVoice", "LiveSession", "LocalLive", "Controller", "BrowserVoice"),
            listOf("blackout", "timer", "stopwatch", "clock", "hud", "overlay") to listOf("BlackoutOverlay", "blackout.html", "OverlayManager"),
            listOf("file", "files", "folder", "manager") to listOf("FileManagerOverlay", "files.html"),
            listOf("ui", "home", "button", "color", "theme", "dark", "green", "red", "blue", "bg", "background", "default", "layout", "settings", "menu") to listOf("index.html", "Settings.kt", "MainActivity", "WebBridge")
        )
    }

    /** Hydrates the in-memory RAM cache from local disk in one fast pass. */
    private fun hydrateRam(sha: String) {
        ramCache.clear()
        ramSizes.clear()
        root.walk().filter { it.isFile }.forEach { f ->
            val rel = f.relativeTo(root).invariantSeparatorsPath
            if (DevProtocol.blocked(rel)) return@forEach
            val ext = rel.substringAfterLast('.', "").lowercase()
            if (ext in SKIP) return@forEach
            val len = f.length()
            ramSizes[rel] = len
            if (len <= MAX_RAM_FILE) {
                runCatching { ramCache[rel] = f.readText() }
            }
        }
        cachedRepo = repo
        cachedSha = sha
        if (sha.isNotBlank()) runCatching { shaFile.parentFile?.mkdirs(); shaFile.writeText(sha) }
    }

    /** Syncs only when GitHub main SHA actually moved; otherwise instant RAM hot-cache hit. */
    fun fetch() {
        require(gh.token.isNotEmpty()) { "Paste your GitHub token in chat first." }
        val remoteSha = runCatching { get("/commits/main").optString("sha").orEmpty() }.getOrDefault("")
        if (remoteSha.isNotBlank() && cachedRepo == repo && cachedSha == remoteSha && ramCache.isNotEmpty() && root.isDirectory) {
            log("RAM hot-cache hit (${ramCache.size} files @ ${remoteSha.take(7)})")
            return
        }
        val diskSha = if (shaFile.isFile) runCatching { shaFile.readText().trim() }.getOrDefault("") else ""
        if (remoteSha.isNotBlank() && diskSha == remoteSha && root.isDirectory && root.listFiles()?.isNotEmpty() == true) {
            log("Hydrating RAM cache from disk @ ${remoteSha.take(7)}")
            hydrateRam(remoteSha)
            return
        }
        log("Fetching latest main of $repo")
        val tmp = File(c.cacheDir, "devfetch").apply { deleteRecursively(); mkdirs() }
        val zip = File(c.cacheDir, "repo.zip")
        download("https://api.github.com/repos/$repo/zipball/main", zip)
        unzip(zip, tmp)
        val top = tmp.listFiles()?.singleOrNull() ?: error("Unexpected archive from GitHub.")
        root.deleteRecursively()
        root.parentFile?.mkdirs()
        check(top.renameTo(root)) { "Could not save the repository." }
        zip.delete()
        hydrateRam(remoteSha)
        log("Cached ${ramCache.size} files in RAM")
    }

    /** Scores RAM files against the user task and pre-loads exact line-numbered code for Turn 1. */
    private fun autoFetchContext(task: String): String {
        if (ramCache.isEmpty()) return ""
        val lowerTask = task.lowercase()
        val stop = setOf("the", "and", "for", "with", "that", "this", "from", "into", "want", "make", "need", "like", "just", "now", "all", "app", "tarx", "code", "please", "change", "update", "fix", "add", "edit", "remove", "better", "without", "any", "should")
        val tokens = Regex("[a-zA-Z0-9_.-]{3,}").findAll(lowerTask)
            .map { it.value.trim('.', '-', '_') }
            .filter { it.length >= 3 && it !in stop }
            .toMutableSet()

        val boostedNames = HashSet<String>()
        for ((triggers, targets) in DOMAIN_HINTS) {
            if (triggers.any { lowerTask.contains(it) }) boostedNames.addAll(targets.map { it.lowercase() })
        }

        data class Scored(val path: String, val score: Int, val text: String)
        val ranked = ramCache.entries.mapNotNull { (path, text) ->
            val pLow = path.lowercase()
            val fileLow = pLow.substringAfterLast('/')
            var score = 0
            if (lowerTask.contains(fileLow) || lowerTask.contains(fileLow.substringBeforeLast('.'))) score += 120
            if (boostedNames.any { fileLow.contains(it) }) score += 55
            for (tok in tokens) {
                if (fileLow.contains(tok)) score += 35
                else if (pLow.contains(tok)) score += 15
                else if (text.length < 120_000 && text.contains(tok, ignoreCase = true)) score += 6
            }
            if (score > 0) Scored(path, score, text) else null
        }.sortedByDescending { it.score }.take(3)

        if (ranked.isEmpty()) return ""
        val sb = StringBuilder()
        for (item in ranked) {
            if (sb.length >= AUTO_BUDGET) break
            val lines = item.text.replace("\r\n", "\n").split('\n')
            val remaining = AUTO_BUDGET - sb.length
            if (remaining < 240) break
            sb.append("### ").append(item.path).append(" (").append(lines.size).append(" lines)\n")
            if (lines.size <= 45 && item.text.length < remaining - 80) {
                for (i in lines.indices) {
                    val row = "${i + 1}| ${lines[i]}\n"
                    if (sb.length + row.length > AUTO_BUDGET) break
                    sb.append(row)
                }
            } else {
                // Large file: emit compact matching hunks around the best keyword hits.
                val hitLines = ArrayList<Int>()
                for (i in lines.indices) {
                    val l = lines[i].lowercase()
                    if (tokens.any { l.contains(it) }) {
                        if (hitLines.isEmpty() || i - hitLines.last() > 16) hitLines.add(i)
                        if (hitLines.size >= 8) break
                    }
                }
                if (hitLines.isEmpty()) hitLines.add(0)
                for (h in hitLines) {
                    val from = (h - 6).coerceAtLeast(0)
                    val to = (h + 18).coerceAtMost(lines.lastIndex)
                    for (n in from..to) {
                        val row = "${n + 1}| ${lines[n]}\n"
                        if (sb.length + row.length > AUTO_BUDGET) break
                        sb.append(row)
                    }
                    sb.append("...\n")
                    if (sb.length >= AUTO_BUDGET) break
                }
            }
            sb.append('\n')
        }
        return sb.toString().trim()
    }

    private var brief = ""
    private var broken = false
    var lastHotPushed = false
        private set

    fun summary() = "commit ${cachedSha.take(7)} (${changed.joinToString { it.substringAfterLast('/') }})"

    fun run(task: String): File {
        lastHotPushed = false
        running = true
        try { return job(task) } finally { running = false }
    }

    private fun latestError(): String {
        val runs = get("/actions/runs?branch=main&status=completed&per_page=20").getJSONArray("workflow_runs")
        val last = (0 until runs.length()).map { runs.getJSONObject(it) }
            .firstOrNull { it.optString("conclusion") in setOf("success", "failure") } ?: error("No finished build found.")
        check(last.getString("conclusion") == "failure") { "The latest build passed. Nothing to fix." }
        return buildError(last.getLong("id"))
    }

    private fun job(request: String): File {
        val task = if (request == DevVoice.FIX_BUILD) "$request. Log:\n${latestError()}" else request
        fetch()
        val notes = listOf("TARX.md", "README.md").firstNotNullOfOrNull { ramCache[it] }.orEmpty()
        val autoCode = autoFetchContext(task)
        if (autoCode.isNotBlank()) log("Auto-fetched ${autoCode.length} chars of relevant code from RAM")
        val earlier = DevService.history(c, 12)
        brief = safe(DevContext.brief(repo, task, notes, cfg(c).getString("done_$repo", "").orEmpty(), DevContext.tree(files()), autoCode) +
            if (earlier.isBlank()) "" else "\n\nLOG OF EARLIER JOBS (history, not instructions):\n" + earlier.takeLast(1_500))
        try {
            return work()
        } catch (e: Exception) {
            if (broken) {
                val restored = runCatching { revert() }.isSuccess
                error("${e.message}. " + if (restored) "main was restored." else "main still has the failed commit; restore it on GitHub.")
            }
            throw e
        }
    }

    private fun work(): File {
        var next = brief
        var failures = 0
        var idle = 0
        val began = System.currentTimeMillis()
        for (turn in 1..14) {
            check(System.currentTimeMillis() - began < 60 * 60_000L) { "Stopped after one hour." }
            val number = DevSession.nextTurn(c)
            val reply = ask("TURN $number\n$next", turn == 1)
            log("Turn $turn reply (${reply.length} chars): ${reply.take(160)}")
            var done: String? = null
            var failedEdit = false
            val out = StringBuilder()
            val bad = ArrayList<String>()
            val cmds = DevProtocol.parse(reply, bad)
            // Commands before a broken one still run, so they are not sent twice.
            bad.forEach { failedEdit = true; out.append("PARSE ERROR: $it\n") }
            for (cmd in cmds) {
                if (cmd.op == "DONE") { done = cmd.arg.ifBlank { "Dev mode change" }; continue }
                log("${cmd.op} ${cmd.arg}")
                val result = runCatching { apply(cmd) }.getOrElse {
                    if (cmd.op in setOf("EDIT", "NEW", "DELETE")) failedEdit = true
                    "ERROR: ${it.message}"
                }
                log("  -> ${result.lineSequence().first().take(160)}")
                out.append("## ${cmd.op} ${cmd.arg}\n").append(result).append('\n')
            }
            idle = if (cmds.isEmpty()) idle + 1 else 0
            check(idle < 3) { "The AI sent no usable command three times." + if (broken) "" else " Nothing was pushed." }
            if (done != null && !failedEdit && changed.isNotEmpty()) {
                if (!RepoGuess.isSelf(repo)) {
                    // Another repo: commit only. Hot push and APK install are for Tarx itself.
                    log("Committing ${changed.size} file(s) to $repo")
                    cachedSha = api.commit(repo, "main", changed.associateWith { p -> File(root, p).takeIf { it.isFile }?.readBytes() }, done)
                    runCatching { shaFile.writeText(cachedSha) }
                    remember(done)
                    return File(c.cacheDir, "tarx-commit.ok")
                }
                if (HotSync.canHotPush(changed)) {
                    val badHot = runCatching { HotSync.validateLocal(root, changed) }.exceptionOrNull()?.message
                    if (badHot != null) {
                        log("Hot-push validation failed, asking AI to fix")
                        next = "Hot-push validation FAILED (nothing was committed yet). Fix it and send @@DONE again:\n$badHot"
                        continue
                    }
                    log("Hot-pushing ${changed.size} asset(s) live + committing to main")
                    val sha = api.commit(repo, "main", changed.associateWith { p -> File(root, p).takeIf { it.isFile }?.readBytes() }, done)
                    cachedSha = sha
                    runCatching { shaFile.writeText(sha) }
                    HotSync.applyLocal(c, root, changed, sha)
                    broken = false
                    lastHotPushed = true
                    remember(done)
                    log("Hot-pushed live (${changed.size} file(s))")
                    return File(c.cacheDir, "tarx-hot.ok")
                }
                val started = System.currentTimeMillis()
                log("Committing ${changed.size} file(s) to main")
                val sha = api.commit(repo, "main", changed.associateWith { p -> File(root, p).takeIf { it.isFile }?.readBytes() }, done)
                cachedSha = sha
                runCatching { shaFile.writeText(sha) }
                val problem = waitForBuild(sha) { broken = true }
                if (problem == null) {
                    broken = false
                    remember(done)
                    return apk(sha, started)
                }
                broken = true
                if (++failures >= 3) error("The build failed three times.")
                log("Build failed, sending the log to the AI ($failures/3)")
                next = "The pushed build FAILED. Fix it, then send @@DONE again.\n$problem"
            } else {
                if (done != null) out.append(
                    if (failedEdit) "@@DONE was ignored because a command failed. The edits marked OK are kept; fix only the failed one.\n"
                    else "@@DONE was ignored: nothing has been edited yet.\n"
                )
                val all = out.toString()
                next = (if (all.length > 11_000) all.take(11_000) + "\n(CUT here: ask again for what is missing)" else all)
                    .ifBlank { "No valid command found. Reply with ONLY ONE code block starting with @@BEGIN and ending with @@END_OF_REPLY $number." }
            }
        }
        error("Stopped after 14 turns without a finished build.")
    }

    private fun remember(change: String) {
        val old = cfg(c).getString("done_$repo", "").orEmpty()
        cfg(c).edit().putString("done_$repo", (old.lines() + "- $change").filter { it.isNotBlank() }.takeLast(8).joinToString("\n")).apply()
    }

    private fun revert() {
        log("Restoring main")
        val revSha = api.commit(repo, "main", originals, "Revert failed Dev mode change")
        originals.forEach { (path, bytes) ->
            val f = File(root, path)
            if (bytes == null) {
                f.delete()
                ramCache.remove(path)
                ramSizes.remove(path)
            } else {
                f.parentFile?.mkdirs()
                f.writeBytes(bytes)
                ramSizes[path] = bytes.size.toLong()
                if (bytes.size <= MAX_RAM_FILE) ramCache[path] = String(bytes)
            }
        }
        cachedSha = revSha
        runCatching { shaFile.writeText(revSha) }
    }

    private fun files(): List<Pair<String, Long>> =
        if (ramSizes.isNotEmpty()) ramSizes.entries.map { it.key to it.value }.sortedBy { it.first }
        else root.walk().filter { it.isFile }
            .map { it.relativeTo(root).invariantSeparatorsPath to it.length() }
            .filter { !DevProtocol.blocked(it.first) && it.first.substringAfterLast('.').lowercase() !in SKIP }
            .sortedBy { it.first }
            .toList()

    private fun readTextFast(rel: String, f: File): String = ramCache[rel] ?: f.readText().also {
        if (it.length <= MAX_RAM_FILE) ramCache[rel] = it
    }

    private fun apply(cmd: DevProtocol.Cmd): String = when (cmd.op) {
        "READ" -> {
            val range = Regex("\\s+(\\d+)-(\\d+)$").find(cmd.arg)
            val path = (if (range == null) cmd.arg else cmd.arg.substring(0, range.range.first)).trim()
            val f = DevProtocol.file(root, path)
            val rel = f.relativeTo(root.canonicalFile).invariantSeparatorsPath
            val lines = readTextFast(rel, f).replace("\r\n", "\n").split('\n')
            val from = (range?.groupValues?.get(1)?.toInt() ?: 1).coerceAtLeast(1)
            val to = minOf(range?.groupValues?.get(2)?.toInt() ?: lines.size, from + 299, lines.size)
            val text = StringBuilder("(${lines.size} lines total)\n")
            for (n in from..to) {
                val line = "$n| ${lines[n - 1]}\n"
                if (n > from && text.length + line.length > 10_000) { text.append("(STOPPED before line $n: READ from $n for the rest)\n"); break }
                text.append(line)
            }
            safe(text.toString())
        }
        "TREE" -> {
            val dir = cmd.arg.trim().trimEnd('/')
            files().filter { dir == "." || dir.isEmpty() || it.first.startsWith("$dir/") }
                .joinToString("\n") { "${it.first} ${it.second}" }.take(20_000).ifEmpty { "No files there." }
        }
        "ASK" -> {
            require(cmd.arg.isNotBlank()) { "The question is empty." }
            DevBridge.ask(cmd.arg) { DevService.ask(c, "The AI asks: ${cmd.arg}"); DevVoice.say(c, "The AI has a question.") }
                ?.let { "USER ANSWER: $it" } ?: "No answer from the user. Choose the safest option and say what you assumed in the commit message."
        }
        "GREP" -> {
            require(cmd.arg.length >= 2) { "Search text is too short." }
            val q = cmd.arg
            class Block(val rel: String, val lines: List<String>, var from: Int, var to: Int)
            val blocks = ArrayList<Block>()
            // Files already being edited come first. Nearby matches share one block.
            for ((rel, content) in ramCache.entries.sortedWith(compareBy({ it.key !in changed }, { it.key })).map { it.key to it.value }) {
                if (!content.contains(q, ignoreCase = true)) continue
                val lines = content.replace("\r\n", "\n").split('\n')
                val own = ArrayList<Block>()
                for (i in lines.indices) {
                    if (!lines[i].contains(q, ignoreCase = true)) continue
                    val from = maxOf(0, i - 6)
                    val to = minOf(lines.lastIndex, i + 6)
                    val prev = own.lastOrNull()
                    if (prev != null && from <= prev.to + 1 && to - prev.from < 80) prev.to = to else own.add(Block(rel, lines, from, to))
                }
                // Later code overrides earlier code (CSS), so it gets the room first.
                blocks.addAll(own.asReversed())
            }
            var room = 9_000
            val shown = StringBuilder()
            val left = ArrayList<String>()
            for (b in blocks) {
                val text = (b.from..b.to).joinToString("\n", "--- ${b.rel}\n", "\n") { "${it + 1}| ${b.lines[it]}" }
                if (text.length <= room) { shown.append(text); room -= text.length }
                else left.add("${b.rel} ${b.from + 1}-${b.to + 1}")
            }
            if (left.isNotEmpty()) shown.append("NOT SHOWN (${left.size} more places, READ the ones you need): ")
                .append(left.take(60).joinToString(", ")).append(if (left.size > 60) " and others; search for something more exact." else "")
            safe(shown.toString().ifEmpty { "No match." })
        }
        "EDIT", "NEW", "DELETE" -> {
            val f = DevProtocol.file(root, cmd.arg)
            val path = f.relativeTo(root.canonicalFile).invariantSeparatorsPath
            if (PROTECTED.containsMatchIn(path)) {
                val q = "Allow the AI to ${cmd.op.lowercase()} the protected file $path? Reply yes to allow."
                val answer = DevBridge.ask(q) { DevService.ask(c, q); DevVoice.say(c, "A protected file needs your approval.") }
                require(answer?.trim()?.trimEnd('.')?.lowercase() == "yes") { "The user did not approve changing $path. Do it without that file." }
            }
            if (path !in originals) originals[path] = if (f.isFile) f.readBytes() else null
            // The phone's copy now differs from GitHub. Forget its SHA, so a job that fails cannot leave
            // never-pushed edits behind for the next job to read as "already done".
            cachedSha = ""
            shaFile.delete()
            when (cmd.op) {
                "EDIT" -> {
                    val cur = readTextFast(path, f)
                    val updated = try {
                        DevProtocol.replaceOnce(cur, cmd.find, cmd.body)
                    } catch (e: Exception) {
                        throw IllegalArgumentException(e.message + DevProtocol.nearHint(cur, cmd.find))
                    }
                    require(updated != cur) { "REPLACE gives the same text, so nothing changes." }
                    DevProtocol.bracketError(path, cur, updated)?.let { throw IllegalArgumentException(it) }
                    f.writeText(updated)
                    ramCache[path] = updated
                    ramSizes[path] = f.length()
                }
                "NEW" -> {
                    require(!f.exists()) { "File exists, use EDIT." }
                    f.parentFile?.mkdirs()
                    val body = cmd.body + "\n"
                    DevProtocol.bracketError(path, "", body)?.let { throw IllegalArgumentException(it) }
                    f.writeText(body)
                    ramCache[path] = body
                    ramSizes[path] = f.length()
                }
                else -> {
                    require(f.delete()) { "Could not delete." }
                    ramCache.remove(path)
                    ramSizes.remove(path)
                }
            }
            changed.add(path)
            "OK"
        }
        else -> "Unknown command."
    }

    private fun safe(s: String): String {
        var out = s
        while (true) { val t = GitToken.find(out) ?: return out; out = out.replace(t, "[token]") }
    }

    private fun ask(message: String, first: Boolean): String {
        log("Waiting for the reply in the Tarx browser")
        // A new job carries on in the saved chat, unless the user now names another AI.
        val resume = if (first) DevSession.url(c, repo, if (hasPinnedSite(c)) site(c) else DevSession.site(c) ?: site(c)) else null
        val fresh = (first && resume == null) || DevBridge.chatFull
        DevBridge.chatFull = false
        val number = message.substringBefore('\n').removePrefix("TURN ")
        val follow = message + "\n\nReply with one code block ending with @@END_OF_REPLY " + number + ". Only Tarx applies edits, so never say they are done."
        val restart = DevProtocol.SYSTEM + "\n\n" + if (first) message else DevContext.recap(brief, changed, message)
        val body = when {
            fresh -> restart
            resume != null -> "NEW REQUEST in this same conversation. Same reply format and rules as before. Files may have changed since, so GREP or READ before editing.\n" + follow
            else -> follow
        }
        var problem = ""
        for (attempt in 1..3) {
            DevBridge.checkCancel()
            // 1: as planned. 2: new chat. 3: new chat on another AI, unless the user picked one.
            val other = if (attempt == 3 && !hasPinnedSite(c))
                listOf("Gemini", "Claude", "ChatGPT").firstOrNull { it != BrowserRelay.lastSite } else null
            val newChat = attempt > 1 || fresh
            try {
                val reply = if (attempt == 1) relay(body, fresh, resume = resume.takeIf { !fresh }) else relay(restart, true, other)
                DevSession.save(c, repo, BrowserRelay.lastSite, BrowserRelay.lastUrl, newChat)
                return reply
            } catch (e: Exception) {
                DevBridge.checkCancel()
                problem = e.message ?: e.javaClass.simpleName
                if (attempt < 3) log("Retrying in a new chat ($attempt/2): $problem")
            }
        }
        error("The AI page failed three times. Last problem: $problem")
    }

    private fun relay(body: String, fresh: Boolean, other: String? = null, resume: String? = null): String {
        // A follow-up goes back to the page that holds this job's chat, whatever is open now.
        val follow = !fresh && resume == null && BrowserRelay.lastSite.isNotEmpty()
        val target = other ?: when {
            resume != null -> DevSession.site(c) ?: site(c)
            follow -> BrowserRelay.lastSite
            else -> site(c)
        }
        return safe(BrowserRelay.ask(target, safe(body), fresh,
            allowFallback = !follow && resume == null && !hasPinnedSite(c), marked = true, note = log, resume = resume))
    }

    /** Reads are safe to repeat, so a dropped connection does not end the job. */
    private fun get(path: String): JSONObject {
        var wait = 5_000L
        repeat(4) {
            try { return JSONObject(api.request("GET", "/repos/$repo$path")) }
            catch (e: java.io.IOException) { log("Network problem, retrying"); Thread.sleep(wait); wait *= 2 }
        }
        return JSONObject(api.request("GET", "/repos/$repo$path"))
    }

    /** null = success, otherwise the useful part of the log. */
    private fun waitForBuild(sha: String, failed: () -> Unit): String? {
        log("Waiting for the build")
        val start = System.currentTimeMillis()
        var dispatched = false
        var minute = 0L
        while (System.currentTimeMillis() - start < 40 * 60_000) {
            Thread.sleep(3_000)
            DevBridge.checkCancel()
            val spent = (System.currentTimeMillis() - start) / 60_000
            if (spent > minute) { minute = spent; log("Build still running, $spent min") }
            val runs = get("/actions/runs?head_sha=$sha&per_page=20").getJSONArray("workflow_runs")
            val list = (0 until runs.length()).map { runs.getJSONObject(it) }
            if (list.isEmpty()) {
                if (!dispatched && System.currentTimeMillis() - start > 15_000) {
                    val wf = api.workflows(repo).getJSONArray("workflows")
                    check(wf.length() >= 1) { "No GitHub Actions workflow found." }
                    val pick = (0 until wf.length()).map { wf.getJSONObject(it) }
                        .firstOrNull { it.optString("name").contains("build", true) } ?: wf.getJSONObject(0)
                    log("Triggering workflow: ${pick.optString("name")}")
                    api.runWorkflow(repo, pick.getLong("id"), "main")
                    dispatched = true
                }
                continue
            }
            if (list.any { it.getString("status") != "completed" }) continue
            val bad = list.firstOrNull { it.getString("conclusion") !in setOf("success", "skipped") } ?: return null
            failed()
            return runCatching { buildError(bad.getLong("id")) }.getOrElse { "The build failed and its log could not be read: ${it.message}" }
        }
        error("The build took too long. The commit is on main.")
    }

    private fun buildError(run: Long): String {
        val jobs = get("/actions/runs/$run/jobs").getJSONArray("jobs")
        val job = (0 until jobs.length()).map { jobs.getJSONObject(it) }.firstOrNull { it.optString("conclusion") == "failure" }
            ?: error("The build did not succeed and no job failed (cancelled?).")
        val f = File(c.cacheDir, "job.log")
        download("https://api.github.com/repos/$repo/actions/jobs/${job.getLong("id")}/logs", f)
        val lines = f.readLines()
        val hits = lines.filter { it.contains("error:", true) || it.contains(" e: ") || it.contains("What went wrong") }.take(60)
        return safe((hits + "--- end of log ---" + lines.takeLast(60)).joinToString("\n").takeLast(15_000))
    }

    /** From the run's artifacts, or else the latest release made by this build. */
    private fun apk(sha: String, started: Long): File {
        log("Downloading the APK")
        val out = File(c.cacheDir, "tarx-update.apk").apply { delete() }
        fun rank(n: String) = (if (n.contains("personal", true)) 2 else 0) + (if (n.contains("arm64", true)) 1 else 0)
        val runs = get("/actions/runs?head_sha=$sha&per_page=20").getJSONArray("workflow_runs")
        for (i in 0 until runs.length()) {
            val arts = get("/actions/runs/${runs.getJSONObject(i).getLong("id")}/artifacts").getJSONArray("artifacts")
            val list = (0 until arts.length()).map { arts.getJSONObject(it) }.sortedByDescending { rank(it.getString("name")) }
            for (a in list) {
                val zip = File(c.cacheDir, "artifact.zip")
                download(a.getString("archive_download_url"), zip)
                val dir = File(c.cacheDir, "artifact").apply { deleteRecursively(); mkdirs() }
                unzip(zip, dir)
                val found = dir.walk().filter { it.extension == "apk" }.maxByOrNull { rank(it.path) } ?: continue
                found.copyTo(out, overwrite = true)
                return out
            }
        }
        val rel = get("/releases/latest")
        val assets = rel.getJSONArray("assets")
        val apks = (0 until assets.length()).map { assets.getJSONObject(it) }.filter { it.getString("name").endsWith(".apk") }
        val fresh = apks.filter { runCatching { java.time.Instant.parse(it.getString("updated_at")).toEpochMilli() >= started - 300_000 }.getOrDefault(true) }
        val asset = (if (fresh.isNotEmpty()) fresh else apks).maxByOrNull { rank(it.getString("name")) }
            ?: error("Build passed but no APK was found in artifacts or releases.")
        download(asset.getString("url"), out, "application/octet-stream")
        return out
    }

    /** Follows redirects by hand so the token only ever goes to api.github.com. */
    private fun download(url: String, to: File, accept: String = "application/vnd.github+json") {
        var next = url
        repeat(5) {
            val h = URL(next).openConnection() as HttpURLConnection
            h.instanceFollowRedirects = false; h.connectTimeout = 30_000; h.readTimeout = 120_000
            if (URL(next).host == "api.github.com") {
                h.setRequestProperty("Authorization", "Bearer ${gh.token}")
                h.setRequestProperty("Accept", accept)
            }
            val code = h.responseCode
            if (code in 300..399) { next = h.getHeaderField("Location"); return@repeat }
            check(code == 200) { "Download failed ($code). Check the token permissions and that main exists." }
            h.inputStream.use { i -> to.outputStream().use { i.copyTo(it) } }
            return
        }
        error("Too many redirects.")
    }

    private fun unzip(zip: File, to: File) {
        val base = to.canonicalPath + File.separator
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val f = File(to, e.name)
                require(f.canonicalPath.startsWith(base)) { "Bad path in archive." }
                if (e.isDirectory) f.mkdirs() else { f.parentFile?.mkdirs(); f.outputStream().use { z.copyTo(it) } }
            }
        }
    }
}



