package com.wk2.climate.ui

import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayDensityTest {

    @Test
    fun `fixed density ignores the user's setting`() {
        assertEquals(Density(1f, 1f), OverlayDensity.fixed(160))
        assertEquals(1.5f, OverlayDensity.fixed(240).density)
        assertEquals(1f, OverlayDensity.fixed(240).fontScale)
    }

    @Test
    fun `the default WK2 window is the design height`() {
        assertEquals(227, OverlayDensity.barWindowHeightPx(designPx = 227, navBarPx = 227))
    }

    @Test
    fun `a taller bar area is covered`() {
        assertEquals(306, OverlayDensity.barWindowHeightPx(designPx = 227, navBarPx = 306))
    }

    @Test
    fun `a smaller or missing bar area keeps the design height`() {
        assertEquals(227, OverlayDensity.barWindowHeightPx(designPx = 227, navBarPx = 32))
        assertEquals(227, OverlayDensity.barWindowHeightPx(designPx = 227, navBarPx = null))
        assertEquals(227, OverlayDensity.barWindowHeightPx(designPx = 227, navBarPx = 0))
    }
}
