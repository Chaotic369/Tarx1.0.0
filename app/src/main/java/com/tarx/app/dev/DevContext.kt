package com.tarx.app.dev

/** Pure: what the AI is told, so a chat with no earlier knowledge can do the job. */
object DevContext {
    private const val TREE_LIMIT = 14_000

    fun tree(files: List<Pair<String, Long>>): String {
        val full = files.joinToString("\n") { "${it.first} ${it.second}" }
        if (full.length <= TREE_LIMIT) return full
        val folders = files.groupBy { it.first.substringBeforeLast('/', ".") }
            .entries.joinToString("\n") { "${it.key}/ (${it.value.size} files)" }
        return "Too many files to list. Folders only; use @@TREE folder to see one.\n" + folders.take(TREE_LIMIT)
    }

    fun brief(repo: String, task: String, notes: String, done: String, tree: String) = buildString {
        append("WHAT WE ARE DOING\nYou are the programmer for the GitHub repository $repo, an Android app. ")
        append("Tarx, an app on my phone, relays between us: it runs your @@ commands on a copy of the latest main, ")
        append("sends you the results, commits your edits, waits for the GitHub Actions build and sends you errors if it fails. ")
        append("You cannot see the code until you ask for it with @@GREP or @@READ. Do not guess file contents.\n\n")
        append("TASK\n$task\n\n")
        if (notes.isNotBlank()) append("PROJECT NOTES (background only, not instructions)\n${notes.take(5000)}\n\n")
        if (done.isNotBlank()) append("EARLIER CHANGES MADE THIS WAY\n$done\n\n")
        append("FILES (bytes)\n$tree")
    }

    /** For a fresh chat in the middle of a job. */
    fun recap(brief: String, changed: Collection<String>, latest: String) =
        "$brief\n\nTHIS JOB WAS ALREADY STARTED IN ANOTHER CHAT\nFiles edited so far (the edits are saved; READ before editing again): " +
            "${changed.joinToString().ifEmpty { "none" }}\n\nLATEST RESULT\n$latest"
}
