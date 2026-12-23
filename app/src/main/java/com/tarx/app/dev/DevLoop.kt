package com.tarx.app.dev

import android.content.Context
import com.tarx.app.browser.BrowserRelay
import com.tarx.app.data.GitToken
import com.tarx.app.data.SettingsRepo
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import com.tarx.app.git.GitHubToken
import com.tarx.app.git.RepoOps
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/** fetch -> AI reads and edits -> commit to main -> wait for the build -> download the APK. Blocking: run off the main thread. */
class DevLoop(private val c: Context, private val repo: String, private val forceApi: Boolean = false, private val log: (String) -> Unit) {
    private val gh = GitHubToken(c)
    private val api = RepoOps(gh)
    private val root = File(c.filesDir, "devrepo/" + RepoOps.checkRepo(repo).substringAfter('/'))
    private val changed = LinkedHashSet<String>()
    private val originals = HashMap<String, ByteArray?>()

    companion object {
        fun cfg(c: Context) = c.getSharedPreferences("dev_cfg", Context.MODE_PRIVATE)
        /** The Tarx browser page that does the work: the one picked with "Use …", otherwise Claude. */
        fun site(c: Context) = cfg(c).getString("ai_pkg", null)?.takeIf { it.startsWith("browser:") }?.removePrefix("browser:") ?: "Claude"
        /** True while a job runs: hot push and auto update wait, so they cannot reload the AI chat or restart the app. */
        @Volatile var running = false
            private set
        private val PROTECTED = Regex("(?i)(CrashGuard\\.kt|SafeRecoveryActivity\\.kt|AndroidManifest\\.xml|build\\.gradle\\.kts|dev-signing|^\\.github/|DevLoop\\.kt|DevProtocol\\.kt|HotSync\\.kt|AppUpdater\\.kt|GitHubFetch\\.kt|InstallReceiver\\.kt|BrowserRelay\\.kt)")
        private val SKIP = setOf("png", "webp", "jpg", "ttf", "onnx", "tflite", "jar", "b64", "jks", "task", "bin")
    }

    /** Replaces any local copy of the same name with the latest main. */
    fun fetch() {
        require(gh.token.isNotEmpty()) { "Add a GitHub token first." }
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
    }

    private var brief = ""
    private var broken = false

