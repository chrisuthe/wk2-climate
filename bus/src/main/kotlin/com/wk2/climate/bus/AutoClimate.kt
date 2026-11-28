package com.wk2.climate.bus

/**
 * Auto climate at start: two rules, each a threshold on the outside
 * temperature and a preset to apply when it's crossed. Everything in here is
 * whole degrees Fahrenheit, whatever unit the truck displays.
 *
 * A preset is "only what you tick": every field is optional, and an unticked
 * one leaves that control exactly as the car has it.
 */
enum class RuleSide { HOT, COLD }

/** A zone setpoint target, for both zones. */
sealed interface TempTarget {
    data object Lo : TempTarget
    data object Hi : TempTarget

    /** [f] is a Fahrenheit setpoint in [MIN_F]..[MAX_F], the range this vehicle's setpoint reaches. */
    data class Degrees(val f: Int) : TempTarget

    companion object {
        const val MIN_F = 60
        const val MAX_F = 84
    }
}

sealed interface FanTarget {
    /** The car's AUTO, which owns the blower and the airflow. */
    data object Auto : FanTarget

    /** A manual blower step in 1..[Fan.MAX_STEP]. */
    data class Level(val step: Int) : FanTarget
}

/** One seat's choice. The car makes heat and cool mutually exclusive, so it is one choice. */
enum class SeatTarget { HEAT_LOW, HEAT_HIGH, COOL_LOW, COOL_HIGH }

/** The tickable rows of a preset, in the order the editor shows them. */
enum class PresetItem { TEMPERATURE, FAN, AIRFLOW, MAX_AC, FRONT_DEFROST, REAR_DEFROST, DRIVER_SEAT, PASSENGER_SEAT, WHEEL_HEAT }

data class Preset(
    val temperature: TempTarget? = null,
    val fan: FanTarget? = null,
    val airflow: AirflowMode? = null,
    val maxAc: Boolean = false,
    val frontDefrost: Boolean = false,
    val rearDefrost: Boolean = false,
    val driverSeat: SeatTarget? = null,
    val passengerSeat: SeatTarget? = null,
    val wheelHeat: Boolean = false,
) {

    /**
     * This preset with the macros' ownership enforced, so a stale or
     * hand-edited one is fixed rather than trusted.
     *
     * Max A/C drives the setpoints to LO, the fan to 7 and the airflow to
     * face, and the car toggles it against front defrost; front defrost drives
     * the fan to 6 and the airflow to the glass; AUTO owns the airflow. A
     * preset that also asked for any of those would fight its own macro.
     */
    fun normalised(): Preset {
        var p = copy(
            temperature = (temperature as? TempTarget.Degrees)
                ?.let { TempTarget.Degrees(it.f.coerceIn(TempTarget.MIN_F, TempTarget.MAX_F)) }
                ?: temperature,
            fan = (fan as? FanTarget.Level)?.let { FanTarget.Level(it.step.coerceIn(1, Fan.MAX_STEP)) } ?: fan,
            airflow = airflow?.takeIf { it in AIRFLOW_MODES },
        )
        if (p.maxAc) p = p.copy(frontDefrost = false, temperature = null, fan = null, airflow = null)
        if (p.frontDefrost) p = p.copy(fan = null, airflow = null)
        if (p.fan == FanTarget.Auto) p = p.copy(airflow = null)
        return p
    }

    fun ticked(): List<PresetItem> = PresetItem.entries.filter { isTicked(it) }

    /** The item that controls [item] in this preset, so the editor can grey it out; null if it's free. */
    fun ownedBy(item: PresetItem): PresetItem? = when {
        maxAc && item in MAX_AC_OWNS -> PresetItem.MAX_AC
        frontDefrost && item in FRONT_DEFROST_OWNS -> PresetItem.FRONT_DEFROST
        fan == FanTarget.Auto && item == PresetItem.AIRFLOW -> PresetItem.FAN
        else -> null
    }

    private fun isTicked(item: PresetItem): Boolean = when (item) {
        PresetItem.TEMPERATURE -> temperature != null
        PresetItem.FAN -> fan != null
        PresetItem.AIRFLOW -> airflow != null
        PresetItem.MAX_AC -> maxAc
        PresetItem.FRONT_DEFROST -> frontDefrost
        PresetItem.REAR_DEFROST -> rearDefrost
        PresetItem.DRIVER_SEAT -> driverSeat != null
        PresetItem.PASSENGER_SEAT -> passengerSeat != null
        PresetItem.WHEEL_HEAT -> wheelHeat
    }

    private companion object {
        val AIRFLOW_MODES = setOf(AirflowMode.FACE, AirflowMode.FACE_FEET, AirflowMode.FEET, AirflowMode.FEET_GLASS)
        val MAX_AC_OWNS = setOf(PresetItem.TEMPERATURE, PresetItem.FAN, PresetItem.AIRFLOW, PresetItem.FRONT_DEFROST)
        val FRONT_DEFROST_OWNS = setOf(PresetItem.FAN, PresetItem.AIRFLOW, PresetItem.MAX_AC)
    }
}

