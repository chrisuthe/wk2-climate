package com.wk2.climate.ui

import androidx.compose.ui.unit.dp
import com.wk2.climate.bus.CommandTable
import com.wk2.climate.bus.Features
import com.wk2.climate.bus.Question
import com.wk2.climate.bus.SeatSide
import com.wk2.climate.bus.VehicleCatalog
import com.wk2.climate.design.Dimens
import com.wk2.climate.design.Type
import com.wk2.climate.ui.bar.BarCell
import com.wk2.climate.ui.bar.BarCell.DRIVER_DOWN
import com.wk2.climate.ui.bar.BarCell.DRIVER_SEAT
import com.wk2.climate.ui.bar.BarCell.DRIVER_TEMP
import com.wk2.climate.ui.bar.BarCell.DRIVER_UP
import com.wk2.climate.ui.bar.BarCell.NAV_APPS
import com.wk2.climate.ui.bar.BarCell.NAV_CLIMATE
import com.wk2.climate.ui.bar.BarCell.NAV_HOME
import com.wk2.climate.ui.bar.BarCell.NAV_MEDIA
import com.wk2.climate.ui.bar.BarCell.NAV_PHONE
import com.wk2.climate.ui.bar.BarCell.PASSENGER_DOWN
import com.wk2.climate.ui.bar.BarCell.PASSENGER_SEAT
import com.wk2.climate.ui.bar.BarCell.PASSENGER_TEMP
import com.wk2.climate.ui.bar.BarCell.PASSENGER_UP
import com.wk2.climate.ui.bar.barLayout
import com.wk2.climate.ui.bar.seatMenuHeight
import com.wk2.climate.ui.bar.seatMenuRows
import com.wk2.climate.ui.bar.seatMenuX
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Screen 2a's fixed geometry, checked arithmetically.
 *
 * `ClimateBar` places every cell at an absolute x inside a fixed-width box.
 * Nothing in Compose complains if two overlap or one runs off the end: it is
 * simply drawn there, under its neighbour or off the screen. These are the
 * assertions that make retuning a cell a compile-and-test problem instead of
 * a thing noticed in the car.
 */
class BarGeometryTest {

    private val wk2 = VehicleCatalog.bundled()[2687350]!!.table

    private fun f(
        heat: Boolean = true,
        vent: Boolean = true,
        wheel: Boolean = true,
        dual: Boolean = true,
        table: CommandTable = wk2,
    ) = Features(
        table,
        mapOf(
            Question.SEAT_HEAT to heat,
            Question.SEAT_VENT to vent,
            Question.WHEEL_HEAT to wheel,
            Question.DUAL_ZONE to dual,
        ),
    )

    private val bools = listOf(true, false)
    private val everyCar = buildList {
        for (h in bools) for (v in bools) for (w in bools) for (d in bools) add(f(h, v, w, d))
    }

    @Test
    fun `the bar is 1080 x 136 and the status bar 1080 x 76`() {
        assertEquals(1080.dp, Dimens.barWidth)
        assertEquals(136.dp, Dimens.barHeight)
        assertEquals(76.dp, Dimens.statusBarHeight)
        assertEquals(1920.dp, Dimens.statusBarHeight + Dimens.pageHeight + Dimens.barHeight)
    }

    @Test
    fun `WK2 all yes is thirteen cells edge to edge`() {
        val row = barLayout(f())
        assertEquals(
            listOf(
                DRIVER_DOWN to 0, DRIVER_TEMP to 88, DRIVER_UP to 200, DRIVER_SEAT to 288,
                NAV_HOME to 360, NAV_APPS to 432, NAV_PHONE to 504, NAV_MEDIA to 576, NAV_CLIMATE to 648,
                PASSENGER_SEAT to 720, PASSENGER_DOWN to 792, PASSENGER_TEMP to 880, PASSENGER_UP to 992,
            ).map { (c, x) -> c to x.dp },
            row.map { it.cell to it.x },
        )
        row.zipWithNext { a, b -> assertEquals("gap after ${a.cell}", a.x + a.width, b.x) }
        assertEquals(Dimens.barWidth, row.last().x + row.last().width)
    }

