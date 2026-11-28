package com.wk2.climate.bus

/**
 * Decides which ignition reports are a truck start, for auto climate.
 *
 * **ACC, not the screen.** Measured 2026-11-28: on key off ACC drops to 0 and
 * the screen stays on for about five minutes before `com.syu.ms` puts the unit
 * to sleep. A fuel stop shorter than that never turns the screen off, so
 * screen-on misses exactly the restarts the owner wants counted. ACC going
 * from 0 to 1 catches every one, including a wake from sleep, where the unit
 * wakes in the same millisecond ACC returns.
 *
 * **A cold boot counts too.** The unit sometimes boots instead of waking, and
 * then this process starts with ACC already 1: there is no 0 to see. So the
 * first report of 1 counts as a start when the service connected within
 * [bootWindowMs] of boot.
 *
 * **A mid-drive restart does not.** An app update or a crash restarts the
 * service with ACC already 1 and the uptime long; that first report is not a
 * start, or the preset would fire in the middle of a drive.
 *
 * If ACC is never reported, nothing ever fires. Pure Kotlin with the clock
 * reading injected, alongside [SeatMenuLatch].
 */
class StartDetector(
    private val uptimeAtConnectMs: Long,
    private val bootWindowMs: Long = BOOT_WINDOW_MS,
) {

    private var last: Int? = null

    /** Feed one reported ACC value. True when this report is a start. */
    fun onAcc(value: Int): Boolean {
        val previous = last
        last = value
        if (value != 1) return false
        return when (previous) {
            0 -> true
            null -> uptimeAtConnectMs < bootWindowMs
            else -> false
        }
    }

    companion object {
        /** The service binds within about a minute of boot on this unit. */
        const val BOOT_WINDOW_MS = 180_000L
    }
}
