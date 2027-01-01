package com.tarx.app.assistant

import android.content.Context
import android.os.Environment
import com.tarx.app.git.GitCore
import com.tarx.app.git.GitResult
import com.tarx.app.git.GitRouter
import com.tarx.app.git.RepoFiles
import com.tarx.app.git.RepoNames
import com.tarx.app.git.GitHubRemote
import com.tarx.app.git.GitHubToken
import com.tarx.app.git.RepoOps
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Voice side of git_manage: current repo, spoken names, files and folders in a repo, the GitHub API, and long-running jobs. */
/** GitHub / repo features are switched off for now. To bring them back: set this to true and restore the repo lines in LiveSessionPrompt.kt. */
internal const val GITHUB_ON = false

private val CODE_EDIT_ACTIONS = setOf("write_file", "append_file", "edit_file", "delete_file", "move_file", "remote_write", "remote_edit", "remote_delete")
private val CODE_EXT = setOf("kt", "kts", "java", "gradle", "html", "js", "css", "xml", "yml", "yaml", "properties", "toml")
private fun isCodePath(p: String): Boolean = p.isNotBlank() && p.substringAfterLast('.', "").lowercase() in CODE_EXT

object GitVoiceTools {
    private val exec = Executors.newSingleThreadExecutor()      // slow jobs (clone, pull, push, zip): one at a time
    private val quick = Executors.newCachedThreadPool()          // files, reads, search, API calls: never wait behind a slow job
    private var job: Future<GitResult>? = null

    fun run(ctx: Context, arg: (String) -> String): GitResult {
        val action = arg("action").trim().lowercase()
        if (action == "job_status") return job?.let { if (it.isDone) it.get() else GitResult(true, "Still working on it.") }
            ?: GitResult(true, "Nothing is running.")
        val slow = action in GitRouter.long
        if (slow && job?.isDone == false) return GitResult(false, "A git job is still running. Ask me how it is going.")
        val task = (if (slow) exec else quick).submit<GitResult> {
            try { handle(ctx.applicationContext, action, arg) }
            catch (e: Exception) { GitResult(false, "Failed: ${(e.message ?: e.javaClass.simpleName).take(160)}") }
        }
        if (slow || job?.isDone != false) job = task
        return try { task.get(if (slow) 30L else 90L, TimeUnit.SECONDS) }
        catch (e: TimeoutException) { GitResult(true, "Still working in the background. Ask me how it is going.") }
    }

    private fun handle(ctx: Context, action: String, arg: (String) -> String): GitResult {
        val prefs = ctx.getSharedPreferences("git_voice", Context.MODE_PRIVATE)
        val github = GitHubToken(ctx)
        val api = RepoOps(github)
        // Exports go to Download so other apps' file pickers can see them; the private folder is only the fallback.
        val core = GitCore(File(ctx.filesDir, "git"), Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), { github.token },
            ctx.getExternalFilesDir("git-export") ?: ctx.cacheDir)
        val route = GitRouter.route(action)
        val yes = arg("confirmed") == "true"
        // Voice may edit code. Build workflow and signing files stay off limits, and an edit that goes straight to GitHub needs a yes.
        val editing = action in CODE_EDIT_ACTIONS
        val paths = listOf(arg("path"), arg("to")).filter { it.isNotBlank() }.map { it.removePrefix("./").removePrefix("/") }
        if (editing && paths.any { blocked(it) })
            return GitResult(false, "Build workflow and signing files are not changed by voice.")
        if (editing && action.startsWith("remote_") && !yes && paths.any { isCodePath(it) })
            return GitResult(false, "CONFIRM: this changes code directly on GitHub. Say yes to go ahead.")
        if (route == GitRouter.Route.UNKNOWN) return GitResult(false, "That action is not supported yet.")

        val listed by lazy { api.listRepos().let { a -> (0 until a.length()).map { a.getJSONObject(it) } } }
        val remote by lazy { listed.map { it.getString("full") } }
        if (action == "repos") return GitResult(true, "You have ${remote.size} repositories.", com.tarx.app.git.RepoSummary.of(listed.map {
            com.tarx.app.git.RepoSummary.Info(it.getString("full"), it.optBoolean("private"), it.optString("pushed"), it.optLong("kb"))
        }))
        if (action == "create_repo") {
            val made = api.createRepo(arg("name"), arg("visibility") != "public")
            return GitResult(true, "Created ${made.getString("full")}.")
        }

        val spoken = arg("repo").ifBlank { prefs.getString("repo", "").orEmpty() }
        if (spoken.isBlank()) return GitResult(false, "Which repository?")
        // init names a new folder; everything else must match an existing repo.
        var full = spoken
        if (action != "init") {
            val localFirst = (route == GitRouter.Route.JGIT || route == GitRouter.Route.FILES) && action != "clone" && action != "set_remote"
            var hits = if (localFirst) RepoNames.match(spoken, core.locals()) else emptyList()
            if (hits.isEmpty()) hits = RepoNames.match(spoken, remote)
            if (hits.size > 1) return GitResult(false, "Which one do you mean?", hits.take(6).joinToString("\n"))
            full = hits.firstOrNull() ?: return GitResult(false, "I can't find a repository called $spoken.")
        }
        val local = full.substringAfterLast('/')
        if (editing && local.equals("tarx1.0.0", true))
            return GitResult(false, "NOT CHANGED: Tarx's own code is not changed by voice.")

