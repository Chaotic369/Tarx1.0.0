package com.tarx.app.sound

object SoundNative {
    val loaded: Boolean by lazy { runCatching { System.loadLibrary("tarxsound") }.isSuccess }
    @JvmStatic external fun start(ratio: Float): Boolean
    @JvmStatic external fun stop()
    @JvmStatic external fun feed(on: Boolean)
    @JvmStatic external fun rate(): Int
    @JvmStatic external fun read(out: FloatArray): Int
    /** Called from the native worker thread. */
    @JvmStatic fun onSound(features: FloatArray, level: Float, onsetNanos: Long) =
        SoundEngine.heard(features.copyOf(), level, onsetNanos)
}
