package com.tarx.app.sound

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Phone rate to 16 kHz, with a low-pass so high sounds do not fold into speech. Pure code. */
class Resampler(rate: Int, target: Int = 16000) {
    private val step = rate.toDouble() / target
    private val taps = 48
    private val kernel: FloatArray = run {
        val cut = 0.45 * minOf(1.0, target.toDouble() / rate)
        val k = FloatArray(taps) { i ->
            val m = i - (taps - 1) / 2.0
            val sinc = if (m == 0.0) 2 * cut else sin(2 * PI * cut * m) / (PI * m)
            (sinc * (0.54 - 0.46 * cos(2 * PI * i / (taps - 1)))).toFloat()
        }
        val sum = k.sum()
        FloatArray(taps) { k[it] / sum }
    }
    private var tail = FloatArray(taps)
    private var pos = 0.0

    fun add(x: FloatArray): FloatArray {
        val all = tail + x
        val out = FloatArray((x.size / step).toInt() + 2)
        var n = 0
        while (pos < x.size) {
            val at = pos.toInt()
            var v = 0f
            for (i in 0 until taps) v += all[at + i] * kernel[i]
            out[n++] = v
            pos += step
        }
        pos -= x.size
        tail = all.copyOfRange(all.size - taps, all.size)
        return out.copyOf(n)
    }
}
