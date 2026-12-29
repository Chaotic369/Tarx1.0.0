package com.tarx.app.memory

import kotlinx.serialization.json.*
import java.io.File
import java.io.RandomAccessFile
import java.util.TreeMap

/**
 * Word index over the append-only conversation file. The file is parsed once; after that only newly added
 * lines are read, and a search looks up words instead of scanning every line. No size cap. No Android code.
 */
class HistoryIndex(private val words: (String) -> Set<String>, private val skeleton: (String) -> String) {
    class Row(val t: Long, val who: String, val text: String)
    class Hit(val score: Int, val row: Row, val id: Int = -1)

    private val rows = ArrayList<Row>()
    private val postings = HashMap<String, ArrayList<Int>>()          // word -> row numbers
    private val bySkeleton = TreeMap<String, ArrayList<String>>()     // sound skeleton -> words
    private var path = ""
    private var offset = 0L

    private fun reset(p: String) { rows.clear(); postings.clear(); bySkeleton.clear(); offset = 0L; path = p }

    /** Reads whatever was appended since the last call. Starts over if the file was replaced or shortened. */
    @Synchronized
    fun sync(f: File) {
        val len = f.length()
        if (f.path != path || len < offset) reset(f.path)
        if (len == offset) return
        RandomAccessFile(f, "r").use { r ->
            r.seek(offset)
            val buf = ByteArray(1 shl 16)
            val line = java.io.ByteArrayOutputStream()
            var pos = offset
            while (true) {
                val n = r.read(buf)
                if (n <= 0) break
                var from = 0
                for (i in 0 until n) if (buf[i] == '\n'.code.toByte()) {
                    line.write(buf, from, i - from); from = i + 1
                    add(line.toString("UTF-8")); line.reset()
                    offset = pos + i + 1          // a half-written last line is left for the next call
                }
                line.write(buf, from, n - from)
                pos += n
            }
        }
    }

    private fun add(raw: String) {
        val o = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return
        val text = o["text"]?.jsonPrimitive?.contentOrNull ?: return
        val id = rows.size
        rows.add(Row(o["t"]?.jsonPrimitive?.longOrNull ?: 0L, o["who"]?.jsonPrimitive?.contentOrNull ?: "?", text))
        for (w in words(text)) {
            val list = postings[w] ?: ArrayList<Int>().also { l ->
                postings[w] = l
                bySkeleton.getOrPut(skeleton(w)) { ArrayList() }.add(w)
            }
            list.add(id)
        }
    }

    /** Every saved word that sounds like [q]: the word itself, same skeleton, or one skeleton starting with the other (4+ letters). */
    private fun alike(q: String): Set<String> {
        val out = HashSet<String>()
        if (q in postings) out.add(q)
        if (q.length < 4) return out
        val x = skeleton(q)
        if (x.length < 3) return out
        fun take(list: List<String>?) { list?.forEach { if (it.length >= 4) out.add(it) } }
        take(bySkeleton[x])
        if (x.length >= 4) {
            for (n in 4 until x.length) take(bySkeleton[x.substring(0, n)])
            for ((k, v) in bySkeleton.tailMap(x, false)) { if (!k.startsWith(x)) break; take(v) }
        }
        return out
    }

    /** Best matches: most query words first, then newest. */
    @Synchronized
    fun search(query: Set<String>, limit: Int): List<Hit> {
        // A rare word ("Goa") counts for more than a common one.
        val score = HashMap<Int, Int>()
        for (q in query) {
            val ids = HashSet<Int>()
            for (w in alike(q)) postings[w]?.let { ids.addAll(it) }
            val weight = (100 * kotlin.math.ln(1.0 + rows.size.toDouble() / maxOf(1, ids.size))).toInt()
            for (id in ids) score.merge(id, weight, Int::plus)
        }
        return score.entries
            .sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenByDescending { rows[it.key].t }.thenBy { it.key })
            .take(limit).map { Hit(it.value, rows[it.key], it.key) }
    }

    /** The hits plus the line answering each (or the question before a reply), oldest first. */
    @Synchronized
    fun withReplies(hits: List<Hit>): List<Row> {
        val ids = java.util.TreeSet<Int>()
        for (h in hits) {
            if (h.id !in rows.indices) continue
            ids.add(h.id)
            val other = if (h.row.who == "user") h.id + 1 else h.id - 1
            if (other in rows.indices && rows[other].who != h.row.who && kotlin.math.abs(rows[other].t - h.row.t) <= 120_000L) ids.add(other)
        }
        return ids.map { rows[it] }
    }

    @get:Synchronized
    val size get() = rows.size
}
