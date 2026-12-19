package com.wk2.climate.design

import androidx.compose.ui.unit.dp

/**
 * Fixed geometry.
 *
 * The panel is 1080x1920 at 160dpi, so 1px = 1dp and every measurement in the
 * design handoff is used directly.
 *
 * A 96dp floor on every tappable region is the point of the redesign — the OEM
 * bar packs ~24 same-weight targets into three rows, none taller than ~70px.
 * If an implementation detail forces a tradeoff, this is what must survive.
 */
object Dimens {
    /** The absolute minimum for anything tappable. Not 88. Not 72. */
    val minTarget = 96.dp

    // ---- screen 2a: the resting bar ----
    // Design rule 5: the bar rests here and never grows. This is the source of
    // truth for the window's height -- the framework's navigation_bar_height is
    // checked *against* it (see ClimateBarService.warnIfNavInsetDisagrees), not
    // the other way round. On AAOS-ROOTABLE the nav bar is shrunk to match by
    // `settings put global aaos_navbar_height 136` (aaos-launcher-7870).
    val barHeight = 136.dp
    val barWidth = 1080.dp

    /**
     * One row in three 360dp groups: driver climate, the five nav buttons,
     * passenger climate. Each climate group is a stepper, the readout, a
     * stepper and the seat button, mirrored on the passenger side so both
     * seats sit against the nav group and both stepper pairs reach the ends.
     *
     * 96dp-wide targets do not all fit in 1080, so the slim bar trades width
     * for height: every target is at least [barMinTargetWidth] wide and the
     * full 136 tall, which is more area than a 96 x 96 square. The nav and
     * seat cells take that floor; the width it frees goes to the steppers and
     * the readout. `barLayout` and BarGeometryTest hold the rest.
     */
    val barCell = 72.dp
    val barGroup = barCell * 5
    val barStepper = 88.dp
    val barReadout = barGroup - barStepper * 2 - barCell
    val barMinTargetWidth = 72.dp

    // ---- the top status bar ----
    // `settings put global aaos_statusbar_height 76`.
    val statusBarHeight = 76.dp
    val statusBarButton = 76.dp
    /** Wider than the square buttons: the speaker and a two-digit level. */
    val statusVolumeWidth = 96.dp
    /** The right-hand buttons' gap to the screen's edge. */
    val statusBarEndInset = 8.dp

    // ---- the seat menus, which float above the bar in their own window ----
    // Measured from a screenshot of the design at ~1.25 px/dp, so approximate;
    // where the design file disagrees, the file wins. The anchors are exact:
    // each menu spans its own climate group, the driver's from the left edge
    // and the passenger's to the right edge, so it sits over its seat button.
    val seatMenuWidth = 360.dp
    val seatMenuRow = 96.dp
    val seatMenuDriverX = 0.dp
    val seatMenuPassengerX = barWidth - seatMenuWidth
    val seatMenuIconSize = 28.dp
    val seatMenuIconInset = 27.dp     // icon's left edge from the menu's left edge
    val seatMenuLabelX = 74.dp        // label's left edge from the menu's left edge
    val seatMenuStateInset = 24.dp    // state text's right edge from the menu's right edge

    // ---- the volume popup, below the status bar's volume button ----
    val volumePopupWidth = 144.dp
    val volumePopupStep = 96.dp
    val volumePopupReadout = 72.dp    // not tappable
    val volumePopupHeight = volumePopupStep * 2 + volumePopupReadout

    // ---- screen 1d: the climate page ----
    val pageWidth = 1080.dp
    // Between the two bars: 1920 - 76 - 136.
    val pageHeight = 1708.dp
    val pageGutter = 34.dp
    val headerHeight = 112.dp
    val closeButtonWidth = 130.dp
    val zoneStepper = 110.dp
    val fanStepperWidth = 104.dp
    val fanMeterHeight = 96.dp
    val airflowTileHeight = 136.dp
    /**
     * Both mode grids. The handoff gives them the same height — README's "Two
     * grids, gap 14px, tiles height 104", and every tile in 1d's markup
     * (AUTO/A/C/RECIRC/MAX A/C and FRONT DEF/REAR DEF/SYNC) is `height:104px`.
     *
     * This was two constants, and the second held 96, so the lower grid drew
     * 8dp short. One name for one measurement: two names for the same value is
     * how the wrong one hid.
     */
    val modeTileHeight = 104.dp
    val comfortTileHeight = 96.dp
    val holdOffWidth = 180.dp

    /**
     * The gap between page-level tiles on screen 1d — the airflow row, both
     * mode grids (column *and* row gap), the comfort grid and the heated-wheel
     * tile below it, and the fan stepper/meter row. The handoff writes `gap:14px`
     * on every one of them.
     *
     * Deliberately **not** applied to the 14px gaps *inside* a tile (a seat
     * tile's pip group to its state word, the wheel's ring to its label) or to
     * the header's title-to-status gap. Those are separate measurements that
     * happen to equal 14 today, and collapsing them onto this name would make
     * a retune of the tile grid silently move a tile's own contents.
     */
    val tileGap = 14.dp

    /** The outlined-control border width used across screen 1d's controls. */
    val controlBorderWidth = 1.5.dp

    // ---- radii ----
    val radiusPip = 3.dp
    val radiusMenu = 16.dp
    val radiusSmall = 5.dp
    val radiusTile = 18.dp
    val radiusStepper = 20.dp
    val radiusPill = 26.dp

    // ---- interaction timing ----
    const val HOLD_REPEAT_DELAY_MS = 400L
    const val HOLD_REPEAT_INTERVAL_MS = 150L
    const val POWER_HOLD_MS = 800L
    const val PANEL_TRANSITION_MS = 220
    // Idle, not since opening: a row tap restarts it, so a menu in use never closes.
    const val SEAT_MENU_IDLE_MS = 30_000L
    const val VOLUME_POPUP_IDLE_MS = 5_000L
}
