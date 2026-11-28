package com.wk2.climate.ui

import androidx.compose.ui.unit.Density

/**
 * Keeps our windows their designed size whatever Android's *Smallest width*
 * developer setting or font size says.
 *
 * That setting changes the system density, and every size here is in dp, so
 * the 1080 x 227 bar grew with it: at 216 dpi it was 1.35x too wide and the
 * passenger seat and volume fell off the screen (issue #10; measured on the
 * `wk2_panel` emulator 2026-11-28). Drawing at the device's built-in density
 * instead keeps it pixel-identical to the default. Other apps still grow,
 * which is what the setting is for.
 */
object OverlayDensity {

    /** The density our overlays draw at: the device's own ([stableDpi]), font scale 1. */
    fun fixed(stableDpi: Int): Density = Density(stableDpi / 160f, fontScale = 1f)

    /**
     * The bar window's height. The navigation-bar area grows with the
     * setting too (32 px to 43 px on the emulator at 216 dpi), and a window
     * shorter than it would leave a strip of the factory bar showing -- and
     * tappable -- above ours. So the window covers [navBarPx] when that is
     * taller; it is never shorter than the design.
     */
    fun barWindowHeightPx(designPx: Int, navBarPx: Int?): Int = maxOf(designPx, navBarPx ?: 0)
}
