package com.tarx.app.browser

import android.animation.ValueAnimator
import android.view.View
import android.view.ViewAnimationUtils
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.LinearLayout

/** How pictures and lines arrive on a card. Does nothing when the phone has animations switched off. */
internal object Motion {
    private var turn = 0
    private fun off() = android.os.Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()

    /** A picture has just loaded. */
    fun arrive(v: View) {
        if (off() || !v.isAttachedToWindow) return
        val lp = v.layoutParams
        val row = (v.parent as? LinearLayout)?.orientation == LinearLayout.HORIZONTAL
        // a fixed-size picture beside text grows into place, so the text slides along with it
        if (row && lp != null && lp.width > 0) {
            val full = lp.width
            ValueAnimator.ofInt(full * 2 / 5, full).apply {
                duration = 420L
                interpolator = OvershootInterpolator(1.4f)
                addUpdateListener { lp.width = it.animatedValue as Int; v.requestLayout() }
                start()
            }
        }
        when (turn++ % 3) {
            0 -> if (v.width > 0 && v.height > 0) // opens as a circle from the middle
                ViewAnimationUtils.createCircularReveal(v, v.width / 2, v.height / 2, 0f, Math.hypot(v.width / 2.0, v.height / 2.0).toFloat())
                    .apply { duration = 520L; start() }
            1 -> { // settles back from a close-up
                v.alpha = 0f; v.scaleX = 1.18f; v.scaleY = 1.18f
                v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(600L).setInterpolator(DecelerateInterpolator()).start()
            }
            else -> { // turns over like a photo card
                v.cameraDistance = 8000f * v.resources.displayMetrics.density
                v.rotationY = -75f; v.alpha = 0.2f
                v.animate().rotationY(0f).alpha(1f).setDuration(480L).setInterpolator(DecelerateInterpolator()).start()
            }
        }
    }

    /** Lines of a card come in one after another, from alternate sides. */
    fun cascade(body: LinearLayout) {
        if (off()) return
        val d = body.resources.displayMetrics.density
        for (i in 0 until body.childCount) {
            val v = body.getChildAt(i)
            v.alpha = 0f
            v.translationX = (if (i % 2 == 0) -28f else 28f) * d
            v.animate().alpha(1f).translationX(0f).setStartDelay(minOf(i, 12) * 45L).setDuration(300L).setInterpolator(DecelerateInterpolator()).start()
        }
    }
}
