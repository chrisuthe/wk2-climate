package com.wk2.climate.ui.chrome

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wk2.climate.bus.OutsideTemp
import com.wk2.climate.design.Dimens
import com.wk2.climate.design.Palette
import com.wk2.climate.design.Type
import com.wk2.climate.ui.ChromeGlyph
import com.wk2.climate.ui.ChromeIcon
import com.wk2.climate.ui.rememberPressState
import com.wk2.climate.ui.target

/** Connectivity as the head unit reports it. Null is "cannot tell", drawn faint. */
data class Connectivity(
    val bluetooth: Boolean? = null,
    val cellular: Boolean? = null,
    val wifi: Boolean? = null,
)

/**
 * The status bar's centre: the time, and the outside temperature when the
 * truck has reported one, as [OutsideTemp.label] renders it for the panel.
 */
fun statusCentre(time: String, outsideRaw: Int?): String {
    val shown = OutsideTemp.label(outsideRaw) ?: return time
    return "$time \u00B7 $shown"
}

/**
 * The volume button's left edge: the right-hand row is volume, notifications,
 * settings, ending [Dimens.statusBarEndInset] from the screen's edge.
 */
val statusVolumeX: Dp
    get() = Dimens.barWidth - Dimens.statusBarEndInset - Dimens.statusBarButton * 2 - Dimens.statusVolumeWidth

/**
 * The AAOS status bar: 1080 x 76 over the system status bar, which
 * `aaos_statusbar_height` sets to the same height. Connectivity and the
 * brightness button on the left, the time and outside temperature in the
 * centre, volume, notifications and settings on the right. Every button is
 * the bar's full 76dp tall; the indicators are readouts and take no touches.
 *
 * Volume shows the speaker and the level; a tap asks the caller to open the
 * volume popup below it ([onVolume]), and [volumeOpen] paints it open.
 */
@Composable
fun StatusBar(
    palette: Palette,
    connectivity: Connectivity,
    centre: String,
    unseenNotification: Boolean,
    onOpen: (ChromeTarget) -> Unit,
    volume: Int?,
    volumeOpen: Boolean,
    onVolume: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .width(Dimens.barWidth)
            .height(Dimens.statusBarHeight)
            .background(palette.surface),
    ) {
        Row(
            Modifier.align(Alignment.CenterStart).fillMaxHeight().padding(start = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IndicatorButton(palette, ChromeGlyph.BLUETOOTH, connectivity.bluetooth) { onOpen(ChromeTarget.BLUETOOTH) }
            Indicator(palette, ChromeGlyph.CELLULAR, connectivity.cellular, badge = "LTE")
            Indicator(palette, ChromeGlyph.WIFI, connectivity.wifi)
            StatusButton(palette, ChromeGlyph.BRIGHTNESS, dot = false) { onOpen(ChromeTarget.BRIGHTNESS) }
        }

        BasicText(
            text = centre,
            style = Type.statusClock.copy(color = palette.ink),
            modifier = Modifier.align(Alignment.Center),
        )

        Row(
            Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = Dimens.statusBarEndInset),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VolumeButton(palette, volume, volumeOpen, onVolume)
            StatusButton(palette, ChromeGlyph.BELL, dot = unseenNotification) { onOpen(ChromeTarget.NOTIFICATIONS) }
            StatusButton(palette, ChromeGlyph.SETTINGS, dot = false) { onOpen(ChromeTarget.SETTINGS) }
        }
    }
}

@Composable
private fun IndicatorButton(palette: Palette, glyph: ChromeGlyph, on: Boolean?, onClick: () -> Unit) {
    val (interaction, pressed) = rememberPressState()
    val tint = when (on) {
        true -> palette.ink
        false -> palette.inkMuted
        null -> palette.inkFaint
    }
    Box(
        Modifier
            .size(Dimens.statusBarButton)
            .background(if (pressed.value) palette.surfaceRaised else Color.Transparent)
            .target(interaction, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        ChromeIcon(glyph, tint, 28.dp)
    }
}

@Composable
private fun Indicator(palette: Palette, glyph: ChromeGlyph, on: Boolean?, badge: String? = null) {
    val tint = when (on) {
        true -> palette.ink
        false -> palette.inkMuted
        null -> palette.inkFaint
    }
    Box(Modifier.width(48.dp).fillMaxHeight(), contentAlignment = Alignment.Center) {
        ChromeIcon(glyph, tint, 28.dp)
        if (badge != null) {
            BasicText(
                text = badge,
                style = Type.navLabel.copy(color = tint),
                modifier = Modifier.align(Alignment.Center).offset(x = (-8).dp, y = (-14).dp),
            )
        }
    }
}

@Composable
private fun StatusButton(palette: Palette, glyph: ChromeGlyph, dot: Boolean, onClick: () -> Unit) {
    val (interaction, pressed) = rememberPressState()
    Box(
        Modifier
            .size(Dimens.statusBarButton)
            .background(if (pressed.value) palette.surfaceRaised else Color.Transparent)
            .target(interaction, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        ChromeIcon(glyph, palette.ink, 30.dp)
        if (dot) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    .offset(x = 11.dp, y = (-12).dp)
                    .size(10.dp)
                    .background(BADGE, CircleShape),
            )
        }
    }
}

/** The speaker and the level, the bar's full height. */
@Composable
private fun VolumeButton(palette: Palette, volume: Int?, open: Boolean, onClick: () -> Unit) {
    val (interaction, pressed) = rememberPressState()
    Row(
        Modifier
            .size(width = Dimens.statusVolumeWidth, height = Dimens.statusBarButton)
            .background(if (open || pressed.value) palette.surfaceRaised else Color.Transparent)
            .target(interaction, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ChromeIcon(ChromeGlyph.VOLUME, palette.ink, 28.dp)
        Spacer(Modifier.width(4.dp))
        // Never animate the numeral: a moving number is unreadable at a glance.
        BasicText(text = volume?.toString() ?: "--", style = Type.statusVolume.copy(color = palette.ink))
    }
}

private val BADGE = Color(0xFFE5484D)
