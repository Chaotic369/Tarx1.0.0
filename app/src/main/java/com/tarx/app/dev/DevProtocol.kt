package com.tarx.app.dev

import java.io.File

/** Pure (no Android) part of Dev mode: what the AI may ask for and how its edits are applied. */
object DevProtocol {
    class Cmd(val op: String, val arg: String, val find: String = "", val body: String = "")

    val SYSTEM = """You are an expert Android/Kotlin/Web engineer editing a live repository through an automated relay.
OUTPUT RULES (STRICT — ZERO PROSE OUTSIDE THE CODE BLOCK):
1. Reply with ONLY ONE code block fenced with four backticks (````), no explanation before or after.
2. First line inside the block: @@BEGIN
3. Last line inside the block: @@END_OF_REPLY N (using the exact TURN N number from the user message).
4. Valid commands (each starting on its own line):
@@READ path 1-300         (read lines; up to 500 per call)
@@GREP text               (fast RAM search across all repo files)
@@TREE folder             (list files in a folder)
@@EDIT path
@@FIND
exact existing lines (NO line-number prefixes like "12| ")
@@REPLACE
new replacement lines
@@END
@@NEW path
full new file contents
@@END
@@DELETE path
@@ASK question            (ONLY if the task is genuinely ambiguous; nothing else in that reply)
@@DONE concise commit msg (may follow @@EDIT/@@NEW/@@DELETE in the SAME reply; ignored if any edit fails)

SPEED & ACCURACY RULES:
- Turn 1 already includes AUTO-FETCHED CODE from RAM. If the needed lines are already shown, emit @@EDIT + @@DONE immediately in Turn 1 without re-reading.
- Batch all needed @@READ / @@GREP calls together, or batch all @@EDIT + @@DONE together in one reply.
- Never guess unseen code; READ before editing unseen files.
- Keep @@FIND short but unique (3-12 exact lines, copied verbatim without "N| " prefixes).
- Ensure all Kotlin imports, braces, and types compile cleanly on the first Gradle build.
- .github workflows and signing files are off limits."""

    fun parse(reply: String): List<Cmd> {
        val lines = code(reply).replace("\r\n", "\n").split('\n')
        val out = ArrayList<Cmd>()
        var i = 0
        fun until(mark: String): String {
            val b = ArrayList<String>()
            while (i < lines.size && lines[i].trim() != mark) b.add(lines[i++])
            require(i < lines.size) { "Missing $mark. Nothing was applied for that command." }
            i++
            return b.joinToString("\n")
        }
        while (i < lines.size) {
            val raw = lines[i++].trim()
            if (raw.isEmpty() || raw == "@@BEGIN" || raw.startsWith("@@END_OF_REPLY")) continue
            val op = raw.substringBefore(' ')
            val arg = raw.substringAfter(' ', "").trim()
            when (op) {
                "@@READ", "@@GREP", "@@TREE", "@@ASK", "@@DELETE", "@@DONE" -> out.add(Cmd(op.drop(2), arg))
                "@@EDIT" -> {
                    require(arg.isNotBlank()) { "Missing file path after @@EDIT." }
                    until("@@FIND")
                    val find = until("@@REPLACE")
                    out.add(Cmd("EDIT", arg, find, until("@@END")))
                }
                "@@NEW" -> {
                    require(arg.isNotBlank()) { "Missing file path after @@NEW." }
                    out.add(Cmd("NEW", arg, body = until("@@END")))
                }
            }
        }
        return out
    }

    /** Extracts @@ command blocks from fenced replies while tolerating stray prose or multiple fences. */
    fun code(clip: String): String {
        val blocks = ArrayList<List<String>>()
        var cur = ArrayList<String>()
        var fence = 0
        for (line in clip.replace("\r\n", "\n").split('\n')) {
            val t = line.trim()
            val ticks = t.takeWhile { it == '`' }.length
            if (fence == 0 && ticks >= 3) {
                fence = ticks
                cur = ArrayList()
            } else if (fence > 0 && ticks >= fence && ticks == t.length) {
                blocks.add(cur)
                fence = 0
            } else if (fence > 0) {
                cur.add(line)
            }
        }
        if (fence > 0 && cur.isNotEmpty()) blocks.add(cur) // unclosed fence recovery
        val cmdBlocks = blocks.filter { b -> b.any { it.trimStart().startsWith("@@") } }
        return if (cmdBlocks.isNotEmpty()) cmdBlocks.flatten().joinToString("\n") else clip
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

    /** Applies one replacement when text matches uniquely (exact first, then line-trimmed whitespace fallback). */
    fun replaceOnce(text: String, find: String, with: String): String {
        val crlf = text.contains("\r\n")
        val t = text.replace("\r\n", "\n")
        val f = find.replace("\r\n", "\n")
        val w = with.replace("\r\n", "\n")
        require(f.isNotBlank()) { "FIND is empty." }

        val at = t.indexOf(f)
        if (at >= 0) {
            require(t.indexOf(f, at + 1) < 0) { "FIND text appears more than once. Add more surrounding lines." }
            val r = t.substring(0, at) + w + t.substring(at + f.length)
            return if (crlf) r.replace("\n", "\r\n") else r
        }

        // Whitespace-tolerant fallback: match trimmed lines uniquely so minor indentation/trailing-space drift never fails.
        val tLines = t.split('\n')
        val fLines = f.split('\n')
        if (fLines.isNotEmpty() && fLines.size <= tLines.size) {
            val hits = ArrayList<Int>()
            for (start in 0..(tLines.size - fLines.size)) {
                var ok = true
                for (k in fLines.indices) {
                    if (tLines[start + k].trim() != fLines[k].trim()) { ok = false; break }
                }
                if (ok) hits.add(start)
            }
            if (hits.size == 1) {
                val idx = hits[0]
                val out = ArrayList<String>(tLines.size - fLines.size + 8)
                out.addAll(tLines.subList(0, idx))
                out.addAll(w.split('\n'))
                out.addAll(tLines.subList(idx + fLines.size, tLines.size))
                val r = out.joinToString("\n")
                return if (crlf) r.replace("\n", "\r\n") else r
            }
            if (hits.size > 1) error("FIND matched ${hits.size} places (whitespace-insensitive). Add more context lines.")
        }

        error("FIND text not found.")
    }

    /** Returns the closest lines in the file when FIND misses, so the AI can self-correct without an extra READ turn. */
    fun nearHint(text: String, find: String): String {
        val lines = text.replace("\r\n", "\n").split('\n')
        val anchor = find.replace("\r\n", "\n").split('\n').map { it.trim() }.firstOrNull { it.length >= 6 } ?: return ""
        val idx = lines.indexOfFirst { it.contains(anchor, ignoreCase = true) }
        if (idx < 0) return ""
        val from = (idx - 5).coerceAtLeast(0)
        val to = (idx + 14).coerceAtMost(lines.lastIndex)
        return buildString {
            append("\nClosest lines in file:\n")
            for (n in from..to) append("${n + 1}| ${lines[n]}\n")
        }
    }
}
