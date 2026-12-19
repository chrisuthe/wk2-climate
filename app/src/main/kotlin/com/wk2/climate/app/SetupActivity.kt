package com.wk2.climate.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.wk2.climate.bus.AirflowMode
import com.wk2.climate.bus.CanbusId
import com.wk2.climate.bus.ClimateState
import com.wk2.climate.bus.FanTarget
import com.wk2.climate.bus.Features
import com.wk2.climate.bus.Nudge
import com.wk2.climate.bus.Preset
import com.wk2.climate.bus.PresetItem
import com.wk2.climate.bus.Question
import com.wk2.climate.bus.RuleSide
import com.wk2.climate.bus.SavedVehicle
import com.wk2.climate.bus.SeatSide
import com.wk2.climate.bus.SeatTarget
import com.wk2.climate.bus.TempTarget
import com.wk2.climate.bus.Vehicle
import com.wk2.climate.bus.VehicleCatalog
import com.wk2.climate.bus.VehicleStatus
import com.wk2.climate.bus.available
import com.wk2.climate.bus.questionsFor
import com.wk2.climate.bus.resolveVehicle
import com.wk2.climate.design.Dimens
import com.wk2.climate.design.Palette
import com.wk2.climate.design.ThemeMode
import com.wk2.climate.design.Type
import com.wk2.climate.ui.bar.ClimateBar
import com.wk2.climate.ui.holdRepeatTarget
import com.wk2.climate.ui.rememberPressState
import com.wk2.climate.ui.target

/**
 * The only activity, and it exists for one reason: to get the driver to the
 * screen that enables the accessibility service.
 *
 * The bar **is** an accessibility service, and Android grants
 * `BIND_ACCESSIBILITY_SERVICE` only when the user enables it in Settings.
 * There is no permission to request — it is not a runtime permission, and
 * enabling it programmatically needs `WRITE_SECURE_SETTINGS`, which is
 * `signature|privileged`. So an app cannot grant this to itself, by design:
 * an accessibility service can read the screen and inject actions, so Android
 * treats self-enabling as the attack it resembles.
 *
 * What an app *can* do is stop the user hunting. On the FYT ROM this was built
 * against, Settings' own search bar is inert — `com.android.settings.intelligence`
 * is installed but does nothing — and the Accessibility row is not where a
 * stock Android 13 build puts it. The activity is reachable
 * (`com.android.settings.Settings$AccessibilitySettingsActivity`) and the
 * standard intent resolves; only the navigation to it is missing. So this
 * screen deep-links straight there.
 *
 * With no activity at all, none of our code ever runs until the service is
 * enabled — which is the chicken-and-egg this fixes. The cost is a launcher
 * icon, which the app previously did not have.
 *
 * Once the service is enabled this is also where the car is set up, once:
 * the service records the canbus id in [VehicleStore], and this screen names
 * the car, asks the setup questions one per screen, and afterwards shows the
 * answers as switches. Nothing here talks to the vehicle bus.
 */
class SetupActivity : ComponentActivity() {

    private var jumpedToSettings = false

    private lateinit var store: VehicleStore
    private lateinit var themeStore: ThemeStore
    private lateinit var autoStore: AutoClimateStore
    private val catalog by lazy { VehicleCatalog.bundled() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = VehicleStore(this)
        themeStore = ThemeStore(this)
        autoStore = AutoClimateStore(this)
        setContent { SetupScreen() }
    }

    override fun onResume() {
        super.onResume()
        // Re-checked on every resume, so coming back from Settings shows the
        // new state rather than a stale one.
        state = readState()

        // Jump straight to Settings the first time, and only when it is
        // actually needed: tapping the icon is then two taps from a working
        // bar. Never repeat it -- returning from Settings without enabling
        // would otherwise bounce the driver back out immediately.
        if (state == Setup.DISABLED && !jumpedToSettings) {
            jumpedToSettings = true
            openAccessibilitySettings()
        }
    }

