package com.tarx.app.executor

/**
 * Where the navigation bar is right now. Apps draw behind a transparent bar, so an element's centre can lie on
 * Back/Home/Recents. Element bounds are cut to the part above the bar, and gestures aimed at the bar are refused.
 */
object SafeArea {
    @Volatile var bars: List<Bounds> = emptyList()

    /** A bar is a full-width strip on the bottom edge, or a tall narrow strip on a side edge (landscape). */
    fun isNavBar(r: Bounds, w: Int, h: Int): Boolean {
        val bw = r.r - r.l
        val bh = r.b - r.t
        if (bw <= 0 || bh <= 0) return false
        val bottom = r.b >= h - 4 && bh < h * 0.12f && bw >= w * 0.9f
        val side = (r.l <= 4 || r.r >= w - 4) && bw < w * 0.12f && bh >= h * 0.5f
        return bottom || side
    }

    /** The visible part of [r]. Something wholly under a bar is returned unchanged (its own click still works). */
    fun visiblePart(r: Bounds): Bounds {
        var v = r
        for (bar in bars) {
            if (v.r <= bar.l || v.l >= bar.r || v.b <= bar.t || v.t >= bar.b) continue
            val cut = when {
                bar.r - bar.l > bar.b - bar.t -> v.copy(b = minOf(v.b, bar.t))
                bar.l <= 4 -> v.copy(l = maxOf(v.l, bar.r))
                else -> v.copy(r = minOf(v.r, bar.l))
            }
            if (cut.r > cut.l && cut.b > cut.t) v = cut
        }
        return v
    }

    fun blocked(x: Int, y: Int): Boolean = bars.any { x >= it.l && x < it.r && y >= it.t && y < it.b }
}
