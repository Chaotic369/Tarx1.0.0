package com.tarx.app.sound

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CopyOnWriteArrayList

/** One reader of the Oboe audio, shared by every word engine. A slow engine drops audio; it never blocks the others. */
object AudioFeed {
    class Chunk(val data: FloatArray, val rate: Int)
    private val queues = CopyOnWriteArrayList<ArrayBlockingQueue<Chunk>>()
    private var thread: Thread? = null

    @Synchronized fun open(): ArrayBlockingQueue<Chunk> {
        val q = ArrayBlockingQueue<Chunk>(200)
        queues.add(q)
        if (thread == null) {
            SoundNative.feed(true)
            thread = Thread({ pump() }, "tarx-feed").apply { priority = Thread.MAX_PRIORITY; start() }
        }
        return q
    }

    @Synchronized fun close(q: ArrayBlockingQueue<Chunk>) {
        queues.remove(q)
        if (queues.isEmpty()) { thread = null; SoundNative.feed(false) }
    }

    private fun pump() {
        val buf = FloatArray(4096)
        while (thread === Thread.currentThread()) {
            val n = SoundNative.read(buf)
            if (n <= 0) continue
            val c = Chunk(buf.copyOf(n), SoundNative.rate())
            queues.forEach { it.offer(c) }
        }
    }
}
