package com.wk2.climate.bus

import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** How one start went, for the log and the toast. */
sealed interface Outcome {
    /** Both rules are off. */
    data object Disabled : Outcome

    data object NoOutsideTemp : Outcome
    data class NoRule(val outsideF: Int) : Outcome

    /** The rule fired, but nothing ticked in its preset is something this car has. */
    data class NothingToApply(val side: RuleSide) : Outcome

    /** The rule fired, but the climate system is off, silent or unreachable. It is never turned on. */
    data class ClimateOff(val side: RuleSide) : Outcome

    data class Applied(
        val side: RuleSide,
        val outsideF: Int,
        val applied: Set<PresetItem>,
        val skipped: Set<PresetItem>,
    ) : Outcome

    /** [side] is null when it stopped before a rule was chosen. */
    data class Stopped(val side: RuleSide?, val reason: StopReason) : Outcome
}

/**
 * One truck start, end to end: settle, read the outside temperature, pick a
 * rule, check the climate system is on, apply the preset.
 *
 * The settle lets the burst of frames the decoder box sends on wake land
 * before anything is read. A cold boot can be slow to report the outside
 * temperature, so it is waited for, up to [OUTSIDE_WAIT_MS]. The reading at
 * that moment may be the cached one from the last drive; it is the same number
 * the truck itself shows at start, and that is accepted.
 *
 * Every wait races [stop], so a tap on our controls during the settle stops
 * the run before a single press.
 */
object AutoClimateStart {

    const val SETTLE_MS = 5_000L
    const val OUTSIDE_WAIT_MS = 60_000L

    suspend fun run(
        bus: VehicleBus,
        features: Features,
        config: AutoClimateConfig,
        stop: StateFlow<StopReason?>,
    ): Outcome {
        if (!config.hot.enabled && !config.cold.enabled) return Outcome.Disabled

        withTimeoutOrNull(SETTLE_MS) { stop.first { it != null } }
            ?.let { return Outcome.Stopped(null, it) }

        val (reason, outsideF) = withTimeoutOrNull(OUTSIDE_WAIT_MS) {
            combine(bus.state, stop) { s, r -> r to OutsideTemp.outsideF(s[Signal.TEMP_OUT]) }
                .first { (r, f) -> r != null || f != null }
        } ?: return Outcome.NoOutsideTemp
        if (reason != null) return Outcome.Stopped(null, reason)
        checkNotNull(outsideF)

        val side = config.ruleFor(outsideF) ?: return Outcome.NoRule(outsideF)
        val preset = config.rule(side).preset.normalised()
        if (preset.ticked().none { it.available(features) }) return Outcome.NothingToApply(side)

        val s = bus.state.value
        if (!bus.connected.value || !s.hasClimateData || !s.powerOn) return Outcome.ClimateOff(side)

        val result = PresetRunner.apply(bus, features, preset, stop)
        return result.stoppedBy?.let { Outcome.Stopped(side, it) }
            ?: Outcome.Applied(side, outsideF, result.applied, result.skipped)
    }
}
