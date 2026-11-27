package com.wk2.climate.app

import android.content.Context
import android.content.SharedPreferences
import com.wk2.climate.design.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The persisted [ThemeMode]. [SetupActivity] writes it; the service reads it
 * for the bar, the panel and the seat menus. As with [VehicleStore], each side
 * holds its own store and listens, so a tap on the setup screen recolours the
 * bar as soon as it lands.
 *
 * Kept apart from [VehicleStore] because the theme belongs to the head unit,
 * not to a car: it survives "ask me again" and a change of canbus id.
 */
class ThemeStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _mode = MutableStateFlow(read())
    val mode: StateFlow<ThemeMode> = _mode.asStateFlow()

    // A field, not an inline lambda: SharedPreferences holds it only weakly.
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> _mode.value = read() }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun set(mode: ThemeMode) {
        prefs.edit().putString(KEY_MODE, mode.name).commit()
        _mode.value = mode
    }

    private fun read(): ThemeMode = ThemeMode.fromName(prefs.getString(KEY_MODE, null))

    private companion object {
        const val PREFS = "theme"
        const val KEY_MODE = "mode"
    }
}