    private fun readState(): Setup {
        val manager = getSystemService(AccessibilityManager::class.java)
            ?: return Setup.DISABLED
        val ours = ComponentName(this, ClimateBarService::class.java)
        val enabled = manager
            .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { ComponentName.unflattenFromString(it.id) == ours }
        return if (enabled) Setup.ENABLED else Setup.DISABLED
    }

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (t: ActivityNotFoundException) {
            // Some vendor ROMs strip the screen entirely. Nothing an app can do
            // about that, so say so rather than failing silently.
            Log.w(TAG, "no accessibility settings screen on this ROM", t)
            state = Setup.NO_SETTINGS_SCREEN
        }
    }

    @Composable
    private fun SetupScreen() {
        val palette = Palette.NIGHT
        val saved by store.saved.collectAsState()
        // Activity-local: reopening the app mid-setup shows the car again
        // before resuming at the first unanswered question.
        var confirmed by remember { mutableStateOf(false) }

        Column(
            Modifier
                .fillMaxSize()
                .background(palette.surface)
                .padding(34.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            when (state) {
                Setup.DISABLED -> {
                    Message(palette, getString(R.string.setup_disabled_title), getString(R.string.setup_disabled_body))
                    Spacer(Modifier.height(40.dp))
                    // The automatic jump happens once per activity; this is the way
                    // back after leaving Settings without enabling the service.
                    BigButton(palette, getString(R.string.setup_open_settings), filled = true) {
                        openAccessibilitySettings()
                    }
                }
                Setup.NO_SETTINGS_SCREEN ->
                    Message(palette, getString(R.string.setup_nosettings_title), getString(R.string.setup_nosettings_body))
                Setup.ENABLED -> VehicleSetup(palette, saved, confirmed, onConfirm = { confirmed = true })
            }
        }
    }

    /** Everything after the service is enabled, chosen by the vehicle status. */
    @Composable
    private fun ColumnScope.VehicleSetup(
        palette: Palette,
        saved: SavedVehicle,
        confirmed: Boolean,
        onConfirm: () -> Unit,
    ) {
        when (val status = resolveVehicle(saved, catalog)) {
            VehicleStatus.Waiting ->
                Message(palette, getString(R.string.setup_waiting_title), getString(R.string.setup_waiting_body))

            is VehicleStatus.Unknown -> {
                Message(palette, getString(R.string.setup_unknown_title), getString(R.string.setup_unknown_body))
                Spacer(Modifier.height(24.dp))
                Mono(
                    palette,
                    getString(R.string.setup_unknown_id, status.id, CanbusId.base(status.id), CanbusId.variant(status.id)),
                )
                Spacer(Modifier.height(40.dp))
                BigButton(palette, getString(R.string.setup_close), filled = false) { finish() }
            }

            is VehicleStatus.NeedsSetup ->
                if (!confirmed) {
                    Message(palette, getString(R.string.setup_found_title), getString(R.string.setup_found_body))
                    Spacer(Modifier.height(32.dp))
                    BasicText(status.vehicle.displayName, style = Type.panelTitle.copy(color = palette.ink))
                    Spacer(Modifier.height(10.dp))
                    Mono(palette, getString(R.string.setup_found_id, status.vehicle.id))
                    Spacer(Modifier.height(40.dp))
                    BigButton(palette, getString(R.string.setup_continue), filled = true, onClick = onConfirm)
                } else {
                    Ask(palette, status.vehicle, status.questions, status.answers, status.questions.first { it !in status.answers })
                }

            // Mid-walkthrough, a question that does not block the bar is still
            // asked: the car turned Ready on the last answer that did, and the
            // walkthrough carries on to the rest. Opened afresh, the same car
            // shows its answers instead, the unasked one as a switch that is off.
            is VehicleStatus.Ready -> if (confirmed && status.pending.isNotEmpty()) {
                val questions = questionsFor(status.vehicle.table)
                Ask(palette, status.vehicle, questions, status.features.answers, status.pending.first())
            } else {
                // The editor replaces the page; BACK returns to it.
                var editing by remember { mutableStateOf<RuleSide?>(null) }
                BackHandler(enabled = editing != null) { editing = null }
                // Scrolls: with auto climate added it no longer fits the screen.
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    val side = editing
                    if (side != null) {
                        PresetEditor(palette, status.features, side, onDone = { editing = null })
                    } else {
                        Mono(palette, getString(R.string.setup_your_car))
                        Spacer(Modifier.height(10.dp))
                        BasicText(status.vehicle.displayName, style = Type.panelTitle.copy(color = palette.ink))
                        Spacer(Modifier.height(18.dp))
                        BasicText(getString(R.string.setup_ready_body), style = Type.panelStatus.copy(color = palette.inkMuted))
                        Spacer(Modifier.height(24.dp))
                        for (q in questionsFor(status.vehicle.table)) {
                            val on = status.features.answers[q] == true
                            SwitchRow(palette, getString(q.label), on) {
                                store.update { it.withAnswer(status.vehicle.id, q, !on) }
                            }
                            Spacer(Modifier.height(Dimens.tileGap))
                        }
                        Spacer(Modifier.height(26.dp))
                        Mono(palette, getString(R.string.setup_theme))
                        Spacer(Modifier.height(10.dp))
                        BasicText(getString(R.string.setup_theme_hint), style = Type.panelStatus.copy(color = palette.inkMuted))
                        Spacer(Modifier.height(18.dp))
                        ThemeRow(palette)
                        Spacer(Modifier.height(26.dp))
                        AutoClimateSection(palette, status.features, onEdit = { editing = it })
                        Spacer(Modifier.height(26.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.tileGap)) {
                            BigButton(palette, getString(R.string.setup_ask_again), filled = false, modifier = Modifier.weight(1f)) {
                                onConfirm()
                                store.update { it.askAgain(status.vehicle.id) }
                            }
                            // Every switch saves as it is flipped, so this only closes.
                            BigButton(palette, getString(R.string.setup_done), filled = true, modifier = Modifier.weight(1f)) {
                                finish()
                            }
                        }
                    }
                }
            }
        }
    }

    /** One setup question for [vehicle], numbered within [questions]. */
    @Composable
    private fun Ask(
        palette: Palette,
        vehicle: Vehicle,
        questions: List<Question>,
        answers: Map<Question, Boolean>,
        q: Question,
    ) {
        QuestionScreen(
            palette = palette,
            number = questions.indexOf(q) + 1,
            of = questions.size,
            question = q,
            // Unasked questions preview as YES, so the bar shows the car as it
            // will be if the remaining answers are yes -- not a single-zone
            // bar for a dual-zone car before that question comes up. Rear
            // climate gets no preview: it adds a page to the climate window
            // and leaves the bar exactly as it is.
            preview = if (q == Question.REAR_CLIMATE) {
                null
            } else {
                Features(vehicle.table, Question.entries.associateWith { true } + answers + (q to true))
            },
            onAnswer = { yes -> store.update { it.withAnswer(vehicle.id, q, yes) } },
        )
    }

    @Composable
    private fun QuestionScreen(
        palette: Palette,
        number: Int,
        of: Int,
        question: Question,
        preview: Features?,
        onAnswer: (Boolean) -> Unit,
    ) {
        Mono(palette, getString(R.string.setup_question_count, number, of))
        Spacer(Modifier.height(18.dp))
        Message(palette, getString(question.title), getString(question.hint))
        if (preview != null) BarPreview(palette, preview)
        Spacer(Modifier.height(48.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.tileGap)) {
            BigButton(palette, getString(R.string.setup_no), filled = false, modifier = Modifier.weight(1f)) {
                onAnswer(false)
            }
            BigButton(palette, getString(R.string.setup_yes), filled = true, modifier = Modifier.weight(1f)) {
                onAnswer(true)
            }
        }
    }

    @Composable
    private fun BarPreview(palette: Palette, preview: Features) {
        Spacer(Modifier.height(36.dp))
        Mono(palette, getString(R.string.setup_preview_label))
        Spacer(Modifier.height(10.dp))
        // The real bar, scaled, drawn as if this answer were YES. It has no
        // vehicle state, so it shows its not-yet-live look: a picture of the
        // layout, not of the car.
        Box(Modifier.size(Dimens.barWidth * PREVIEW_SCALE, Dimens.barHeight * PREVIEW_SCALE)) {
            ClimateBar(
                palette = Palette.CHROME,
                state = ClimateState.EMPTY,
                features = preview,
                onCommand = {},
                onNav = {},
                activeNav = null,
                panelOpen = false,
                onToggleClimate = {},
                seatMenuOpen = null,
                onSeatButton = {},
                volumeOpen = false,
                onVolume = {},
                // The bar is a fixed 1080 x 136: let it overflow the scaled box
                // from its top-left corner (requiredSize alone would centre the
                // overflow and push the left edge off-screen), then scale it
                // about that same corner.
                modifier = Modifier
                    .wrapContentSize(Alignment.TopStart, unbounded = true)
                    .requiredSize(Dimens.barWidth, Dimens.barHeight)
                    .graphicsLayer {
                        scaleX = PREVIEW_SCALE
                        scaleY = PREVIEW_SCALE
                        transformOrigin = TransformOrigin(0f, 0f)
                    },
            )
        }
    }

    @Composable
    private fun Message(palette: Palette, title: String, body: String) {
        BasicText(text = title, style = Type.panelOutside.copy(color = palette.ink))
        if (body.isNotEmpty()) {
            Spacer(Modifier.height(18.dp))
            // Copy lives in strings.xml. It is the only user-facing prose in
            // the project, and keeping it there also keeps the arrows and
            // quotation marks out of Kotlin source, which stays ASCII.
            BasicText(text = body, style = Type.panelStatus.copy(color = palette.inkMuted))
        }
    }

    @Composable
    private fun Mono(palette: Palette, text: String) =
        BasicText(text = text, style = Type.sectionHeader.copy(color = palette.inkMuted))

    /** A button well over the 96dp floor; filled for the forward action. */
    @Composable
    private fun BigButton(
        palette: Palette,
        label: String,
        filled: Boolean,
        modifier: Modifier = Modifier.fillMaxWidth(),
        onClick: () -> Unit,
    ) {
        val (interaction, pressed) = rememberPressState()
        val shape = RoundedCornerShape(Dimens.radiusTile)
        Box(
            modifier
                .height(BUTTON_HEIGHT)
                .background(
                    when {
                        filled -> palette.ink
                        pressed.value -> palette.surfaceRaised
                        else -> palette.surface
                    },
                    shape,
                )
                .border(Dimens.controlBorderWidth, palette.ink, shape)
                .target(interaction, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(label, style = Type.modeLabelLarge.copy(color = if (filled) palette.surface else palette.ink))
        }
    }

    /** One answer as a switch. The whole 96dp row is the target; a disabled row is faint and inert. */
    @Composable
    private fun SwitchRow(palette: Palette, label: String, on: Boolean, enabled: Boolean = true, onToggle: () -> Unit) {
        val (interaction, pressed) = rememberPressState()
        val shape = RoundedCornerShape(Dimens.radiusTile)
        val pill = RoundedCornerShape(50)
        Row(
            Modifier
                .fillMaxWidth()
                .height(Dimens.minTarget)
                .background(if (pressed.value) palette.surfaceRaised else palette.surface, shape)
                .border(Dimens.controlBorderWidth, palette.borderControl, shape)
                .target(interaction, enabled = enabled, onClick = onToggle)
                .padding(horizontal = 28.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicText(
                label,
                style = Type.menuLabel.copy(color = if (enabled) palette.ink else palette.inkFaint),
                modifier = Modifier.weight(1f),
            )
            Box(
                Modifier
                    .size(width = 76.dp, height = 40.dp)
                    .background(if (on) palette.accent else palette.surfaceInset, pill),
                contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                Box(
                    Modifier
                        .padding(4.dp)
                        .size(32.dp)
                        .background(if (on) palette.accentInk else palette.inkMuted, pill),
                )
            }
        }
    }

    /**
     * The theme for the bar, the panel and the seat menus, as three segments.
     * This screen itself stays night; it is not what the choice is about.
     */
    @Composable
    private fun ThemeRow(palette: Palette) {
        val mode by themeStore.mode.collectAsState()
        val shape = RoundedCornerShape(Dimens.radiusTile)
        Row(
            Modifier
                .fillMaxWidth()
                .height(Dimens.minTarget)
                // Clipped, as the panel's FRONT | REAR toggle is: the segments
                // fill square and the row rounds them, so the selected one has
                // no notches where its corners would meet the border.
                .clip(shape)
                .border(Dimens.controlBorderWidth, palette.borderControl, shape),
        ) {
            for (m in ThemeMode.entries) {
                val (interaction, pressed) = rememberPressState()
                val selected = m == mode
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(
                            when {
                                selected -> palette.accent
                                pressed.value -> palette.surfaceRaised
                                else -> Color.Transparent
                            },
                        )
                        .target(interaction) { themeStore.set(m) },
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        getString(m.label),
                        style = Type.menuLabel.copy(color = if (selected) palette.accentInk else palette.ink),
                    )
                }
            }
        }
    }

    /**
     * AUTO CLIMATE AT START: the hot rule, then the cold rule, each a switch,
     * a threshold and its preset. A threshold only moves within
     * `AutoClimateConfig.range`, so the two rules can never overlap.
     */
    @Composable
    private fun AutoClimateSection(palette: Palette, features: Features, onEdit: (RuleSide) -> Unit) {
        val config by autoStore.config.collectAsState()
        // The note under a rule whose threshold moved when it was turned on, until the next change.
        var nudge by remember { mutableStateOf<Nudge?>(null) }
        Mono(palette, getString(R.string.setup_auto_title))
        Spacer(Modifier.height(10.dp))
        BasicText(getString(R.string.setup_auto_hint), style = Type.panelStatus.copy(color = palette.inkMuted))
        Spacer(Modifier.height(18.dp))
        for (side in RuleSide.entries) {
            val rule = config.rule(side)
            val range = config.range(side)
            SwitchRow(palette, getString(side.ruleLabel), rule.enabled) {
                var moved: Nudge? = null
                autoStore.update { c -> c.withEnabled(side, !c.rule(side).enabled).also { moved = it.second }.first }
                nudge = moved
            }
            Spacer(Modifier.height(Dimens.tileGap))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Dimens.tileGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Stepper(
                    palette,
                    getString(R.string.setup_auto_degrees, rule.thresholdF),
                    canDown = rule.thresholdF > range.first,
                    canUp = rule.thresholdF < range.last,
                    modifier = Modifier.weight(1f),
                ) { step ->
                    nudge = null
                    autoStore.update { c -> c.withThreshold(side, c.rule(side).thresholdF + step) }
                }
                BigButton(palette, getString(R.string.setup_auto_edit), filled = false, modifier = Modifier.width(240.dp)) {
                    onEdit(side)
                }
            }
            Spacer(Modifier.height(10.dp))
            BasicText(summary(rule.preset, features), style = Type.panelStatus.copy(color = palette.inkMuted))
            nudge?.takeIf { it.side == side }?.let {
                Spacer(Modifier.height(6.dp))
                BasicText(getString(R.string.setup_auto_nudged, it.movedToF), style = Type.panelStatus.copy(color = palette.ink))
            }
            Spacer(Modifier.height(26.dp))
        }
    }

    /** The ticked items this car can do, as one line. */
    private fun summary(preset: Preset, features: Features): String =
        preset.ticked().filter { it.available(features) }
            .joinToString(" \u00B7 ") { getString(it.label) }
            .ifEmpty { getString(R.string.setup_auto_nothing) }

    /**
     * One rule's preset, full page. A row per item this car has; switching one
     * on shows its value, and a row a macro already sets is faint and says so.
     * Every change saves as it is made, like the rest of this screen.
     */
    @Composable
    private fun PresetEditor(palette: Palette, features: Features, side: RuleSide, onDone: () -> Unit) {
        val config by autoStore.config.collectAsState()
        val preset = config.rule(side).preset
        val set = { p: Preset -> autoStore.update { it.withPreset(side, p) } }
        Mono(palette, getString(side.editTitle))
        Spacer(Modifier.height(10.dp))
        BasicText(getString(R.string.setup_auto_edit_hint), style = Type.panelStatus.copy(color = palette.inkMuted))
        Spacer(Modifier.height(24.dp))
        for (item in PresetItem.entries.filter { it.available(features) }) {
            val owner = preset.ownedBy(item)
            val on = item in preset.ticked()
            SwitchRow(palette, getString(item.label), on, enabled = owner == null) { set(preset.toggled(item, features)) }
            if (owner != null) {
                Spacer(Modifier.height(6.dp))
                BasicText(
                    getString(R.string.setup_auto_owned, getString(owner.label)),
                    style = Type.panelStatus.copy(color = palette.inkFaint),
                )
            } else if (on) {
                Spacer(Modifier.height(10.dp))
                ItemValue(palette, features, item, preset, set)
            }
            Spacer(Modifier.height(Dimens.tileGap))
        }
        Spacer(Modifier.height(26.dp))
        BigButton(palette, getString(R.string.setup_done), filled = true, onClick = onDone)
    }

    /** The value control for a switched-on item; the macros and toggles have none. */
    @Composable
    private fun ItemValue(palette: Palette, features: Features, item: PresetItem, preset: Preset, set: (Preset) -> Unit) {
        when (item) {
            PresetItem.TEMPERATURE -> {
                val options = TEMP_OPTIONS
                val i = options.indexOf(preset.temperature).coerceAtLeast(0)
                Stepper(palette, tempLabel(options[i]), canDown = i > 0, canUp = i < options.lastIndex) { step ->
                    set(preset.copy(temperature = options[(i + step).coerceIn(0, options.lastIndex)]))
                }
            }
            PresetItem.FAN -> {
                val options = if (FanTarget.Auto.available(features)) listOf(FanTarget.Auto) + FAN_LEVELS else FAN_LEVELS
                Segments(
                    palette,
                    options.map { if (it is FanTarget.Level) it.step.toString() else getString(R.string.setup_auto_fan_auto) },
                    selected = options.indexOf(preset.fan),
                ) { set(preset.copy(fan = options[it])) }
            }
            PresetItem.AIRFLOW -> Segments(
                palette,
                AIRFLOW_OPTIONS.map { getString(it.label) },
                selected = AIRFLOW_OPTIONS.indexOf(preset.airflow),
            ) { set(preset.copy(airflow = AIRFLOW_OPTIONS[it])) }
            PresetItem.DRIVER_SEAT, PresetItem.PASSENGER_SEAT -> {
                val seat = if (item == PresetItem.DRIVER_SEAT) SeatSide.DRIVER else SeatSide.PASSENGER
                val options = SeatTarget.entries.filter { it.available(seat, features) }
                val current = if (seat == SeatSide.DRIVER) preset.driverSeat else preset.passengerSeat
                Segments(palette, options.map { getString(it.label) }, selected = options.indexOf(current)) {
                    set(if (seat == SeatSide.DRIVER) preset.copy(driverSeat = options[it]) else preset.copy(passengerSeat = options[it]))
                }
            }
            PresetItem.MAX_AC, PresetItem.FRONT_DEFROST, PresetItem.REAR_DEFROST, PresetItem.WHEEL_HEAT -> Unit
        }
    }

    private fun tempLabel(t: TempTarget): String = when (t) {
        TempTarget.Lo -> getString(R.string.setup_auto_temp_lo)
        TempTarget.Hi -> getString(R.string.setup_auto_temp_hi)
        is TempTarget.Degrees -> getString(R.string.setup_auto_degrees, t.f)
    }

    /** A value between - and +, each key a 96dp target that repeats while held. */
    @Composable
    private fun Stepper(
        palette: Palette,
        value: String,
        canDown: Boolean,
        canUp: Boolean,
        modifier: Modifier = Modifier.fillMaxWidth(),
        onStep: (Int) -> Unit,
    ) {
        val shape = RoundedCornerShape(Dimens.radiusTile)
        Row(
            modifier
                .height(Dimens.minTarget)
                .clip(shape)
                .border(Dimens.controlBorderWidth, palette.borderControl, shape),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StepKey(palette, "\u2212", canDown) { onStep(-1) }
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                BasicText(value, style = Type.menuLabel.copy(color = palette.ink))
            }
            StepKey(palette, "+", canUp) { onStep(+1) }
        }
    }

    @Composable
    private fun StepKey(palette: Palette, label: String, enabled: Boolean, onFire: () -> Unit) {
        val (interaction, pressed) = rememberPressState()
        Box(
            Modifier
                .size(Dimens.minTarget)
                .background(if (pressed.value && enabled) palette.surfaceRaised else Color.Transparent)
                .holdRepeatTarget(interaction, enabled = enabled, onFire = onFire),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(label, style = Type.modeLabelLarge.copy(color = if (enabled) palette.ink else palette.inkFaint))
        }
    }

    /** Equal segments in one clipped, bordered row, the selected one in accent -- as [ThemeRow]. */
    @Composable
    private fun Segments(palette: Palette, labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
        val shape = RoundedCornerShape(Dimens.radiusTile)
        Row(
            Modifier
                .fillMaxWidth()
                .height(Dimens.minTarget)
                .clip(shape)
                .border(Dimens.controlBorderWidth, palette.borderControl, shape),
        ) {
            labels.forEachIndexed { i, label ->
                val (interaction, pressed) = rememberPressState()
                val isSelected = i == selected
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(
                            when {
                                isSelected -> palette.accent
                                pressed.value -> palette.surfaceRaised
                                else -> Color.Transparent
                            },
                        )
                        .target(interaction) { onSelect(i) },
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(label, style = Type.menuLabel.copy(color = if (isSelected) palette.accentInk else palette.ink))
                }
            }
        }
    }

    private companion object {
        private val TEMP_OPTIONS: List<TempTarget> =
            listOf(TempTarget.Lo) + (TempTarget.MIN_F..TempTarget.MAX_F).map { TempTarget.Degrees(it) } + TempTarget.Hi
        private val FAN_LEVELS: List<FanTarget> = (1..7).map { FanTarget.Level(it) }
        private val AIRFLOW_OPTIONS = listOf(AirflowMode.FACE, AirflowMode.FACE_FEET, AirflowMode.FEET, AirflowMode.FEET_GLASS)
        private const val TAG = "SetupActivity"
        private const val PREVIEW_SCALE = 0.8f
        private val BUTTON_HEIGHT = 120.dp
    }
}

