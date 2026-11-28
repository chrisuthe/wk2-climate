package com.wk2.climate.bus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OutsideTempTest {

    @Test
    fun `fahrenheit reading with bit 28 set`() {
        // 0x744 = 1860: (1860 - 1000) / 10 = 86 F, the vehicle sample in Signal.TEMP_OUT.
        assertEquals(86, OutsideTemp.outsideF(0x10000744))
    }

    @Test
    fun `celsius reading with bit 28 clear converts to F`() {
        assertEquals(68, OutsideTemp.outsideF(1000 + 200)) // 20.0 C
    }

    @Test
    fun `negative celsius`() {
        assertEquals(-4, OutsideTemp.outsideF(1000 - 200)) // -20.0 C
    }

    @Test
    fun `zero and null are no reading`() {
        assertNull(OutsideTemp.outsideF(0))
        assertNull(OutsideTemp.outsideF(null))
    }

    @Test
    fun `out of window is no reading`() {
        assertNull(OutsideTemp.outsideF(0x10000000 or (1000 + 2000))) // 200 F
    }
}
