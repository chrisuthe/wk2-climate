package com.wk2.climate.app

import android.content.Context
import android.content.SharedPreferences
import com.wk2.climate.bus.AutoClimateCodec
import com.wk2.climate.bus.AutoClimateConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The persisted [AutoClimateConfig]. [SetupActivity] writes it; the service
 * reads it on each start. Same shape as [ThemeStore]: each side holds its own
 * store and listens.
 *
 * Head-unit wide, not per car, like the theme: items a car lacks are hidden in
 * the editor and skipped when applied. The text format, and the repair of
 * anything unreadable, is [AutoClimateCodec]'s.
 */
class AutoClimateStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _config = MutableStateFlow(read())
    val config: StateFlow<AutoClimateConfig> = _config.asStateFlow()

    // A field, not an inline lambda: SharedPreferences holds it only weakly.
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> _config.value = read() }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun update(change: (AutoClimateConfig) -> AutoClimateConfig) {
        val next = change(_config.value)
        prefs.edit().putString(KEY_CONFIG, AutoClimateCodec.encode(next)).commit()
        _config.value = next
    }

    private fun read(): AutoClimateConfig = AutoClimateCodec.decode(prefs.getString(KEY_CONFIG, null))

    private companion object {
        const val PREFS = "auto_climate"
        const val KEY_CONFIG = "config"
    }
}