private enum class Setup { ENABLED, DISABLED, NO_SETTINGS_SCREEN }

/**
 * Held outside the activity so a configuration change does not lose it. It is
 * re-read in `onResume` regardless, so this only avoids a flicker.
 */
private var state by mutableStateOf(Setup.DISABLED)

private val Question.title: Int
    get() = when (this) {
        Question.SEAT_HEAT -> R.string.setup_q_seat_heat_title
        Question.SEAT_VENT -> R.string.setup_q_seat_vent_title
        Question.WHEEL_HEAT -> R.string.setup_q_wheel_heat_title
        Question.DUAL_ZONE -> R.string.setup_q_dual_zone_title
        Question.REAR_CLIMATE -> R.string.setup_q_rear_climate_title
    }

private val Question.hint: Int
    get() = when (this) {
        Question.SEAT_HEAT -> R.string.setup_q_seat_heat_hint
        Question.SEAT_VENT -> R.string.setup_q_seat_vent_hint
        Question.WHEEL_HEAT -> R.string.setup_q_wheel_heat_hint
        Question.DUAL_ZONE -> R.string.setup_q_dual_zone_hint
        Question.REAR_CLIMATE -> R.string.setup_q_rear_climate_hint
    }

private val ThemeMode.label: Int
    get() = when (this) {
        ThemeMode.AUTO -> R.string.setup_theme_auto
        ThemeMode.LIGHT -> R.string.setup_theme_light
        ThemeMode.DARK -> R.string.setup_theme_dark
    }

