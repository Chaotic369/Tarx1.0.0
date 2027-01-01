package com.tarx.app.assistant

/** While a song plays, what is left of it in the mic can look like speech, so the reply waits. Frames near the song's own level are sent as silence. */
class MusicHush {
    private var floor = -1f
    private var voiceAt = 0L

    /** True when this frame should go out as silence. [level] is the frame's loudness, [now] in ms. */
    fun quiet(now: Long, level: Float): Boolean {
        floor = if (floor < 0f || level < floor) level else floor + (level - floor) * 0.01f   // falls at once, rises slowly
        if (level > floor * 1.8f) voiceAt = now
        return now - voiceAt > 300L   // the tail of a word is kept
    }

    fun reset() { floor = -1f; voiceAt = 0L }
}
