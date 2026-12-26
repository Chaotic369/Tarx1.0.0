package com.tarx.app.browser

import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import com.tarx.app.TarxApp

/** Lyrics over the top half of the screen. Stays until the person taps anywhere else. */
internal object LyricsPanel {
    private var view: View? = null
    private var wm: WindowManager? = null

    fun show(context: Context, title: String, text: CharSequence): Boolean {
        val (c, type) = TarxApp.get(context).overlay.floatingHost() ?: return false
        hide()
        val k = Kit(c)
        val manager = c.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val half = c.resources.displayMetrics.heightPixels / 2
        val box = object : LinearLayout(c) {
            override fun dispatchTouchEvent(e: MotionEvent): Boolean {
                if (e.actionMasked == MotionEvent.ACTION_OUTSIDE) { LyricsPanel.hide(); return true }
                return super.dispatchTouchEvent(e)
            }
        }.apply { orientation = LinearLayout.VERTICAL; background = k.panel(); setPadding(k.dp(20), k.dp(36), k.dp(20), k.dp(16)) }
        val head = k.row()
        head.addView(k.icon(Icons.LYRICS, k.accent), LinearLayout.LayoutParams(k.dp(18), k.dp(18)).apply { marginEnd = k.dp(10) })
        head.addView(k.text(title, 15f, k.ink, true, 1), LinearLayout.LayoutParams(0, -2, 1f))
        box.addView(head, -1, -2)
        val words = k.text(text, 17f).apply { setLineSpacing(0f, 1.45f); gravity = Gravity.CENTER_HORIZONTAL }
        box.addView(CapScroll(c, half).apply { addView(words) }, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = k.dp(12) })
        val p = WindowManager.LayoutParams(-1, half, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP }
        return runCatching { manager.addView(box, p); view = box; wm = manager }.isSuccess
    }

    fun hide() {
        val v = view ?: return
        view = null
        runCatching { wm?.removeView(v) }
    }
}
