package com.wk2.climate.app

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Insets
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseIn
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import com.wk2.climate.bus.AutoClimateStart
import com.wk2.climate.bus.CanbusId
import com.wk2.climate.bus.Command
import com.wk2.climate.bus.ConnectionGate.followConnection
import com.wk2.climate.bus.DemoBus
import com.wk2.climate.bus.Features
import com.wk2.climate.bus.MaxAcKind
import com.wk2.climate.bus.MaxTap
import com.wk2.climate.bus.NavBarWatch
import com.wk2.climate.bus.Outcome
import com.wk2.climate.bus.OutsideTemp
import com.wk2.climate.bus.RuleSide
import com.wk2.climate.bus.SeatSlot
import com.wk2.climate.bus.RefreshRetry
import com.wk2.climate.bus.SeatMenuLatch
import com.wk2.climate.bus.SeatSide
import com.wk2.climate.bus.StartDetector
import com.wk2.climate.bus.StopReason
import com.wk2.climate.bus.Signal
import com.wk2.climate.bus.SynthMaxAc
import com.wk2.climate.bus.SyuVehicleBus
import com.wk2.climate.bus.VehicleBus
import com.wk2.climate.bus.VehicleCatalog
import com.wk2.climate.bus.VehicleStatus
import com.wk2.climate.bus.resolveVehicle
import com.wk2.climate.design.Dimens
import com.wk2.climate.design.Palette
import com.wk2.climate.ui.OverlayDensity
import com.wk2.climate.ui.bar.ClimateBar
import com.wk2.climate.ui.bar.SeatMenu
import com.wk2.climate.ui.bar.seatMenuHeight
import com.wk2.climate.ui.bar.seatMenuX
import com.wk2.climate.ui.bar.VolumePopup
import com.wk2.climate.ui.bar.volumePopupX
import com.wk2.climate.ui.chrome.ChromeTarget
import com.wk2.climate.ui.chrome.LaunchStep
import com.wk2.climate.ui.chrome.LauncherContract
import com.wk2.climate.ui.chrome.StatusBar
import com.wk2.climate.ui.chrome.statusCentre
import android.text.format.DateFormat
import androidx.compose.runtime.produceState
import java.util.Date
import com.wk2.climate.ui.panel.ClimatePanel
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch


/**
 * Owns the replacement bar.
 *
 * An `AccessibilityService` rather than a foreground service plus a 2038
 * overlay, because HOME and BACK have **no other route** for a third-party app
 * — so one of these is required regardless, and this adds nothing else. It also
 * needs no `SYSTEM_ALERT_WINDOW`, and a 2032 window is a *trusted* overlay that
 * the system does not hide during permission dialogs.
 *
 * `com.syu.air` keeps running underneath. This is an alternative front end, not
 * a replacement service: if this dies, the factory bar is still there, and a
 * vehicle with no physical HVAC controls is never left unable to change its
 * climate.
 */
class ClimateBarService : AccessibilityService() {

    private lateinit var bus: VehicleBus

    /** The vendor bus behind [bus], or null while the demo bus stands in for it. */
    private var syu: SyuVehicleBus? = null
    private var demoReceiver: BroadcastReceiver? = null
    private lateinit var barHost: ComposeOverlayHost

    /** The 76dp status bar along the top. Independent of the bus: it drives no climate. */
    private lateinit var statusHost: ComposeOverlayHost
    private var connectivity: ConnectivityWatch? = null

    /** A notification was posted since the driver last opened the drawer. */
    private val unseenNotification = mutableStateOf(false)

    /** Which nav button's screen is in front, from window-state events; see [onAccessibilityEvent]. */
    private val activeNav = mutableStateOf<ChromeTarget?>(null)

    /**
     * The volume popup's window, which exists only while it is open, with the
     * same lifetime story as [menuHost]. [volumeOutsideClosedAt] is the
     * re-tap guard: a tap on the volume cell reaches the popup as an outside
     * touch first, so without it the same tap would close and reopen it.
     */
    private var volumeHost: ComposeOverlayHost? = null
    private val volumeOpen = mutableStateOf(false)
    private var volumeOutsideClosedAt = Long.MIN_VALUE / 2

    /**
     * What every overlay draws at, and what every pixel size here is computed
     * with: the device's own density, whatever Android's *Smallest width* or
     * font size is set to (issue #10). See `OverlayDensity`.
     */
    private val fixedDensity: Density = OverlayDensity.fixed(DisplayMetrics.DENSITY_DEVICE_STABLE)

    private fun px(dp: Dp): Int = (dp.value * fixedDensity.density).roundToInt()
    private lateinit var store: VehicleStore
    private lateinit var themeStore: ThemeStore
    private lateinit var autoStore: AutoClimateStore

    /**
     * The auto climate run in progress, and the flow that stops it. One at a
     * time: a new start replaces the old run. See [followAutoClimate].
     */
    private var autoJob: Job? = null
    private var autoStop: MutableStateFlow<StopReason?>? = null

    /**
     * Synthesized MAX A/C, on a car without the command: the saved record, the
     * engage or restore in progress and the flow that stops it, and the debug
     * switch that makes the WK2 use it too. See [onSynthMax].
     */
    private lateinit var maxStore: MaxAcStore
    private var synthJob: Job? = null
    private var synthStop: MutableStateFlow<StopReason?>? = null
    private val forceSynthMax = MutableStateFlow(false)
    private var synthMaxReceiver: BroadcastReceiver? = null
    private val catalog by lazy { VehicleCatalog.bundled() }

    /**
     * Which car this is and whether it is set up, from the persisted id and
     * answers. Re-created per connection in [onServiceConnected], on the
     * connection's scope. Only [VehicleStatus.Ready] draws a bar, gives the
     * bus a command table, or lets a command through.
     */
    private var status: StateFlow<VehicleStatus> = MutableStateFlow(VehicleStatus.Waiting)

    /**
     * Whether the system navigation bar is on screen. Re-created per
     * connection in [followBus], on the connection's scope; see [navBarShown].
     */
    private var navBar: StateFlow<Boolean> = MutableStateFlow(true)

    /**
     * Screen 1d's window, which exists only while the panel is open.
     *
     * Nullable rather than `lateinit` because its lifetime is the panel's, not
     * the service's: one host owns one window, so the host is created in
     * [openPanel] and discarded in [closePanel]. Null therefore means "no panel
     * window exists", and that is the single fact [openPanel] and
     * [onKeyEvent] both test.
     */
    private var panelHost: ComposeOverlayHost? = null

    /**
     * Whether the open panel has been asked to leave, which is the one input to
     * the reverse transition.
     *
     * A `MutableState` rather than a plain flag because [PanelContent]'s
     * animation coroutine has to observe it: the request arrives from a tap
     * ([requestPanelClose], off the CLOSE button or filtered BACK) and has to
     * reach a coroutine that lives inside the panel's composition.
     *
     * It is **not** vehicle state and nothing renders from it -- no control
     * reads it, and the panel's contents still come only from `bus.state`. It
     * says nothing about the world, only whether this window is on its way out.
     *
     * One field for the service rather than one per open: [closePanel] clears
     * it whenever a window goes, and [openPanel] clears it before showing one,
     * so a composition never starts life already closing.
     */
    private val panelClosing = mutableStateOf(false)

    /**
     * Whether the bar should draw CLIMATE as "open".
     *
     * Compose state rather than a read of `panelHost`, which is a plain field
     * the bar cannot observe. Cleared by [requestPanelClose] rather than by
     * [closePanel], so the caret flips the instant the driver asks — waiting
     * for the 220ms slide to finish would leave it pointing the wrong way for
     * the whole exit.
     */
    private val panelOpen = mutableStateOf(false)

    /**
     * The open seat menu's window, which exists only while a menu is open.
     *
     * Same lifetime story as [panelHost]: one host owns one window, created in
     * [applySeatMenu] and discarded there too, and null means "no menu window
     * exists". Switching sides destroys one window and creates another rather
     * than moving the same one.
     */
    private var menuHost: ComposeOverlayHost? = null

