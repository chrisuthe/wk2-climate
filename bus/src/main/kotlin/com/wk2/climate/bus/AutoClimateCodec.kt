package com.wk2.climate.bus

/**
 * [AutoClimateConfig] as text for SharedPreferences.
 *
 * One `key=value` per line, first line `v=1`, keys prefixed `hot.` or `cold.`.
 * Plain text rather than JSON because `:bus` has no JSON library on its JVM
 * test classpath, and the shape is flat.
 *
 * Decoding never fails: a missing or unreadable key takes that field's
 * default. What comes back is repaired rather than trusted -- presets are
 * normalised, each threshold is clamped into its side's widest range, and if
 * both rules are on and overlap, the cold rule is turned off (its threshold
 * and preset are kept).
 */
object AutoClimateCodec {

    private const val VERSION = "1"

    fun encode(config: AutoClimateConfig): String = buildString {
        append("v=").append(VERSION).append('\n')
        for (side in RuleSide.entries) {
            val r = config.rule(side)
            val p = r.preset
            val k = prefix(side)
            line(k + "enabled", flag(r.enabled))
            line(k + "threshold", r.thresholdF.toString())
            p.temperature?.let { line(k + "temp", it.encode()) }
            p.fan?.let { line(k + "fan", it.encode()) }
            p.airflow?.let { line(k + "airflow", it.name) }
            line(k + "maxAc", flag(p.maxAc))
            line(k + "frontDefrost", flag(p.frontDefrost))
            line(k + "rearDefrost", flag(p.rearDefrost))
            line(k + "wheelHeat", flag(p.wheelHeat))
            p.driverSeat?.let { line(k + "driverSeat", it.name) }
            p.passengerSeat?.let { line(k + "passengerSeat", it.name) }
        }
    }

    fun decode(text: String?): AutoClimateConfig {
        val values = text.orEmpty().lineSequence()
            .mapNotNull { line ->
                val i = line.indexOf('=')
                if (i <= 0) null else line.substring(0, i).trim() to line.substring(i + 1).trim()
            }
            .toMap()
        val defaults = AutoClimateConfig()
        val hot = decodeRule(values, RuleSide.HOT, defaults.hot, (AutoClimateConfig.MIN_F + 1)..AutoClimateConfig.MAX_F)
        val cold = decodeRule(values, RuleSide.COLD, defaults.cold, AutoClimateConfig.MIN_F..(AutoClimateConfig.MAX_F - 1))
        val overlap = hot.enabled && cold.enabled && hot.thresholdF <= cold.thresholdF
        return AutoClimateConfig(hot = hot, cold = if (overlap) cold.copy(enabled = false) else cold)
    }

    private fun decodeRule(values: Map<String, String>, side: RuleSide, default: Rule, range: IntRange): Rule {
        val k = prefix(side)
        fun bool(key: String) = values[k + key] == "1"
        val preset = Preset(
            temperature = values[k + "temp"]?.let(::decodeTemp),
            fan = values[k + "fan"]?.let(::decodeFan),
            airflow = values[k + "airflow"]?.let { name -> AirflowMode.entries.firstOrNull { it.name == name } },
            maxAc = bool("maxAc"),
            frontDefrost = bool("frontDefrost"),
            rearDefrost = bool("rearDefrost"),
            wheelHeat = bool("wheelHeat"),
            driverSeat = values[k + "driverSeat"]?.let(::decodeSeat),
            passengerSeat = values[k + "passengerSeat"]?.let(::decodeSeat),
        ).normalised()
        return Rule(
            enabled = values[k + "enabled"]?.let { it == "1" } ?: default.enabled,
            thresholdF = (values[k + "threshold"]?.toIntOrNull() ?: default.thresholdF).coerceIn(range),
            preset = preset,
        )
    }

    private fun prefix(side: RuleSide) = side.name.lowercase() + "."

    private fun flag(on: Boolean) = if (on) "1" else "0"

    private fun StringBuilder.line(key: String, value: String) {
        append(key).append('=').append(value).append('\n')
    }

    private fun TempTarget.encode(): String = when (this) {
        TempTarget.Lo -> "LO"
        TempTarget.Hi -> "HI"
        is TempTarget.Degrees -> f.toString()
    }

    private fun decodeTemp(s: String): TempTarget? = when (s) {
        "LO" -> TempTarget.Lo
        "HI" -> TempTarget.Hi
        else -> s.toIntOrNull()?.let { TempTarget.Degrees(it) }
    }

    private fun FanTarget.encode(): String = when (this) {
        FanTarget.Auto -> "AUTO"
        is FanTarget.Level -> step.toString()
    }

    private fun decodeFan(s: String): FanTarget? =
        if (s == "AUTO") FanTarget.Auto else s.toIntOrNull()?.let { FanTarget.Level(it) }

    private fun decodeSeat(s: String): SeatTarget? = SeatTarget.entries.firstOrNull { it.name == s }
}
