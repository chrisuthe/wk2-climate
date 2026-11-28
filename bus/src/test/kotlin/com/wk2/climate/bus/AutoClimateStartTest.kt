package com.wk2.climate.bus

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutoClimateStartTest {

    private val wk2 = VehicleCatalog.bundled()[2687350]!!.table
    private val all = Features.allYes(wk2)
    private fun noStop() = MutableStateFlow<StopReason?>(null)

    /** A Fahrenheit `U_TEMP_OUT` word. */
    private fun outside(f: Int) = (1 shl 28) or (1000 + f * 10)

    private val hotMaxAc = AutoClimateConfig(
        hot = Rule(true, 80, Preset(maxAc = true)),
        cold = Rule(true, 40, Preset(wheelHeat = true)),
    )

    @Test
    fun `both rules off returns Disabled without waiting`() = runTest {
        val r = AutoClimateStart.run(FakeVehicleBus(), all, AutoClimateConfig(), noStop())
        assertEquals(Outcome.Disabled, r)
        assertEquals(0, currentTime)
    }

    @Test
    fun `hot day applies the hot preset`() = runTest {
        val bus = FakeVehicleBus().apply { inject(Signal.TEMP_OUT, outside(90)) }
        val r = AutoClimateStart.run(bus, all, hotMaxAc, noStop())
        assertEquals(Outcome.Applied(RuleSide.HOT, 90, setOf(PresetItem.MAX_AC), emptySet()), r)
        assertTrue(bus.state.value.maxAcOn)
    }

    @Test
    fun `mild day is NoRule`() = runTest {
        val bus = FakeVehicleBus().apply { inject(Signal.TEMP_OUT, outside(60)) }
        assertEquals(Outcome.NoRule(60), AutoClimateStart.run(bus, all, hotMaxAc, noStop()))
        assertTrue(bus.sent.isEmpty())
    }

    @Test
    fun `no outside reading within 60 s`() = runTest {
        val r = AutoClimateStart.run(FakeVehicleBus(), all, hotMaxAc, noStop())
        assertEquals(Outcome.NoOutsideTemp, r)
        assertEquals(AutoClimateStart.SETTLE_MS + AutoClimateStart.OUTSIDE_WAIT_MS, currentTime)
    }

    @Test
    fun `a late outside reading still decides`() = runTest {
        val bus = FakeVehicleBus()
        val run = async { AutoClimateStart.run(bus, all, hotMaxAc, noStop()) }
        advanceTimeBy(30_000)
        runCurrent()
        bus.inject(Signal.TEMP_OUT, outside(95))
        assertEquals(Outcome.Applied(RuleSide.HOT, 95, setOf(PresetItem.MAX_AC), emptySet()), run.await())
    }

    @Test
    fun `climate off skips and never sends power`() = runTest {
        val bus = FakeVehicleBus().apply { inject(Signal.POWER, 0); inject(Signal.TEMP_OUT, outside(90)) }
        assertEquals(Outcome.ClimateOff(RuleSide.HOT), AutoClimateStart.run(bus, all, hotMaxAc, noStop()))
        assertFalse(Command.CLIMATE_POWER in bus.sent)
        assertTrue(bus.sent.isEmpty())
    }

    @Test
    fun `driver tap during settle stops before any press`() = runTest {
        val stop = noStop()
        val bus = FakeVehicleBus().apply { inject(Signal.TEMP_OUT, outside(90)) }
        val run = async { AutoClimateStart.run(bus, all, hotMaxAc, stop) }
        advanceTimeBy(1_000)
        runCurrent()
        stop.value = StopReason.DRIVER
        assertEquals(Outcome.Stopped(null, StopReason.DRIVER), run.await())
        assertTrue(bus.sent.isEmpty())
    }

    @Test
    fun `nothing available on this car`() = runTest {
        val noWheel = Features(wk2, Question.entries.associateWith { true } + (Question.WHEEL_HEAT to false))
        val bus = FakeVehicleBus().apply { inject(Signal.TEMP_OUT, outside(20)) }
        assertEquals(Outcome.NothingToApply(RuleSide.COLD), AutoClimateStart.run(bus, noWheel, hotMaxAc, noStop()))
    }
}
