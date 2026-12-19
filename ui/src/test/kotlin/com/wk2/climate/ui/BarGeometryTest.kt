package com.wk2.climate.ui

import androidx.compose.ui.unit.dp
import com.wk2.climate.bus.CommandTable
import com.wk2.climate.bus.Features
import com.wk2.climate.bus.Question
import com.wk2.climate.bus.SeatSide
import com.wk2.climate.bus.VehicleCatalog
import com.wk2.climate.design.Dimens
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
import com.wk2.climate.ui.bar.BarCell.VOLUME
import com.wk2.climate.ui.bar.BarCell.WHEEL
import com.wk2.climate.ui.bar.barLayout
import com.wk2.climate.ui.bar.seatMenuHeight
import com.wk2.climate.ui.bar.seatMenuRows
import com.wk2.climate.ui.bar.seatMenuX
import com.wk2.climate.ui.bar.volumePopupX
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
    fun `WK2 all yes is the mockup's row, fifteen cells edge to edge`() = assertEquals(
        listOf(
            DRIVER_DOWN, DRIVER_TEMP, DRIVER_UP, DRIVER_SEAT, WHEEL,
            NAV_HOME, NAV_APPS, NAV_PHONE, NAV_MEDIA, NAV_CLIMATE,
            PASSENGER_SEAT, PASSENGER_DOWN, PASSENGER_TEMP, PASSENGER_UP, VOLUME,
        ).mapIndexed { i, c -> c to Dimens.barCell * i },
        barLayout(f()).map { it.cell to it.x },
    )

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
            assertEquals(Dimens.barWidth - Dimens.barCell, row.single { it.cell == VOLUME }.x)
        }
    }

    @Test
    fun `no wheel, no seats, one zone hides those cells`() {
        val bare = barLayout(f(heat = false, vent = false, wheel = false, dual = false)).map { it.cell }
        for (gone in listOf(WHEEL, DRIVER_SEAT, PASSENGER_SEAT, PASSENGER_DOWN, PASSENGER_TEMP, PASSENGER_UP)) {
            assertFalse("$gone is drawn", gone in bare)
        }
        assertTrue(DRIVER_TEMP in bare && VOLUME in bare)
    }

    @Test
    fun `wheel only is a wheel button and no driver seat`() {
        val row = barLayout(f(heat = false, vent = false)).map { it.cell }
        assertTrue(WHEEL in row)
        assertFalse(DRIVER_SEAT in row)
        assertFalse(PASSENGER_SEAT in row)
    }

    @Test
    fun `readouts are the only cells that take no touch`() = assertEquals(
        setOf(DRIVER_TEMP, PASSENGER_TEMP),
        BarCell.entries.filterNot { it.target }.toSet(),
    )

    @Test
    fun `menus have one row per seat control, the wheel being on the bar`() {
        assertEquals(2, seatMenuRows(SeatSide.DRIVER, f()))
        assertEquals(2, seatMenuRows(SeatSide.PASSENGER, f()))
        // Heat alone is a direct tap, not a one-row menu.
        assertEquals(0, seatMenuRows(SeatSide.DRIVER, f(vent = false)))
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
    fun `the volume popup sits over the volume cell and its steps clear the floor`() {
        val volume = barLayout(f()).single { it.cell == VOLUME }
        assertTrue(volumePopupX <= volume.x)
        assertEquals(Dimens.barWidth, volumePopupX + Dimens.volumePopupWidth)
        assertTrue(Dimens.volumePopupStep >= Dimens.minTarget)
        assertTrue(Dimens.volumePopupWidth >= Dimens.minTarget)
        assertEquals(Dimens.volumePopupHeight, Dimens.volumePopupStep * 2 + Dimens.volumePopupReadout)
    }

    @Test
    fun `a menu row's label sits right of its icon and its state text inside the menu`() {
        assertTrue(Dimens.seatMenuLabelX > Dimens.seatMenuIconInset + Dimens.seatMenuIconSize)
        assertTrue(Dimens.seatMenuLabelX + Dimens.seatMenuStateInset < Dimens.seatMenuWidth)
    }
}
