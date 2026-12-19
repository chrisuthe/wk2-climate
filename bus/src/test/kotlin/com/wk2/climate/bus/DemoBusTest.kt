package com.wk2.climate.bus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoBusTest {

    @Test
    fun `it runs only when asked for and there is no vendor service`() {
        assertTrue(DemoBus.active(requested = true, vendorInstalled = false))
        assertFalse(DemoBus.active(requested = false, vendorInstalled = false))
    }

    @Test
    fun `it never runs where com syu ms is installed`() {
        assertFalse(DemoBus.active(requested = true, vendorInstalled = true))
        assertFalse(DemoBus.active(requested = false, vendorInstalled = true))
    }

    @Test
    fun `the demo car is a WK2 with seats, wheel and two zones, and no rear`() {
        val status = DemoBus.status(VehicleCatalog.bundled())
        assertEquals(DemoBus.VEHICLE_ID, status.vehicle.id)
        val f = status.features
        for (c in listOf(
            Command.SEAT_HEAT_L, Command.SEAT_HEAT_R, Command.SEAT_VENT_L, Command.SEAT_VENT_R,
            Command.WHEEL_HEAT, Command.TEMP_R_UP, Command.TEMP_R_DOWN, Command.MAX_AC,
        )) {
            assertTrue("$c", f.has(c))
        }
        assertTrue(f.dualZone)
        assertFalse(f.hasRear)
        assertTrue(status.pending.isEmpty())
    }

    @Test
    fun `the demo state is a winter morning`() {
        val s = DemoBus.STATE
        assertEquals(Temp.Degrees(70f, TempUnit.FAHRENHEIT), s.tempLeft)
        assertEquals(Temp.Degrees(70f, TempUnit.FAHRENHEIT), s.tempRight)
        assertEquals("28\u00B0F", OutsideTemp.label(s[Signal.TEMP_OUT]))
        assertEquals(12, s[Signal.VOLUME])
        assertFalse(s.autoOn)
    }

    @Test
    fun `its controls change state`() {
        val bus = DemoBus.bus()
        bus.send(Command.SEAT_HEAT_L)
        bus.send(Command.WHEEL_HEAT)
        bus.send(Command.TEMP_R_UP)
        bus.send(Command.VOL_UP)
        val s = bus.state.value
        assertEquals(SeatLevel.HIGH, s.seatHeatL)
        assertEquals(1, s[Signal.WHEEL_HEAT])
        assertEquals(Temp.Degrees(71f, TempUnit.FAHRENHEIT), s.tempRight)
        assertEquals(13, s[Signal.VOLUME])
    }
}
