package com.tarx.app.assistant;

/**
 * Decides, for every 20 ms of microphone audio, whether it goes to the server and whether the user is talking over Tarx.
 * One place instead of a dozen loose timestamps. No Android classes, so it is unit tested on a plain JVM.
 *
 * States (see {@link #state}): IDLE (nobody talking), USER (user talking), TARX (Tarx audio is playing or queued).
 * A barge-in is a USER frame run while TARX: playback is cut on the phone at once and the rest of that reply is dropped for a moment.
 */
public final class AudioGate {
    public static final int SEND = 1, BARGE = 2;
    public static final float LOUD = 0.13f, VOICE = 0.08f;
    static final int LOUD_FRAMES = 3, VOICE_FRAMES = 2, BARGE_FRAMES = 8, FAST_BARGE_FRAMES = 4;
    static final long TAIL_MS = 800, SEND_WINDOW_MS = 600, DROP_MS = 900, COOLDOWN_MS = 1500;
    static final long ECHO_VOICE_MS = 800, ECHO_LOUD_MS = 900;

    private boolean echoSafe, headphones;
    private int loud, voice;
    private long lastLoudAt, lastVoiceAt, playingUntil, dropUntil;
    private long lastBargeAt = Long.MIN_VALUE / 4;

    /** An echo canceller or headphones: the mic can always stream, and any interruption is real. */
    public synchronized void configure(boolean echoCancelled, boolean onHeadphones) { echoSafe = echoCancelled || onHeadphones; headphones = onHeadphones; }

    /** One mic frame with its level (0..1). Returns a bitmask of {@link #SEND} and {@link #BARGE}. */
    public synchronized int onMicFrame(long now, float level) {
        loud = level > LOUD ? loud + 1 : 0;
        if (loud >= LOUD_FRAMES) lastLoudAt = now;
        voice = level > VOICE ? voice + 1 : 0;
        if (voice >= VOICE_FRAMES) lastVoiceAt = now;
        int act = 0;
        boolean playing = now < playingUntil;
        if (loud >= (echoSafe ? FAST_BARGE_FRAMES : BARGE_FRAMES) && playing && now - lastBargeAt > COOLDOWN_MS) {
            lastBargeAt = now; dropUntil = now + DROP_MS; playingUntil = 0; playing = false; act |= BARGE;
        }
        // Without an echo canceller only a loud, close voice goes up while Tarx talks, so its own echo does not cut the reply.
        boolean hold = !echoSafe && playing && now - lastLoudAt > SEND_WINDOW_MS;
        if (!hold) act |= SEND;
        return act;
    }

    /** The player wrote audio at [now]. */
    public synchronized void played(long now) { playingUntil = now + TAIL_MS; }
    /** The player stopped or was flushed. */
    public synchronized void stopped() { playingUntil = 0; }
    public synchronized boolean tarxSpeaking(long now) { return now < playingUntil; }

    /** Should a chunk of audio the server sent be played? False right after a barge-in (the rest of the cut reply). */
    public synchronized boolean acceptServerAudio(long now) { return now >= dropUntil; }

    /** The server says the user interrupted. True when that is believable; false when it is probably Tarx's own echo. */
    public synchronized boolean realInterrupt(long now) {
        if (headphones || now >= playingUntil) return true;
        return now - lastLoudAt <= ECHO_LOUD_MS;
    }

    public synchronized long lastVoiceAt() { return lastVoiceAt; }
    public synchronized long lastActivity() { return Math.max(lastVoiceAt, lastLoudAt); }

    public synchronized String state(long now) {
        if (now < playingUntil) return "TARX";
        if (now - lastVoiceAt < 1500) return "USER";
        return "IDLE";
    }
}
