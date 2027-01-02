package com.tarx.app.browser

import android.app.Dialog
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

/** Full-screen photos of one place: swipe or tap the buttons, plus more photos and more information. */
internal object PhotoViewer {
    fun show(k: Kit, name: String, photos: List<String>, captions: List<String>, start: Int, open: (String) -> Unit) {
        if (photos.isEmpty()) return
        val d = Dialog(k.c, android.R.style.Theme_Black_NoTitleBar)
        var at = start.coerceIn(0, photos.size - 1)
        val frame = FrameLayout(k.c)
        val words = k.text("", 14f, -1, false, 3)
        fun draw() {
            frame.removeAllViews()
            val pic: View = k.picture(photos[at])
            (pic as? ImageView)?.scaleType = ImageView.ScaleType.FIT_CENTER
            frame.addView(pic, FrameLayout.LayoutParams(-1, -1))
            words.text = "${captions.getOrNull(at).orEmpty().ifBlank { name }}  (${at + 1} of ${photos.size})"
        }
        fun move(by: Int) { at = (at + by + photos.size) % photos.size; draw() }
        var downX = 0f
        frame.setOnTouchListener { _, e ->
            if (e.action == MotionEvent.ACTION_DOWN) downX = e.x
            if (e.action == MotionEvent.ACTION_UP && kotlin.math.abs(e.x - downX) > k.dp(40)) move(if (e.x < downX) 1 else -1)
            true
        }
        fun button(label: String, tap: () -> Unit) = k.text(label, 13f, -1, true).apply {
            gravity = Gravity.CENTER; minHeight = k.dp(48); setOnClickListener { tap() }
        }
        fun bar(vararg buttons: View) = k.row().apply { buttons.forEach { addView(it, LinearLayout.LayoutParams(0, -2, 1f)) } }
        fun search(extra: String) { d.dismiss(); open("https://www.google.com/search?q=" + java.net.URLEncoder.encode(name, "UTF-8") + extra) }
        val page = k.column().apply {
            setPadding(k.dp(16), k.dp(16), k.dp(16), k.dp(16))
            addView(button("Close") { d.dismiss() })
            addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(words)
            addView(bar(button("Previous") { move(-1) }, button("Next") { move(1) }))
            addView(bar(button("More photos") { search("&udm=2") }, button("More info") { search("") }))
        }
        d.setContentView(page)
        draw()
        runCatching { d.show(); d.window?.setWindowAnimations(0) }
    }
}
