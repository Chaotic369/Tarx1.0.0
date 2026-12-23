package com.tarx.app.executor

import android.content.ClipboardManager
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Android gives the clipboard only to the window that has focus. This puts a 1 px focusable window on screen,
 * reads once it has focus, and removes it. Call off the main thread. Null when it could not be read.
 */
object ClipPeek {
    fun read(): String? {
        val service = TarxAccessibilityService.instance ?: return null
        if (Looper.myLooper() == Looper.getMainLooper()) return null
        val wm = service.getSystemService(WindowManager::class.java) ?: return null
        val main = Handler(Looper.getMainLooper())
        val done = CountDownLatch(1)
        var text: String? = null
        var view: View? = null
        main.post {
            val v = object : View(service) {
                override fun onWindowFocusChanged(focused: Boolean) {
                    super.onWindowFocusChanged(focused)
                    if (!focused) return
                    text = runCatching {
                        service.getSystemService(ClipboardManager::class.java).primaryClip
                            ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(service)?.toString()
                    }.getOrNull()
                    done.countDown()
                }
            }
            val lp = WindowManager.LayoutParams(1, 1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL, PixelFormat.TRANSLUCENT).apply { gravity = Gravity.TOP or Gravity.START }
            if (runCatching { wm.addView(v, lp) }.isSuccess) view = v else done.countDown()
        }
        done.await(1200, TimeUnit.MILLISECONDS)
        main.post { view?.let { runCatching { wm.removeView(it) } } }
        return text?.takeIf { it.isNotBlank() }
    }
}