private val Question.label: Int
    get() = when (this) {
        Question.SEAT_HEAT -> R.string.setup_label_seat_heat
        Question.SEAT_VENT -> R.string.setup_label_seat_vent
        Question.WHEEL_HEAT -> R.string.setup_label_wheel_heat
        Question.DUAL_ZONE -> R.string.setup_label_dual_zone
        Question.REAR_CLIMATE -> R.string.setup_label_rear_climate
    }

private val RuleSide.ruleLabel: Int
    get() = when (this) {
        RuleSide.HOT -> R.string.setup_auto_hot
        RuleSide.COLD -> R.string.setup_auto_cold
    }

private val RuleSide.editTitle: Int
    get() = when (this) {
        RuleSide.HOT -> R.string.setup_auto_edit_hot
        RuleSide.COLD -> R.string.setup_auto_edit_cold
    }

private val PresetItem.label: Int
    get() = when (this) {
        PresetItem.TEMPERATURE -> R.string.setup_auto_item_temperature
        PresetItem.FAN -> R.string.setup_auto_item_fan
        PresetItem.AIRFLOW -> R.string.setup_auto_item_airflow
        PresetItem.MAX_AC -> R.string.setup_auto_item_max_ac
        PresetItem.FRONT_DEFROST -> R.string.setup_auto_item_front_defrost
        PresetItem.REAR_DEFROST -> R.string.setup_auto_item_rear_defrost
        PresetItem.DRIVER_SEAT -> R.string.setup_auto_item_driver_seat
        PresetItem.PASSENGER_SEAT -> R.string.setup_auto_item_passenger_seat
        PresetItem.WHEEL_HEAT -> R.string.setup_auto_item_wheel_heat
    }