    /**
     * Which menu is open and why a tap does what it does -- in particular the
     * re-tap race, where the bar's click on the owning seat button arrives
     * *after* the menu window has already seen the same touch as
     * `ACTION_OUTSIDE`. See [SeatMenuLatch]; this class only feeds it events
     * and applies what it returns.
     *
     * `SystemClock.elapsedRealtime()` for the latch's clock, never the wall
     * clock: this head unit sets its clock from GPS and the network while the
     * bar is live, and a forward sync inside the 400ms window would turn a
     * swallowed re-tap into a reopen.
     */
    private val seatMenuLatch = SeatMenuLatch()

    /**
     * Which seat's menu is open, for the bar to paint that button as open.
     *
     * Compose state rather than a read of `menuHost`, which is a plain field
     * the bar cannot observe -- the same reason [panelOpen] exists. Set and
     * cleared only in [applySeatMenu], together with the window.
     */
    private val seatMenu = mutableStateOf<SeatSide?>(null)

    /**
     * The service's own scope, created in [onServiceConnected] and cancelled in
     * [teardown]. Nothing here may outlive the connection: a collector still
     * running against a disconnected bus could re-add the bar window after the
     * service was told to stop, and a 2032 overlay nothing owns any more is the
     * one failure this file exists to prevent.
     */
    private var scope: CoroutineScope? = null

    /**
     * The framework may call this more than once — re-enabling or
     * reconfiguring the service on an always-on head unit is exactly when it
     * would — so tear down first and start clean.
     *
     * Tearing down rather than early-returning: an early return would keep
     * whatever host and bus the previous connection left behind, and if that
     * connection's window token is already gone the bar is dead with no way to
     * rebuild it. Overwriting the fields without tearing down is worse still —
     * the old `ComposeView` stays added to the `WindowManager` and the old bus
     * stays bound, both unreachable, which would strand a 2032 overlay over
     * the factory bar that nothing short of a reboot could clear. [teardown]
     * is safe on an uninitialised or already-torn-down state.
     */
    override fun onServiceConnected() {
        teardown()
        registerDemoSwitch()
        val demo = DemoBus.active(demoRequested(), vendorInstalled())
        bus = if (demo) {
            Log.w(TAG, "DEMO BUS: no ${DemoBus.VENDOR_PACKAGE}, driving a fake WK2")
            DemoBus.bus()
        } else {
            SyuVehicleBus(this).also { it.connect(); syu = it }
        }
        barHost = ComposeOverlayHost(this, fixedDensity)
        statusHost = ComposeOverlayHost(this, fixedDensity)
        connectivity = ConnectivityWatch(this).also { it.start() }
        store = VehicleStore(this)
        themeStore = ThemeStore(this)
        autoStore = AutoClimateStore(this)
        maxStore = MaxAcStore(this)
        registerSynthMaxSwitch()
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also {
            scope = it
            status = if (demo) {
                MutableStateFlow(DemoBus.status(catalog))
            } else {
                store.saved
                    .map { saved -> resolveVehicle(saved, catalog) }
                    .stateIn(it, SharingStarted.Eagerly, resolveVehicle(store.saved.value, catalog))
            }
            // Launched first: on Main.immediate this runs up to its first
            // suspension at once, so the bus holds the table before the bar
            // can be shown and tapped.
            it.launch { followVehicle() }
            it.launch { followAutoClimate() }
            it.launch { followSynthMax() }
            // The demo car must not overwrite the setup saved for a real one.
            if (!demo) it.launch { recordCanbusId() }
            it.launch { followBus() }
            it.launch { followStatusBar() }
            // The *same* scope, so teardown() cancels this with everything
            // else. A second scope, or a coroutine launched anywhere it could
            // outlive this connection, is the bug this file exists to prevent.
            it.launch { nagForMissingSignals() }
        }
    }

    /**
     * Ties the bar window's existence to [VehicleBus.connected].
     *
     * Design rule 6: `com.syu.air` keeps running underneath, and nothing we do
     * may leave the vehicle with no climate control. Our window consumes
     * **every** touch in `[0,1784][1080,1920]` with zero leakage — measured on
     * the vehicle — so if the bus is dead the bar is not merely useless, it is
     * an opaque lid over the only working climate UI in a vehicle with no
     * physical HVAC controls. Removing the window hands the factory bar back,
     * unambiguously and immediately.
     *
     * `FLAG_NOT_TOUCHABLE` is deliberately *not* the fallback. A window that
     * still draws our layout while taps fall through to whatever factory
     * control happens to sit at that coordinate is worse than either extreme:
     * the driver aims at our AUTO button and hits something else. A UI that
     * lies about what a touch does is more dangerous than no UI.
     *
     * The bar is shown up front and only hidden if the bus is still down after
     * [BUS_GRACE_MS], so an ordinarily slow `bindService` does not flash the
     * factory bar into view. An already-connected bus skips the wait entirely.
     * After that the window simply follows the flow, so a bus that comes back
     * brings the bar back with it.
     *
     * The gating algorithm itself is [ConnectionGate.followConnection], kept
     * in `:bus` so it is provable with virtual time; this is just the Android
     * wiring — which flow, which grace, which window calls.
     */
    private suspend fun followBus() {
        // The bar also needs a vehicle that is known and set up, and a
        // navigation bar for it to stand in for: when an app hides the system
        // bars, the factory bar slides away and the app lays out over the
        // whole screen, so ours has to go with it. `show` is guarded as well
        // as the flow, because followConnection shows once up front before it
        // looks at the flow, and a bar for a car that is not set up would be
        // an empty window eating every touch on the factory bar for the whole
        // grace period -- or, with the bars hidden, on the app's own content.
        val scope = checkNotNull(scope)
        navBar = NavBarWatch.follow(NAV_BAR_POLL_MS, ::navBarShown)
            .stateIn(scope, SharingStarted.Eagerly, navBarShown())
        val ready = combine(bus.connected, status, navBar) { connected, s, nav ->
            connected && s is VehicleStatus.Ready && nav
        }.stateIn(scope, SharingStarted.Eagerly, false)
        followConnection(
            ready,
            BUS_GRACE_MS,
            show = { if (status.value is VehicleStatus.Ready && navBar.value) showBar() },
            hide = ::hidePanelAndBar,
        )
    }

    /**
     * Whether the system navigation bar is on screen, read from the display's
     * insets rather than our own window's: the bar is an accessibility
     * overlay above the navigation bar, and a window is only given insets by
     * sources above it, so its own insets never mention the navigation bar.
     *
     * A display with no navigation bar at all counts as shown, so a ROM
     * without one keeps the bar rather than losing it for good. Before
     * Android 11 there is no way to ask, and the bar stays as it always has.
     */
    private fun navBarShown(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true
        val insets = getSystemService(WindowManager::class.java).currentWindowMetrics.windowInsets
        val nav = WindowInsets.Type.navigationBars()
        return insets.isVisible(nav) || insets.getInsetsIgnoringVisibility(nav) == Insets.NONE
    }

    /**
     * Shows the status bar while the system status bar is on screen, and hides
     * it with the system's when the app in front goes full screen -- the same
     * rule the bar follows for the navigation bar.
     */
    private suspend fun followStatusBar() {
        NavBarWatch.follow(NAV_BAR_POLL_MS, ::statusBarShown).collect { shown ->
            if (shown) {
                showStatusBar()
            } else if (statusHost.isShowing) {
                // The popup hangs off the volume button; it goes with it.
                closeVolume()
                statusHost.hide()
            }
        }
    }

    private fun statusBarShown(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true
        val insets = getSystemService(WindowManager::class.java).currentWindowMetrics.windowInsets
        val bars = WindowInsets.Type.statusBars()
        return insets.isVisible(bars) || insets.getInsetsIgnoringVisibility(bars) == Insets.NONE
    }

    private fun showStatusBar() {
        if (statusHost.isShowing) return
        try {
            statusHost.show(statusWindowParams()) { StatusContent() }
        } catch (t: Throwable) {
            // Unlike the bar, nothing here stands between the driver and climate.
            Log.e(TAG, "could not add the status bar window", t)
        }
    }

