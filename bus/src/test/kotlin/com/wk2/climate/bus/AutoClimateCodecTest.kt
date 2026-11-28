package com.wk2.climate.bus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoClimateCodecTest {

    @Test
    fun `round trip keeps every field`() {
        val c = AutoClimateConfig(
            hot = Rule(
                true, 85,
                Preset(
                    temperature = TempTarget.Degrees(66), fan = FanTarget.Level(5), airflow = AirflowMode.FACE,
                    rearDefrost = true, driverSeat = SeatTarget.COOL_HIGH, passengerSeat = SeatTarget.COOL_LOW,
                ),
            ),
            cold = Rule(
                true, -5,
                Preset(
                    temperature = TempTarget.Hi, frontDefrost = true, rearDefrost = true,
                    driverSeat = SeatTarget.HEAT_HIGH, passengerSeat = SeatTarget.HEAT_LOW, wheelHeat = true,
                ),
            ),
        )
        assertEquals(c, AutoClimateCodec.decode(AutoClimateCodec.encode(c)))

        val other = AutoClimateConfig(
            hot = Rule(false, 90, Preset(maxAc = true)),
            cold = Rule(false, 30, Preset(temperature = TempTarget.Lo, fan = FanTarget.Auto)),
        )
        assertEquals(other, AutoClimateCodec.decode(AutoClimateCodec.encode(other)))
    }

    @Test
    fun `null empty and garbage decode to defaults`() {
        assertEquals(AutoClimateConfig(), AutoClimateCodec.decode(null))
        assertEquals(AutoClimateConfig(), AutoClimateCodec.decode(""))
        assertEquals(AutoClimateConfig(), AutoClimateCodec.decode("\u0000xyz"))
    }

    @Test
    fun `unknown keys and bad values are ignored`() {
        val c = AutoClimateCodec.decode("v=1\nhot.enabled=1\nhot.threshold=abc\nhot.fan=TURBO\nzzz=1\n=\nnoequals")
        assertTrue(c.hot.enabled)
        assertEquals(80, c.hot.thresholdF)
        assertNull(c.hot.preset.fan)
    }

    @Test
    fun `decoded presets are normalised`() {
        val c = AutoClimateCodec.decode("v=1\nhot.maxAc=1\nhot.fan=3")
        assertTrue(c.hot.preset.maxAc)
        assertNull(c.hot.preset.fan)
    }

    @Test
    fun `overlapping thresholds with both on turn cold off`() {
        val c = AutoClimateCodec.decode("v=1\nhot.enabled=1\nhot.threshold=40\ncold.enabled=1\ncold.threshold=60")
        assertTrue(c.hot.enabled)
        assertEquals(40, c.hot.thresholdF)
        assertFalse(c.cold.enabled)
        assertEquals(60, c.cold.thresholdF)
    }

    @Test
    fun `thresholds clamp to -30 to 120 on decode`() {
        val c = AutoClimateCodec.decode("v=1\nhot.threshold=500\ncold.threshold=-500")
        assertEquals(120, c.hot.thresholdF)
        assertEquals(-30, c.cold.thresholdF)
    }
}
