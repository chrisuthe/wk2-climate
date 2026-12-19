package com.wk2.climate.ui.bar

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wk2.climate.bus.Features
import com.wk2.climate.bus.SeatSide
import com.wk2.climate.bus.SeatSlot
import com.wk2.climate.design.Dimens

/** Every cell the slim bar can hold, with its width. [target] is false for the two readouts. */
enum class BarCell(val width: Dp, val target: Boolean = true) {
    DRIVER_DOWN(Dimens.barStepper), DRIVER_TEMP(Dimens.barReadout, target = false), DRIVER_UP(Dimens.barStepper),
    DRIVER_SEAT(Dimens.barCell),
    NAV_HOME(Dimens.barCell), NAV_APPS(Dimens.barCell), NAV_PHONE(Dimens.barCell), NAV_MEDIA(Dimens.barCell),
    NAV_CLIMATE(Dimens.barCell),
    PASSENGER_SEAT(Dimens.barCell),
    PASSENGER_DOWN(Dimens.barStepper), PASSENGER_TEMP(Dimens.barReadout, target = false), PASSENGER_UP(Dimens.barStepper),
}

/** A cell at its left edge, in bar coordinates. */
data class PlacedCell(val cell: BarCell, val x: Dp) {
    val width: Dp get() = cell.width
}

/**
 * The slim bar for this car: three [Dimens.barGroup] groups in one row.
 *
 * `[− temp + seat] | [home apps phone media climate] | [seat − temp +]`: the
 * two climate groups mirror each other, each seat against the nav group and
 * each pair of steppers at its end of the bar, with − left of + on both.
 *
 * The driver group hugs the left edge and the passenger group hugs the right
 * edge, so a control this car lacks leaves its gap beside the centre group
 * rather than shifting the controls the driver reaches for at the bar's ends.
 * The five nav buttons are the same on every car and always sit at
 * `[barGroup, 2 * barGroup]`. For a given car nothing moves, so every cell
 * can be found by feel.
 *
 * The heated wheel has no cell: it is a row in the driver's seat menu.
 */
fun barLayout(features: Features): List<PlacedCell> {
    val driver = buildList {
        add(BarCell.DRIVER_DOWN)
        add(BarCell.DRIVER_TEMP)
        add(BarCell.DRIVER_UP)
        if (features.seatSlot(SeatSide.DRIVER) != SeatSlot.None) add(BarCell.DRIVER_SEAT)
    }
    val nav = listOf(BarCell.NAV_HOME, BarCell.NAV_APPS, BarCell.NAV_PHONE, BarCell.NAV_MEDIA, BarCell.NAV_CLIMATE)
    val passenger = buildList {
        if (features.seatSlot(SeatSide.PASSENGER) != SeatSlot.None) add(BarCell.PASSENGER_SEAT)
        if (features.dualZone) {
            add(BarCell.PASSENGER_DOWN)
            add(BarCell.PASSENGER_TEMP)
            add(BarCell.PASSENGER_UP)
        }
    }
    val passengerWidth = passenger.fold(0.dp) { w, c -> w + c.width }
    return place(driver, 0.dp) + place(nav, Dimens.barGroup) + place(passenger, Dimens.barWidth - passengerWidth)
}

/** [cells] side by side from [start]. */
private fun place(cells: List<BarCell>, start: Dp): List<PlacedCell> {
    var x = start
    return cells.map { c -> PlacedCell(c, x).also { x += c.width } }
}
