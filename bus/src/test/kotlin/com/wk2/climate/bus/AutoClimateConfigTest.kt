package com.wk2.climate.bus

import com.wk2.climate.bus.RuleSide.COLD
import com.wk2.climate.bus.RuleSide.HOT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class AutoClimateConfigTest {

    private fun config(hotOn: Boolean, hot: Int, coldOn: Boolean, cold: Int) =
        AutoClimateConfig(hot = Rule(hotOn, hot), cold = Rule(coldOn, cold))

    @Test
    fun `defaults are both off at 80 and 40`() {
        val c = AutoClimateConfig()
        assertEquals(Rule(false, 80), c.hot)
        assertEquals(Rule(false, 40), c.cold)
    }

    @Test
    fun `hot range starts above cold only while cold is on`() {
        assertEquals(41..120, config(false, 80, true, 40).range(HOT))
        assertEquals(-29..120, config(false, 80, false, 40).range(HOT))
    }

    @Test
    fun `cold range stops below hot only while hot is on`() {
        assertEquals(-30..79, config(true, 80, false, 40).range(COLD))
        assertEquals(-30..119, config(false, 80, false, 40).range(COLD))
    }

    @Test
    fun `threshold clamps into range`() {
        assertEquals(41, config(true, 80, true, 40).withThreshold(HOT, 10).hot.thresholdF)
        assertEquals(119, config(false, 80, false, 40).withThreshold(COLD, 500).cold.thresholdF)
        assertEquals(-30, config(false, 80, false, 40).withThreshold(COLD, -500).cold.thresholdF)
    }

    @Test
    fun `enabling hot over an overlapping cold nudges hot`() {
        val (c, nudge) = config(false, 50, true, 60).withEnabled(HOT, true)
        assertEquals(Rule(true, 61), c.hot)
        assertEquals(Nudge(HOT, 61), nudge)
    }

    @Test
    fun `enabling cold under an overlapping hot nudges cold`() {
        val (c, nudge) = config(true, 50, false, 60).withEnabled(COLD, true)
        assertEquals(Rule(true, 49), c.cold)
        assertEquals(Nudge(COLD, 49), nudge)
    }

    @Test
    fun `enabling with no overlap returns no nudge`() {
        val (c, nudge) = config(false, 80, true, 40).withEnabled(HOT, true)
        assertEquals(Rule(true, 80), c.hot)
        assertNull(nudge)
    }

    @Test
    fun `cold at the top of its range then enabling hot still leaves a valid pair`() {
        val (c, nudge) = config(false, 80, true, 119).withEnabled(HOT, true)
        assertEquals(Rule(true, 120), c.hot)
        assertEquals(Nudge(HOT, 120), nudge)
    }

    @Test
    fun `disabling keeps threshold and preset`() {
        val preset = Preset(maxAc = true)
        val on = AutoClimateConfig(hot = Rule(true, 90, preset))
        val (off, nudge) = on.withEnabled(HOT, false)
        assertEquals(Rule(false, 90, preset), off.hot)
        assertNull(nudge)
    }

    @Test
    fun `withPreset stores the normalised preset`() {
        val c = AutoClimateConfig().withPreset(COLD, Preset(maxAc = true, fan = FanTarget.Level(3)))
        assertEquals(Preset(maxAc = true), c.cold.preset)
    }

    @Test
    fun `ruleFor is strict`() {
        val c = config(true, 80, true, 40)
        assertEquals(HOT, c.ruleFor(81))
        assertNull(c.ruleFor(80))
        assertEquals(COLD, c.ruleFor(39))
        assertNull(c.ruleFor(40))
        assertNull(c.ruleFor(60))
    }

    @Test
    fun `ruleFor ignores disabled rules`() {
        val c = config(false, 80, false, 40)
        assertNull(c.ruleFor(120))
        assertNull(c.ruleFor(-30))
        assertFalse(c.rule(HOT).enabled)
    }
}
