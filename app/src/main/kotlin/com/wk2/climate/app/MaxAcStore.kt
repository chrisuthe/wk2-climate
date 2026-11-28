package com.wk2.climate.app

import android.content.Context
import android.content.SharedPreferences
import com.wk2.climate.bus.MaxRecord
import com.wk2.climate.bus.SynthMaxAc
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The synthesized MAX A/C in progress, or null. Persisted so an ignition cycle
 * mid-MAX can still restore (multi-vehicle spec section 8). Same shape as
 * [ThemeStore]; the text format is [SynthMaxAc]'s.
 */
class MaxAcStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val _record = MutableStateFlow(read())
    val record: StateFlow<MaxRecord?> = _record.asStateFlow()

    // A field, not an inline lambda: SharedPreferences holds it only weakly.
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> _record.value = read() }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
    }

    fun set(record: MaxRecord?) {
        prefs.edit().apply {
            if (record == null) remove(KEY_RECORD) else putString(KEY_RECORD, SynthMaxAc.encode(record))
        }.commit()
        _record.value = record
    }

    private fun read(): MaxRecord? = SynthMaxAc.decode(prefs.getString(KEY_RECORD, null))

    private companion object {
        const val PREFS = "max_ac"
        const val KEY_RECORD = "record"
    }
}
