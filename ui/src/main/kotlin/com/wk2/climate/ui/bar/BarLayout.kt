package com.wk2.climate.ui.bar

import androidx.compose.ui.unit.Dp
import com.wk2.climate.bus.Command
import com.wk2.climate.bus.Features
import com.wk2.climate.bus.SeatSide
import com.wk2.climate.bus.SeatSlot
import com.wk2.climate.design.Dimens

/** Every cell the slim bar can hold. [target] is false for the two readouts. */
enum class BarCell(val target: Boolean = true) {
    DRIVER_DOWN, DRIVER_TEMP(target = false), DRIVER_UP, DRIVER_SEAT, WHEEL,
    NAV_HOME, NAV_APPS, NAV_PHONE, NAV_MEDIA, NAV_CLIMATE,
    PASSENGER_SEAT, PASSENGER_DOWN, PASSENGER_TEMP(target = false), PASSENGER_UP, VOLUME,
}

/** A cell at its left edge, in bar coordinates. Every cell is [Dimens.barCell] wide. */
data class PlacedCell(val cell: BarCell, val x: Dp) {
    val width: Dp get() = Dimens.barCell
}

/**
 * The slim bar for this car: three [Dimens.barGroup] groups in one row.
 *
 * The driver group hugs the left edge and the passenger group hugs the right
 * edge, so a control this car lacks leaves its gap beside the centre group
 * rather than shifting the controls the driver reaches for at the bar's ends.
 * The five nav buttons are the same on every car and always sit at
 * `[barGroup, 2 * barGroup]`. For a given car nothing moves, so every cell
 * can be found by feel.
 *
 * The driver's seat slot leaves the wheel out: the wheel has its own button.
 */
fun barLayout(features: Features): List<PlacedCell> {
    val driver = buildList {
        add(BarCell.DRIVER_DOWN)
        add(BarCell.DRIVER_TEMP)
        add(BarCell.DRIVER_UP)
        if (features.seatSlot(SeatSide.DRIVER, withWheel = false) != SeatSlot.None) add(BarCell.DRIVER_SEAT)
        if (features.has(Command.WHEEL_HEAT)) add(BarCell.WHEEL)
    }
    val nav = listOf(BarCell.NAV_HOME, BarCell.NAV_APPS, BarCell.NAV_PHONE, BarCell.NAV_MEDIA, BarCell.NAV_CLIMATE)
    val passenger = buildList {
        if (features.seatSlot(SeatSide.PASSENGER) != SeatSlot.None) add(BarCell.PASSENGER_SEAT)
        if (features.dualZone) {
            add(BarCell.PASSENGER_DOWN)
            add(BarCell.PASSENGER_TEMP)
            add(BarCell.PASSENGER_UP)
        }
        add(BarCell.VOLUME)
    }
    val passengerStart = Dimens.barWidth - Dimens.barCell * passenger.size
    return driver.mapIndexed { i, c -> PlacedCell(c, Dimens.barCell * i) } +
        nav.mapIndexed { i, c -> PlacedCell(c, Dimens.barGroup + Dimens.barCell * i) } +
        passenger.mapIndexed { i, c -> PlacedCell(c, passengerStart + Dimens.barCell * i) }
}
