package com.wk2.climate.bus

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/** Why a preset stopped before it finished. */
enum class StopReason { DRIVER, ACC_OFF, DISCONNECTED, TIMEOUT }

/** What a preset run did, item by item. [stoppedBy] is null when it ran to the end. */
data class RunResult(val applied: Set<PresetItem>, val skipped: Set<PresetItem>, val stoppedBy: StopReason?)

/** This target as the car would report it in [unit]. Celsius setpoints move in half degrees. */
fun TempTarget.inUnit(unit: TempUnit): Temp = when (this) {
    TempTarget.Lo -> Temp.Lo
    TempTarget.Hi -> Temp.Hi
    is TempTarget.Degrees -> when (unit) {
        TempUnit.FAHRENHEIT -> Temp.Degrees(f.toFloat(), unit)
        TempUnit.CELSIUS -> Temp.Degrees(((f - 32) * 5 / 9.0 * 2).roundToInt() / 2f, unit)
    }
}

/**
 * Applies a [Preset] the way a driver would: one command at a time, each
 * decided from the state the car reports, each confirmed before the next.
 *
 * The commands are toggles, steps and cycles, and the macros move other
 * controls, so a precomputed command list would invert every later toggle the
 * moment one press was dropped. Reading before every press is what makes the
 * outcome what the car reports rather than what we hoped we sent.
 *
 * **Order.** Max A/C and front defrost first, because they move the fan,
 * airflow and setpoints; then temperature (driver zone, then passenger), fan,
 * airflow, rear defrost, heated wheel, seats.
 *
 * **One press** waits up to [STEP_TIMEOUT_MS] for the control it targets to
 * change -- for a toggle or the airflow, to reach its target. No change and the item is skipped, and the run moves on. So is an
 * item this car can't do, and one whose current value the car has never
 * reported: nothing is ever pressed blind.
 *
 * **The driver wins.** A stepped control that moves against our press, or a
 * seat that lands anywhere but the next step of its cycle, is the driver, and
 * the run stops. So does [stop] turning non-null (the service sets it on a
 * tap of our own controls, ACC off or a lost bus), and the whole run is
 * capped at [RUN_CAP_MS].
 *
 * Never sends `CLIMATE_POWER`: nothing here leads to it.
 */
object PresetRunner {

    const val STEP_TIMEOUT_MS = 1_500L
    const val MAX_PRESSES_PER_STEP = 30
    const val RUN_CAP_MS = 45_000L

    /** [stepTimeoutMs] and [runCapMs] are overridable for tests only. */
    suspend fun apply(
        bus: VehicleBus,
        features: Features,
        preset: Preset,
        stop: StateFlow<StopReason?>,
        stepTimeoutMs: Long = STEP_TIMEOUT_MS,
        runCapMs: Long = RUN_CAP_MS,
    ): RunResult {
        val run = Run(bus, features, stop, stepTimeoutMs)
        val p = preset.normalised()
        val stoppedBy = try {
            withTimeout(runCapMs) {
                for (item in ORDER) if (item in p.ticked()) run.item(item, p)
            }
            null
        } catch (e: TimeoutCancellationException) {
            StopReason.TIMEOUT
        } catch (h: Halt) {
            h.reason
        }
        return RunResult(run.applied, run.skipped, stoppedBy)
    }

    private val ORDER = listOf(
        PresetItem.MAX_AC, PresetItem.FRONT_DEFROST, PresetItem.TEMPERATURE, PresetItem.FAN, PresetItem.AIRFLOW,
        PresetItem.REAR_DEFROST, PresetItem.WHEEL_HEAT, PresetItem.DRIVER_SEAT, PresetItem.PASSENGER_SEAT,
    )

    private class Halt(val reason: StopReason) : Exception()

    private sealed interface Press<out T> {
        data class Changed<T>(val value: T) : Press<T>
        data object NoChange : Press<Nothing>
    }