/** Whether this car can do [this] at all: its command table, narrowed by the driver's answers. */
fun PresetItem.available(features: Features): Boolean = when (this) {
    PresetItem.TEMPERATURE -> features.has(Command.TEMP_L_UP) && features.has(Command.TEMP_L_DOWN)
    PresetItem.FAN -> features.has(Command.FAN_UP) && features.has(Command.FAN_DOWN)
    PresetItem.AIRFLOW -> features.hasAirflow
    PresetItem.MAX_AC -> features.has(Command.MAX_AC)
    PresetItem.FRONT_DEFROST -> features.has(Command.FRONT_DEFROST)
    PresetItem.REAR_DEFROST -> features.has(Command.REAR_DEFROST)
    PresetItem.DRIVER_SEAT -> SeatTarget.entries.any { it.available(SeatSide.DRIVER, features) }
    PresetItem.PASSENGER_SEAT -> SeatTarget.entries.any { it.available(SeatSide.PASSENGER, features) }
    PresetItem.WHEEL_HEAT -> features.has(Command.WHEEL_HEAT)
}

/** AUTO also needs the AUTO command; a manual level needs only the fan steps. */
fun FanTarget.available(features: Features): Boolean =
    PresetItem.FAN.available(features) && (this !is FanTarget.Auto || features.has(Command.AUTO))

fun SeatTarget.available(side: SeatSide, features: Features): Boolean = features.has(command(side))

/** The command that cycles this choice on [side]. */
fun SeatTarget.command(side: SeatSide): Command {
    val heat = this == SeatTarget.HEAT_LOW || this == SeatTarget.HEAT_HIGH
    return when (side) {
        SeatSide.DRIVER -> if (heat) Command.SEAT_HEAT_L else Command.SEAT_VENT_L
        SeatSide.PASSENGER -> if (heat) Command.SEAT_HEAT_R else Command.SEAT_VENT_R
    }
}

data class Rule(val enabled: Boolean, val thresholdF: Int, val preset: Preset = Preset())

/** Turning a rule on moved its threshold so the two rules don't overlap. */
data class Nudge(val side: RuleSide, val movedToF: Int)

/**
 * The two rules. They never overlap: with both on, the hot threshold is at
 * least 1 F above the cold one, and every way of changing a threshold keeps
 * it so. Each range also keeps one degree spare at its far end
 * ([MIN_F] + 1 for hot, [MAX_F] − 1 for cold), so turning the other rule on
 * always has a valid value to land on.
 */
data class AutoClimateConfig(
    val hot: Rule = Rule(enabled = false, thresholdF = 80),
    val cold: Rule = Rule(enabled = false, thresholdF = 40),
) {

    fun rule(side: RuleSide): Rule = when (side) {
        RuleSide.HOT -> hot
        RuleSide.COLD -> cold
    }

    fun range(side: RuleSide): IntRange = when (side) {
        RuleSide.HOT -> (if (cold.enabled) minOf(cold.thresholdF + 1, MAX_F) else MIN_F + 1)..MAX_F
        RuleSide.COLD -> MIN_F..(if (hot.enabled) maxOf(hot.thresholdF - 1, MIN_F) else MAX_F - 1)
    }

    fun withThreshold(side: RuleSide, f: Int): AutoClimateConfig =
        withRule(side, rule(side).copy(thresholdF = f.coerceIn(range(side))))

    fun withEnabled(side: RuleSide, on: Boolean): Pair<AutoClimateConfig, Nudge?> {
        val switched = withRule(side, rule(side).copy(enabled = on))
        if (!on) return switched to null
        val saved = rule(side).thresholdF
        val clamped = saved.coerceIn(switched.range(side))
        val result = switched.withRule(side, switched.rule(side).copy(thresholdF = clamped))
        return result to (if (clamped != saved) Nudge(side, clamped) else null)
    }

    fun withPreset(side: RuleSide, preset: Preset): AutoClimateConfig =
        withRule(side, rule(side).copy(preset = preset.normalised()))

    /** The rule this outside temperature fires, if any. Strict: "hotter than 80" does not fire at 80. */
    fun ruleFor(outsideF: Int): RuleSide? = when {
        hot.enabled && outsideF > hot.thresholdF -> RuleSide.HOT
        cold.enabled && outsideF < cold.thresholdF -> RuleSide.COLD
        else -> null
    }

    private fun withRule(side: RuleSide, rule: Rule): AutoClimateConfig = when (side) {
        RuleSide.HOT -> copy(hot = rule)
        RuleSide.COLD -> copy(cold = rule)
    }

    companion object {
        const val MIN_F = -30
        const val MAX_F = 120
    }
}
