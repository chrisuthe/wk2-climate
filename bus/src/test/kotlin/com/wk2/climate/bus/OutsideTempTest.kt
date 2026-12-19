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

    // ---- the unit and the label the panel and the status bar share ----

    @Test
    fun `the unit comes from bit 28 of the outside word`() {
        assertEquals(TempUnit.FAHRENHEIT, OutsideTemp.unit(0x10000744))
        assertEquals(TempUnit.CELSIUS, OutsideTemp.unit(1000 + 200))
        assertNull(OutsideTemp.unit(0))
        assertNull(OutsideTemp.unit(null))
        assertNull(OutsideTemp.unit(0x10000000 or (1000 + 2000)))
    }

    @Test
    fun `a fahrenheit truck reads in fahrenheit`() {
        assertEquals("28\u00B0F", OutsideTemp.label(0x10000000 or (1000 + 280)))
        assertEquals("86\u00B0F", OutsideTemp.label(0x10000744))
    }

    @Test
    fun `a celsius truck reads in celsius, from its own tenths`() {
        assertEquals("-2\u00B0C", OutsideTemp.label(1000 - 20))
        assertEquals("20\u00B0C", OutsideTemp.label(1000 + 200))
    }

    @Test
    fun `no reading has no label`() {
        assertNull(OutsideTemp.label(0))
        assertNull(OutsideTemp.label(null))
    }

    @Test
    fun `word builds what the decoder box sends`() {
        assertEquals(0x10000744, OutsideTemp.word(86.0, TempUnit.FAHRENHEIT))
        assertEquals(1000 - 20, OutsideTemp.word(-2.0, TempUnit.CELSIUS))
    }
}
