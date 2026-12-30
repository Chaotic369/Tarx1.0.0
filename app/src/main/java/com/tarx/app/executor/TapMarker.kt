package com.tarx.app.executor

/** Where Tarx taps: a lightning bolt from the orb (see TapBolt). */
object TapMarker {
    fun show(x: Int, y: Int, long: Boolean = false) = TapBolt.strike(x.toFloat(), y.toFloat())
}