    @Test
    fun `the climate groups mirror each other about the bar's centre`() {
        val row = barLayout(f()).associateBy { it.cell }
        for ((driver, passenger) in listOf(
            DRIVER_DOWN to PASSENGER_UP, DRIVER_TEMP to PASSENGER_TEMP,
            DRIVER_UP to PASSENGER_DOWN, DRIVER_SEAT to PASSENGER_SEAT,
        )) {
            val d = row.getValue(driver)
            val p = row.getValue(passenger)
            assertEquals("$driver and $passenger differ in width", d.width, p.width)
            assertEquals("$passenger is not $driver's mirror", Dimens.barWidth - d.x - d.width, p.x)
        }
    }

    @Test
    fun `the freed width goes to the steppers and the readouts`() {
        assertEquals(Dimens.barGroup, Dimens.barStepper * 2 + Dimens.barReadout + Dimens.barCell)
        assertTrue(Dimens.barStepper > Dimens.barCell)
        assertTrue(Dimens.barReadout > Dimens.barStepper)
        // The widest word, HIGH, at an ExtraBold cap width of ~0.75em, inside the cell.
        assertTrue(Type.barTempWord.fontSize.value * 0.75f * 4 < Dimens.barReadout.value - 16)
        // Two digits and the degree mark, at ~0.62em a digit.
        assertTrue(Type.barTemp.fontSize.value * 0.62f * 2 + Type.barTempDegree.fontSize.value * 0.5f < Dimens.barReadout.value - 16)
    }

    @Test
    fun `the three groups are thirds of the bar`() {
        assertEquals(Dimens.barWidth, Dimens.barGroup * 3)
    }

    @Test
    fun `the nav group sits at 360 to 720 on every car`() {
        for (car in everyCar) {
            val nav = barLayout(car).filter { it.cell.name.startsWith("NAV_") }
            assertEquals(listOf(NAV_HOME, NAV_APPS, NAV_PHONE, NAV_MEDIA, NAV_CLIMATE), nav.map { it.cell })
            assertEquals(360.dp, nav.first().x)
            assertEquals(720.dp, nav.last().x + nav.last().width)
        }
    }

    @Test
    fun `no cell overlaps another or leaves its group, on any car`() {
        for (car in everyCar) {
            val row = barLayout(car).sortedBy { it.x.value }
            row.zipWithNext { a, b -> assertTrue("${a.cell} overlaps ${b.cell}", a.x + a.width <= b.x) }
            assertTrue(row.first().x >= 0.dp)
            assertTrue(row.last().x + row.last().width <= Dimens.barWidth)
            for (c in row) {
                val group = (c.x.value / Dimens.barGroup.value).toInt()
                val end = ((c.x + c.width).value - 0.001f) / Dimens.barGroup.value
                assertEquals("${c.cell} straddles a divider", group, end.toInt())
            }
        }
    }

    @Test
    fun `every target clears the slim bar's floor`() {
        assertTrue(Dimens.barHeight >= Dimens.minTarget)
        assertTrue(Dimens.barCell >= Dimens.barMinTargetWidth)
        // The width is traded for height, never for area.
        assertTrue(Dimens.barCell.value * Dimens.barHeight.value >= Dimens.minTarget.value * Dimens.minTarget.value)
        for (car in everyCar) for (c in barLayout(car).filter { it.cell.target }) {
            assertTrue("${c.cell} is ${c.width.value}dp wide", c.width >= Dimens.barMinTargetWidth)
        }
        assertTrue(Dimens.statusBarButton >= Dimens.statusBarHeight)
    }

