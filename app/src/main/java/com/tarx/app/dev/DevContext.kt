package com.tarx.app.dev

/** Builds a compact, high-signal Turn 1 brief that always fits in one inline paste. */
object DevContext {
    private const val TREE_LIMIT = 900

    fun tree(files: List<Pair<String, Long>>): String {
        val compact = files.joinToString("\n") { it.first }
        if (compact.length <= TREE_LIMIT) return compact
        val folders = files.groupBy { it.first.substringBeforeLast('/', ".") }
            .entries.joinToString("\n") { "${it.key}/ (${it.value.size} files)" }
        return "Folders (use @@TREE folder or @@GREP text):\n" + folders.take(TREE_LIMIT)
    }

    fun brief(repo: String, task: String, notes: String, done: String, tree: String, autoCode: String = "") = buildString {
        append("REPO: $repo\nTASK: $task\n")
        if (done.isNotBlank()) append("RECENT: ${done.lines().takeLast(2).joinToString(" | ")}\n")
        if (autoCode.isNotBlank()) append("\nCODE IN RAM (emit @@EDIT + @@DONE now in Turn 1 without @@READ if sufficient):\n${autoCode.take(5_500)}\n")
        if (notes.isNotBlank()) append("\nNOTES: ${notes.take(250)}\n")
        append("\nREPO INDEX:\n$tree")
    }

    fun recap(brief: String, changed: Collection<String>, latest: String) =
        "$brief\n\nCONTINUING JOB (edited: ${changed.joinToString().ifEmpty { "none" }})\nLATEST:\n$latest"
}
