package com.wk2.climate.bus

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/** Thrown out of a [ControlDriver] step when [reason] means the run must stop. */
internal class Halt(val reason: StopReason) : Exception()

/**
 * Drives one control at a time to an exact value, the way a driver would:
 * read the reported state, press once, wait for the car to report the
 * result, repeat. Shared by [PresetRunner] and [SynthMaxAc], which differ only
 * in which values they ask for.
 *
 * Every step returns false rather than pressing blind when the control's value
 * has never been reported, and false when a press changes nothing within
 * [stepTimeoutMs]. It throws [Halt] when [stop] turns non-null, or when a
 * stepped control moves against the press: that is the driver. Only the
 * control being stepped is judged; a macro's side effects on other controls
 * are not.
 */
internal class ControlDriver(
    private val bus: VehicleBus,
    private val stop: StateFlow<StopReason?>,
    private val stepTimeoutMs: Long,
) {

    val state: ClimateState get() = bus.state.value

    suspend fun toggleTo(command: Command, signal: Signal, on: Boolean): Boolean {
        if (!state.has(signal)) return false
        val target = if (on) 1 else 0
        if (state[signal] == target) return true
        return pressTo(command, target) { it[signal] }
    }

    /** Steps one zone in raw units, LO below everything and HI above, until it reports [raw]. */
    suspend fun zoneTo(signal: Signal, up: Command, down: Command, raw: Int): Boolean {
        val goal = rank(raw)
        repeat(PresetRunner.MAX_PRESSES_PER_STEP) {
            val current = state[signal] ?: return false
            if (Temp.from(current, state.tempUnit) == Temp.Unavailable) return false
            val at = rank(current)
            if (at == goal) return true
            val raising = goal > at
            when (val r = press(if (raising) up else down) { it[signal] }) {
                Press.NoChange -> return false
                is Press.Changed -> {
                    val moved = rank(r.value ?: return false)
                    if (if (raising) moved < at else moved > at) throw Halt(StopReason.DRIVER)
                }
            }
        }
        return false
    }

    /**
     * The blower to [target]: [Fan.Auto] through the AUTO toggle, or a manual
     * level 0..7. With [limitCounts], a press that changes nothing on the way
     * up means the car is at its top, which counts as reaching the target.
     */
    suspend fun fanTo(target: Fan, limitCounts: Boolean = false): Boolean {
        val step = when (target) {
            Fan.Auto -> return toggleTo(Command.AUTO, Signal.AUTO, on = true)
            Fan.Unavailable -> return false
            is Fan.Level -> target.step
        }
        repeat(PresetRunner.MAX_PRESSES_PER_STEP) {
            when (val f = state.fan) {
                Fan.Unavailable -> return false
                Fan.Auto -> when (val r = press(Command.FAN_UP) { it.fan }) {
                    // Leaving AUTO lands on whatever level the car chooses (3 on the WK2).
                    Press.NoChange -> return false
                    is Press.Changed -> if (r.value !is Fan.Level) return false
                }
                is Fan.Level -> {
                    if (f.step == step) return true
                    val raising = step > f.step
                    when (val r = press(if (raising) Command.FAN_UP else Command.FAN_DOWN) { it.fan }) {
                        Press.NoChange -> return limitCounts && raising
                        is Press.Changed -> {
                            val moved = r.value
                            if (moved !is Fan.Level) throw Halt(StopReason.DRIVER)
                            if (if (raising) moved.step < f.step else moved.step > f.step) throw Halt(StopReason.DRIVER)
                        }
                    }
                }
            }
        }
        return false
    }

    suspend fun airflowTo(mode: AirflowMode): Boolean {
        if (AIRFLOW_SIGNALS.none { state.has(it) }) return false
        if (state.airflow == mode) return true
        val command = AIRFLOW_SETTERS[mode] ?: return false
        return pressTo(command, mode) { it.airflow }
    }

    /** Cycles a seat OFF -> HIGH -> LOW -> OFF (measured) until it reports [goal]. */
    suspend fun seatTo(command: Command, signal: Signal, goal: SeatLevel): Boolean {
        repeat(PresetRunner.MAX_PRESSES_PER_STEP) {
            val level = SeatLevel.from(state[signal])
            if (level == SeatLevel.UNAVAILABLE) return false
            if (level == goal) return true
            when (val r = press(command) { SeatLevel.from(it[signal]) }) {
                Press.NoChange -> return false
                is Press.Changed -> if (r.value != NEXT_IN_CYCLE[level]) throw Halt(StopReason.DRIVER)
            }
        }
        return false
    }

    private sealed interface Press<out T> {
        data class Changed<T>(val value: T) : Press<T>
        data object NoChange : Press<Nothing>
    }

    /** Send [command] and wait for [read] to report something new. */
    private suspend fun <T> press(command: Command, read: (ClimateState) -> T): Press<T> {
        stop.value?.let { throw Halt(it) }
        val before = read(state)
        bus.send(command)
        val (reason, value) = withTimeoutOrNull(stepTimeoutMs) {
            combine(bus.state, stop) { s, r -> r to read(s) }.first { (r, v) -> r != null || v != before }
        } ?: return Press.NoChange
        if (reason != null) throw Halt(reason)
        return Press.Changed(value)
    }

    /**
     * Send [command] and wait for [read] to report [target] itself, not just
     * any change. A control derived from several signals -- airflow is three --
     * passes through in-between values, because the vendor reports each code
     * as its own update.
     */
    private suspend fun <T> pressTo(command: Command, target: T, read: (ClimateState) -> T): Boolean {
        stop.value?.let { throw Halt(it) }
        bus.send(command)
        val reason = withTimeoutOrNull(stepTimeoutMs) {
            combine(bus.state, stop) { s, r -> r to read(s) }.first { (r, v) -> r != null || v == target }.first
        } ?: return read(state) == target
        throw Halt(reason)
    }

    companion object {
        val AIRFLOW_SIGNALS = listOf(Signal.BLOW_UP, Signal.BLOW_BODY, Signal.BLOW_FOOT)

        private val AIRFLOW_SETTERS = mapOf(
            AirflowMode.FACE to Command.AIRFLOW_FACE,
            AirflowMode.FACE_FEET to Command.AIRFLOW_FACE_FEET,
            AirflowMode.FEET to Command.AIRFLOW_FEET,
            AirflowMode.FEET_GLASS to Command.AIRFLOW_FEET_GLASS,
        )

        private val NEXT_IN_CYCLE = mapOf(
            SeatLevel.OFF to SeatLevel.HIGH,
            SeatLevel.HIGH to SeatLevel.LOW,
            SeatLevel.LOW to SeatLevel.OFF,
        )

        /** The signal a seat command cycles. */
        val SEAT_SIGNALS = mapOf(
            Command.SEAT_HEAT_L to Signal.SEAT_HEAT_L,
            Command.SEAT_HEAT_R to Signal.SEAT_HEAT_R,
            Command.SEAT_VENT_L to Signal.SEAT_VENT_L,
            Command.SEAT_VENT_R to Signal.SEAT_VENT_R,
        )

        /** Raw setpoint for a decoded target, in the unit the car reports. */
        fun rawOf(t: Temp, unit: TempUnit): Int = when (t) {
            Temp.Lo -> Temp.SENTINEL_LO
            Temp.Hi -> Temp.SENTINEL_HI
            is Temp.Degrees -> if (unit == TempUnit.CELSIUS) (t.value * 2).roundToInt() else t.value.roundToInt()
            Temp.Unavailable -> Temp.SENTINEL_UNAVAILABLE
        }

        /** Orders raw setpoints with LO below every degree value and HI above. */
        private fun rank(raw: Int): Int = when (raw) {
            Temp.SENTINEL_LO -> Int.MIN_VALUE
            Temp.SENTINEL_HI -> Int.MAX_VALUE
            else -> raw
        }
    }
}
