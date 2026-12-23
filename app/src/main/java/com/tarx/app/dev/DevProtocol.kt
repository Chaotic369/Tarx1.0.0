package com.tarx.app.dev

import java.io.File

/** Pure (no Android) part of Dev mode: what the AI may ask for and how its edits are applied. */
object DevProtocol {
    class Cmd(val op: String, val arg: String, val find: String = "", val body: String = "")

    val SYSTEM = """You change an Android app repository. You see only what you request. Put all commands of a reply in ONE code block fenced with four backticks, each command starting on its own line, the first line of the block being @@BEGIN:
@@READ path 1-200        (lines; at most 400 per request)
@@GREP text              (plain text search in all files)
@@EDIT path
@@FIND
exact existing lines, enough to be unique
@@REPLACE
new lines
@@END
@@TREE folder             (list one folder)
@@ASK question            (ask me, the user, when the task is unclear; one question, nothing else in that reply)
@@NEW path
whole file
@@END
@@DELETE path
@@DONE commit message
Request only what you need. READ before you EDIT. Copy FIND text exactly, without line numbers. @@DONE may follow your edits in the same reply; it is ignored if any edit fails. The .github workflow and signing files are off limits. Finish EVERY reply with a line @@END_OF_REPLY. Each message from me carries a turn number N: end that reply with @@END_OF_REPLY N. Use ONE code block only. Keep it short enough to finish; you get more turns, so send fewer edits and omit @@DONE until the last ones."""

    fun parse(reply: String): List<Cmd> {
        val lines = reply.replace("\r\n", "\n").split('\n')
        val out = ArrayList<Cmd>()
        var i = 0
        fun until(mark: String): String {
            val b = ArrayList<String>()
            while (i < lines.size && lines[i].trimEnd() != mark) b.add(lines[i++])
            require(i < lines.size) { "Missing $mark. Nothing was applied." }
            i++
            return b.joinToString("\n")
        }
        while (i < lines.size) {
            val l = lines[i++].trimEnd()
            val op = l.substringBefore(' ')
            val arg = l.substringAfter(' ', "").trim()
            when (op) {
                "@@READ", "@@GREP", "@@TREE", "@@ASK", "@@DELETE", "@@DONE" -> out.add(Cmd(op.drop(2), arg))
                "@@EDIT" -> {
                    until("@@FIND")
                    val find = until("@@REPLACE")
                    out.add(Cmd("EDIT", arg, find, until("@@END")))
                }
                "@@NEW" -> out.add(Cmd("NEW", arg, body = until("@@END")))
            }
        }
        return out
    }

    /** When a whole chat reply was copied, keeps only what is inside its code blocks. */
    fun code(clip: String): String {
        val inside = ArrayList<String>()
        var fence = 0
        for (line in clip.replace("\r\n", "\n").split('\n')) {
            val t = line.trim()
            val ticks = t.takeWhile { it == '`' }.length
            if (fence == 0 && ticks >= 3) fence = ticks
            else if (fence > 0 && ticks >= fence && ticks == t.length) fence = 0
            else if (fence > 0) inside.add(line)
        }
        return if (inside.any { it.startsWith("@@") }) inside.joinToString("\n") else clip
    }

    fun blocked(path: String): Boolean {
        val p = path.lowercase()
        return p.startsWith(".github") || p.contains("signing") || p.endsWith(".jks") ||
            p.endsWith(".keystore") || p == "gradlew" || p == "local.properties"
    }

    fun file(root: File, path: String): File {
        val base = root.canonicalFile
        val f = File(base, path).canonicalFile
        require(f.path.startsWith(base.path + File.separator)) { "Path outside the repository: $path" }
        require(!blocked(f.relativeTo(base).invariantSeparatorsPath)) { "Off limits: $path" }
        return f
    }

    /** Applies one replacement only when the text is there exactly once. */
    fun replaceOnce(text: String, find: String, with: String): String {
        val crlf = text.contains("\r\n")
        val t = text.replace("\r\n", "\n")
        require(find.isNotBlank()) { "FIND is empty." }
        val at = t.indexOf(find)
        require(at >= 0) { "FIND text not found. READ the file again." }
        require(t.indexOf(find, at + 1) < 0) { "FIND text appears more than once. Add more lines." }
        val r = t.substring(0, at) + with + t.substring(at + find.length)
        return if (crlf) r.replace("\n", "\r\n") else r
    }
}
