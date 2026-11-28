package com.wk2.climate.ui.panel

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wk2.climate.bus.ClimateState
import com.wk2.climate.bus.Command
import com.wk2.climate.bus.Features
import com.wk2.climate.design.Dimens
import com.wk2.climate.design.Palette
import com.wk2.climate.design.Type
import com.wk2.climate.ui.Glyph
import com.wk2.climate.ui.FrontDefrostGlyph
import com.wk2.climate.ui.GlyphIcon
import com.wk2.climate.ui.RearDefrostGlyph
import com.wk2.climate.ui.pressedTint
import com.wk2.climate.ui.rememberPressState
import com.wk2.climate.ui.target

/**
 * The two mode grids. Every tile's fill is a claim about the vehicle.
 *
 * [live] is false until the vehicle has reported a climate signal. The flags
 * these tiles read are `raw[signal] == 1`, which collapses absent into false,
 * so while [live] is false no tile is filled -- an unfilled tile says "not
 * selected as far as we have been told", a filled one would say "the vehicle
 * told us this is on". The tiles stay tappable: pressing one is what makes the
 * vehicle report.
 *
 * Lighting nothing is only half of it. An unlit outlined tile at full-strength
 * ink is indistinguishable from a tile we *know* to be off, which is the bug
 * the owner reported against the bar -- a confident "everything off" from a
 * vehicle that had said nothing. So while [live] is false the ink drops to
 * [Palette.inkMuted] too, exactly as `BarTopRow` does it, and the grid reads
 * as not-yet-live rather than as a working display of zeros.
 *
 * [maxAcActive], when not null, lights the MAX A/C tile instead of the car's
 * own reading: a synthesized MAX has no reading for the car to report.
 */
@Composable
fun PanelMode(
    palette: Palette,
    state: ClimateState,
    live: Boolean,
    features: Features,
    onCommand: (Command) -> Unit,
    modifier: Modifier = Modifier,
    rows: List<List<Command>> = modeRows(features),
    maxAcActive: Boolean? = null,
) {
    Column(modifier.fillMaxWidth()) {
        rows.forEachIndexed { index, row ->
            if (index > 0) Spacer(Modifier.height(Dimens.tileGap))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Dimens.tileGap),
            ) {
                // weight(1f) on every present tile is what shares the row
                // evenly once an absent one is dropped.
                for (command in row) {
                    ModeTileFor(palette, state, live, command, onCommand, maxAcActive, Modifier.weight(1f))
                }
            }
        }
    }
}