    @Composable
    private fun StatusContent() {
        val state by bus.state.collectAsState()
        val net by checkNotNull(connectivity).state.collectAsState()
        val time by produceState(clockText()) {
            while (true) {
                value = clockText()
                // To the next minute boundary, so the clock turns over on time.
                delay(60_000L - System.currentTimeMillis() % 60_000L)
            }
        }
        val palette = Palette.CHROME
        Box(Modifier.fillMaxSize().background(palette.surface), contentAlignment = Alignment.TopStart) {
            StatusBar(
                palette = palette,
                connectivity = net,
                centre = statusCentre(time, state[Signal.TEMP_OUT]),
                unseenNotification = unseenNotification.value,
                onOpen = ::openChrome,
                volume = state.volume,
                volumeOpen = volumeOpen.value,
                onVolume = ::onVolumeButton,
            )
        }
    }

    private fun clockText(): String = DateFormat.getTimeFormat(this).format(Date())

    /**
     * Hands the bus the ready vehicle's command table, and takes it away the
     * moment the vehicle is anything else, so no command is ever framed with a
     * table that no longer describes the car.
     */
    private suspend fun followVehicle() {
        status.collect { s ->
            syu?.table = (s as? VehicleStatus.Ready)?.vehicle?.table
            Log.i(TAG, "vehicle: ${describe(s)}")
        }
    }

    /**
     * Records the canbus id whenever the vehicle reports it. The same id
     * changes nothing; a different one clears the answers, which takes the
     * status out of Ready and the bar with it until setup runs again.
     */
    private suspend fun recordCanbusId() {
        bus.state.mapNotNull { it[Signal.CANBUS_ID] }.distinctUntilChanged().collect { id ->
            store.update { it.onLiveId(id) }
        }
    }

    private fun describe(s: VehicleStatus): String = when (s) {
        VehicleStatus.Waiting -> "Waiting (no canbus id yet)"
        is VehicleStatus.Unknown -> "Unknown (${CanbusId.describe(s.id)})"
        is VehicleStatus.NeedsSetup -> "NeedsSetup ${s.vehicle.displayName} (${s.vehicle.id})"
        is VehicleStatus.Ready -> "Ready ${s.vehicle.displayName} (${s.vehicle.id})"
    }

    /** The ready vehicle's features, or null while there is none. */
    private fun readyFeatures(): Features? = (status.value as? VehicleStatus.Ready)?.features

    /**
     * Every command from the bar, the panel and the seat menus goes through
     * here. A climate command (module 7) is the driver taking over, so it
     * stops an auto climate run first. Volume is not, and nor is opening the
     * panel or a menu: those never reach this.
     */
    private fun driverSend(command: Command) {
        if (command.module == Signal.MODULE_CANBUS) autoStop?.let { it.value = StopReason.DRIVER }
        val features = readyFeatures()
        if (command == Command.MAX_AC && features != null && maxKind(features, forceSynthMax.value) == MaxAcKind.SYNTHESIZED) {
            onSynthMax(features)
            return
        }
        if (command.module == Signal.MODULE_CANBUS) synthStop?.let { it.value = StopReason.DRIVER }
        bus.send(command)
    }

    /** The car's MAX A/C kind, with the debug switch turning the WK2's native MAX into a synthesized one. */
    private fun maxKind(features: Features, force: Boolean): MaxAcKind =
        if (force && features.maxAc == MaxAcKind.NATIVE) MaxAcKind.SYNTHESIZED else features.maxAc

    /**
     * A MAX tap on a car whose MAX is synthesized: engage, or restore what MAX
     * found, or nothing while one of those is still running. One run at a
     * time, in the connection's scope. A restore always clears the record,
     * even if it was stopped part way: the driver has taken over either way.
     */
    private fun onSynthMax(features: Features) {
        val scope = scope ?: return
        val record = maxStore.record.value
        when (SynthMaxAc.onTap(engaged = record != null, running = synthJob?.isActive == true)) {
            MaxTap.IGNORE -> Log.i(TAG, "synthesized MAX: tap ignored, a run is in progress")
            MaxTap.ENGAGE -> {
                val stop = MutableStateFlow<StopReason?>(null)
                synthStop = stop
                synthJob = scope.launch {
                    Log.i(TAG, "synthesized MAX: engage")
                    val engaged = SynthMaxAc.engage(bus, features, stop)
                    if (engaged != null) {
                        maxStore.set(engaged)
                        Log.i(TAG, "synthesized MAX: engaged, before=${engaged.before} atMax=${engaged.atMax}")
                    } else {
                        Log.i(TAG, "synthesized MAX: engage stopped (${stop.value})")
                    }
                }
            }
            MaxTap.RESTORE -> {
                val stop = MutableStateFlow<StopReason?>(null)
                synthStop = stop
                synthJob = scope.launch {
                    Log.i(TAG, "synthesized MAX: restore ${record?.before}")
                    val done = SynthMaxAc.restore(bus, features, checkNotNull(record), stop)
                    maxStore.set(null)
                    Log.i(TAG, "synthesized MAX: ${if (done) "restored" else "restore stopped (${stop.value})"}")
                }
            }
        }
    }

    /**
     * Ends a synthesized MAX that the car has left -- a value MAX set is now
     * reported differently -- without restoring: the driver has taken over.
     * Judged only between runs, and only once every compared signal has been
     * reported, so a record saved before a restart survives until the climate
     * frames arrive. A lost bus or the ignition going off stops a run in
     * progress, as for auto climate.
     */
    private suspend fun followSynthMax() = coroutineScope {
        launch {
            bus.connected.collect { up -> if (!up) synthStop?.let { it.value = StopReason.DISCONNECTED } }
        }
        launch {
            bus.state.map { it.accOn }.distinctUntilChanged().filterNotNull().collect { on ->
                if (!on) synthStop?.let { it.value = StopReason.ACC_OFF }
            }
        }
        combine(bus.state, maxStore.record) { s, r -> s to r }.collect { (s, r) ->
            if (r == null || synthJob?.isActive == true || r.verdict(s) != false) return@collect
            val changed = r.atMax.keys.filter { s[it] != r.atMax[it] }
            Log.i(TAG, "synthesized MAX: ended without restoring, ${changed.joinToString { it.name }} changed")
            maxStore.set(null)
        }
    }

