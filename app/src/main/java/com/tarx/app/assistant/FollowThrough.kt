package com.tarx.app.assistant

/**
 * Keeps any task on the screen moving, with or without a checklist. After actions, if the model goes quiet,
 * the app asks it once to compare the screen with the request and carry on. A reply with no new action ends it.
 * Pure Kotlin.
 */
class FollowThrough {
    private var request = -1
    private var steps = 0
    private var last = 0L
    private var turnOver = false
    private var unanswered = 0
    private var total = 0
    private var finished = true

    /** A screen action just ended. [seq] changes when the user speaks again. */
    @Synchronized fun acted(seq: Int, now: Long, count: Int = 1) {
        if (seq != request) { request = seq; steps = 0; total = 0 }
        steps += count; last = now; turnOver = false; unanswered = 0; finished = false
    }

    @Synchronized fun modelSpoke(now: Long) { last = now }

    /** The model ended its turn. [waitingOnUser]: it asked the user something. */
    @Synchronized fun turnEnded(now: Long, waitingOnUser: Boolean) {
        last = now; turnOver = true
        // it answered our check without acting: the task is over, or it said what blocks it
        if (waitingOnUser || unanswered > 0) finished = true
    }

    /** True: send the check now. */
    @Synchronized fun due(seq: Int, now: Long, busy: Boolean, multiPart: Boolean): Boolean {
        if (finished || seq != request) return false
        if (busy) { last = now; return false }
        if (steps < 2 && !multiPart) return false
        if (now - last < if (turnOver) AFTER_TURN_MS else SILENT_MS) return false
        if (unanswered >= MAX_UNANSWERED || total >= MAX_TOTAL) { finished = true; return false }
        unanswered++; total++; last = now; turnOver = false
        return true
    }

    @Synchronized fun stop() { finished = true }

    companion object {
        const val AFTER_TURN_MS = 3_000L
        const val SILENT_MS = 7_000L
        const val MAX_UNANSWERED = 2
        const val MAX_TOTAL = 15
        const val CHECK = "(App note: compare the screen now with EVERY part of the user's request. If any part is not finished, " +
            "including a pop-up, a second confirm button or a loading page, call the tool for the next step at once without talking. " +
            "If something blocks you, try another way once. Only if all of it is done or truly blocked, say so in one short sentence and call no tool.)"
    }
}
