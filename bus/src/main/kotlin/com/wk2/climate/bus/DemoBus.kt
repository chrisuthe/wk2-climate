package com.wk2.climate.bus

/**
 * The demo bus: a [FakeVehicleBus] standing in for `com.syu.ms` on a device
 * that has none, so the whole bar, panel and seat menus can be driven on the
 * emulator. Switched with
 * `adb shell am broadcast -a com.android.wk2climate.DEMO_BUS --ez on true|false`.
 *
 * It never runs where the vendor service is installed. A head unit with
 * `com.syu.ms` has a real vehicle behind it, and a fake bus there would put a
 * bar over the factory one that changes nothing in the truck.
 */
object DemoBus {

    const val ACTION = "com.android.wk2climate.DEMO_BUS"
    const val VENDOR_PACKAGE = "com.syu.ms"

    /** The WK2 Grand Cherokee 2014-2022, the car this app was built on. */
    const val VEHICLE_ID = 2687350

    /** Whether the demo bus runs: asked for, and no vendor service to stand in for. */
    fun active(requested: Boolean, vendorInstalled: Boolean): Boolean = requested && !vendorInstalled

    /** The WK2 set up with heated and ventilated seats, the heated wheel and two zones. */
    fun status(catalog: VehicleCatalog): VehicleStatus.Ready {
        val vehicle = checkNotNull(catalog[VEHICLE_ID]) { "the catalog has no WK2" }
        return VehicleStatus.Ready(vehicle, Features(vehicle.table, ANSWERS))
    }

    private val ANSWERS: Map<Question, Boolean> = mapOf(
        Question.SEAT_HEAT to true,
        Question.SEAT_VENT to true,
        Question.WHEEL_HEAT to true,
        Question.DUAL_ZONE to true,
        Question.REAR_CLIMATE to false,
    )

    /**
     * A winter morning in the truck: both zones at 70 F, 28 F outside, AUTO
     * off with the fan on 3 so every control has somewhere to go.
     */
    val STATE: ClimateState = FakeVehicleBus.VEHICLE_BASELINE
        .with(Signal.AUTO, 0)
        .with(Signal.WIND_LEVEL, 3)
        .with(Signal.BLOW_BODY, 1)
        .with(Signal.TEMP_LEFT, 70)
        .with(Signal.TEMP_RIGHT, 70)
        .with(Signal.TEMP_OUT, OutsideTemp.word(28.0, TempUnit.FAHRENHEIT))
        .with(Signal.VOLUME, 12)

    fun bus(): FakeVehicleBus = FakeVehicleBus(STATE)
}