    /**
     * `adb shell am broadcast -a com.android.wk2climate.SYNTH_MAX --ez on true`
     * makes a car with native MAX use the synthesized one until the service
     * restarts -- the only way to try it on the WK2. Guarded by `DUMP`, which
     * the shell holds and installed apps do not, as the probe's receivers are.
     */
    private fun registerSynthMaxSwitch() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                forceSynthMax.value = intent.getBooleanExtra("on", false)
                Log.i(TAG, "synthesized MAX debug switch: ${forceSynthMax.value}")
            }
        }
        val filter = IntentFilter(ACTION_SYNTH_MAX)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, filter, Manifest.permission.DUMP, null, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(receiver, filter, Manifest.permission.DUMP, null)
        }
        synthMaxReceiver = receiver
    }

    /**
     * `adb shell am broadcast -a com.android.wk2climate.DEMO_BUS --ez on true`
     * swaps the vendor bus for [DemoBus] and rebuilds the connection, so the
     * emulator gets a bar, a panel and seat menus to tap. The choice is kept
     * across restarts. Asking for it with `com.syu.ms` installed is refused:
     * see [DemoBus]. Guarded by `DUMP`, as [registerSynthMaxSwitch] is.
     */
    private fun registerDemoSwitch() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val on = intent.getBooleanExtra("on", false)
                if (on && vendorInstalled()) {
                    Log.w(TAG, "DEMO_BUS refused: ${DemoBus.VENDOR_PACKAGE} is installed, so this is a vehicle")
                    return
                }
                if (on == demoRequested()) return
                demoPrefs().edit().putBoolean(KEY_DEMO_BUS, on).commit()
                Log.i(TAG, "demo bus switch: $on, reconnecting")
                onServiceConnected()
            }
        }
        val filter = IntentFilter(DemoBus.ACTION)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, filter, Manifest.permission.DUMP, null, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(receiver, filter, Manifest.permission.DUMP, null)
        }
        demoReceiver = receiver
    }

    private fun demoPrefs() = getSharedPreferences(PREFS_DEMO, Context.MODE_PRIVATE)

    private fun demoRequested(): Boolean = demoPrefs().getBoolean(KEY_DEMO_BUS, false)

    private fun vendorInstalled(): Boolean = try {
        packageManager.getPackageInfo(DemoBus.VENDOR_PACKAGE, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /**
     * Auto climate at start. [StartDetector] decides which ACC reports are a
     * start; each start runs [AutoClimateStart] in a child of the connection's
     * scope, so teardown cancels it with everything else. ACC off and a lost
     * bus stop a run through its stop flow, which lets it report how far it
     * got instead of vanishing.
     *
     * Every ACC change is logged: whether this registration receives code 50
     * at all is the first thing to prove on the vehicle.
     */
    private suspend fun followAutoClimate() = coroutineScope {
        val uptime = SystemClock.elapsedRealtime()
        val detector = StartDetector(uptimeAtConnectMs = uptime)
        launch {
            bus.connected.collect { up -> if (!up) autoStop?.let { it.value = StopReason.DISCONNECTED } }
        }
        var previous: Boolean? = null
        bus.state.map { it.accOn }.distinctUntilChanged().filterNotNull().collect { on ->
            Log.i(TAG, "ACC ${if (on) "on" else "off"}")
            if (!on) autoStop?.let { it.value = StopReason.ACC_OFF }
            val why = if (previous == false) "ACC 0->1" else "ACC on after boot, uptime ${uptime / 1000}s at connect"
            previous = on
            if (!detector.onAcc(if (on) 1 else 0)) return@collect
            Log.i(TAG, "auto climate: start ($why)")
            startAutoClimate()
        }
    }

    private fun CoroutineScope.startAutoClimate() {
        val features = readyFeatures()
        if (features == null) {
            Log.i(TAG, "auto climate: start ignored, vehicle not ready")
            return
        }
        autoStop?.let { it.value = StopReason.ACC_OFF }
        autoJob?.cancel()
        val stop = MutableStateFlow<StopReason?>(null)
        autoStop = stop
        autoJob = launch {
            val outcome = AutoClimateStart.run(bus, features, autoStore.config.value, stop)
            Log.i(TAG, "auto climate: $outcome")
            toast(outcome)
            if (autoStop === stop) autoStop = null
        }
    }

    private fun toast(outcome: Outcome) {
        val side = { s: RuleSide -> getString(if (s == RuleSide.HOT) R.string.auto_side_hot else R.string.auto_side_cold) }
        val text = when (outcome) {
            is Outcome.Applied -> if (outcome.skipped.isEmpty()) {
                getString(R.string.auto_applied, side(outcome.side), outcome.outsideF)
            } else {
                getString(R.string.auto_applied_skipped, side(outcome.side), outcome.outsideF, outcome.skipped.size)
            }
            is Outcome.Stopped -> getString(
                if (outcome.reason == StopReason.DRIVER) R.string.auto_stopped_driver else R.string.auto_stopped,
            )
            is Outcome.ClimateOff -> getString(R.string.auto_skipped_climate_off)
            Outcome.NoOutsideTemp -> getString(R.string.auto_skipped_no_outside)
            Outcome.Disabled, is Outcome.NoRule, is Outcome.NothingToApply -> return
        }
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
    }

    /**
     * What a dead bus costs us: both windows, panel first.
     *
     * The same rule that pulls the bar pulls the panel, and more urgently. A
     * bar we cannot drive is an opaque lid over the factory bar; an
     * *open panel* we cannot drive is an opaque lid over the whole app area,
     * with every control rendering absent-as-off and no command reaching the
     * vehicle. Removing it hands the screen — and the factory bar beneath our
     * own — straight back.
     *
     * The menu goes first: it is the topmost window and the one with the
     * least reason to exist without a bus.
     *
     * The panel goes next so the screen is never left showing a live panel
     * over a missing bar.
     *
     * Nothing reopens it when the bus returns: [showBar] restores the bar, and
     * the driver reaches 1d again by tapping CLIMATE. Restoring a panel the
     * driver did not ask for, over whatever app is now in front, would be a
     * window appearing on its own.
     */
    private fun hidePanelAndBar() {
        closeSeatMenu()
        closeVolume()
        closePanel()
        hideBar()
    }

    /**
     * Forces the vendor service to report the signals it has never pushed.
     *
     * Registration subscribes to *changes* only, and nothing replays a current
     * value — `IRemoteModule.get` was measured on the vehicle to answer with
     * presence `0` for every code even with the engine running, and was
     * removed in `18de2be`; it is not the mechanism. What is left is the OEM's
     * own `Registrar.notify()`, which is nothing but a re-registration.
     *
     * Climate needs little of this: the MCU streams climate frames
     * continuously, so on the vehicle values landed within a second of
     * registering (`climate data present after 0 re-registration(s)`). The
     * signals that need it are the ones that are static until someone acts —
     * `VOLUME` until the knob turns, `ILLUMINATION` until the headlights
     * switch. The owner reported exactly that: the volume slot showed its em
     * dash until the volume was changed.
     *
     * Waits for the connection first: re-registering before any module is
     * bound would do nothing. A bus that never connects leaves this suspended
     * until [teardown] cancels the scope, which is correct — there is nothing
     * to refresh, and `ConnectionGate` has already pulled the bar.
     *
     * The schedule and the stopping rule are
     * [RefreshRetry.refreshUntilNothingMissing], kept in `:bus` so they are
     * provable with virtual time rather than only on a vehicle whose ignition
     * has just been cycled. This is the Android wiring: which flow to wait on,
     * what a refresh is, and what to log.
     *
     * The logging is the point of this as much as the retry is. The retry has
     * never actually fired on the vehicle, so it has never been shown that
     * re-registration forces a push at all. One line per attempt naming what
     * is still missing, plus one settling line, is enough to settle that from
     * a single session — and one line per attempt is the budget: this unit's
     * main log ring buffer is 256 KiB and wraps in well under a minute.
     */
    private suspend fun nagForMissingSignals() {
        bus.connected.first { it }
        RefreshRetry.refreshUntilNothingMissing(
            missing = { bus.state.value.missingSignals },
            refresh = { bus.refresh() },
            onAttempt = { attempt, total, missing ->
                Log.i(TAG, "re-register attempt $attempt/$total — ${describe(missing)}")
            },
            onSettled = { attempts, missing ->
                // Not a warning: a signal this vehicle does not fit is never
                // going to arrive, and that is a fact about the vehicle rather
                // than a fault of ours. If this line still names ILLUMINATION
                // or VOLUME after the last attempt, re-registration does not
                // force a push and the mechanism needs rethinking.
                if (missing.isEmpty()) {
                    Log.i(
                        TAG,
                        "all ${Signal.entries.size} expected signals reported after " +
                            "$attempts re-registration(s)",
                    )
                } else {
                    Log.i(TAG, "settled after $attempts re-registration(s) — ${describe(missing)}")
                }
            },
        )
    }

    /** Signal names, never codes, in declaration order, on one line. */
    private fun describe(missing: Set<Signal>): String =
        "${missing.size} of ${Signal.entries.size} signals never reported: " +
            missing.joinToString(", ") { it.name }

    private fun showBar() {
        // `addView` on a raw overlay window can genuinely fail — a bad token, a
        // window type the platform rejects, a revoked permission. Left
        // unhandled the service would sit half-initialised with a live bus and
        // no window, so tear down and let the factory bar carry on.
        try {
            barHost.show(barWindowParams()) { BarContent() }
        } catch (t: Throwable) {
            Log.e(TAG, "could not add the bar window — the factory bar remains", t)
            teardown()
        }
    }

    /**
     * Removes the bar window, leaving the factory bar visible and usable -- or,
     * when an app has hidden the navigation bar, leaving the app the space the
     * factory bar has given up.
     *
     * `isShowing` is checked so this stays quiet when it is already hidden —
     * `ComposeOverlayHost.hide()` is itself guarded against a double hide, but
     * the warning must not repeat on every re-emission of `connected = false`.
     */
    private fun hideBar() {
        if (!barHost.isShowing) return
        barHost.hide()
        if (!navBar.value) {
            Log.i(TAG, "navigation bar hidden by the app in front — hiding the bar with it")
            return
        }
        Log.w(
            TAG,
            "vehicle bus unavailable — removing the bar window so the com.syu.air " +
                "factory bar is usable again. Our overlay consumes every touch over " +
                "the factory bar, and this vehicle has no physical HVAC controls, so " +
                "a bar we cannot drive must not stay on screen. It returns as soon as " +
                "the bus does.",
        )
    }

    @Composable
    private fun BarContent() {
        val state by bus.state.collectAsState()
        val theme by themeStore.mode.collectAsState()
        val vehicle by status.collectAsState()
        // The window is only added for a ready vehicle and removed when it
        // stops being one, so this is only ever empty for a frame.
        val features = (vehicle as? VehicleStatus.Ready)?.features ?: return

        // AAOS chrome is dark whatever the theme; see Palette.CHROME.
        val palette = Palette.CHROME
        // The window can be taller than the bar (see barWindowHeightPx): the
        // bar sits at the bottom and the rest is plain bar surface.
        Box(Modifier.fillMaxSize().background(palette.surface), contentAlignment = Alignment.BottomStart) {
            ClimateBar(
                palette = palette,
                state = state,
                features = features,
                onCommand = { driverSend(it) },
                onNav = ::openChrome,
                activeNav = activeNav.value,
                panelOpen = panelOpen.value,
                onToggleClimate = {
                    closeSeatMenu()
                    closeVolume()
                    if (panelOpen.value) requestPanelClose() else openPanel()
                },
                seatMenuOpen = seatMenu.value,
                onSeatButton = ::onSeatButton,
            )
        }
    }

    /**
     * Opens a nav or status-bar target: the aaos-launcher-7870 activity, or
     * the first fallback that starts. See [LauncherContract].
     *
     * The popups and the panel go first. Every target is another screen, and
     * leaving our panel over it would hide what the driver asked for.
     * `performGlobalAction` dispatches to the *focused* app and our windows are
     * never focused, which is why the panel must be closed here rather than
     * by the system -- measured on the vehicle with the old HOME button.
     */
    private fun openChrome(target: ChromeTarget) {
        closeSeatMenu()
        closeVolume()
        requestPanelClose()
        if (target == ChromeTarget.NOTIFICATIONS) unseenNotification.value = false
        for (step in LauncherContract.steps(target)) {
            if (tryLaunch(step)) return
        }
        Log.w(TAG, "nothing could open $target")
    }

    private fun tryLaunch(step: LaunchStep): Boolean = when (step) {
        is LaunchStep.Start -> startSafely(
            Intent(step.action).apply {
                step.category?.let(::addCategory)
                val pkg = step.pkg
                val cls = step.cls
                if (pkg != null && cls != null) setClassName(pkg, cls)
            },
        )
        is LaunchStep.LaunchPackage -> packageManager.getLaunchIntentForPackage(step.pkg)?.let(::startSafely) ?: false
        LaunchStep.GlobalHome -> performGlobalAction(GLOBAL_ACTION_HOME)
        LaunchStep.GlobalNotifications -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    }

    private fun startSafely(intent: Intent): Boolean = try {
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        Log.w(TAG, "not allowed to start $intent", e)
        false
    }

    /**
     * Adds screen 1d's window, if it is not already up.
     *
     * The null check is the double-open guard: CLIMATE is still tappable while
     * the panel is open, because the bar stays visible below it, so a second
     * tap must be a no-op rather than a second window over the first.
     *
     * That guard now also covers the 220ms in which the panel is sliding *out*,
     * because the window and its composition are still alive for the whole of
     * it. Rather than drop the tap — leaving the driver looking at a page that
     * is leaving with the button that summons it apparently dead — clearing
     * [panelClosing] cancels the outgoing slide and brings the same page back to
     * rest. There is never a second window, and CLIMATE always does something.
     *
     * `addView` failing leaves only the panel dead, not the service — unlike
     * [showBar], which tears down, because a bar that cannot be added means we
     * are sitting over the factory bar with no working UI. Here the bar is
     * already up and working, so the honest response is to log and stay as we
     * were.
     *
     * The bus check ahead of that is the one that must come first: **never
     * create a page that cannot drive the vehicle.** Two orderings reach here
     * with no working bus, both because a CLIMATE touch can already be in the
     * input pipeline when the thing that invalidates it runs on the same main
     * looper. Either [followConnection]'s hide callback has just pulled both
     * windows -- in which case nothing on the bus path will fire again until a
     * reconnect, so a panel added now is orphaned -- or [teardown] has run, in
     * which case `scope` is cancelled and every service-side route to
     * [closePanel] is already unreachable. `bus` is read through
     * `::bus.isInitialized` because [teardown] can precede the very first
     * [onServiceConnected].
     *
     * Dropping the tap is the right direction: the same code path that
     * invalidated the bus also removed our bar, so the `com.syu.air` factory
     * bar is exposed and taking touches, and it is a working control rather
     * than a stale one.
     */
    private fun openPanel() {
        if (scope == null || !::bus.isInitialized || !bus.connected.value) {
            Log.w(
                TAG,
                "CLIMATE ignored — no vehicle bus, so screen 1d would render frozen " +
                    "values and drop every command. Our bar is already gone with the " +
                    "bus, so the factory bar is the fallback.",
            )
            return
        }
        if (panelHost != null) {
            panelClosing.value = false
            panelOpen.value = true
            return
        }
        val host = ComposeOverlayHost(this, fixedDensity)
        panelHost = host
        panelClosing.value = false
        try {
            host.show(panelWindowParams()) { PanelContent() }
            panelOpen.value = true
        } catch (t: Throwable) {
            Log.e(TAG, "could not add the panel window; the bar remains usable", t)
            closePanel()
        }
    }

    /**
     * Asks the open panel to leave, playing the reverse transition first.
     *
     * The **only** two routes through here are the ones the spec's transition
     * table names — "Tap CLOSE / back gesture" — and both are the driver's own
     * doing. The animation is affordable precisely because of that: the driver
     * asked, is looking at the screen, and 220ms of motion is what tells them
     * the page went away rather than the app crashing.
     *
     * The dead-bus and teardown routes deliberately do **not** come through
     * here; they call [closePanel] and the window goes on that frame. The spec
     * row covers interactions, and neither of those is one — a bus that has
     * stopped answering is not the driver asking for a nice exit, it is the one
     * moment a trusted overlay over the whole app area must be gone *now*.
     *
     * This only marks the intent. The window is removed by the animation
     * coroutine in [PanelContent] when the slide reaches the bottom, so a tap
     * arriving inside those 220ms can still countermand it — see [openPanel].
     */
    private fun requestPanelClose() {
        if (panelHost == null) return
        panelClosing.value = true
        panelOpen.value = false
    }

    /**
     * Removes screen 1d's window and drops the host with it, on this frame.
     *
     * Safe to call with no panel open — `panelHost` is then null and this does
     * nothing — which is what lets [teardown] and [hidePanelAndBar] call it
     * unconditionally. `destroy()` rather than `hide()`: the host is never
     * reused, so its lifecycle must reach DESTROYED and its ViewModel store
     * must be cleared, or every open leaks one.
     *
     * This is the single place a panel window is ever removed, and it never
     * waits for anything. The reverse transition does not replace it — it only
     * delays the call, and it delays it from inside the panel's own
     * composition, which the window owns. So every route ends the same way:
     *
     *  - CLOSE or BACK: [requestPanelClose] marks the panel closing, the slide
     *    plays, the coroutine calls this.
     *  - dead bus ([hidePanelAndBar]) and [teardown]: this, directly, with no
     *    animation and nothing to wait for. Both may land mid-slide, and both
     *    then win — removing the view disposes the composition, which cancels
     *    the animation coroutine before it reaches its own call to this.
     *  - [openPanel]'s `addView` failure: this, to drop the host it just made.
     *
     * The animation therefore cannot strand the window. It has no path to
     * removing it other than this method; it cannot outlive the composition,
     * because `LaunchedEffect` makes it a structured child of it; and the
     * composition cannot outlive the window, because disposal is what removing
     * the view does. A cancelled slide is either a window that has already gone
     * or a panel that has deliberately been kept ([openPanel]) — never a page
     * left half off-screen with nothing left to remove it.
     *
     * Clearing [panelClosing] here is what makes a *subsequent* open honest: a
     * dead bus removing a panel mid-slide must not leave the flag set for the
     * next window to inherit.
     */
    private fun closePanel() {
        panelHost?.destroy()
        panelHost = null
        panelClosing.value = false
        panelOpen.value = false
    }

    /**
     * A seat button click, from the bar. A side with one control sends it
     * straight away, like a factory switch; a side with several opens its
     * menu. A side with nothing has no button to click.
     */
    private fun onSeatButton(side: SeatSide) {
        when (val slot = readyFeatures()?.seatSlot(side)) {
            is SeatSlot.Direct -> {
                closeSeatMenu()
                driverSend(slot.command)
            }
            is SeatSlot.Menu -> applySeatMenu(seatMenuLatch.onButtonTap(side, SystemClock.elapsedRealtime()))
            SeatSlot.None, null -> Unit
        }
    }

    /** `ACTION_OUTSIDE` on the open menu's window. */
    private fun onMenuOutsideTouch() {
        applySeatMenu(seatMenuLatch.onOutsideTouch(SystemClock.elapsedRealtime()))
    }

    /**
     * Every non-touch route to a closed menu: BACK, HOME, CLIMATE, the idle
     * timeout, a dead bus and teardown. Safe with no menu open.
     */
    private fun closeSeatMenu() {
        applySeatMenu(seatMenuLatch.close())
    }

    /**
     * Makes the menu window match what the latch decided: none, or one side's.
     *
     * The single place a menu window is ever added or removed. A different
     * side means the old window goes and a new one is created -- there is
     * never a second window over the first, and never one being moved.
     *
     * The bus check is the same one [openPanel] makes, for the same reason:
     * **never create a window that cannot drive the vehicle.** With the bus
     * gone our bar is already gone with it, so the factory bar is exposed and
     * the tap that got here is dropped rather than answered with a menu whose
     * every command would be lost. The latch is told, so it does not believe a
     * menu is open that was never shown.
     *
     * `destroy()` rather than `hide()`, as for the panel: the host is never
     * reused, so its lifecycle must reach DESTROYED and its ViewModel store
     * must be cleared, or every open leaks one. No animation on the way in or
     * out -- the spec shows none, and nothing in this project animates a value.
     */
    private fun applySeatMenu(side: SeatSide?) {
        if (side != null && side == seatMenu.value) return
        menuHost?.destroy()
        menuHost = null
        seatMenu.value = null
        if (side == null) return
        if (scope == null || !::bus.isInitialized || !bus.connected.value) {
            Log.w(TAG, "seat menu ignored — no vehicle bus, so it could drive nothing")
            seatMenuLatch.close()
            return
        }
        val host = ComposeOverlayHost(this, fixedDensity)
        menuHost = host
        try {
            host.show(seatMenuWindowParams(side), onOutsideTouch = ::onMenuOutsideTouch) {
                SeatMenuContent(side)
            }
            seatMenu.value = side
        } catch (t: Throwable) {
            Log.e(TAG, "could not add the seat menu window; the bar remains usable", t)
            host.destroy()
            menuHost = null
            seatMenuLatch.close()
        }
    }

    /** The status bar's volume button. Opens the popup, or closes it when it is open. */
    private fun onVolumeButton() {
        if (volumeHost != null) {
            closeVolume()
            return
        }
        // This tap already closed the popup as an outside touch.
        if (SystemClock.elapsedRealtime() - volumeOutsideClosedAt < SeatMenuLatch.DEFAULT_RETAP_WINDOW_MS) return
        openVolume()
    }

    /**
     * Adds the volume popup. Same rule as [applySeatMenu]: never create a
     * window that cannot drive the vehicle.
     */
    private fun openVolume() {
        if (scope == null || !::bus.isInitialized || !bus.connected.value) {
            Log.w(TAG, "volume popup ignored — no vehicle bus, so it could drive nothing")
            return
        }
        closeSeatMenu()
        val host = ComposeOverlayHost(this, fixedDensity)
        volumeHost = host
        try {
            host.show(volumeWindowParams(), onOutsideTouch = {
                volumeOutsideClosedAt = SystemClock.elapsedRealtime()
                closeVolume()
            }) { VolumeContent() }
            volumeOpen.value = true
        } catch (t: Throwable) {
            Log.e(TAG, "could not add the volume popup; the bar remains usable", t)
            host.destroy()
            volumeHost = null
        }
    }

    /** Every route to a closed popup. Safe with none open. */
    private fun closeVolume() {
        volumeHost?.destroy()
        volumeHost = null
        volumeOpen.value = false
    }

    @Composable
    private fun VolumeContent() {
        val state by bus.state.collectAsState()
        val theme by themeStore.mode.collectAsState()
        var taps by remember { mutableIntStateOf(0) }
        LaunchedEffect(taps) {
            delay(Dimens.VOLUME_POPUP_IDLE_MS)
            closeVolume()
        }
        VolumePopup(
            palette = Palette.forMode(theme, state.isNight),
            volume = state.volume,
            onUp = { taps++; driverSend(Command.VOL_UP) },
            onDown = { taps++; driverSend(Command.VOL_DOWN) },
        )
    }

    /** Flush under the status bar, centred on its volume button. Flags as [seatMenuWindowParams]. */
    private fun volumeWindowParams(): WindowManager.LayoutParams {
        val height = px(Dimens.volumePopupHeight)
        return WindowManager.LayoutParams(
            px(Dimens.volumePopupWidth),
            height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = px(volumePopupX)
            y = statusWindowHeightPx()
        }
    }

    @Composable
    private fun SeatMenuContent(side: SeatSide) {
        val state by bus.state.collectAsState()
        val theme by themeStore.mode.collectAsState()
        val vehicle by status.collectAsState()
        val features = (vehicle as? VehicleStatus.Ready)?.features ?: return
        // A forgotten menu sits over app content indefinitely otherwise. Scoped
        // to this window's composition, so closing the menu any other way
        // cancels it.
        var taps by remember { mutableIntStateOf(0) }
        LaunchedEffect(taps) {
            delay(Dimens.SEAT_MENU_IDLE_MS)
            closeSeatMenu()
        }
        SeatMenu(
            palette = Palette.forMode(theme, state.isNight),
            side = side,
            state = state,
            features = features,
            onCommand = { taps++; driverSend(it) },
        )
    }

    /**
     * The menu sits flush on top of the bar, inside the centre column, in
     * **display** coordinates on the same basis as the bar -- so it is flush
     * on any hardware, whatever the framework's inset says. Its top is the
     * bar's top less the menu's own height.
     *
     * `FLAG_NOT_TOUCH_MODAL` so a touch outside it still reaches whatever it
     * landed on -- AUTO toggles, the app underneath gets its tap -- and
     * `FLAG_WATCH_OUTSIDE_TOUCH` so that same touch also tells us to close.
     * Otherwise the bar's own flags: a trusted overlay the system does not
     * hide during permission dialogs, not focusable, laid out in screen
     * coordinates with no limits.
     */
    private fun seatMenuWindowParams(side: SeatSide): WindowManager.LayoutParams {
        val width = px(Dimens.seatMenuWidth)
        val height = px(seatMenuHeight(side, checkNotNull(readyFeatures())))
        val left = px(seatMenuX(side))
        val top = displayHeightPx() - barWindowHeightPx() - height
        Log.i(TAG, "seat menu window ($side): x=$left y=$top ${width}x${height}px")
        return WindowManager.LayoutParams(
            width,
            height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = left
            y = top
        }
    }

    @Composable
    private fun PanelContent() {
        val state by bus.state.collectAsState()
        val theme by themeStore.mode.collectAsState()
        val vehicle by status.collectAsState()
        val maxRecord by maxStore.record.collectAsState()
        val force by forceSynthMax.collectAsState()
        val features = (vehicle as? VehicleStatus.Ready)?.features ?: return

        // Screen 1d's entrance: 220ms ease-out translate-Y, the only animation
        // on this screen. Nothing fades and no *value* animates -- no numeral,
        // tile fill or readout is interpolated anywhere in this project, and a
        // grep for the state-animation and crossfade APIs must stay empty --
        // only this one vertical offset.
        //
        // Translated inside the Compose tree, never by moving the window:
        // driving `LayoutParams.y` through `updateViewLayout` once a frame is
        // expensive and janky on this hardware. `graphicsLayer` re-draws a
        // layer at an offset without re-measuring or recomposing anything, and
        // its `size` is the page's own height -- so the page starts exactly one
        // page below its resting place, which is what "slides up over app
        // content" means whatever height the window turns out to have.
        //
        // Keyed on `Unit`, which here means once per composition. The panel's
        // composition is created by `ComposeOverlayHost.show()` and disposed by
        // [closePanel], so one open is exactly one run. That matters because
        // vehicle state streams continuously: `bus.state` recomposes this
        // function many times a second, and an effect keyed on anything that
        // moves would restart the slide mid-flight or re-slide the page under
        // the driver's finger. A reopen is a *new* composition, so the entrance
        // plays again then, which is correct.
        //
        // `Animatable` driven from a `LaunchedEffect` rather than
        // `rememberCoroutineScope`: the effect's coroutine is a structured
        // child of this composition, so removing the window cancels it. No
        // animation can outlive the panel.
        val slide = remember { Animatable(1f) }
        LaunchedEffect(Unit) {
            slide.animateTo(
                targetValue = 0f,
                animationSpec = tween(Dimens.PANEL_TRANSITION_MS, easing = EaseOut),
            )
        }

        // Screen 1d's reverse, and the removal of the window at the end of it.
        //
        // `EaseIn` because the reverse of the motion is the reverse of the
        // curve: the entrance runs ease-out, which leaves fast and arrives
        // slowly, so played backwards it leaves slowly and arrives fast, and
        // that is what ease-in is. Same `Animatable`, same offset, same
        // duration, same one property -- nothing here fades and no value is
        // interpolated.
        //
        // Keyed on `Unit` like the entrance, and for the same reason: `bus.state`
        // recomposes this many times a second. The close *request* reaches it
        // through `snapshotFlow` instead, so the effect is never restarted and
        // the panel is never re-slid under the driver's finger.
        //
        // `drop(1)` discards `snapshotFlow`'s replay of the current value.
        // [openPanel] clears the flag before the window is shown, so that first
        // emission is always `false` and always means "nothing has asked to
        // leave yet" -- acting on it would start a second `animateTo` against
        // the entrance's, and one would cancel the other.
        //
        // `collectLatest` is the whole re-entry story. A CLIMATE tap inside the
        // 220ms clears the flag, which cancels the block below *before* it
        // reaches `closePanel()`, and re-runs it to slide the page back to rest
        // from wherever it had got to. So the reopen is never dropped, the
        // window is never removed after the driver asked for it back, and there
        // is never a second one -- it is the same window throughout.
        //
        // No `finally` around the animation, deliberately. Cancellation here has
        // exactly two causes: the composition being disposed, which only happens
        // because the window was already removed, and the re-entry above, where
        // removing the window is precisely the wrong thing to do. A `finally`
        // would be a no-op in the first case and a bug in the second.
        LaunchedEffect(Unit) {
            snapshotFlow { panelClosing.value }.drop(1).collectLatest { closing ->
                if (closing) {
                    slide.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(Dimens.PANEL_TRANSITION_MS, easing = EaseIn),
                    )
                    closePanel()
                } else {
                    slide.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(Dimens.PANEL_TRANSITION_MS, easing = EaseOut),
                    )
                }
            }
        }

        ClimatePanel(
            palette = Palette.forMode(theme, state.isNight),
            state = state,
            features = features,
            outside = OutsideTemp.label(state[Signal.TEMP_OUT]),
            maxAcActive = if (maxKind(features, force) == MaxAcKind.SYNTHESIZED) maxRecord != null else null,
            onCommand = { driverSend(it) },
            onClose = { requestPanelClose() },
            // On `ClimatePanel`'s own modifier parameter, not a wrapper: it
            // adds no layout node, so the footer-pinning `BoxWithConstraints`
            // still measures against the window's own bounded constraints.
            modifier = Modifier.graphicsLayer { translationY = slide.value * size.height },
        )
    }

    /**
     * The panel covers app content but never either bar: `[0,76][1080,1784]`
     * on this head unit, from the bottom of the status bar's window to the top
     * of the bar's, both measured on the **real** display ([displayHeightPx]).
     *
     * Not `displayMetrics.heightPixels`: that is the application area, which
     * includes the status bar on some ROMs and not on others, and the panel
     * has to meet our own two windows exactly whichever it is.
     *
     * No `FLAG_LAYOUT_NO_LIMITS`. The bar needs it to reach into the nav-bar
     * region; the panel stays clear of it, so if the nav bar is taller than
     * the bar (the setting is not applied) the frame clips it short rather
     * than letting it run under the factory bar.
     *
     * `TYPE_ACCESSIBILITY_OVERLAY` again, so the panel is a trusted overlay the
     * system does not hide during permission dialogs, and `FLAG_NOT_FOCUSABLE`
     * so opening it does not take focus from whatever app is running
     * underneath. Touches *inside* the window still reach us; only focus is
     * declined.
     */
    private fun panelWindowParams(): WindowManager.LayoutParams {
        val top = statusWindowHeightPx()
        val height = displayHeightPx() - barWindowHeightPx() - top
        Log.i(TAG, "panel window: y=$top height=${height}px display=${displayHeightPx()}px")
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = top
        }
    }

    /**
     * The status bar at `[0,0][1080,76]`, over the system's. Covers the
     * system status bar when Android's display-size setting makes it taller,
     * for the same reason the bar covers the nav bar; see [barWindowHeightPx].
     */
    private fun statusWindowParams(): WindowManager.LayoutParams {
        val height = statusWindowHeightPx()
        Log.i(TAG, "status bar window: y=0 height=$height")
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }
    }

    private fun statusWindowHeightPx(): Int {
        val overridePx = Settings.Global.getInt(contentResolver, "aaos_statusbar_height", 0)
        if (overridePx in 48..120) return px(Dimens.statusBarHeight)
        return OverlayDensity.barWindowHeightPx(px(Dimens.statusBarHeight), frameworkDimenPx("status_bar_height"))
    }

    /**
     * The verified parameters for covering the factory bar.
     *
     * Measured on the vehicle with the stock 227px bar: this landed exactly on
     * `[0,1693][1080,1920]` as the topmost window; with `aaos_navbar_height=136`
     * the same parameters give `[0,1784][1080,1920]`. `FLAG_LAYOUT_NO_LIMITS` is load-bearing — without it
     * gravity resolves against the inset-reduced frame and the window cannot
     * enter the nav-bar region at all. Positioning from the TOP with an
     * absolute y sidesteps the negative-offset problem entirely.
     *
     * The height is never less than the *design's* bar height, whatever the
     * framework's `navigation_bar_height` says. The two coincide on the target
     * ROM, but the dimen is a reserved-inset value and need not equal the bar
     * the system draws — an emulator was observed reporting 56px against a
     * 169px nav-bar window. Sizing the window from the framework alone would
     * silently clip screen 2a to its top row on any hardware that disagrees,
     * so [warnIfNavInsetDisagrees] makes a smaller dimen a log line instead. A
     * *larger* one -- Android's display-size setting grows it -- is covered,
     * see [barWindowHeightPx].
     */
    private fun barWindowParams(): WindowManager.LayoutParams {
        warnIfNavInsetDisagrees(designBarHeightPx())
        val height = barWindowHeightPx()
        val top = displayHeightPx() - height
        Log.i(TAG, "bar window: y=$top height=$height display=${displayHeightPx()}px")
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = top
        }
    }

    /**
     * The one source of truth for the bar's height: the design constant screen
     * 2a is laid out against. Design rule 5 — the bar never grows — makes this
     * a fixed size, so the window must never be smaller than it.
     */
    private fun designBarHeightPx(): Int = px(Dimens.barHeight)

    /**
     * The bar window's height: the design, or the whole navigation-bar area
     * when Android's display-size setting has made that taller, so no strip of
     * the factory bar shows -- or takes a tap -- above ours. [BarContent] draws
     * the bar at its design size at the bottom.
     */
    private fun barWindowHeightPx(): Int {
        val overridePx = Settings.Global.getInt(contentResolver, "aaos_navbar_height", 0)
        if (overridePx in 64..240) return designBarHeightPx()
        return OverlayDensity.barWindowHeightPx(designBarHeightPx(), navBarHeightPx())
    }

    /** The framework's `navigation_bar_height` at the current density, or null where there is none. */
    private fun navBarHeightPx(): Int? = frameworkDimenPx("navigation_bar_height")

    private fun frameworkDimenPx(name: String): Int? {
        val id = resources.getIdentifier(name, "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else null
    }

    /**
     * The **real** display height in pixels, system decor included.
     *
     * Not `resources.displayMetrics.heightPixels`: for a service that value is
     * the *application* area, which on this head unit already has the 227px
     * navigation bar subtracted (`dumpsys window displays` reports
     * `cur=1080x1920 app=1080x1693`). Using it put the bar at
     * `1693 - 227 = 1466`, drawing it directly *above* the factory bar instead
     * of over it — both bars visible at once, and every touch landing 227px
     * from where it looked.
     *
     * A 2032 window with `FLAG_LAYOUT_NO_LIMITS` is positioned against the
     * whole display, so the whole display is what it must be measured against.
     */
    private fun displayHeightPx(): Int {
        val wm = getSystemService(WindowManager::class.java)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            wm.currentWindowMetrics.bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            metrics.heightPixels
        }
    }

    /**
     * Compares the framework's `navigation_bar_height` with the design height.
     *
     * Smaller means this is not the hardware the bar was measured on, and the
     * layout's assumptions -- the 136px the whole of 2a is built to, which
     * needs `aaos_navbar_height=136` from aaos-launcher-7870 -- no longer hold. That is
     * worth a warning, and much better than rendering a fragment of the UI.
     * Larger is Android's display-size setting at work, and the window covers
     * it ([barWindowHeightPx]).
     */
    private fun warnIfNavInsetDisagrees(designHeightPx: Int) {
        val inset = navBarHeightPx() ?: return
        if (inset > designHeightPx) {
            Log.i(
                TAG,
                "navigation_bar_height is ${inset}px, taller than the ${designHeightPx}px design " +
                    "(display size setting?) -- covering it, with the bar at the bottom.",
            )
        } else if (inset < designHeightPx) {
            Log.w(
                TAG,
                "navigation_bar_height is ${inset}px but the bar is designed at " +
                    "${designHeightPx}px — drawing at the design size. This is not the " +
                    "hardware the bar was measured on; check what covers the factory bar.",
            )
        }
    }

    /**
     * Android's display-size setting can change while we run, and with it the
     * navigation-bar area the bar window has to cover (issue #10). Nothing
     * else re-measures the windows, so: close the seat menu and the climate
     * window, and put the bar back at the new height. Our overlays still draw
     * at [fixedDensity]; only where they sit changes.
     */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (scope == null || !::barHost.isInitialized) return
        Log.i(
            TAG,
            "configuration changed: system ${newConfig.densityDpi}dpi, overlays at " +
                "${DisplayMetrics.DENSITY_DEVICE_STABLE}dpi; re-placing the windows",
        )
        closeSeatMenu()
        closeVolume()
        if (panelHost != null) closePanel()
        if (barHost.isShowing) {
            barHost.hide()
            showBar()
        }
        if (statusHost.isShowing) {
            statusHost.hide()
            showStatusBar()
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        teardown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        teardown()
        super.onDestroy()
    }

    private fun teardown() {
        // Cancelled before either window goes, so the collector cannot re-add
        // one.
        scope?.cancel()
        scope = null
        synthMaxReceiver?.let { unregisterReceiver(it) }
        synthMaxReceiver = null
        demoReceiver?.let { unregisterReceiver(it) }
        demoReceiver = null
        // The panel must not outlive the service either: its window is a
        // trusted overlay over the whole app area, and nothing else can remove
        // it once this instance is gone.
        closeSeatMenu()
        closeVolume()
        closePanel()
        if (::barHost.isInitialized) barHost.destroy()
        if (::statusHost.isInitialized) statusHost.destroy()
        connectivity?.stop()
        connectivity = null
        syu?.disconnect()
        syu = null
    }

    /**
     * Closes the panel on BACK, without ever taking focus.
     *
     * Our window is `FLAG_NOT_FOCUSABLE`, so the *window* cannot receive a key
     * event at all — the system back gesture goes to the focused app. This
     * route does not depend on focus: `onKeyEvent` is accessibility key
     * *filtering*, which sees events before they are dispatched to any window,
     * and it is enabled by `flagRequestFilterKeyEvents` in
     * `accessibility_config.xml` rather than by anything about our window.
     * Taking focus instead would disturb whatever app is running underneath,
     * which is the thing the panel is deliberately drawn over.
     *
     * DOWN is consumed as well as UP, so the app underneath never sees a
     * half-gesture — a consumed DOWN with a delivered UP is how a stuck back
     * key happens. Nothing is consumed unless a panel is actually open, so BACK
     * behaves normally at every other moment.
     *
     * The bar's nav column keeps working throughout: HOME is
     * `GLOBAL_ACTION_HOME` and is untouched, and if BACK's global action turns
     * out to pass through the filter chain then tapping the bar's BACK with the
     * panel open closes the panel — which is what BACK means on this screen
     * anyway. Whether it does is unverified; either way the tap does something
     * sensible.
     *
     * **Unverified.** The capability is granted at runtime — `dumpsys
     * accessibility` reports `capabilities=8`, which is
     * `CAPABILITY_CAN_REQUEST_FILTER_KEY_EVENTS` — but this method cannot be
     * exercised on an emulator: `adb shell input keyevent` is injected past the
     * accessibility input filter, so no injected BACK, VOLUME_UP or VOLUME_DOWN
     * reached here, and synthesising a real hardware key with `sendevent` needs
     * root the AVD does not give. Whether the vendor gesture-nav service
     * `com.syu.fytgesture` produces a filterable `KEYCODE_BACK` at all, or
     * consumes the gesture first, is a vehicle question. If it does not, the
     * CLOSE button in screen 1d's header is unaffected and remains the exit —
     * back is an enhancement, never the only way out.
     *
     * A menu is closed before a panel would be: BACK peels the topmost thing.
     */
    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event?.keyCode == KeyEvent.KEYCODE_BACK && volumeHost != null) {
            if (event.action == KeyEvent.ACTION_UP) closeVolume()
            return true
        }
        if (event?.keyCode == KeyEvent.KEYCODE_BACK && menuHost != null) {
            if (event.action == KeyEvent.ACTION_UP) closeSeatMenu()
            return true
        }
        if (event?.keyCode == KeyEvent.KEYCODE_BACK && panelHost != null) {
            if (event.action == KeyEvent.ACTION_UP) requestPanelClose()
            return true
        }
        return super.onKeyEvent(event)
    }

    /**
     * Two things, both only for drawing: which nav button's screen is now in
     * front (its pill), and whether a notification has been posted since the
     * drawer was last opened (the bell's dot). Our own windows and the system
     * UI's are not screens the driver navigated to, so they change neither.
     */
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkg = event.packageName?.toString()
        if (pkg == packageName) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (pkg == "com.android.systemui") return
                activeNav.value = LauncherContract.activeNav(pkg, event.className?.toString())
            }
            // Toasts arrive here too, without a Notification.
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED ->
                if (event.parcelableData is Notification) unseenNotification.value = true
        }
    }
    override fun onInterrupt() = Unit

    private companion object {
        private const val TAG = "ClimateBarService"

        /**
         * How long a slow `bindService` is given before the bar is pulled.
         *
         * Long enough that a cold vendor-service start does not expose the
         * factory bar; short enough that a driver is not left tapping a dead
         * bar. The vehicle's own bind completes well inside this.
         */
        const val BUS_GRACE_MS = 4_000L

        const val ACTION_SYNTH_MAX = "com.android.wk2climate.SYNTH_MAX"

        const val PREFS_DEMO = "demo"
        const val KEY_DEMO_BUS = "bus"

        /**
         * How often [navBarShown] is read. The factory bar takes about as
         * long to slide away, so ours goes at much the same moment; a read
         * is one call to the window manager.
         */
        const val NAV_BAR_POLL_MS = 250L
    }
}
