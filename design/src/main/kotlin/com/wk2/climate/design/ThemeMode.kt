package com.wk2.climate.design

/**
 * How the bar, the panel and the seat menus choose between [Palette.DAY] and
 * [Palette.NIGHT]. See [Palette.forMode].
 */
enum class ThemeMode {
    /** Follow the vehicle's illumination signal: headlights on is night. */
    AUTO,
    LIGHT,
    DARK;

    companion object {
        /** A saved name; missing or unknown reads as [AUTO], today's behaviour. */
        fun fromName(name: String?): ThemeMode = entries.firstOrNull { it.name == name } ?: AUTO
    }
}
