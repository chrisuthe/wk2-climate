package com.wk2.climate.bus

import kotlinx.coroutines.flow.StateFlow

/**
 * What a synthesized MAX found before it started ([before]) and what the car
 * reported once it had settled ([atMax]), raw by signal. Only signals the car
 * had reported are in either map.
 */
data class MaxRecord(val before: Map<Signal, Int>, val atMax: Map<Signal, Int>) {

    /**
     * Is the car still at MAX? True while every [atMax] value is still
     * reported, false once one differs -- the driver, a knob, or the car's own
     * logic has moved something -- and null until every one has been reported
     * at all, so a restart that comes up before the climate frames does not
     * drop a MAX that is still on. Also null while the ignition or the
     * climate system is known to be off: what the car reports as it shuts
     * down is not the driver leaving MAX, and judging it would lose the record
     * at every key-off.
     */
    fun verdict(state: ClimateState): Boolean? {
        if (state.accOn == false || state[Signal.POWER] == 0) return null
        if (atMax.keys.any { !state.has(it) }) return null
        return atMax.all { (signal, value) -> state[signal] == value }
    }
}

/** What a MAX tap means right now. */
enum class MaxTap { ENGAGE, RESTORE, IGNORE }

/**
 * MAX A/C for a car without the command, built from ordinary ones
 * (multi-vehicle spec section 8): fan to its top, airflow to FACE, A/C on, both
 * zones to LO, recirculation on. A second press restores what was there.
 *
 * The exit rule compares against [MaxRecord.atMax], what the car reported once
 * MAX settled, rather than against the targets. A car whose fan tops out below
 * 7, or that skipped a step, would otherwise count as "left MAX" the moment it
 * finished.
 *
 * Never sends `MAX_AC` or `CLIMATE_POWER`. Every press goes through
 * [ControlDriver], so nothing is pressed blind and a stop or a driver move
 * ends it.
 */
object SynthMaxAc {

    /** What a restore can put back. */
    val SNAPSHOT_SIGNALS: List<Signal> = listOf(
        Signal.AUTO, Signal.AC, Signal.RECIRC, Signal.WIND_LEVEL,
        Signal.BLOW_UP, Signal.BLOW_BODY, Signal.BLOW_FOOT, Signal.TEMP_LEFT, Signal.TEMP_RIGHT,
    )

    /** A tap while an engage or restore is still running is ignored, never a second snapshot. */
    fun onTap(engaged: Boolean, running: Boolean): MaxTap = when {
        running -> MaxTap.IGNORE
        engaged -> MaxTap.RESTORE
        else -> MaxTap.ENGAGE
    }

    /**
     * Engages MAX. Null if [stop] or the driver ended it part way, or if the car
     * has reported none of the values MAX sets: then nothing was done, and a
     * lit tile would claim otherwise.
     */
    suspend fun engage(bus: VehicleBus, features: Features, stop: StateFlow<StopReason?>): MaxRecord? {
        val drive = ControlDriver(bus, stop, PresetRunner.STEP_TIMEOUT_MS)
        val before = reported(drive.state, SNAPSHOT_SIGNALS)
        try {
            drive.toggleTo(Command.AC, Signal.AC, on = true)
            drive.toggleTo(Command.RECIRC, Signal.RECIRC, on = true)
            drive.fanTo(Fan.Level(Fan.MAX_STEP), limitCounts = true)
            if (features.hasAirflow) drive.airflowTo(AirflowMode.FACE)
            drive.zoneTo(Signal.TEMP_LEFT, Command.TEMP_L_UP, Command.TEMP_L_DOWN, Temp.SENTINEL_LO)
            if (features.dualZone) drive.zoneTo(Signal.TEMP_RIGHT, Command.TEMP_R_UP, Command.TEMP_R_DOWN, Temp.SENTINEL_LO)
        } catch (h: Halt) {
            return null
        }
        val atMax = reported(drive.state, controlled(features))
        return if (atMax.isEmpty()) null else MaxRecord(before, atMax)
    }

