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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PresetRunnerTest {

    private val wk2 = VehicleCatalog.bundled()[2687350]!!.table
    private val all = Features.allYes(wk2)
    private fun noStop() = MutableStateFlow<StopReason?>(null)

    private fun List<Command>.count(c: Command) = count { it == c }

    private fun assertNoPower(sent: List<Command>) =
        assertFalse("climate power must never be sent", Command.CLIMATE_POWER in sent)

    @Test
    fun `empty preset sends nothing`() = runTest {
        val bus = FakeVehicleBus()
        assertEquals(RunResult(emptySet(), emptySet(), null), PresetRunner.apply(bus, all, Preset(), noStop()))
        assertTrue(bus.sent.isEmpty())
    }

    @Test
    fun `an item already at target counts as applied with no press`() = runTest {
        val bus = FakeVehicleBus() // AUTO on
        val r = PresetRunner.apply(bus, all, Preset(fan = FanTarget.Auto), noStop())
        assertEquals(setOf(PresetItem.FAN), r.applied)
        assertTrue(bus.sent.isEmpty())
    }

    @Test
    fun `temperature steps both zones to target`() = runTest {
        val bus = FakeVehicleBus()
        val r = PresetRunner.apply(bus, all, Preset(temperature = TempTarget.Degrees(72)), noStop())
        assertEquals(setOf(PresetItem.TEMPERATURE), r.applied)
        assertEquals(Temp.Degrees(72f, TempUnit.FAHRENHEIT), bus.state.value.tempLeft)
        assertEquals(Temp.Degrees(72f, TempUnit.FAHRENHEIT), bus.state.value.tempRight)
        assertEquals(4, bus.sent.count(Command.TEMP_L_UP))
        assertEquals(4, bus.sent.count(Command.TEMP_R_UP))
        assertNoPower(bus.sent)
    }

    @Test
    fun `temperature to LO and HI`() = runTest {
        val lo = FakeVehicleBus()
        PresetRunner.apply(lo, all, Preset(temperature = TempTarget.Lo), noStop())
        assertEquals(Temp.Lo, lo.state.value.tempLeft)
        assertEquals(Temp.Lo, lo.state.value.tempRight)

        val hi = FakeVehicleBus()
        PresetRunner.apply(hi, all, Preset(temperature = TempTarget.Hi), noStop())
        assertEquals(Temp.Hi, hi.state.value.tempLeft)
        assertEquals(Temp.Hi, hi.state.value.tempRight)
    }

    @Test
    fun `celsius car lands on the converted setpoint`() = runTest {
        val bus = RawStepBus(
            ClimateState.of(
                Signal.TEMP_UNIT to 0, Signal.POWER to 1, Signal.SYNC to 1,
                Signal.TEMP_LEFT to 40, Signal.TEMP_RIGHT to 40, // 20.0 C
            ),
        )
        val r = PresetRunner.apply(bus, all, Preset(temperature = TempTarget.Degrees(72)), noStop())
        assertEquals(setOf(PresetItem.TEMPERATURE), r.applied)
        assertEquals(Temp.Degrees(22.0f, TempUnit.CELSIUS), bus.state.value.tempLeft)
        assertEquals(Temp.Degrees(22.0f, TempUnit.CELSIUS), bus.state.value.tempRight)
    }

    @Test
    fun `inUnit converts to the nearest half degree`() {
        assertEquals(Temp.Degrees(22.0f, TempUnit.CELSIUS), TempTarget.Degrees(72).inUnit(TempUnit.CELSIUS))
        assertEquals(Temp.Degrees(29.0f, TempUnit.CELSIUS), TempTarget.Degrees(84).inUnit(TempUnit.CELSIUS))
        assertEquals(Temp.Degrees(15.5f, TempUnit.CELSIUS), TempTarget.Degrees(60).inUnit(TempUnit.CELSIUS))
        assertEquals(Temp.Degrees(72f, TempUnit.FAHRENHEIT), TempTarget.Degrees(72).inUnit(TempUnit.FAHRENHEIT))
        assertEquals(Temp.Lo, TempTarget.Lo.inUnit(TempUnit.CELSIUS))
        assertEquals(Temp.Hi, TempTarget.Hi.inUnit(TempUnit.FAHRENHEIT))
    }

    @Test
    fun `fan auto from manual`() = runTest {
        val bus = FakeVehicleBus().apply { inject(Signal.AUTO, 0); inject(Signal.WIND_LEVEL, 2) }
        PresetRunner.apply(bus, all, Preset(fan = FanTarget.Auto), noStop())
        assertTrue(bus.state.value.autoOn)
    }

    @Test
    fun `fan level from auto leaves auto then steps`() = runTest {
        val bus = FakeVehicleBus()
        val r = PresetRunner.apply(bus, all, Preset(fan = FanTarget.Level(5)), noStop())
        assertEquals(setOf(PresetItem.FAN), r.applied)
        assertEquals(Fan.Level(5), bus.state.value.fan)
        assertFalse(bus.state.value.autoOn)
    }

    @Test
    fun `max ac turns on once`() = runTest {
        val bus = FakeVehicleBus()
        PresetRunner.apply(bus, all, Preset(maxAc = true), noStop())
        assertTrue(bus.state.value.maxAcOn)
        assertEquals(listOf(Command.MAX_AC), bus.sent)
    }

    @Test
    fun `front defrost then temperature HI`() = runTest {
        val bus = FakeVehicleBus()
        val r = PresetRunner.apply(bus, all, Preset(frontDefrost = true, temperature = TempTarget.Hi), noStop())
        assertEquals(setOf(PresetItem.FRONT_DEFROST, PresetItem.TEMPERATURE), r.applied)
        assertTrue(bus.state.value.frontDefrostOn)
        assertEquals(Temp.Hi, bus.state.value.tempLeft)
        assertEquals(Command.FRONT_DEFROST, bus.sent.first())
        assertNoPower(bus.sent)
    }

    @Test
    fun `seat heat low takes two presses`() = runTest {
        val bus = FakeVehicleBus()
        PresetRunner.apply(bus, all, Preset(driverSeat = SeatTarget.HEAT_LOW), noStop())
        assertEquals(SeatLevel.LOW, bus.state.value.seatHeatL)
        assertEquals(listOf(Command.SEAT_HEAT_L, Command.SEAT_HEAT_L), bus.sent)
    }

    @Test
    fun `seat cool high over heat`() = runTest {
        val bus = FakeVehicleBus().apply { inject(Signal.SEAT_HEAT_R, 3) }
        PresetRunner.apply(bus, all, Preset(passengerSeat = SeatTarget.COOL_HIGH), noStop())
        assertEquals(SeatLevel.HIGH, bus.state.value.seatVentR)
        assertEquals(SeatLevel.OFF, bus.state.value.seatHeatR)
    }

    @Test
    fun `airflow uses the direct setter`() = runTest {
        val bus = FakeVehicleBus().apply { inject(Signal.AUTO, 0) }
        PresetRunner.apply(bus, all, Preset(airflow = AirflowMode.FEET), noStop())
        assertEquals(AirflowMode.FEET, bus.state.value.airflow)
        assertEquals(listOf(Command.AIRFLOW_FEET), bus.sent)
    }

    @Test
    fun `airflow reported one signal at a time still counts as applied`() = runTest {
        val fake = FakeVehicleBus().apply { inject(Signal.AUTO, 0); inject(Signal.BLOW_BODY, 1) } // FACE
        val r = PresetRunner.apply(SplitAirflowBus(fake, backgroundScope), all, Preset(airflow = AirflowMode.FEET), noStop())
        assertEquals(setOf(PresetItem.AIRFLOW), r.applied)
        assertEquals(AirflowMode.FEET, fake.state.value.airflow)
    }

    @Test
    fun `unavailable command is skipped`() = runTest {
        val noWheel = Features(wk2, Question.entries.associateWith { true } + (Question.WHEEL_HEAT to false))
        val bus = FakeVehicleBus()
        val r = PresetRunner.apply(bus, noWheel, Preset(wheelHeat = true, rearDefrost = true), noStop())
        assertEquals(setOf(PresetItem.WHEEL_HEAT), r.skipped)
        assertEquals(setOf(PresetItem.REAR_DEFROST), r.applied)
        assertFalse(Command.WHEEL_HEAT in bus.sent)
    }

    @Test
    fun `unreported signal is skipped without pressing`() = runTest {
        val bus = FakeVehicleBus(ClimateState.of(Signal.POWER to 1, Signal.AUTO to 0))
        val r = PresetRunner.apply(bus, all, Preset(temperature = TempTarget.Degrees(72), wheelHeat = true), noStop())
        assertEquals(setOf(PresetItem.TEMPERATURE, PresetItem.WHEEL_HEAT), r.skipped)
        assertTrue(bus.sent.isEmpty())
    }

    @Test
    fun `a control that never answers times out and the run continues`() = runTest {
        val bus = DeafBus(FakeVehicleBus(), deaf = setOf(Command.REAR_DEFROST))
        val r = PresetRunner.apply(bus, all, Preset(rearDefrost = true, wheelHeat = true), noStop())
        assertEquals(setOf(PresetItem.REAR_DEFROST), r.skipped)
        assertEquals(setOf(PresetItem.WHEEL_HEAT), r.applied)
        assertTrue(bus.fake.state.value.wheelHeatOn)
        assertTrue(currentTime >= PresetRunner.STEP_TIMEOUT_MS)
        assertNull(r.stoppedBy)
    }

    @Test
    fun `driver moving the stepped control elsewhere stops the run`() = runTest {
        val bus = DeafBus(FakeVehicleBus(), deaf = setOf(Command.TEMP_L_UP))
        val run = async { PresetRunner.apply(bus, all, Preset(temperature = TempTarget.Degrees(80)), noStop()) }
        advanceTimeBy(500)
        runCurrent()
        bus.fake.inject(Signal.TEMP_LEFT, 66) // the driver turned it down
        val r = run.await()
        assertEquals(StopReason.DRIVER, r.stoppedBy)
        assertEquals(listOf(Command.TEMP_L_UP), bus.sent)
    }

    @Test
    fun `stop flag stops a waiting press`() = runTest {
        val stop = noStop()
        val bus = DeafBus(FakeVehicleBus(), deaf = setOf(Command.TEMP_L_UP))
        val run = async { PresetRunner.apply(bus, all, Preset(temperature = TempTarget.Degrees(80)), stop) }
        advanceTimeBy(500)
        runCurrent()
        stop.value = StopReason.ACC_OFF
        val r = run.await()
        assertEquals(StopReason.ACC_OFF, r.stoppedBy)
        assertEquals(500, currentTime)
    }

    @Test
    fun `run cap`() = runTest {
        val bus = DeafBus(
            FakeVehicleBus().apply { inject(Signal.AUTO, 0); inject(Signal.WIND_LEVEL, 2) },
            deaf = setOf(
                Command.TEMP_L_UP, Command.TEMP_L_DOWN, Command.TEMP_R_UP, Command.TEMP_R_DOWN,
                Command.FAN_UP, Command.FAN_DOWN, Command.WHEEL_HEAT,
            ),
        )
        val preset = Preset(temperature = TempTarget.Degrees(72), fan = FanTarget.Level(5), wheelHeat = true)
        val r = PresetRunner.apply(bus, all, preset, noStop(), runCapMs = 2_000)
        assertEquals(StopReason.TIMEOUT, r.stoppedBy)
        assertEquals(2_000, currentTime)
        assertNoPower(bus.sent)
    }
}