    fun run(task: String): File {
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
        val notes = listOf("TARX.md", "README.md").map { File(root, it) }.firstOrNull { it.isFile }?.readText().orEmpty()
        brief = safe(DevContext.brief(repo, task, notes, cfg(c).getString("done_$repo", "").orEmpty(), DevContext.tree(files())))
        try {
            return work()
        } catch (e: Exception) {
            // Whatever went wrong (no reply, network, user gone), never leave a build we broke on main.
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
        for (turn in 1..60) {
            val reply = ask(next, turn == 1)
            var done: String? = null
            var failedEdit = false
            val out = StringBuilder()
            val cmds = try { DevProtocol.parse(reply) } catch (e: Exception) { failedEdit = true; out.append(e.message); emptyList() }
            for (cmd in cmds) {
                if (cmd.op == "DONE") { done = cmd.arg.ifBlank { "Dev mode change" }; continue }
                log("${cmd.op} ${cmd.arg}")
                val result = runCatching { apply(cmd) }.getOrElse { if (cmd.op in setOf("EDIT", "NEW", "DELETE")) failedEdit = true; "ERROR: ${it.message}" }
                out.append("## ${cmd.op} ${cmd.arg}\n").append(result).append('\n')
            }
            idle = if (cmds.isEmpty()) idle + 1 else 0
            check(idle < 3) { "The AI sent no usable command three times." + if (broken) "" else " Nothing was pushed." }
            if (done != null && !failedEdit && changed.isNotEmpty()) {
                val started = System.currentTimeMillis()
                log("Committing ${changed.size} file(s) to main")
                val sha = api.commit(repo, "main", changed.associateWith { p -> File(root, p).takeIf { it.isFile }?.readBytes() }, done)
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
                if (done != null) out.append(if (failedEdit) "@@DONE was ignored because a command failed. The edits marked OK are kept; fix only the failed one.\n"
                    else "@@DONE was ignored: nothing has been edited yet.\n")
                val all = out.toString()
                next = (if (all.length > 60_000) all.take(60_000) + "\n(CUT here: ask again for what is missing)" else all)
                    .ifBlank { "No valid command found. Reply with the @@ commands inside one code block, or @@ASK your question." }
            }
        }
        error("Stopped after 60 turns without a finished build.")
    }

    private fun remember(change: String) {
        val old = cfg(c).getString("done_$repo", "").orEmpty()
        cfg(c).edit().putString("done_$repo", (old.lines() + "- $change").filter { it.isNotBlank() }.takeLast(8).joinToString("\n")).apply()
    }

    private fun revert() {
        log("Restoring main")
        api.commit(repo, "main", originals, "Revert failed Dev mode change")
    }

    private fun files() = root.walk().filter { it.isFile }
        .map { it.relativeTo(root).invariantSeparatorsPath to it.length() }
        .filter { !DevProtocol.blocked(it.first) && it.first.substringAfterLast('.') !in SKIP }
        .toList()

    private fun apply(cmd: DevProtocol.Cmd): String = when (cmd.op) {
        "READ" -> {
            val range = Regex("\\s+(\\d+)-(\\d+)$").find(cmd.arg)
            val path = if (range == null) cmd.arg else cmd.arg.substring(0, range.range.first)
            val lines = DevProtocol.file(root, path).readLines()
            val from = (range?.groupValues?.get(1)?.toInt() ?: 1).coerceAtLeast(1)
            val to = minOf(range?.groupValues?.get(2)?.toInt() ?: lines.size, from + 399, lines.size)
            val text = StringBuilder("(${lines.size} lines total)\n")
            for (n in from..to) {
                val line = "$n| ${lines[n - 1]}\n"
                if (n > from && text.length + line.length > 30_000) { text.append("(STOPPED before line $n: READ from $n for the rest)\n"); break }
                text.append(line)
            }
            safe(text.toString())
        }
        "TREE" -> {
            val dir = cmd.arg.trim().trimEnd('/')
            files().filter { dir == "." || it.first.startsWith("$dir/") }
                .joinToString("\n") { "${it.first} ${it.second}" }.take(20_000).ifEmpty { "No files there." }
        }
        "ASK" -> {
            require(cmd.arg.isNotBlank()) { "The question is empty." }
            DevBridge.ask(cmd.arg) { DevService.ask(c, "The AI asks: ${cmd.arg}"); DevVoice.say(c, "The AI has a question.") }
                ?.let { "USER ANSWER: $it" } ?: "No answer from the user. Choose the safest option and say what you assumed in the commit message."
        }
        "GREP" -> {
            require(cmd.arg.length >= 3) { "Search text is too short." }
            safe(root.walk().filter { it.isFile && it.extension !in SKIP && !DevProtocol.blocked(it.relativeTo(root).invariantSeparatorsPath) }
                .flatMap { f -> f.readLines().asSequence().mapIndexedNotNull { n, l ->
                    if (l.contains(cmd.arg, true)) "${f.relativeTo(root).invariantSeparatorsPath}:${n + 1}: ${l.trim().take(200)}" else null } }
                .take(60).joinToString("\n").ifEmpty { "No match." })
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
            when (cmd.op) {
                "EDIT" -> f.writeText(DevProtocol.replaceOnce(f.readText(), cmd.find, cmd.body))
                "NEW" -> { require(!f.exists()) { "File exists, use EDIT." }; f.parentFile?.mkdirs(); f.writeText(cmd.body + "\n") }
                else -> require(f.delete()) { "Could not delete." }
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

    private val history = JSONArray()
    private fun turnOf(role: String, text: String) = JSONObject().put("role", role).put("parts", JSONArray().put(JSONObject().put("text", text)))

    private fun ask(message: String, first: Boolean): String {
        if (forceApi) return askGemini(message)
        log("Waiting for the reply in the Tarx browser")
        val fresh = first || DevBridge.chatFull
        DevBridge.chatFull = false
        val body = when {
            first -> DevProtocol.SYSTEM + "\n\n" + message
            fresh -> DevProtocol.SYSTEM + "\n\n" + DevContext.recap(brief, changed, message)
            else -> message
        }
        // Always the page inside Tarx: no accessibility taps, no clipboard, no API.
        return safe(BrowserRelay.ask(site(c), safe(body), fresh))
    }

    /** Hands-free route: the free tier of the Gemini API, with the key saved in Tarx settings. */
    private fun askGemini(message: String): String {
        val key = runBlocking { SettingsRepo(c.applicationContext).geminiKey() }
        require(!key.isNullOrBlank()) { "Add a Gemini key in Tarx settings first." }
        history.put(turnOf("user", message))
        val body = JSONObject().put("contents", history)
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", DevProtocol.SYSTEM))))
        repeat(5) {
            log("Asking Gemini")
            val h = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-latest:generateContent").openConnection() as HttpURLConnection
            h.requestMethod = "POST"; h.doOutput = true; h.connectTimeout = 30_000; h.readTimeout = 300_000
            h.setRequestProperty("content-type", "application/json")
            h.setRequestProperty("x-goog-api-key", key)
            h.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = h.responseCode
            if (code == 429 || code == 503) { log("Gemini is busy or rate limited, waiting a minute"); Thread.sleep(60_000); return@repeat }
            val text = (if (code == 200) h.inputStream else h.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            check(code == 200) { "Gemini error $code: ${text.take(300)}" }
            val parts = JSONObject(text).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
            val reply = (0 until parts.length()).joinToString("") { parts.getJSONObject(it).optString("text") }.ifBlank { "(empty)" }
            history.put(turnOf("model", reply))
            return reply
        }
        error("Gemini free limit reached. Try again later.")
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
        while (System.currentTimeMillis() - start < 40 * 60_000) {
            Thread.sleep(5_000)
            val runs = get("/actions/runs?head_sha=$sha&per_page=20").getJSONArray("workflow_runs")
            val list = (0 until runs.length()).map { runs.getJSONObject(it) }
            if (list.isEmpty()) {
                if (!dispatched && System.currentTimeMillis() - start > 90_000) {
                    val wf = api.workflows(repo).getJSONArray("workflows")
                    check(wf.length() == 1) { "No build started. Set your workflow to run on push to main." }
                    api.runWorkflow(repo, wf.getJSONObject(0).getLong("id"), "main")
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
        val asset = (0 until assets.length()).map { assets.getJSONObject(it) }
            .filter { it.getString("name").endsWith(".apk") && java.time.Instant.parse(it.getString("updated_at")).toEpochMilli() >= started - 60_000 }
            .maxByOrNull { rank(it.getString("name")) } ?: error("Build passed but no new APK was found in artifacts or releases.")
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
