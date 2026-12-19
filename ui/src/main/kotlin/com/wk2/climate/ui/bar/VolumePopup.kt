package com.wk2.climate.ui.bar

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import com.wk2.climate.design.Dimens
import com.wk2.climate.design.Palette
import com.wk2.climate.design.Type
import com.wk2.climate.ui.chrome.statusVolumeX
import com.wk2.climate.ui.holdRepeatTarget
import com.wk2.climate.ui.rememberPressState

/** The popup's left edge in screen coordinates: centred under the status bar's volume button. */
val volumePopupX: Dp get() = statusVolumeX + (Dimens.statusVolumeWidth - Dimens.volumePopupWidth) / 2

/**
 * Volume up, the level, volume down: what the status bar's volume button
 * opens, flush under the status bar. The status bar has no room for two 96dp
 * arrows, so they live here.
 * Rendered from [volume]; each step dispatches and changes nothing locally.
 */
@Composable
fun VolumePopup(
    palette: Palette,
    volume: Int?,
    onUp: () -> Unit,
    onDown: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(Dimens.radiusMenu)
    Column(
        modifier
            .width(Dimens.volumePopupWidth)
            .height(Dimens.volumePopupHeight)
            .background(palette.surface, shape)
            .background(palette.surfaceRaised, shape)
            .clip(shape),
    ) {
        Step(palette, "+", onUp)
        Box(Modifier.fillMaxWidth().height(Dimens.volumePopupReadout), contentAlignment = Alignment.Center) {
            BasicText(text = volume?.toString() ?: "--", style = Type.volumeValue.copy(color = palette.ink))
        }
        Step(palette, "\u2212", onDown)
    }
}

@Composable
private fun Step(palette: Palette, glyph: String, onFire: () -> Unit) {
    val (interaction, pressed) = rememberPressState()
    Box(
        Modifier
            .fillMaxWidth()
            .height(Dimens.volumePopupStep)
            .background(if (pressed.value) palette.surfaceRaised else Color.Transparent)
            .holdRepeatTarget(interaction, onFire = onFire),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(text = glyph, style = Type.stepper.copy(color = palette.ink))
    }
}
