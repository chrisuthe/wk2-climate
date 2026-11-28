package com.wk2.climate.bus

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * A [FakeVehicleBus] that never answers the commands in [deaf]: they are
 * recorded in [sent] and then dropped, as a control that doesn't respond.
 */
class DeafBus(val fake: FakeVehicleBus, private val deaf: Set<Command>) : VehicleBus {
    private val _sent = mutableListOf<Command>()
    val sent: List<Command> get() = _sent.toList()

    override val state: StateFlow<ClimateState> get() = fake.state
    override val connected: StateFlow<Boolean> get() = fake.connected
    override fun refresh() = fake.refresh()

    override fun send(command: Command) {
        _sent += command
        if (command !in deaf) fake.send(command)
    }
}

/**
 * Steps the zone setpoints by one raw unit per press, with no clamping and
 * nothing else modelled. [FakeVehicleBus] clamps setpoints to the Fahrenheit
 * range 60..84, so it cannot stand in for a car set to Celsius.
 */
class RawStepBus(initial: ClimateState) : VehicleBus {
    private val _state = MutableStateFlow(initial)
    override val state: StateFlow<ClimateState> = _state.asStateFlow()
    override val connected: StateFlow<Boolean> = MutableStateFlow(true)
    override fun refresh() = Unit

    private val _sent = mutableListOf<Command>()
    val sent: List<Command> get() = _sent.toList()

    override fun send(command: Command) {
        _sent += command
        val (signal, delta) = when (command) {
            Command.TEMP_L_UP -> Signal.TEMP_LEFT to 1
            Command.TEMP_L_DOWN -> Signal.TEMP_LEFT to -1
            Command.TEMP_R_UP -> Signal.TEMP_RIGHT to 1
            Command.TEMP_R_DOWN -> Signal.TEMP_RIGHT to -1
            else -> return
        }
        val s = _state.value
        _state.value = s.with(signal, (s[signal] ?: return) + delta)
    }
}

/**
 * A [FakeVehicleBus] that reports an airflow setter's three signals one at a
 * time, 100 ms apart, as the vendor service does: each code is its own
 * update. In between, the derived airflow is a combination that is neither
 * the old mode nor the new one.
 */
class SplitAirflowBus(private val fake: FakeVehicleBus, private val scope: CoroutineScope) : VehicleBus {
    override val state: StateFlow<ClimateState> get() = fake.state
    override val connected: StateFlow<Boolean> get() = fake.connected
    override fun refresh() = fake.refresh()

    override fun send(command: Command) {
        val (up, body, foot) = when (command) {
            Command.AIRFLOW_FACE -> Triple(0, 1, 0)
            Command.AIRFLOW_FACE_FEET -> Triple(0, 1, 1)
            Command.AIRFLOW_FEET -> Triple(0, 0, 1)
            Command.AIRFLOW_FEET_GLASS -> Triple(1, 0, 1)
            else -> return fake.send(command)
        }
        scope.launch {
            fake.inject(Signal.BLOW_BODY, body)
            delay(100)
            fake.inject(Signal.BLOW_FOOT, foot)
            delay(100)
            fake.inject(Signal.BLOW_UP, up)
        }
    }
}