    private class Run(
        val bus: VehicleBus,
        val features: Features,
        val stop: StateFlow<StopReason?>,
        val stepTimeoutMs: Long,
    ) {
        val applied = LinkedHashSet<PresetItem>()
        val skipped = LinkedHashSet<PresetItem>()

        private val state get() = bus.state.value

        suspend fun item(item: PresetItem, p: Preset) {
            val done = item.available(features) && when (item) {
                PresetItem.MAX_AC -> toggleOn(Command.MAX_AC, Signal.AC_MAX)
                PresetItem.FRONT_DEFROST -> toggleOn(Command.FRONT_DEFROST, Signal.FRONT_DEFROST)
                PresetItem.REAR_DEFROST -> toggleOn(Command.REAR_DEFROST, Signal.REAR_DEFROST)
                PresetItem.WHEEL_HEAT -> toggleOn(Command.WHEEL_HEAT, Signal.WHEEL_HEAT)
                PresetItem.TEMPERATURE -> temperature(checkNotNull(p.temperature))
                PresetItem.FAN -> fan(checkNotNull(p.fan))
                PresetItem.AIRFLOW -> airflow(checkNotNull(p.airflow))
                PresetItem.DRIVER_SEAT -> seat(SeatSide.DRIVER, checkNotNull(p.driverSeat))
                PresetItem.PASSENGER_SEAT -> seat(SeatSide.PASSENGER, checkNotNull(p.passengerSeat))
            }
            if (done) applied += item else skipped += item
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
         * Send [command] and wait for [read] to report [target] itself, not
         * just any change. A control derived from several signals -- airflow
         * is three -- passes through in-between values, because the vendor
         * reports each code as its own update.
         */
        private suspend fun <T> pressTo(command: Command, target: T, read: (ClimateState) -> T): Boolean {
            stop.value?.let { throw Halt(it) }
            bus.send(command)
            val reason = withTimeoutOrNull(stepTimeoutMs) {
                combine(bus.state, stop) { s, r -> r to read(s) }.first { (r, v) -> r != null || v == target }.first
            } ?: return read(state) == target
            throw Halt(reason)
        }

        private suspend fun toggleOn(command: Command, signal: Signal): Boolean {
            if (!state.has(signal)) return false
            if (state[signal] == 1) return true
            return pressTo(command, 1) { it[signal] }
        }

        private suspend fun temperature(target: TempTarget): Boolean {
            val left = zone(target, Signal.TEMP_LEFT, Command.TEMP_L_UP, Command.TEMP_L_DOWN)
            if (!features.dualZone) return left
            val right = zone(target, Signal.TEMP_RIGHT, Command.TEMP_R_UP, Command.TEMP_R_DOWN)
            return left && right
        }

        /** Steps one zone in raw units, LO below everything and HI above, until it reports [target]. */
        private suspend fun zone(target: TempTarget, signal: Signal, up: Command, down: Command): Boolean {
            val unit = state.tempUnit
            val goal = rank(rawOf(target.inUnit(unit), unit))
            repeat(MAX_PRESSES_PER_STEP) {
                val current = state[signal] ?: return false
                if (Temp.from(current, unit) == Temp.Unavailable) return false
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

        private suspend fun fan(target: FanTarget): Boolean = when (target) {
            FanTarget.Auto -> target.available(features) && toggleOn(Command.AUTO, Signal.AUTO)
            is FanTarget.Level -> fanLevel(target.step)
        }

        private suspend fun fanLevel(step: Int): Boolean {
            repeat(MAX_PRESSES_PER_STEP) {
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
                            Press.NoChange -> return false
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

        private suspend fun airflow(target: AirflowMode): Boolean {
            if (AIRFLOW_SIGNALS.none { state.has(it) }) return false
            if (state.airflow == target) return true
            val command = AIRFLOW_SETTERS[target] ?: return false
            return pressTo(command, target) { it.airflow }
        }

        /** Cycles the seat OFF -> HIGH -> LOW -> OFF (measured) until it reports [target]. */
        private suspend fun seat(side: SeatSide, target: SeatTarget): Boolean {
            if (!target.available(side, features)) return false
            val command = target.command(side)
            val signal = SEAT_SIGNALS.getValue(command)
            val goal = if (target == SeatTarget.HEAT_LOW || target == SeatTarget.COOL_LOW) SeatLevel.LOW else SeatLevel.HIGH
            repeat(MAX_PRESSES_PER_STEP) {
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
    }

    /** Raw setpoint for a decoded target, in the unit the car reports. */
    private fun rawOf(t: Temp, unit: TempUnit): Int = when (t) {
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

    private val AIRFLOW_SIGNALS = listOf(Signal.BLOW_UP, Signal.BLOW_BODY, Signal.BLOW_FOOT)

    private val AIRFLOW_SETTERS = mapOf(
        AirflowMode.FACE to Command.AIRFLOW_FACE,
        AirflowMode.FACE_FEET to Command.AIRFLOW_FACE_FEET,
        AirflowMode.FEET to Command.AIRFLOW_FEET,
        AirflowMode.FEET_GLASS to Command.AIRFLOW_FEET_GLASS,
    )

    private val SEAT_SIGNALS = mapOf(
        Command.SEAT_HEAT_L to Signal.SEAT_HEAT_L,
        Command.SEAT_HEAT_R to Signal.SEAT_HEAT_R,
        Command.SEAT_VENT_L to Signal.SEAT_VENT_L,
        Command.SEAT_VENT_R to Signal.SEAT_VENT_R,
    )

    private val NEXT_IN_CYCLE = mapOf(
        SeatLevel.OFF to SeatLevel.HIGH,
        SeatLevel.HIGH to SeatLevel.LOW,
        SeatLevel.LOW to SeatLevel.OFF,
    )
}
