package com.wk2.climate.bus

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeout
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

    private class Run(
        bus: VehicleBus,
        val features: Features,
        stop: StateFlow<StopReason?>,
        stepTimeoutMs: Long,
    ) {
        val applied = LinkedHashSet<PresetItem>()
        val skipped = LinkedHashSet<PresetItem>()

        private val drive = ControlDriver(bus, stop, stepTimeoutMs)

        suspend fun item(item: PresetItem, p: Preset) {
            val done = item.available(features) && when (item) {
                PresetItem.MAX_AC -> drive.toggleTo(Command.MAX_AC, Signal.AC_MAX, on = true)
                PresetItem.FRONT_DEFROST -> drive.toggleTo(Command.FRONT_DEFROST, Signal.FRONT_DEFROST, on = true)
                PresetItem.REAR_DEFROST -> drive.toggleTo(Command.REAR_DEFROST, Signal.REAR_DEFROST, on = true)
                PresetItem.WHEEL_HEAT -> drive.toggleTo(Command.WHEEL_HEAT, Signal.WHEEL_HEAT, on = true)
                PresetItem.TEMPERATURE -> temperature(checkNotNull(p.temperature))
                PresetItem.FAN -> fan(checkNotNull(p.fan))
                PresetItem.AIRFLOW -> drive.airflowTo(checkNotNull(p.airflow))
                PresetItem.DRIVER_SEAT -> seat(SeatSide.DRIVER, checkNotNull(p.driverSeat))
                PresetItem.PASSENGER_SEAT -> seat(SeatSide.PASSENGER, checkNotNull(p.passengerSeat))
            }
            if (done) applied += item else skipped += item
        }

        private suspend fun temperature(target: TempTarget): Boolean {
            val unit = drive.state.tempUnit
            val raw = ControlDriver.rawOf(target.inUnit(unit), unit)
            val left = drive.zoneTo(Signal.TEMP_LEFT, Command.TEMP_L_UP, Command.TEMP_L_DOWN, raw)
            if (!features.dualZone) return left
            val right = drive.zoneTo(Signal.TEMP_RIGHT, Command.TEMP_R_UP, Command.TEMP_R_DOWN, raw)
            return left && right
        }

        private suspend fun fan(target: FanTarget): Boolean = when (target) {
            FanTarget.Auto -> target.available(features) && drive.fanTo(Fan.Auto)
            is FanTarget.Level -> drive.fanTo(Fan.Level(target.step))
        }

        private suspend fun seat(side: SeatSide, target: SeatTarget): Boolean {
            if (!target.available(side, features)) return false
            val command = target.command(side)
            val goal = if (target == SeatTarget.HEAT_LOW || target == SeatTarget.COOL_LOW) SeatLevel.LOW else SeatLevel.HIGH
            return drive.seatTo(command, ControlDriver.SEAT_SIGNALS.getValue(command), goal)
        }
    }
}
