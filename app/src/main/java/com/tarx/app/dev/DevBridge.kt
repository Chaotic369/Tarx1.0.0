package com.tarx.app.dev

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Hand-off between the running job and the screen that talks to the AI app. */
object DevBridge {
    class Message(val text: String, val newChat: Boolean, val id: Int)

    @Volatile var chatFull = false
    /** Set by "cancel patch"; every wait in the job checks it. */
    @Volatile var cancelled = false
    fun checkCancel() = check(!cancelled) { "Cancelled by you. Anything already pushed stays on main." }
    private var turn = 0
    private val OURS = Regex("""\(Turn \d+\. End your reply""")
    private val END = Regex("@@END_OF_REPLY\\s*(\\d*)")

    @Volatile var pending: Message? = null
        private set
    @Volatile var sent = false
    private val replies = LinkedBlockingQueue<String>()

    fun exchange(text: String, newChat: Boolean, posted: (Message) -> Unit = {}): String {
        replies.clear()
        parts.setLength(0)
        sent = false
        val id = ++turn
        val m = Message("$text\n\n(Turn $id. End your reply with @@END_OF_REPLY $id)", newChat, id)
        pending = m
        try {
            posted(m)
            return replies.poll(60, TimeUnit.MINUTES) ?: error("No reply from the AI app for an hour.")
        } finally {
            pending = null
        }
    }

    private val parts = StringBuilder()
    @Volatile private var last = ""

    enum class Got { NOTHING, PART, ALL }

    /** Collects a reply, in one piece or many, and waits for its end marker before using it. */
    @Synchronized
    fun offer(clip: String): Got {
        val m = pending ?: return Got.NOTHING
        val key = clip.trim()
        if (!sent || key.isEmpty() || key == m.text.trim() || key == last) return Got.NOTHING
        // Our own message copied back is not a reply.
        if (OURS.containsMatchIn(clip)) return Got.NOTHING
        last = key
        // A marker with another turn number belongs to an older reply.
        val ends = clip.lines().mapNotNull { END.matchEntire(it.trim()) }
        if (ends.any { it.groupValues[1].isNotEmpty() && it.groupValues[1] != m.id.toString() }) return Got.NOTHING
        val piece = DevProtocol.code(clip).trimEnd()
        // The first piece must open with @@BEGIN, so a later block is never run on its own.
        if (parts.isEmpty() && piece.lines().none { it.trim() == "@@BEGIN" }) return Got.NOTHING
        // A copy of the whole reply replaces the parts collected so far.
        if (parts.isNotEmpty() && piece.contains(parts.toString().trimEnd())) parts.setLength(0)
        parts.append(piece).append('\n')
        if (parts.lines().none { END.matches(it.trim()) }) return Got.PART
        pending = null
        replies.offer(parts.toString())
        return Got.ALL
    }

    @Synchronized fun clearParts() { parts.setLength(0); last = "" }

    fun reset() { clearParts(); pending = null; replies.clear(); answers.clear(); question = null; chatFull = false; cancelled = false }

    @Volatile var question: String? = null
        private set
    private val answers = LinkedBlockingQueue<String>()

    fun ask(q: String, posted: () -> Unit): String? {
        answers.clear()
        question = q
        try { posted(); return answers.poll(30, TimeUnit.MINUTES) } finally { question = null }
    }

    fun cancel() { cancelled = true; answers.offer("no") }

    fun answer(text: String) { if (question != null) answers.offer(text) }
}
