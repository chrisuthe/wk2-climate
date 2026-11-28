package com.wk2.climate.bus

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SynthMaxAcTest {

    private val all = Features.allYes(VehicleCatalog.bundled()[2687350]!!.table)
    private fun noStop() = MutableStateFlow<StopReason?>(null)

    private fun manualFeet() = FakeVehicleBus().apply {
        inject(Signal.AUTO, 0); inject(Signal.WIND_LEVEL, 2)
        inject(Signal.BLOW_BODY, 0); inject(Signal.BLOW_FOOT, 1)
        inject(Signal.AC, 0); inject(Signal.RECIRC, 0)
    }

    private fun assertAtMax(s: ClimateState) {
        assertTrue(s.acOn)
        assertTrue(s.recircOn)
        assertEquals(Fan.Level(7), s.fan)
        assertEquals(AirflowMode.FACE, s.airflow)
        assertEquals(Temp.Lo, s.tempLeft)
        assertEquals(Temp.Lo, s.tempRight)
    }

    @Test
    fun `engage drives every target and records before and after`() = runTest {
        val bus = FakeVehicleBus()
        val before = SynthMaxAc.SNAPSHOT_SIGNALS.associateWith { bus.state.value[it]!! }
        val r = SynthMaxAc.engage(bus, all, noStop())!!
        assertEquals(before, r.before)
        assertEquals(Temp.SENTINEL_LO, r.atMax[Signal.TEMP_LEFT])
        assertEquals(7, r.atMax[Signal.WIND_LEVEL])
        assertAtMax(bus.state.value)
    }

    @Test
    fun `engage never sends MAX_AC or CLIMATE_POWER`() = runTest {
        val bus = FakeVehicleBus()
        SynthMaxAc.engage(bus, all, noStop())
        assertFalse(Command.MAX_AC in bus.sent)
        assertFalse(Command.CLIMATE_POWER in bus.sent)
    }

    @Test
    fun `restore after engage from AUTO turns AUTO back on and the zones to 68`() = runTest {
        val bus = FakeVehicleBus()
        val r = SynthMaxAc.engage(bus, all, noStop())!!
        assertTrue(SynthMaxAc.restore(bus, all, r, noStop()))
        val s = bus.state.value
        assertTrue(s.autoOn)
        assertEquals(Fan.Auto, s.fan)
        assertFalse(s.recircOn)
        assertEquals(Temp.Degrees(68f, TempUnit.FAHRENHEIT), s.tempLeft)
        assertEquals(Temp.Degrees(68f, TempUnit.FAHRENHEIT), s.tempRight)
    }

    @Test
    fun `restore from manual puts back fan airflow and toggles`() = runTest {
        val bus = manualFeet()
        val r = SynthMaxAc.engage(bus, all, noStop())!!
        assertAtMax(bus.state.value)
        assertTrue(SynthMaxAc.restore(bus, all, r, noStop()))
        val s = bus.state.value
        assertEquals(Fan.Level(2), s.fan)
        assertEquals(AirflowMode.FEET, s.airflow)
        assertFalse(s.acOn)
        assertFalse(s.recircOn)
        assertFalse(s.autoOn)
    }

    @Test
    fun `restore leaves a signal it never saw alone`() = runTest {
        val noRecirc = FakeVehicleBus.VEHICLE_BASELINE.let { base ->
            ClimateState.of(*Signal.entries.filter { it != Signal.RECIRC && base.has(it) }.map { it to base[it]!! }.toTypedArray())
        }
        val bus = FakeVehicleBus(noRecirc)
        val r = SynthMaxAc.engage(bus, all, noStop())!!
        assertFalse(Signal.RECIRC in r.before)
        assertFalse(Signal.RECIRC in r.atMax)
        SynthMaxAc.restore(bus, all, r, noStop())
        assertFalse(Command.RECIRC in bus.sent)
    }

    @Test
    fun `restore hits an exact celsius setpoint`() = runTest {
        val bus = RawStepBus(ClimateState.of(Signal.TEMP_UNIT to 0, Signal.POWER to 1, Signal.TEMP_LEFT to 40))
        val record = MaxRecord(before = mapOf(Signal.TEMP_LEFT to 44), atMax = mapOf(Signal.TEMP_LEFT to 40))
        assertTrue(SynthMaxAc.restore(bus, all, record, noStop()))
        assertEquals(44, bus.state.value[Signal.TEMP_LEFT])
    }

    @Test
    fun `engage on a car without airflow setters leaves airflow`() = runTest {
        val bare = Features.allYes(
            CommandTable(
                mapOf(
                    Command.AC to 1, Command.AUTO to 2, Command.RECIRC to 3,
                    Command.TEMP_L_UP to 4, Command.TEMP_L_DOWN to 5, Command.FAN_UP to 6, Command.FAN_DOWN to 7,
                ),
            ),
        )
        val bus = FakeVehicleBus()
        val r = SynthMaxAc.engage(bus, bare, noStop())!!
        assertTrue(bus.sent.none { it.name.startsWith("AIRFLOW") })
        assertTrue(ControlDriver.AIRFLOW_SIGNALS.none { it in r.atMax })
        assertFalse(Signal.TEMP_RIGHT in r.atMax)
    }

    @Test
    fun `engage already at every target sends nothing`() = runTest {
        val bus = FakeVehicleBus().apply {
            inject(Signal.AUTO, 0); inject(Signal.AC, 1); inject(Signal.RECIRC, 1); inject(Signal.WIND_LEVEL, 7)
            inject(Signal.BLOW_BODY, 1); inject(Signal.TEMP_LEFT, Temp.SENTINEL_LO); inject(Signal.TEMP_RIGHT, Temp.SENTINEL_LO)
        }
        assertNotNull(SynthMaxAc.engage(bus, all, noStop()))
        assertTrue(bus.sent.isEmpty())
    }

    @Test
    fun `a fan that stops rising counts as its limit`() = runTest {
        val fake = FakeVehicleBus().apply { inject(Signal.AUTO, 0); inject(Signal.WIND_LEVEL, 4) }
        val r = SynthMaxAc.engage(DeafBus(fake, setOf(Command.FAN_UP)), all, noStop())
        assertNotNull(r)
        assertEquals(4, r!!.atMax[Signal.WIND_LEVEL])
    }

    @Test
    fun `engage stopped by the driver returns null`() = runTest {
        val stop = noStop()
        val bus = DeafBus(FakeVehicleBus(), setOf(Command.RECIRC))
        val run = async { SynthMaxAc.engage(bus, all, stop) }
        advanceTimeBy(500)
        runCurrent()
        stop.value = StopReason.DRIVER
        assertNull(run.await())
    }

    @Test
    fun `verdict`() = runTest {
        val bus = FakeVehicleBus()
        val r = SynthMaxAc.engage(bus, all, noStop())!!
        assertEquals(true, r.verdict(bus.state.value))
        bus.inject(Signal.WIND_LEVEL, 5)
        assertEquals(false, r.verdict(bus.state.value))
        assertNull(r.verdict(ClimateState.EMPTY))
    }

    @Test
    fun `engage before the car has reported anything records nothing`() = runTest {
        val bus = FakeVehicleBus(ClimateState.EMPTY)
        assertNull(SynthMaxAc.engage(bus, all, noStop()))
        assertTrue(bus.sent.isEmpty())
    }

    @Test
    fun `verdict is withheld while the ignition or the climate is off`() = runTest {
        val bus = FakeVehicleBus()
        val r = SynthMaxAc.engage(bus, all, noStop())!!
        bus.inject(Signal.WIND_LEVEL, 0)
        bus.inject(Signal.ACC_ON, 0)
        assertNull(r.verdict(bus.state.value))
        bus.inject(Signal.ACC_ON, 1)
        bus.inject(Signal.POWER, 0)
        assertNull(r.verdict(bus.state.value))
        bus.inject(Signal.POWER, 1)
        assertEquals(false, r.verdict(bus.state.value))
    }

    @Test
    fun `onTap`() {
        assertEquals(MaxTap.ENGAGE, SynthMaxAc.onTap(engaged = false, running = false))
        assertEquals(MaxTap.RESTORE, SynthMaxAc.onTap(engaged = true, running = false))
        assertEquals(MaxTap.IGNORE, SynthMaxAc.onTap(engaged = true, running = true))
        assertEquals(MaxTap.IGNORE, SynthMaxAc.onTap(engaged = false, running = true))
    }

    @Test
    fun `codec round trip, and garbage is null`() {
        val r = MaxRecord(
            before = mapOf(Signal.AUTO to 1, Signal.TEMP_LEFT to 68, Signal.WIND_LEVEL to 15),
            atMax = mapOf(Signal.TEMP_LEFT to -2, Signal.WIND_LEVEL to 7),
        )
        assertEquals(r, SynthMaxAc.decode(SynthMaxAc.encode(r)))
        assertNull(SynthMaxAc.decode(null))
        assertNull(SynthMaxAc.decode(""))
        assertNull(SynthMaxAc.decode("v=1\nbefore.NOPE=3\njunk"))
    }
}
