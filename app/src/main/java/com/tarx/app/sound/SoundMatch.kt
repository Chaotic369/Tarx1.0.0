package com.tarx.app.sound

import kotlin.math.sqrt

/** Matches a heard sound against the samples the user recorded. Pure code: no Android. */
object SoundMatch {
    fun distance(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return Float.MAX_VALUE
        var s = 0f
        for (i in a.indices) { val d = a[i] - b[i]; s += d * d }
        return sqrt(s / a.size)
    }

    /** How far a new sample may be: from how much the user's own samples differ. [loose] 0..1. */
    fun limit(samples: List<FloatArray>, loose: Float): Float {
        var worst = 0f
        samples.forEachIndexed { i, a ->
            val near = samples.indices.filter { it != i }.minOfOrNull { distance(a, samples[it]) } ?: return@forEachIndexed
            if (near > worst) worst = near
        }
        return (worst * 1.35f).coerceIn(0.35f, 0.65f) * (0.75f + 0.5f * loose)
    }

    /** Mean of the two closest samples, so one odd recording does not decide. */
    fun score(heard: FloatArray, samples: List<FloatArray>): Float {
        var first = Float.MAX_VALUE; var second = Float.MAX_VALUE
        for (s in samples) {
            val d = distance(heard, s)
            if (d < first) { second = first; first = d } else if (d < second) second = d
        }
        return if (second == Float.MAX_VALUE) first else (first + second) / 2
    }

    class Template(val name: String, val samples: List<FloatArray>, val limit: Float)

    /** Null: not one of the taught sounds, so nothing fires. */
    fun best(heard: FloatArray, all: Array<Template>): Template? {
        var hit: Template? = null; var least = Float.MAX_VALUE
        for (t in all) {
            val d = score(heard, t.samples)
            if (d <= t.limit && d < least) { least = d; hit = t }
        }
        return hit
    }
}