        val result = if (route == GitRouter.Route.FILES) {
            // Files work on the phone's copy. A repo that is only on GitHub is cloned first, so "read my repo" just works.
            if (local !in core.locals()) {
                val c = core.run("clone", local, url = "https://github.com/$full.git")
                if (!c.ok) return c.copy(say = "I could not clone $local first. ${c.say}")
            }
            RepoFiles(core.dir(local)).run(action, arg("path"), arg("content"), arg("find"), arg("replace"), arg("to"), arg("query"),
                arg("offset").toIntOrNull() ?: 0, arg("cursor"), arg("all") == "true", arg("deep") == "true", arg("depth").toIntOrNull() ?: 0, yes)
        } else if (route == GitRouter.Route.REMOTE) {
            GitHubRemote(api).run(action, full, arg("branch"), arg("path"), arg("content"), arg("find"), arg("replace"), arg("message"), arg("query"),
                arg("title"), arg("body"), arg("number"), arg("head"), arg("tag"), arg("method"), arg("endpoint"), arg("offset").toIntOrNull() ?: 0, arg("all") == "true", yes)
        } else if (route == GitRouter.Route.API) {
            when (action) {
                "rename_repo" -> { api.renameRepo(full, arg("name")); GitResult(true, "Renamed $local to ${arg("name")}.") }
                "delete_repo" -> if (!yes) GitResult(false, "CONFIRM: this permanently deletes $full on GitHub. Say yes to go ahead.")
                    else { api.deleteRepo(full); GitResult(true, "Deleted $full.") }
                "visibility" -> {
                    val v = arg("visibility")
                    if (v != "public" && v != "private") GitResult(false, "Public or private?")
                    else if (!yes) GitResult(false, "CONFIRM: this makes $full $v. Say yes to go ahead.")
                    else { api.setPrivate(full, v == "private"); GitResult(true, "$local is now $v.") }
                }
                "workflows" -> GitResult(true, "Workflows and recent runs for $local.", api.workflows(full).toString().take(2000))
                else -> {
                    val list = api.workflows(full).getJSONArray("workflows")
                    val all = (0 until list.length()).map { list.getJSONObject(it) }
                    val wf = all.filter { RepoNames.norm(it.getString("name")).contains(RepoNames.norm(arg("name"))) }.singleOrNull()
                    if (wf == null) GitResult(false, "Which workflow?", all.joinToString { it.getString("name") })
                    else {
                        api.runWorkflow(full, wf.getLong("id"), arg("branch").ifBlank { api.repoInfo(full).getString("branch") })
                        GitResult(true, "Started ${wf.getString("name")}.")
                    }
                }
            }
        } else {
            var path = arg("path")
            if (action == "zip_import") {
                path = findZip(path)
                // Import into the real repo: clone it first. A blank folder left by an earlier try is kept under another name.
                if (core.isBlank(local)) core.dir(local).renameTo(java.io.File(core.dir(local).path + ".old-" + System.currentTimeMillis()))
                if (local !in core.locals()) {
                    val source = if ('/' in full) full else RepoNames.match(local, remote).singleOrNull()
                        ?: return GitResult(false, "I can't find $local on GitHub.")
                    val c = core.run("clone", local, url = "https://github.com/$source.git")
                    if (!c.ok) return c.copy(say = "I could not clone $local first. ${c.say}")
                }
                if (local.equals("tarx1.0.0", true) && !yes)
                    return GitResult(false, "CONFIRM: this puts ${java.io.File(path).name} into Tarx's own code. Say yes to go ahead.")
            }
            val url = if (action == "clone" || action == "set_remote") "https://github.com/$full.git" else ""
            core.run(action, local, arg("branch"), arg("message"), path, url, yes, arg("ref"), arg("limit").toIntOrNull() ?: 0)
        }
        if (result.ok && action != "delete_repo") prefs.edit().putString("repo", if (action == "rename_repo") arg("name") else local).apply()
        return result.copy(say = "${result.say} [repo: $local]")
    }
}

/** Finds the zip the user means: full path, exact name, name without .zip, or a part of the name; looks in Download, storage root, Tarx and Documents AND their sub-folders (e.g. "Zip files"); blank or "newest/latest" = newest zip. */
private fun findZip(spoken: String): String {
    val roots = listOf(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), File("/sdcard/Download"), File("/sdcard"), File("/sdcard/Tarx"),
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)).distinct()
    val s = spoken.trim()
    if (s.startsWith("/")) listOf(s, "$s.zip").map { File(it) }.firstOrNull { it.isFile }?.let { return it.path }
    val seen = HashSet<String>()
    val zips = ArrayList<File>()
    fun scan(dir: File, depth: Int) {
        val kids = dir.listFiles() ?: return
        for (f in kids) {
            if (f.isFile) { if (f.name.endsWith(".zip", true) && seen.add(f.canonicalPath)) zips.add(f) }
            else if (depth < 3 && !f.name.startsWith(".") && !f.name.equals("Android", true)) scan(f, depth + 1)
        }
    }
    roots.forEach { scan(it, 0) }
    zips.sortByDescending { it.lastModified() }
    val q0 = RepoNames.norm(s.removeSuffix(".zip"))
    if (s.isBlank() || q0 in setOf("newest", "latest", "last", "recent", "newestzip", "latestzip", "lastzip", "newzip")) return zips.firstOrNull()?.path ?: s
    val name = s.substringAfterLast('/')
    zips.firstOrNull { it.name.equals(name, true) || it.name.equals("$name.zip", true) }?.let { return it.path }
    val q = RepoNames.norm(name.removeSuffix(".zip"))
    return zips.firstOrNull { q.isNotEmpty() && RepoNames.norm(it.name).contains(q) }?.path ?: s
}

/** Build workflow and signing files. */
private fun blocked(path: String): Boolean {
    val p = path.lowercase()
    return p.startsWith(".github") || p.contains("signing") || p.endsWith(".jks") ||
        p.endsWith(".keystore") || p == "gradlew" || p == "local.properties"
}
