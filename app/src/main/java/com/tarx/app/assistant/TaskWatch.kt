package com.tarx.app.assistant

/**
 * Watchdog for a long task, ticked every 30 s while plan steps are open. It only decides; [LiveSession] acts.
 * Pure Kotlin, testable on the JVM.
 */
class TaskWatch(private val stuckLimit: Int = 60) {
    enum class Verdict { OK, NO_SERVICE, HOT, LOW_BATTERY, SCREEN_OFF, APP_CHANGED, NUDGE, STOP }

    class Look(
        val service: Boolean, val tempC: Double, val batteryPct: Int, val charging: Boolean, val screenOn: Boolean,
        val pkg: String?, val actions: Int, val open: Int, val busy: Boolean, val waitingOnUser: Boolean,
    )

    private var actions = -1
    private var open = -1
    private var pkg: String? = null
    private var idle = 0
    private var stuck = 0
    private var nudges = 0

    fun tick(l: Look): Verdict {
        if (!l.service) return Verdict.NO_SERVICE
        if (l.tempC >= MAX_TEMP_C) return Verdict.HOT
        if (l.batteryPct in 0..MIN_BATTERY && !l.charging) return Verdict.LOW_BATTERY
        if (l.open != open) { open = l.open; stuck = 0; nudges = 0 }
        if (l.actions != actions) { actions = l.actions; pkg = l.pkg; idle = 0 }
        if (l.waitingOnUser) { idle = 0; stuck = 0; return Verdict.OK }
        if (!l.screenOn) return Verdict.SCREEN_OFF
        if (++stuck >= stuckLimit) return Verdict.STOP
        if (l.busy) { idle = 0; return Verdict.OK }
        // The user may have switched apps on purpose: say so, do not drag them back.
        if (pkg != null && l.pkg != null && l.pkg != pkg) return Verdict.APP_CHANGED
        if (++idle < IDLE_TICKS) return Verdict.OK
        idle = 0
        return if (++nudges > MAX_NUDGES) Verdict.STOP else Verdict.NUDGE
    }

    companion object {
        const val EVERY_MS = 30_000L
        const val MAX_TEMP_C = 45.0
        const val MIN_BATTERY = 10
        const val IDLE_TICKS = 3      // 90 s with no action
        const val STUCK_TICKS = 60    // 30 min with no step ticked
        const val MAX_NUDGES = 10
    }
}
