package com.tarx.app.sound

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.Build
import android.view.KeyEvent
import com.tarx.app.TarxApp
import com.tarx.app.assistant.InstantControls
import com.tarx.app.executor.HotCache
import com.tarx.app.executor.TarxAccessibilityService

/** Turns a mapping into a ready-to-run call ahead of time, so a sound costs no parsing and no lookup. */
object SoundActions {
    @Volatile private var torchOn = false
    private var torchId: String? = null

    fun prepare(app: TarxApp) {
        if (torchId != null) return
        runCatching {
            val cm = app.getSystemService(CameraManager::class.java)
            torchId = cm.cameraIdList.firstOrNull { cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            cm.registerTorchCallback(object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) { if (cameraId == torchId) torchOn = enabled }
            }, android.os.Handler(android.os.Looper.getMainLooper()))
        }
    }

    /** Null: nothing mapped. The returned call says whether it worked. */
    private var firedSpec = ""
    private var firedBy = ""
    private var firedAt = 0L

    /** Two engines can hear the same word: the second one is not run, so a toggle does not flip back. */
    @Synchronized private fun claim(spec: String, source: String): Boolean {
        val now = System.currentTimeMillis()
        if (spec == firedSpec && source != firedBy && now - firedAt < 1200L) return false
        firedSpec = spec; firedBy = source; firedAt = now
        return true
    }

    fun compile(app: TarxApp, spec: String, source: String = "sound"): (() -> Boolean)? {
        val run = build(app, spec) ?: return null
        return { if (claim(spec, source)) run() else true }
    }

    private val beat by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private var beatOff: Runnable? = null

    /** One short flash per hit. */
    @Synchronized private fun pulse(app: TarxApp): Boolean {
        beatOff?.let { beat.removeCallbacks(it) }
        val off = Runnable { torch(app, false) }
        beatOff = off
        val ok = torch(app, true)
        beat.postDelayed(off, 30)
        return ok
    }

    private fun torch(app: TarxApp, on: Boolean?): Boolean {
        val id = torchId ?: return false
        val next = on ?: !torchOn
        return runCatching { app.getSystemService(CameraManager::class.java).setTorchMode(id, next); torchOn = next }.isSuccess
    }

    private fun build(app: TarxApp, spec: String): (() -> Boolean)? {
        if (spec.isBlank()) return null
        val arg = spec.substringAfter(':', "").trim()
        if (spec.startsWith("gesture:")) return { TouchGestures.play(app, arg) }
        val am = app.getSystemService(AudioManager::class.java)
        fun key(code: Int): () -> Boolean = {
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code)); true
        }
        fun volume(dir: Int): () -> Boolean = { am.adjustSuggestedStreamVolume(dir, AudioManager.USE_DEFAULT_STREAM_TYPE, AudioManager.FLAG_SHOW_UI); true }
        fun global(action: Int): () -> Boolean = { TarxAccessibilityService.instance?.performGlobalAction(action) == true }
        return when (spec.substringBefore(':')) {
            "torch" -> ({ torch(app, null) })
            "torchpulse" -> ({ pulse(app) })
            "torchon" -> ({ torch(app, true) })
            "torchoff" -> ({ torch(app, false) })
            "play" -> key(KeyEvent.KEYCODE_MEDIA_PLAY)
            "pause" -> key(KeyEvent.KEYCODE_MEDIA_PAUSE)
            "say" -> if (arg.isEmpty()) null else ({ app.controller.handle(arg); true })
            "playpause" -> key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
            "next" -> key(KeyEvent.KEYCODE_MEDIA_NEXT)
            "prev" -> key(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            "volup" -> volume(AudioManager.ADJUST_RAISE)
            "voldown" -> volume(AudioManager.ADJUST_LOWER)
            "mute" -> volume(AudioManager.ADJUST_TOGGLE_MUTE)
            "back" -> global(AccessibilityService.GLOBAL_ACTION_BACK)
            "home" -> global(AccessibilityService.GLOBAL_ACTION_HOME)
            "recents" -> global(AccessibilityService.GLOBAL_ACTION_RECENTS)
            "notifications" -> global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            "screenshot" -> if (Build.VERSION.SDK_INT >= 28) global(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT) else null
            "lock" -> if (Build.VERSION.SDK_INT >= 28) global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) else null
            "scrollup" -> ({ swipe(false) })
            "scrolldown" -> ({ swipe(true) })
            "live" -> ({ android.os.Handler(android.os.Looper.getMainLooper()).post { SoundEngine.release(); app.live.start("Sound trigger") }; true })
            "tap" -> if (arg.isEmpty()) null else ({ TarxAccessibilityService.instance?.let { HotCache.tap(it, arg) } == true })
            "app" -> if (arg.isEmpty()) null else ({ InstantControls.launch(app, arg) })
            "action" -> if (arg.isEmpty()) null else ({ app.controller.runByName(arg, emptyMap()); true })
            else -> null
        }
    }

    private fun swipe(down: Boolean): Boolean {
        val svc = TarxAccessibilityService.instance ?: return false
        val m = svc.resources.displayMetrics
        val x = m.widthPixels / 2f
        val from = m.heightPixels * if (down) 0.72f else 0.32f
        val to = m.heightPixels * if (down) 0.32f else 0.72f
        val path = Path().apply { moveTo(x, from); lineTo(x, to) }
        return svc.dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 90)).build(), null, null)
    }
}
