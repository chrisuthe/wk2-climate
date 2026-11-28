package com.wk2.climate.bus

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ControlDriverTest {

    private fun driver(bus: VehicleBus) = ControlDriver(bus, MutableStateFlow(null), PresetRunner.STEP_TIMEOUT_MS)

    private fun manual(level: Int) = FakeVehicleBus().apply { inject(Signal.AUTO, 0); inject(Signal.WIND_LEVEL, level) }

    @Test
    fun `toggleTo turns a toggle off`() = runTest {
        val bus = FakeVehicleBus()
        assertTrue(driver(bus).toggleTo(Command.AC, Signal.AC, on = false))
        assertFalse(bus.state.value.acOn)
    }

    @Test
    fun `toggleTo already there sends nothing`() = runTest {
        val bus = FakeVehicleBus()
        assertTrue(driver(bus).toggleTo(Command.AC, Signal.AC, on = true))
        assertTrue(bus.sent.isEmpty())
    }

    @Test
    fun `zoneTo reaches an exact raw value either way`() = runTest {
        val bus = FakeVehicleBus()
        val d = driver(bus)
        assertTrue(d.zoneTo(Signal.TEMP_LEFT, Command.TEMP_L_UP, Command.TEMP_L_DOWN, raw = 64))
        assertEquals(64, bus.state.value[Signal.TEMP_LEFT])
        assertTrue(d.zoneTo(Signal.TEMP_LEFT, Command.TEMP_L_UP, Command.TEMP_L_DOWN, raw = 70))
        assertEquals(70, bus.state.value[Signal.TEMP_LEFT])
    }

    @Test
    fun `zoneTo reaches LO`() = runTest {
        val bus = FakeVehicleBus()
        assertTrue(driver(bus).zoneTo(Signal.TEMP_LEFT, Command.TEMP_L_UP, Command.TEMP_L_DOWN, raw = Temp.SENTINEL_LO))
        assertEquals(Temp.Lo, bus.state.value.tempLeft)
    }

    @Test
    fun `fanTo level 0`() = runTest {
        val bus = manual(3)
        assertTrue(driver(bus).fanTo(Fan.Level(0)))
        assertEquals(Fan.Level(0), bus.state.value.fan)
    }

    @Test
    fun `fanTo AUTO`() = runTest {
        val bus = manual(3)
        assertTrue(driver(bus).fanTo(Fan.Auto))
        assertTrue(bus.state.value.autoOn)
    }

    @Test
    fun `fanTo counts a stopped step as the limit only when asked`() = runTest {
        assertFalse(driver(DeafBus(manual(4), setOf(Command.FAN_UP))).fanTo(Fan.Level(7)))
        assertTrue(driver(DeafBus(manual(4), setOf(Command.FAN_UP))).fanTo(Fan.Level(7), limitCounts = true))
    }
}