private val AirflowMode.label: Int
    get() = when (this) {
        AirflowMode.FACE -> R.string.setup_auto_airflow_face
        AirflowMode.FACE_FEET -> R.string.setup_auto_airflow_face_feet
        AirflowMode.FEET -> R.string.setup_auto_airflow_feet
        else -> R.string.setup_auto_airflow_feet_glass
    }

private val SeatTarget.label: Int
    get() = when (this) {
        SeatTarget.HEAT_LOW -> R.string.setup_auto_seat_heat_low
        SeatTarget.HEAT_HIGH -> R.string.setup_auto_seat_heat_high
        SeatTarget.COOL_LOW -> R.string.setup_auto_seat_cool_low
        SeatTarget.COOL_HIGH -> R.string.setup_auto_seat_cool_high
    }

/**
 * [item] switched on with a starting value (72 F, AUTO or else fan 3, face,
 * the seat's first choice), or switched off.
 */
private fun Preset.toggled(item: PresetItem, features: Features): Preset = when (item) {
    PresetItem.TEMPERATURE -> copy(temperature = if (temperature == null) TempTarget.Degrees(72) else null)
    PresetItem.FAN -> copy(
        fan = if (fan != null) null else if (FanTarget.Auto.available(features)) FanTarget.Auto else FanTarget.Level(3),
    )
    PresetItem.AIRFLOW -> copy(airflow = if (airflow == null) AirflowMode.FACE else null)
    PresetItem.MAX_AC -> copy(maxAc = !maxAc)
    PresetItem.FRONT_DEFROST -> copy(frontDefrost = !frontDefrost)
    PresetItem.REAR_DEFROST -> copy(rearDefrost = !rearDefrost)
    PresetItem.WHEEL_HEAT -> copy(wheelHeat = !wheelHeat)
    PresetItem.DRIVER_SEAT -> copy(
        driverSeat = if (driverSeat != null) null else SeatTarget.entries.first { it.available(SeatSide.DRIVER, features) },
    )
    PresetItem.PASSENGER_SEAT -> copy(
        passengerSeat = if (passengerSeat != null) null else SeatTarget.entries.first { it.available(SeatSide.PASSENGER, features) },
    )
}
