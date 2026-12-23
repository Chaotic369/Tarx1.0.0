package com.tarx.app.dev

/** Pure: what the AI is told, so a chat with no earlier knowledge can do the job fast. */
object DevContext {
    private const val TREE_LIMIT = 10_000

    fun tree(files: List<Pair<String, Long>>): String {
        val full = files.joinToString("\n") { "${it.first} ${it.second}" }
        if (full.length <= TREE_LIMIT) return full
        val folders = files.groupBy { it.first.substringBeforeLast('/', ".") }
            .entries.joinToString("\n") { "${it.key}/ (${it.value.size} files)" }
        return "Too many files to list. Folders only; use @@TREE folder to see one.\n" + folders.take(TREE_LIMIT)
    }

    fun brief(
        repo: String,
        task: String,
        notes: String,
        done: String,
        tree: String,
        autoCode: String = ""
    ) = buildString {
        append("REPO: $repo (Android app, Kotlin + WebView UI)\n")
        append("TASK:\n$task\n\n")
        if (autoCode.isNotBlank()) {
            append("AUTO-FETCHED CODE (ALREADY READ FROM RAM CACHE — YOU MAY @@EDIT IMMEDIATELY WITHOUT RE-READING):\n")
            append(autoCode).append("\n\n")
        }
        if (notes.isNotBlank()) append("PROJECT NOTES (reference only)\n${notes.take(2500)}\n\n")
        if (done.isNotBlank()) append("RECENT CHANGES\n$done\n\n")
        append("FILES (bytes)\n$tree")
    }

    /** For a fresh chat in the middle of a job. */
    fun recap(brief: String, changed: Collection<String>, latest: String) =
        "$brief\n\nCONTINUING JOB IN FRESH CHAT\nAlready edited (saved on disk/RAM; READ before editing again): " +
            "${changed.joinToString().ifEmpty { "none" }}\n\nLATEST RESULT\n$latest"
}
