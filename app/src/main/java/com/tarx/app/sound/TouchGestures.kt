package com.tarx.app.sound

import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import com.tarx.app.TarxApp
import com.tarx.app.executor.HumanTap
import com.tarx.app.executor.TarxAccessibilityService
import org.json.JSONArray

/** The user's own recorded touches. Points are [x, y, ms, pressure, radius], x and y as 0..1 of the screen. */
object TouchGestures {
    private fun store(c: Context) = c.getSharedPreferences("touch_gestures", Context.MODE_PRIVATE).also {
        // Old recorded touches are removed once.
        if (!it.getBoolean("wiped_v2", false)) it.edit().remove("data").putBoolean("wiped_v2", true).apply()
    }
    fun load(c: Context): String = store(c).getString("data", null)
        ?: runCatching { c.assets.open("touch_default.json").bufferedReader().use { it.readText() } }.getOrDefault("[]")

    /** Writes the data to Downloads; on old Android opens the share sheet instead. */
    fun export(c: Context): String = runCatching {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            val v = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, "touch_default.json")
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "application/json")
            }
            val uri = c.contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
            c.contentResolver.openOutputStream(uri)!!.use { it.write(load(c).toByteArray()) }
            "Saved to Downloads"
        } else {
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, load(c))
            c.startActivity(android.content.Intent.createChooser(send, "Touch data").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            "Choose where to send it"
        }
    }.getOrDefault("Export failed")
    fun save(c: Context, data: String) {
        if (runCatching { JSONArray(data) }.isSuccess) store(c).edit().putString("data", data).apply()
        applyDefaults(c)
    }

    /** Gestures named Tap, Hold, Drag and Zoom in/out become the timing of the AI's own touches. */
    fun applyDefaults(c: Context) {
        HumanTap.userTapMs = null; HumanTap.userHoldMs = null; HumanTap.userDragMsPerPx = null; HumanTap.userPinchMs = null
        com.tarx.app.executor.UserMotion.shapes = emptyMap()
        runCatching {
            val all = JSONArray(load(c))
            val m = c.resources.displayMetrics
            val shapes = HashMap<String, com.tarx.app.executor.UserMotion.Shape>()
            for (i in 0 until all.length()) {
                val g = all.getJSONObject(i)
                val s = g.getJSONArray("strokes").getJSONObject(0)
                val d = s.getLong("d")
                val name = g.getString("name")
                if (name == "Drag" || name.contains("swipe", true) || name.contains("scroll", true)) {
                    val p = s.getJSONArray("p")
                    val pts = (0 until p.length()).map { p.getJSONArray(it) }
                    val x0 = pts.first().getDouble(0) * m.widthPixels
                    val y0 = pts.first().getDouble(1) * m.heightPixels
                    val cx = pts.last().getDouble(0) * m.widthPixels - x0
                    val cy = pts.last().getDouble(1) * m.heightPixels - y0
                    val len2 = cx * cx + cy * cy
                    val t0 = pts.first().getDouble(2)
                    val span = pts.last().getDouble(2) - t0
                    if (len2 > 2500 && span > 0) shapes[name] = com.tarx.app.executor.UserMotion.Shape(d.coerceIn(60, 900), cx.toFloat(), cy.toFloat(), pts.map {
                        val x = it.getDouble(0) * m.widthPixels - x0
                        val y = it.getDouble(1) * m.heightPixels - y0
                        Triple(((it.getDouble(2) - t0) / span).toFloat(), ((x * cx + y * cy) / len2).toFloat(), ((y * cx - x * cy) / len2).toFloat())
                    })
                }
                when (name) {
                    "Tap" -> HumanTap.userTapMs = d.coerceIn(30, 200)
                    "Hold" -> HumanTap.userHoldMs = d.coerceIn(450, 3000)
                    "Zoom in", "Zoom out" -> HumanTap.userPinchMs = d.coerceIn(100, 900)
                    "Drag" -> {
                        val p = s.getJSONArray("p")
                        val a = p.getJSONArray(0)
                        val z = p.getJSONArray(p.length() - 1)
                        val px = kotlin.math.hypot((z.getDouble(0) - a.getDouble(0)) * m.widthPixels, (z.getDouble(1) - a.getDouble(1)) * m.heightPixels)
                        if (px > 50) HumanTap.userDragMsPerPx = d / px
                    }
                }
            }
            com.tarx.app.executor.UserMotion.shapes = shapes
        }
    }

    fun play(app: TarxApp, name: String): Boolean = runCatching {
        val svc = TarxAccessibilityService.instance ?: return false
        val all = JSONArray(load(app))
        val g = (0 until all.length()).map { all.getJSONObject(it) }.firstOrNull { it.getString("name") == name } ?: return false
        val m = app.resources.displayMetrics
        val strokes = g.getJSONArray("strokes")
        val b = GestureDescription.Builder()
        for (i in 0 until minOf(strokes.length(), GestureDescription.getMaxStrokeCount())) {
            val s = strokes.getJSONObject(i)
            val pts = s.getJSONArray("p")
            val path = Path()
            for (k in 0 until pts.length()) {
                val pt = pts.getJSONArray(k)
                val x = (pt.getDouble(0) * m.widthPixels).toFloat().coerceAtLeast(0f)
                val y = (pt.getDouble(1) * m.heightPixels).toFloat().coerceAtLeast(0f)
                if (k == 0) { path.moveTo(x, y); com.tarx.app.executor.TapBolt.strike(x, y) } else path.lineTo(x, y)
            }
            b.addStroke(GestureDescription.StrokeDescription(path, s.getLong("t"), s.getLong("d").coerceIn(1L, 20000L)))
        }
        svc.dispatchGesture(b.build(), null, null)
    }.getOrDefault(false)
}