    /**
     * Puts back what [record] found. AUTO first: if it was on, AUTO owns the
     * fan and the airflow again. Each part only if its signals were reported
     * before engaging. False if [stop] or the driver ended it part way.
     */
    suspend fun restore(bus: VehicleBus, features: Features, record: MaxRecord, stop: StateFlow<StopReason?>): Boolean {
        val drive = ControlDriver(bus, stop, PresetRunner.STEP_TIMEOUT_MS)
        val was = record.before
        try {
            if (was[Signal.AUTO] == 1) {
                drive.fanTo(Fan.Auto)
            } else {
                if (Signal.AUTO in was) drive.toggleTo(Command.AUTO, Signal.AUTO, on = false)
                was[Signal.WIND_LEVEL]?.let { level -> Fan.from(level).takeIf { it is Fan.Level }?.let { drive.fanTo(it) } }
                if (features.hasAirflow && ControlDriver.AIRFLOW_SIGNALS.all { it in was }) {
                    val mode = AirflowMode.from(up = was[Signal.BLOW_UP], body = was[Signal.BLOW_BODY], foot = was[Signal.BLOW_FOOT])
                    if (mode in AIRFLOW_MODES) drive.airflowTo(mode)
                }
            }
            was[Signal.AC]?.let { drive.toggleTo(Command.AC, Signal.AC, on = it == 1) }
            was[Signal.RECIRC]?.let { drive.toggleTo(Command.RECIRC, Signal.RECIRC, on = it == 1) }
            was[Signal.TEMP_LEFT]?.let { drive.zoneTo(Signal.TEMP_LEFT, Command.TEMP_L_UP, Command.TEMP_L_DOWN, it) }
            if (features.dualZone) {
                was[Signal.TEMP_RIGHT]?.let { drive.zoneTo(Signal.TEMP_RIGHT, Command.TEMP_R_UP, Command.TEMP_R_DOWN, it) }
            }
        } catch (h: Halt) {
            return false
        }
        return true
    }

    /** One `key=value` per line, first line `v=1`, as [AutoClimateCodec]. */
    fun encode(record: MaxRecord): String = buildString {
        append("v=1\n")
        record.before.forEach { (s, v) -> append("before.").append(s.name).append('=').append(v).append('\n') }
        record.atMax.forEach { (s, v) -> append("atMax.").append(s.name).append('=').append(v).append('\n') }
    }

    /** Null for null, empty or unreadable text, or a record with nothing to compare. */
    fun decode(text: String?): MaxRecord? {
        val before = LinkedHashMap<Signal, Int>()
        val atMax = LinkedHashMap<Signal, Int>()
        for (line in text.orEmpty().lineSequence()) {
            val i = line.indexOf('=')
            if (i <= 0) continue
            val key = line.substring(0, i)
            val value = line.substring(i + 1).toIntOrNull() ?: continue
            val dot = key.indexOf('.')
            if (dot <= 0) continue
            val signal = Signal.entries.firstOrNull { it.name == key.substring(dot + 1) } ?: continue
            when (key.substring(0, dot)) {
                "before" -> before[signal] = value
                "atMax" -> atMax[signal] = value
            }
        }
        return if (atMax.isEmpty()) null else MaxRecord(before, atMax)
    }

    /** The signals MAX itself sets on this car. */
    private fun controlled(features: Features): List<Signal> = buildList {
        add(Signal.AC)
        add(Signal.RECIRC)
        add(Signal.WIND_LEVEL)
        if (features.hasAirflow) addAll(ControlDriver.AIRFLOW_SIGNALS)
        add(Signal.TEMP_LEFT)
        if (features.dualZone) add(Signal.TEMP_RIGHT)
    }

    private fun reported(state: ClimateState, signals: List<Signal>): Map<Signal, Int> =
        signals.mapNotNull { s -> state[s]?.let { s to it } }.toMap(LinkedHashMap())

    private val AIRFLOW_MODES = setOf(AirflowMode.FACE, AirflowMode.FACE_FEET, AirflowMode.FEET, AirflowMode.FEET_GLASS)
}
