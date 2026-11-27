package com.wk2.climate.ui

import com.wk2.climate.design.Palette
import com.wk2.climate.design.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * The owner's theme choice, from a saved name to the [Palette] drawn with.
 *
 * AUTO is the illumination policy unchanged -- [IlluminationPaletteTest] owns
 * why an unreported value is night. LIGHT and DARK are the driver's explicit
 * choice, so they win over the vehicle, including over "never reported".
 */
class ThemeModePaletteTest {

    @Test
    fun `auto follows illumination`() {
        assertSame(Palette.NIGHT, Palette.forMode(ThemeMode.AUTO, null))
        assertSame(Palette.DAY, Palette.forMode(ThemeMode.AUTO, false))
        assertSame(Palette.NIGHT, Palette.forMode(ThemeMode.AUTO, true))
    }

    @Test
    fun `light is day whatever the car reports`() {
        assertSame(Palette.DAY, Palette.forMode(ThemeMode.LIGHT, null))
        assertSame(Palette.DAY, Palette.forMode(ThemeMode.LIGHT, false))
        assertSame(Palette.DAY, Palette.forMode(ThemeMode.LIGHT, true))
    }

    @Test
    fun `dark is night whatever the car reports`() {
        assertSame(Palette.NIGHT, Palette.forMode(ThemeMode.DARK, null))
        assertSame(Palette.NIGHT, Palette.forMode(ThemeMode.DARK, false))
        assertSame(Palette.NIGHT, Palette.forMode(ThemeMode.DARK, true))
    }

    @Test
    fun `an unknown or missing saved name reads as auto`() {
        // A fresh install has nothing saved, and must look exactly as it did
        // before the setting existed. A name this build does not know (an
        // entry renamed later) must not crash the bar.
        assertEquals(ThemeMode.AUTO, ThemeMode.fromName(null))
        assertEquals(ThemeMode.AUTO, ThemeMode.fromName("SEPIA"))
        assertEquals(ThemeMode.DARK, ThemeMode.fromName("DARK"))
    }
}