    @Test
    fun `the end controls stay at the ends whatever the car lacks`() {
        for (car in everyCar) {
            val row = barLayout(car)
            assertEquals(0.dp, row.single { it.cell == DRIVER_DOWN }.x)
            row.singleOrNull { it.cell == PASSENGER_UP }?.let { assertEquals(Dimens.barWidth, it.x + it.width) }
        }
    }

    @Test
    fun `no wheel, no seats, one zone hides those cells`() {
        val bare = barLayout(f(heat = false, vent = false, wheel = false, dual = false)).map { it.cell }
        for (gone in listOf(DRIVER_SEAT, PASSENGER_SEAT, PASSENGER_DOWN, PASSENGER_TEMP, PASSENGER_UP)) {
            assertFalse("$gone is drawn", gone in bare)
        }
        assertTrue(DRIVER_TEMP in bare)
    }

    @Test
    fun `wheel only is a driver seat button and no passenger seat`() {
        val row = barLayout(f(heat = false, vent = false)).map { it.cell }
        assertTrue(DRIVER_SEAT in row)
        assertFalse(PASSENGER_SEAT in row)
    }

    @Test
    fun `readouts are the only cells that take no touch`() = assertEquals(
        setOf(DRIVER_TEMP, PASSENGER_TEMP),
        BarCell.entries.filterNot { it.target }.toSet(),
    )

    @Test
    fun `menus have one row per control, the wheel in the driver's`() {
        assertEquals(3, seatMenuRows(SeatSide.DRIVER, f()))
        assertEquals(2, seatMenuRows(SeatSide.PASSENGER, f()))
        assertEquals(2, seatMenuRows(SeatSide.DRIVER, f(vent = false)))
        // Heat alone is a direct tap, not a one-row menu.
        assertEquals(0, seatMenuRows(SeatSide.DRIVER, f(vent = false, wheel = false)))
        assertEquals(0, seatMenuRows(SeatSide.PASSENGER, f(vent = false)))
    }

    @Test
    fun `cars without seat menus get no menus`() {
        assertEquals(0, seatMenuRows(SeatSide.DRIVER, f(heat = false, vent = false)))
        assertEquals(0, seatMenuRows(SeatSide.PASSENGER, f(heat = false, vent = false)))
        val noSeats = CommandTable(mapOf(com.wk2.climate.bus.Command.TEMP_L_UP to 1, com.wk2.climate.bus.Command.TEMP_L_DOWN to 2))
        assertEquals(0, seatMenuRows(SeatSide.DRIVER, Features.allYes(noSeats)))
    }

    @Test
    fun `each seat menu is a whole number of rows and every row clears the touch floor`() {
        assertTrue(Dimens.seatMenuRow >= Dimens.minTarget)
        for (side in SeatSide.entries) {
            assertEquals(Dimens.seatMenuRow * seatMenuRows(side, f()), seatMenuHeight(side, f()))
        }
    }

    @Test
    fun `each menu spans its own climate group, over its seat button`() {
        assertEquals(0.dp, seatMenuX(SeatSide.DRIVER))
        assertEquals(Dimens.barWidth, seatMenuX(SeatSide.PASSENGER) + Dimens.seatMenuWidth)
        val row = barLayout(f())
        for ((side, cell) in listOf(SeatSide.DRIVER to DRIVER_SEAT, SeatSide.PASSENGER to PASSENGER_SEAT)) {
            val seat = row.single { it.cell == cell }
            assertTrue("$side menu misses its button", seatMenuX(side) <= seat.x)
            assertTrue("$side menu misses its button", seat.x + seat.width <= seatMenuX(side) + Dimens.seatMenuWidth)
        }
    }

    @Test
    fun `a menu row's label sits right of its icon and its state text inside the menu`() {
        assertTrue(Dimens.seatMenuLabelX > Dimens.seatMenuIconInset + Dimens.seatMenuIconSize)
        assertTrue(Dimens.seatMenuLabelX + Dimens.seatMenuStateInset < Dimens.seatMenuWidth)
    }
}
