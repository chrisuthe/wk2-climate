package com.wk2.climate.bus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetTest {

    private val wk2 = VehicleCatalog.bundled()[2687350]!!.table

    @Test
    fun `max ac clears temperature fan airflow and front defrost`() {
        val p = Preset(
            maxAc = true, frontDefrost = true, temperature = TempTarget.Degrees(70),
            fan = FanTarget.Level(4), airflow = AirflowMode.FEET, wheelHeat = true,
        ).normalised()
        assertEquals(Preset(maxAc = true, wheelHeat = true), p)
    }

    @Test
    fun `front defrost clears fan and airflow but keeps temperature`() {
        val p = Preset(
            frontDefrost = true, temperature = TempTarget.Hi, fan = FanTarget.Level(2), airflow = AirflowMode.FACE,
        ).normalised()
        assertEquals(Preset(frontDefrost = true, temperature = TempTarget.Hi), p)
    }

    @Test
    fun `fan auto clears airflow`() {
        val p = Preset(fan = FanTarget.Auto, airflow = AirflowMode.FEET).normalised()
        assertEquals(Preset(fan = FanTarget.Auto), p)
    }

    @Test
    fun `normalised clamps degrees and fan and drops a non-mode airflow`() {
        assertEquals(TempTarget.Degrees(60), Preset(temperature = TempTarget.Degrees(10)).normalised().temperature)
        assertEquals(TempTarget.Degrees(84), Preset(temperature = TempTarget.Degrees(99)).normalised().temperature)
        assertEquals(FanTarget.Level(1), Preset(fan = FanTarget.Level(0)).normalised().fan)
        assertEquals(FanTarget.Level(7), Preset(fan = FanTarget.Level(15)).normalised().fan)
        assertNull(Preset(airflow = AirflowMode.UNKNOWN).normalised().airflow)
        assertNull(Preset(airflow = AirflowMode.NONE).normalised().airflow)
    }

    @Test
    fun `ticked lists items in declaration order`() {
        val p = Preset(wheelHeat = true, temperature = TempTarget.Lo, driverSeat = SeatTarget.HEAT_LOW, rearDefrost = true)
        assertEquals(
            listOf(PresetItem.TEMPERATURE, PresetItem.REAR_DEFROST, PresetItem.DRIVER_SEAT, PresetItem.WHEEL_HEAT),
            p.ticked(),
        )
        assertEquals(emptyList<PresetItem>(), Preset().ticked())
    }

    @Test
    fun `ownedBy names the macro that owns an item`() {
        val maxAc = Preset(maxAc = true)
        assertEquals(PresetItem.MAX_AC, maxAc.ownedBy(PresetItem.TEMPERATURE))
        assertEquals(PresetItem.MAX_AC, maxAc.ownedBy(PresetItem.FAN))
        assertEquals(PresetItem.MAX_AC, maxAc.ownedBy(PresetItem.AIRFLOW))
        assertEquals(PresetItem.MAX_AC, maxAc.ownedBy(PresetItem.FRONT_DEFROST))
        val defrost = Preset(frontDefrost = true)
        assertEquals(PresetItem.FRONT_DEFROST, defrost.ownedBy(PresetItem.FAN))
        assertEquals(PresetItem.FRONT_DEFROST, defrost.ownedBy(PresetItem.AIRFLOW))
        assertEquals(PresetItem.FRONT_DEFROST, defrost.ownedBy(PresetItem.MAX_AC))
        assertNull(defrost.ownedBy(PresetItem.TEMPERATURE))
        assertEquals(PresetItem.FAN, Preset(fan = FanTarget.Auto).ownedBy(PresetItem.AIRFLOW))
        assertNull(Preset(fan = FanTarget.Level(3)).ownedBy(PresetItem.AIRFLOW))
        assertNull(Preset().ownedBy(PresetItem.WHEEL_HEAT))
    }

    @Test
    fun `availability follows features`() {
        val all = Features.allYes(wk2)
        PresetItem.entries.forEach { assertTrue("$it", it.available(all)) }
        SeatTarget.entries.forEach { assertTrue("$it", it.available(SeatSide.DRIVER, all)) }

        val noCooling = Features(wk2, Question.entries.associateWith { true } + (Question.SEAT_VENT to false))
        assertTrue(PresetItem.DRIVER_SEAT.available(noCooling))
        assertTrue(SeatTarget.HEAT_HIGH.available(SeatSide.PASSENGER, noCooling))
        assertFalse(SeatTarget.COOL_LOW.available(SeatSide.DRIVER, noCooling))
        assertFalse(SeatTarget.COOL_HIGH.available(SeatSide.PASSENGER, noCooling))

        val bare = Features(CommandTable(mapOf(Command.AC to 1)), emptyMap())
        PresetItem.entries.forEach { assertFalse("$it", it.available(bare)) }
    }
}
