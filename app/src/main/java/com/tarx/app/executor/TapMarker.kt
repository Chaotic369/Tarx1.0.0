package com.tarx.app.executor

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager

/** A short ripple where Tarx taps. It never takes touches, and a failure to draw never affects the tap. */
object TapMarker {
    private val main by lazy { Handler(Looper.getMainLooper()) }

    fun show(x: Int, y: Int, long: Boolean = false) {
        val service: Context = TarxAccessibilityService.instance ?: return
        if (!TouchViz.enabled(service)) return
        main.post {
            runCatching {
                val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
                val size = (48 * service.resources.displayMetrics.density).toInt()
                val dot = View(service).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(0x554F8CFF)
                        setStroke(size / 16, 0xFF4F8CFF.toInt())
                    }
                    scaleX = 0.5f; scaleY = 0.5f
                }
                val p = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT)
                p.gravity = Gravity.TOP or Gravity.LEFT
                p.x = x - size / 2; p.y = y - size / 2
                if (android.os.Build.VERSION.SDK_INT >= 28) p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                wm.addView(dot, p)
                dot.animate().scaleX(1.15f).scaleY(1.15f).alpha(0f).setDuration(if (long) 800L else 450L).start()
                main.postDelayed({ runCatching { wm.removeView(dot) } }, if (long) 850L else 500L)
            }
        }
    }
}
