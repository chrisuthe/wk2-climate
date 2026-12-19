package com.wk2.climate.ui.bar

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.wk2.climate.bus.ClimateState
import com.wk2.climate.bus.Command
import com.wk2.climate.bus.Features
import com.wk2.climate.bus.SeatSide
import com.wk2.climate.bus.Temp
import com.wk2.climate.bus.TempUnit
import com.wk2.climate.design.Dimens
import com.wk2.climate.design.Palette
import com.wk2.climate.design.Type
import com.wk2.climate.ui.ChromeGlyph
import com.wk2.climate.ui.ChromeIcon
import com.wk2.climate.ui.chrome.ChromeTarget
import com.wk2.climate.ui.holdRepeatTarget
import com.wk2.climate.ui.rememberPressState
import com.wk2.climate.ui.target
import java.util.Locale

/**
 * Screen 2a, AAOS-ROOTABLE: the resting bar. 1080 x 136 in one row, and it
 * never grows -- the nav bar is set to the same 136 through
 * `aaos_navbar_height`, and claiming more would cover app content. Screen 1d
 * opens *over* app content instead, between this and the status bar.
 *
 * `[driver − 70° +, seat, wheel] | [home, apps, phone, media, climate] |
 * [passenger seat, − 70° +, volume]`, laid out by [barLayout]. Rendered
 * entirely from [state]; every climate tap dispatches a [Command] and mutates
 * nothing locally. The nav buttons ask the caller to open something
 * ([onNav]); CLIMATE toggles the panel.
 *
 * [seatMenuOpen] and [volumeOpen] are which popup is up, so its cell can paint
 * itself open; the popups are separate windows the service owns.
 *
 * Until the vehicle has reported its first climate signal the climate cells
 * render *indeterminate* -- see [ClimateState.hasClimateData]. Nothing is lit
 * and the readouts are muted. Nav and volume do not depend on climate and stay
 * fully live.
 */
@Composable
fun ClimateBar(
    palette: Palette,
    state: ClimateState,
    features: Features,
    onCommand: (Command) -> Unit,
    onNav: (ChromeTarget) -> Unit,
    activeNav: ChromeTarget?,
    panelOpen: Boolean,
    onToggleClimate: () -> Unit,
    seatMenuOpen: SeatSide?,
    onSeatButton: (SeatSide) -> Unit,
    volumeOpen: Boolean,
    onVolume: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val live = state.hasClimateData
    val cell = Modifier.width(Dimens.barCell).fillMaxHeight()
    // While the panel is up it is what the driver is looking at, so CLIMATE
    // holds the pill rather than the app beneath.
    val active = if (panelOpen) null else activeNav

    Box(
        modifier
            .width(Dimens.barWidth)
            .height(Dimens.barHeight)
            .background(palette.surface)
            .groupDividers(palette.divider),
    ) {
        for (placed in barLayout(features)) {
            val at = cell.offset(x = placed.x)
            when (placed.cell) {
                BarCell.DRIVER_DOWN -> Stepper(palette, "\u2212", palette.cool, at) { onCommand(Command.TEMP_L_DOWN) }
                BarCell.DRIVER_TEMP -> TempReadout(palette, live, state.tempLeft, at)
                BarCell.DRIVER_UP -> Stepper(palette, "+", palette.warmBright, at) { onCommand(Command.TEMP_L_UP) }
                BarCell.DRIVER_SEAT -> SeatButton(
                    palette = palette,
                    side = SeatSide.DRIVER,
                    indicator = SeatIndicator.of(state.seatHeatL, state.seatVentL),
                    wheelOn = false,
                    menuOpen = seatMenuOpen == SeatSide.DRIVER,
                    onClick = { onSeatButton(SeatSide.DRIVER) },
                    modifier = at,
                )
                BarCell.WHEEL -> WheelButton(
                    palette = palette,
                    live = live,
                    on = state.wheelHeatOn,
                    onClick = { onCommand(Command.WHEEL_HEAT) },
                    modifier = at,
                )
                BarCell.NAV_HOME -> NavButton(palette, ChromeGlyph.MAP_PIN, active == ChromeTarget.HOME, at) { onNav(ChromeTarget.HOME) }
                BarCell.NAV_APPS -> NavButton(palette, ChromeGlyph.APPS, active == ChromeTarget.APPS, at) { onNav(ChromeTarget.APPS) }
                BarCell.NAV_PHONE -> NavButton(palette, ChromeGlyph.PHONE, active == ChromeTarget.PHONE, at) { onNav(ChromeTarget.PHONE) }
                BarCell.NAV_MEDIA -> NavButton(palette, ChromeGlyph.MUSIC_NOTE, active == ChromeTarget.MEDIA, at) { onNav(ChromeTarget.MEDIA) }
                BarCell.NAV_CLIMATE -> NavButton(palette, ChromeGlyph.CLIMATE, panelOpen, at, onToggleClimate)
                BarCell.PASSENGER_SEAT -> SeatButton(
                    palette = palette,
                    side = SeatSide.PASSENGER,
                    indicator = SeatIndicator.of(state.seatHeatR, state.seatVentR),
                    wheelOn = false,
                    menuOpen = seatMenuOpen == SeatSide.PASSENGER,
                    onClick = { onSeatButton(SeatSide.PASSENGER) },
                    modifier = at,
                )
                BarCell.PASSENGER_DOWN -> Stepper(palette, "\u2212", palette.cool, at) { onCommand(Command.TEMP_R_DOWN) }
                BarCell.PASSENGER_TEMP -> TempReadout(palette, live, state.tempRight, at)
                BarCell.PASSENGER_UP -> Stepper(palette, "+", palette.warmBright, at) { onCommand(Command.TEMP_R_UP) }
                BarCell.VOLUME -> VolumeCell(palette, state.volume, volumeOpen, at, onVolume)
            }
        }
    }
}

