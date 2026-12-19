package com.wk2.climate.bus

import kotlin.math.roundToInt

/**
 * Decodes [Signal.TEMP_OUT] into whole degrees Fahrenheit, whichever unit the
 * truck displays.
 *
 * The word is packed by `com.syu.ms` from the decoder box's message `0x27`
 * (handler `k0.ec` for car 374, decompiled 2026-11-28): the low 16 bits minus
 * 1000 are tenths of a degree, and **bit 28 is the unit flag** -- set for
 * Fahrenheit, clear for Celsius. The box reports in the truck's display unit.
 * Earlier notes read bit 28 as a validity flag; it is not, which is why a car
 * in Celsius used to show no outside temperature at all. A raw 0 is the
 * vendor's "no reading".
 *
 * The Fahrenheit path is verified on the vehicle (`0x10000744` -> 86 F
 * against the head unit's own status bar). The Celsius path is read from the
 * vendor's code only.
 *
 * Out-of-window results are null, as a misdecoded word must not drive anything.
 */
object OutsideTemp {

    const val MIN_F = -60
    const val MAX_F = 160

    private const val FAHRENHEIT_FLAG = 1 shl 28

    fun outsideF(raw: Int?): Int? {
        if (raw == null || raw == 0) return null
        val degrees = ((raw and 0xFFFF) - 1000) / 10.0
        val f = if (raw and FAHRENHEIT_FLAG != 0) degrees else degrees * 9 / 5 + 32
        return f.roundToInt().takeIf { it in MIN_F..MAX_F }
    }

    /** The unit the truck displays, from the same word's bit 28. Null when there is no reading. */
    fun unit(raw: Int?): TempUnit? {
        if (outsideF(raw) == null) return null
        return if (checkNotNull(raw) and FAHRENHEIT_FLAG != 0) TempUnit.FAHRENHEIT else TempUnit.CELSIUS
    }

    /**
     * The reading as the truck shows it, "28\u00B0F" or "-2\u00B0C", or null
     * with no reading. The panel header and the status bar both draw this, so
     * they cannot disagree: the setpoint unit flag (`U_AIR_TEMP_UNIT`) is a
     * different signal and does not describe this word.
     */
    fun label(raw: Int?): String? = when (unit(raw)) {
        null -> null
        TempUnit.FAHRENHEIT -> "${outsideF(raw)}\u00B0F"
        // From the tenths the truck sent, not back from Fahrenheit, so the
        // rounding is the truck's own.
        TempUnit.CELSIUS -> "${(((checkNotNull(raw) and 0xFFFF) - 1000) / 10.0).roundToInt()}\u00B0C"
    }

    /** A word as the decoder box would send it, for the demo bus and the harness. */
    fun word(degrees: Double, unit: TempUnit): Int {
        val tenths = (degrees * 10).roundToInt() + 1000
        return if (unit == TempUnit.FAHRENHEIT) tenths or FAHRENHEIT_FLAG else tenths
    }
}
