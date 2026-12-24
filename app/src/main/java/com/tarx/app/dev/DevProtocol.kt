package com.tarx.app.dev

import java.io.File

/** Pure (no Android) part of Dev mode: what the AI may ask for and how its edits are applied. */
object DevProtocol {
    class Cmd(val op: String, val arg: String, val find: String = "", val body: String = "")

    private val F4 = "`".repeat(4)

    val SYSTEM = listOf(
        "You are an Android/Kotlin/Web patch generator. Reply with ONLY ONE code block fenced with $F4 (zero prose outside).",
        "EXACT FORMAT:",
        F4,
        "@@BEGIN",
        "@@EDIT path/to/File.kt",
        "@@FIND",
        "exact existing lines (NO line-number prefixes)",
        "@@REPLACE",
        "replacement lines",
        "@@END",
        "@@DONE short commit message",
        "@@END_OF_REPLY 1",
        F4,
        "OTHER COMMANDS: @@READ path 1-300 | @@GREP text | @@TREE folder | @@NEW path ... @@END | @@DELETE path | @@ASK question",
        "REPO MAP: UI colors/cards/nav/orb/caption -> app/src/main/assets/ui/index.html: add CSS ONLY inside the LAST <style id=\"patch\"> block (GREP for it). Earlier :root and style blocks are overridden by <style id=\"premium\">, so editing them changes nothing. Copy its selector prefix and use !important (hot-pushes live in 2s). Position of the home orb or the bottom nav bar: @@GREP --orb-down, then @@EDIT that :root line in <style id=\"patch\"> and change only the numbers (bigger --orb-down = orb lower, bigger --nav-up = bar higher); default prefs -> app/src/main/java/com/tarx/app/data/Settings.kt; overlay -> app/src/main/assets/overlay/blackout.html.\nBE FAST: put every command you need in ONE reply (several @@GREP/@@READ together, or all @@EDITs plus @@DONE). @@GREP returns the surrounding lines, so you can often @@EDIT straight after it.\nRULES: 1) End with @@END_OF_REPLY N matching TURN N. 2) Copy @@FIND only from code shown to you in this chat. If you have not seen the exact lines, reply with @@GREP or @@READ first. Never write existing code from memory, and never say anything is done: only Tarx applies edits. 3) Strip '12| ' line numbers from @@FIND. 4) Ensure valid syntax. Never edit .github/ or signing files."
    ).joinToString("\n")
    fun parse(reply: String, errors: MutableList<String>? = null): List<Cmd> {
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
            try { when (op) {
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
            } } catch (e: IllegalArgumentException) {
                errors?.add("${e.message}") ?: throw e
                break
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

    private val CODE_NOISE = Regex("\"\"\"[\\s\\S]*?\"\"\"|\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'|/\\*[\\s\\S]*?\\*/|//[^\\n]*")
    private val CSS_NOISE = Regex("\"(?:\\\\.|[^\"\\\\\\n])*\"|'(?:\\\\.|[^'\\\\\\n])*'|/\\*[\\s\\S]*?\\*/")

    /** A bracket problem that an edit newly introduces, caught here so it never costs a failed build. */
    fun bracketError(path: String, before: String, after: String): String? {
        val noise = when (path.substringAfterLast('.')) { "kt", "kts" -> CODE_NOISE; "css", "json" -> CSS_NOISE; else -> return null }
        fun balance(s: String): List<Int> {
            val code = noise.replace(s, "")
            return listOf("{}", "()", "[]").map { p -> code.count { it == p[0] } - code.count { it == p[1] } }
        }
        val now = balance(after)
        if (now.all { it == 0 } || balance(before).any { it != 0 }) return null
        return "This would leave brackets unbalanced in $path (open minus close: {}=${now[0]} ()=${now[1]} []=${now[2]}). Nothing changed: send the corrected block."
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

    private val LINE_NUM_RE = Regex("^\\s*\\d+\\|\\s?")

    private fun tryApply(t: String, f: String, w: String): String? {
        val at = t.indexOf(f)
        if (at >= 0) {
            require(t.indexOf(f, at + 1) < 0) {
                val second = t.indexOf(f, at + 1)
                "FIND matched multiple times (at lines ${t.take(at).count { it == '\n' } + 1} and ${t.take(second).count { it == '\n' } + 1}); add the lines around the one you mean."
            }
            return t.substring(0, at) + w + t.substring(at + f.length)
        }
        val tLines = t.split('\n'); val fLines = f.split('\n')
        if (fLines.isEmpty() || fLines.size > tLines.size) return null
        val trimHits = (0..(tLines.size - fLines.size)).filter { s -> fLines.indices.all { k -> tLines[s + k].trim() == fLines[k].trim() } }
        if (trimHits.size == 1) {
            val i = trimHits[0]
            return (tLines.subList(0, i) + w.split('\n') + tLines.subList(i + fLines.size, tLines.size)).joinToString("\n")
        }
        if (trimHits.size > 1) error("FIND matched ${trimHits.size} places; add more surrounding lines.")
        fun norm(s: String) = s.trim().replace(Regex("\\s+"), " ")
        val nf = fLines.map(::norm)
        val normHits = (0..(tLines.size - fLines.size)).filter { s -> fLines.indices.all { k -> norm(tLines[s + k]) == nf[k] } }
        if (normHits.size == 1) {
            val i = normHits[0]
            return (tLines.subList(0, i) + w.split('\n') + tLines.subList(i + fLines.size, tLines.size)).joinToString("\n")
        }
        return null
    }

    /** 3-tier replacement (exact -> trimmed -> collapsed spaces) + automatic '12| ' prefix rescue. */
    fun replaceOnce(text: String, find: String, with: String): String {
        val crlf = text.contains("\r\n")
        val t = text.replace("\r\n", "\n"); val f = find.replace("\r\n", "\n"); val w = with.replace("\r\n", "\n")
        require(f.isNotBlank()) { "FIND is empty." }
        tryApply(t, f, w)?.let { return if (crlf) it.replace("\n", "\r\n") else it }
        val fl = f.split('\n')
        if (fl.filter { it.isNotBlank() }.all { LINE_NUM_RE.containsMatchIn(it) }) {
            val sf = fl.joinToString("\n") { it.replaceFirst(LINE_NUM_RE, "") }
            val wl = w.split('\n')
            val sw = if (wl.filter { it.isNotBlank() }.all { LINE_NUM_RE.containsMatchIn(it) }) wl.joinToString("\n") { it.replaceFirst(LINE_NUM_RE, "") } else w
            tryApply(t, sf, sw)?.let { return if (crlf) it.replace("\n", "\r\n") else it }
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