/** The tile for one [command] of [modeRows], with the content and colours it has always had. */
@Composable
private fun ModeTileFor(
    palette: Palette,
    state: ClimateState,
    live: Boolean,
    command: Command,
    onCommand: (Command) -> Unit,
    maxAcActive: Boolean?,
    modifier: Modifier,
) {
    when (command) {
        Command.AUTO -> ModeTile(
            palette, live, on = state.autoOn, height = Dimens.modeTileHeight,
            activeFill = palette.accent, activeInk = palette.accentInk,
            onClick = { onCommand(Command.AUTO) }, modifier = modifier,
        ) { ink -> BasicText("AUTO", style = Type.modeLabelLarge.copy(color = ink)) }

        Command.AC -> ModeTile(
            palette, live, on = state.acOn, height = Dimens.modeTileHeight,
            activeFill = palette.cool, activeInk = palette.surface,
            onClick = { onCommand(Command.AC) }, modifier = modifier,
        ) { ink -> BasicText("A/C", style = Type.modeLabelLarge.copy(color = ink)) }

        Command.RECIRC -> ModeTile(
            palette, live, on = state.recircOn, height = Dimens.modeTileHeight,
            activeFill = palette.accent, activeInk = palette.accentInk,
            onClick = { onCommand(Command.RECIRC) }, modifier = modifier,
        ) { ink ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(Glyph.recirc, tint = ink, height = 26.dp)
                Spacer(Modifier.width(10.dp))
                BasicText("RECIRC", style = Type.modeLabelSmall.copy(color = ink))
            }
        }

        Command.MAX_AC -> ModeTile(
            palette, live, on = maxAcActive ?: state.maxAcOn, height = Dimens.modeTileHeight,
            activeFill = palette.cool, activeInk = palette.surface,
            onClick = { onCommand(Command.MAX_AC) }, modifier = modifier,
        ) { ink -> BasicText("MAX A/C", style = Type.modeLabelSmall.copy(color = ink)) }

        Command.FRONT_DEFROST -> ModeTile(
            palette, live, on = state.frontDefrostOn, height = Dimens.modeTileHeight,
            activeFill = palette.accent, activeInk = palette.accentInk,
            onClick = { onCommand(Command.FRONT_DEFROST) }, modifier = modifier,
        ) { ink ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                FrontDefrostGlyph(tint = ink, size = 44.dp)
                Spacer(Modifier.width(10.dp))
                BasicText("FRONT DEF", style = Type.modeLabelTiny.copy(color = ink))
            }
        }

        Command.REAR_DEFROST -> ModeTile(
            palette, live, on = state.rearDefrostOn, height = Dimens.modeTileHeight,
            activeFill = palette.accent, activeInk = palette.accentInk,
            onClick = { onCommand(Command.REAR_DEFROST) }, modifier = modifier,
        ) { ink ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                RearDefrostGlyph(tint = ink, size = 40.dp)
                Spacer(Modifier.width(10.dp))
                BasicText("REAR DEF", style = Type.modeLabelTiny.copy(color = ink))
            }
        }

        // SYNC lives here rather than as a pill on the passenger zone, so no
        // target on this page falls below 96dp. It drives U_AIR_SYNC; the
        // factory label says DUAL, which is why DUAL is the sub-label.
        Command.SYNC -> ModeTile(
            palette, live, on = state.syncOn, height = Dimens.modeTileHeight,
            activeFill = palette.accent, activeInk = palette.accentInk,
            onClick = { onCommand(Command.SYNC) }, modifier = modifier,
        ) { ink ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicText("SYNC", style = Type.modeLabelSmall.copy(color = ink))
                Spacer(Modifier.width(10.dp))
                BasicText(
                    "DUAL",
                    style = Type.syncSub.copy(color = ink.copy(alpha = 0.4f)),
                )
            }
        }

        // The REAR page's row (rearModeRows). Labelled REAR even on a page
        // titled REAR: a glance at a lit AUTO tile must never be mistaken for
        // the front's AUTO.
        Command.REAR_POWER -> ModeTile(
            palette, live, on = state.rearPowerOn, height = Dimens.modeTileHeight,
            activeFill = palette.accent, activeInk = palette.accentInk,
            onClick = { onCommand(Command.REAR_POWER) }, modifier = modifier,
        ) { ink -> BasicText("REAR ON", style = Type.modeLabelLarge.copy(color = ink)) }

        Command.REAR_AUTO -> ModeTile(
            palette, live, on = state.rearAutoOn, height = Dimens.modeTileHeight,
            activeFill = palette.accent, activeInk = palette.accentInk,
            onClick = { onCommand(Command.REAR_AUTO) }, modifier = modifier,
        ) { ink -> BasicText("REAR AUTO", style = Type.modeLabelLarge.copy(color = ink)) }

        Command.REAR_LOCK -> ModeTile(
            palette, live, on = state.rearLockOn, height = Dimens.modeTileHeight,
            activeFill = palette.accent, activeInk = palette.accentInk,
            onClick = { onCommand(Command.REAR_LOCK) }, modifier = modifier,
        ) { ink -> BasicText("LOCK REAR", style = Type.modeLabelLarge.copy(color = ink)) }

        // modeRows and rearModeRows name only the tiles above.
        else -> error("$command has no mode tile")
    }
}

/**
 * One mode tile.
 *
 * [on] is what the vehicle reported; [live] is whether it has reported at all.
 * The two are combined here rather than at the call sites so there is one gate
 * per tile and no way to fill from a flag whose `false` only means "silent".
 */
@Composable
private fun ModeTile(
    palette: Palette,
    live: Boolean,
    on: Boolean,
    height: Dp,
    activeFill: Color,
    activeInk: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (ink: Color) -> Unit,
) {
    val active = live && on
    val (interaction, pressed) = rememberPressState()
    val shape = RoundedCornerShape(Dimens.radiusTile)
    Box(
        modifier
            .height(height)
            .background(if (active) activeFill else Color.Transparent, shape)
            // Layered over the resting fill, never replacing it: a filled tile
            // brightens on press rather than fading. Fading would read as the
            // mode switching off at the instant it is touched, on a tile whose
            // fill *is* the statement that the mode is selected.
            .then(if (pressed.value) Modifier.pressedTint(active, palette, shape) else Modifier)
            .then(if (active) Modifier else Modifier.border(Dimens.controlBorderWidth, palette.borderControl, shape))
            .target(interaction, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content(
            when {
                active -> activeInk
                // Muted, not dim: a full-strength unlit tile reads as a tile
                // we know to be off.
                !live -> palette.inkMuted
                else -> palette.inkDim
            },
        )
    }
}