/** Hairlines between the three groups, inset so they read as separators rather than borders. */
private fun Modifier.groupDividers(color: Color): Modifier = drawBehind {
    val w = 1.dp.toPx()
    val inset = 32.dp.toPx()
    for (x in listOf(Dimens.barGroup, Dimens.barGroup * 2)) {
        drawRect(color, topLeft = Offset(x.toPx() - w / 2, inset), size = Size(w, size.height - inset * 2))
    }
}

/** One step per tap; press-and-hold repeats. */
@Composable
private fun Stepper(palette: Palette, glyph: String, color: Color, modifier: Modifier, onFire: () -> Unit) {
    val (interaction, pressed) = rememberPressState()
    Box(
        modifier
            .background(if (pressed.value) palette.surfaceRaised else Color.Transparent)
            .holdRepeatTarget(interaction, onFire = onFire),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(text = glyph, style = Type.barStepper.copy(color = color))
    }
}

/** The setpoint. A readout, not a button. */
@Composable
private fun TempReadout(palette: Palette, live: Boolean, temp: Temp, modifier: Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        val word = temp !is Temp.Degrees || temp.unit == TempUnit.CELSIUS
        BasicText(text = tempText(temp, palette, live), style = if (word) Type.barTempWord else Type.barTemp)
    }
}

/**
 * The numeral with a raised degree mark. Sentinels never render as a number:
 * LOW / HIGH as the factory UI spells them, an em dash for unreported.
 */
@Composable
private fun tempText(temp: Temp, palette: Palette, live: Boolean): AnnotatedString = buildAnnotatedString {
    withStyle(SpanStyle(color = if (live) palette.ink else palette.inkMuted)) {
        when (temp) {
            is Temp.Degrees -> {
                append(
                    when (temp.unit) {
                        TempUnit.FAHRENHEIT -> temp.value.toInt().toString()
                        // Locale.US: a comma separator elsewhere would misread as two numbers.
                        TempUnit.CELSIUS -> String.format(Locale.US, "%.1f", temp.value)
                    },
                )
                withStyle(SpanStyle(fontSize = Type.barTempDegree.fontSize, baselineShift = BaselineShift.Superscript)) {
                    append("\u00B0")
                }
            }
            Temp.Lo -> append("LOW")
            Temp.Hi -> append("HIGH")
            Temp.Unavailable -> append("\u2014")
        }
    }
}

/** A nav button: its glyph, with a pill behind it while its screen is in front. */
@Composable
private fun NavButton(
    palette: Palette,
    glyph: ChromeGlyph,
    active: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val (interaction, pressed) = rememberPressState()
    Box(modifier.target(interaction, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(width = 64.dp, height = 48.dp)
                .background(
                    when {
                        pressed.value -> palette.ink.copy(alpha = 0.16f)
                        active -> palette.ink.copy(alpha = 0.10f)
                        else -> Color.Transparent
                    },
                    RoundedCornerShape(24.dp),
                ),
        )
        ChromeIcon(glyph, palette.ink, 30.dp)
    }
}

/** The speaker and the level. A tap opens the volume popup above it. */
@Composable
private fun VolumeCell(palette: Palette, volume: Int?, open: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val (interaction, pressed) = rememberPressState()
    Row(
        modifier
            .background(if (open || pressed.value) palette.surfaceRaised else Color.Transparent)
            .target(interaction, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChromeIcon(ChromeGlyph.VOLUME, palette.ink, 24.dp)
        Spacer(Modifier.width(4.dp))
        // Never animate the numeral: a moving number is unreadable at a glance.
        BasicText(text = volume?.toString() ?: "--", style = Type.barVolume.copy(color = palette.ink))
    }
}
