# Synthesized MAX A/C Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Give cars without a native MAX A/C command (the Cherokee KL and the rest of the Wrangler class) a MAX A/C tile that drives the car to MAX with ordinary commands and restores the prior state on a second press.

**Architecture:** The closed-loop step logic in `PresetRunner` becomes a reusable `ControlDriver` that can drive a control to an exact value in either direction. A new `SynthMaxAc` in `:bus` uses it to engage MAX (recording what it saw before and after) and to restore. `ClimateBarService` routes a MAX tap on a synthesized car to `SynthMaxAc` instead of the bus, persists the record, watches for the driver leaving MAX, and lights the tile from that record.

**Tech Stack:** Kotlin, Jetpack Compose, kotlinx-coroutines 1.10.2 (+ test), JUnit 4.13.2.

**Spec:** `docs/superpowers/specs/2026-11-28-synthesized-max-ac-design.md` (behaviour from `2026-10-26-multi-vehicle-design.md` §8)

## Global Constraints

- Branch `feat/auto-climate`. Commits never mention Claude, AI or any model; no `Co-Authored-By`. Never stage `gradle.properties`.
- The WK2 is unchanged: it keeps the native `MAX_AC` command unless the debug switch is on.
- A synthesized MAX never sends `Command.MAX_AC` or `Command.CLIMATE_POWER`.
- Engage targets: A/C on, recirculation on, fan to its highest level (7, or wherever a step stops changing), airflow FACE only if `features.hasAirflow`, both zones to LO (passenger only if `features.dualZone`).
- Restore puts back AUTO, fan level, airflow, A/C, recirculation and both raw setpoints, each only if it was reported before engaging.
- Leaving MAX ends it without restoring; the record survives restarts; a stored record is only judged once every signal it compares has been reported.
- Debug switch: broadcast action `com.android.wk2climate.SYNTH_MAX`, extra `on` (boolean), receiver guarded by `android.permission.DUMP`, in memory only.
- Auto-climate presets stay native-only for Max A/C (`PresetItem.MAX_AC.available` unchanged).
- Tests: `./gradlew :bus:testDebugUnitTest`, `./gradlew :ui:testDebugUnitTest`, whole suite `./gradlew assembleDebug testDebugUnitTest`.

## Review Focus

1. **Restart mid-MAX before climate data arrives:** the stored record must not be dropped while its signals are still unreported. Test in Task 3 (`verdict` is null).
2. **MAX tapped again while engage or restore is still running:** ignored, never a second snapshot. Test in Task 3 (`SynthMaxAc.onTap`).
3. **The snapshot had AUTO on:** restore turns AUTO back on and leaves fan and airflow to it (never forces the 15 sentinel). Test in Task 3.
4. **A signal the car never reported before engaging** (e.g. RECIRC): restore leaves it alone rather than toggling blind. Test in Task 3.
5. **Engaging when already at every target:** sends nothing and still records MAX. Test in Task 3.

---

### Task 1: Extract `ControlDriver` from `PresetRunner`

**Files:**
- Create: `bus/src/main/kotlin/com/wk2/climate/bus/ControlDriver.kt`
- Modify: `bus/src/main/kotlin/com/wk2/climate/bus/PresetRunner.kt` (the private `Run`'s press/step functions move out)
- Test: `bus/src/test/kotlin/com/wk2/climate/bus/ControlDriverTest.kt`; `PresetRunnerTest` unchanged and green

**Interfaces:**
- Produces (all `internal`, in `:bus`):
```kotlin
internal class Halt(val reason: StopReason) : Exception()
internal class ControlDriver(bus: VehicleBus, stop: StateFlow<StopReason?>, stepTimeoutMs: Long) {
    val state: ClimateState
    suspend fun toggleTo(command: Command, signal: Signal, on: Boolean): Boolean   // false if unreported, timed out
    suspend fun zoneTo(signal: Signal, up: Command, down: Command, raw: Int): Boolean // raw setpoint incl. LO/HI sentinels
    suspend fun fanTo(target: Fan, limitCounts: Boolean = false): Boolean          // Fan.Auto (via AUTO) or Fan.Level(0..7)
    suspend fun airflowTo(mode: AirflowMode): Boolean
    suspend fun seatTo(command: Command, signal: Signal, goal: SeatLevel): Boolean
}
```
  `Halt` is thrown on a stop or a driver move, exactly as today. `fanTo` with `limitCounts = true` treats a press that changes nothing while raising as "at the car's top", not a failure. `PresetRunner` keeps its public API and its `RunResult`.

- [ ] **Step 1: Write the failing tests** (`runTest`, `FakeVehicleBus()`, `ControlDriver(bus, MutableStateFlow(null), PresetRunner.STEP_TIMEOUT_MS)`)

```kotlin
`toggleTo turns a toggle off`                  // baseline AC 1 -> toggleTo(AC, Signal.AC, false) true, acOn false
`toggleTo already there sends nothing`
`zoneTo reaches an exact raw value either way` // 68 -> 64 -> 70
`zoneTo reaches LO`                            // raw Temp.SENTINEL_LO
`fanTo level 0`                                 // manual fan 3 -> Level(0)
`fanTo AUTO`                                    // manual -> Fan.Auto, autoOn
`fanTo counts a stopped step as the limit only when asked` // DeafBus dropping FAN_UP, manual fan 4, Level(7): false by default, true with limitCounts
```

- [ ] **Step 2: Run** `./gradlew :bus:testDebugUnitTest --tests '*ControlDriverTest*'`. Expected: compile failure.
- [ ] **Step 3: Implement** by moving `press`, `pressTo`, `toggleOn`, `zone`, `fanLevel`, `airflow`, `seat`, `rawOf`, `rank`, the airflow/seat maps and `Halt` out of `PresetRunner.Run` into `ControlDriver`, generalised to the signatures above. `PresetRunner.Run` keeps only the per-item mapping (`Preset` → driver calls) and the applied/skipped sets.
- [ ] **Step 4: Run** `./gradlew :bus:testDebugUnitTest`. Expected: PASS, including every existing `PresetRunnerTest` and `AutoClimateStartTest` case unchanged.
- [ ] **Step 5: Commit** `bus: drive a control to an exact value, either way`.

### Task 2: MAX kinds, the tile, and its lit state

**Files:**
- Modify: `bus/src/main/kotlin/com/wk2/climate/bus/Features.kt`; `ui/src/main/kotlin/com/wk2/climate/ui/panel/PanelLayout.kt` (`modeRows`); `PanelMode.kt` (`PanelMode`, `ModeTileFor`); `ClimatePanel.kt`
- Test: `bus/src/test/kotlin/com/wk2/climate/bus/FeaturesTest.kt`; `ui/src/test/kotlin/com/wk2/climate/ui/PanelLayoutTest.kt`

**Interfaces:**
- Produces: `enum class MaxAcKind { NATIVE, SYNTHESIZED, NONE }`; `val Features.maxAc: MaxAcKind` (member) — NATIVE when `has(MAX_AC)`, SYNTHESIZED when not but `has(AC) && has(FAN_UP) && has(FAN_DOWN)`, else NONE. `ClimatePanel(..., maxAcActive: Boolean? = null)` and `PanelMode(..., maxAcActive: Boolean? = null)`: non-null lights the MAX tile from it instead of `state.maxAcOn`.

- [ ] **Step 1: Write the failing tests**

```kotlin
// FeaturesTest
`max ac is native on the WK2`            // Features.allYes(bundled()[2687350]!!.table).maxAc == NATIVE
`max ac is synthesized on the Cherokee`  // bundled()[2621814]!!.table -> SYNTHESIZED
`max ac is none without A/C or fan`      // CommandTable(mapOf(TEMP_L_UP to 4)) -> NONE
// PanelLayoutTest
`a synthesized car gets the MAX tile`    // modeRows(allYes(bundled()[2621814]!!.table)).flatten() contains MAX_AC, in the first row, last
```

- [ ] **Step 2: Run** `./gradlew :bus:testDebugUnitTest --tests '*FeaturesTest*'` and `./gradlew :ui:testDebugUnitTest --tests '*PanelLayoutTest*'`. Expected: compile failure / FAIL.
- [ ] **Step 3: Implement.** `modeRows` keeps `MAX_AC` when `features.maxAc != MaxAcKind.NONE` (every other tile still uses `features.has`). `ModeTileFor`'s MAX tile uses `on = maxAcActive ?: state.maxAcOn`; thread `maxAcActive` from `ClimatePanel` through `PanelMode` (FRONT page only; the REAR call keeps the default).
- [ ] **Step 4: Run** `./gradlew assembleDebug testDebugUnitTest`. Expected: PASS; the WK2's mode rows are unchanged (existing `PanelLayoutTest` cases).
- [ ] **Step 5: Commit** `bus, ui: a MAX A/C tile for cars that can synthesize it`.

### Task 3: `SynthMaxAc`

**Files:**
- Create: `bus/src/main/kotlin/com/wk2/climate/bus/SynthMaxAc.kt`
- Test: `bus/src/test/kotlin/com/wk2/climate/bus/SynthMaxAcTest.kt`

**Interfaces:**
- Consumes: Task 1 `ControlDriver`.
- Produces:
```kotlin
/** What MAX found ([before]) and what the car reported once MAX settled ([atMax]), raw by signal. */
data class MaxRecord(val before: Map<Signal, Int>, val atMax: Map<Signal, Int>) {
    /** True while every [atMax] value is still reported; false once one differs; null until all are reported. */
    fun verdict(state: ClimateState): Boolean?
}
enum class MaxTap { ENGAGE, RESTORE, IGNORE }
object SynthMaxAc {
    val SNAPSHOT_SIGNALS: List<Signal>   // AUTO, AC, RECIRC, WIND_LEVEL, BLOW_UP, BLOW_BODY, BLOW_FOOT, TEMP_LEFT, TEMP_RIGHT
    fun onTap(engaged: Boolean, running: Boolean): MaxTap          // running -> IGNORE; engaged -> RESTORE; else ENGAGE
    suspend fun engage(bus: VehicleBus, features: Features, stop: StateFlow<StopReason?>): MaxRecord?   // null if stopped
    suspend fun restore(bus: VehicleBus, features: Features, record: MaxRecord, stop: StateFlow<StopReason?>): Boolean // false if stopped
    fun encode(record: MaxRecord): String
    fun decode(text: String?): MaxRecord?   // null for null, empty or unreadable
}
```
  Engage: snapshot `SNAPSHOT_SIGNALS` that are reported into `before`, then `toggleTo(AC, on)`, `toggleTo(RECIRC, on)`, `fanTo(Level(7), limitCounts = true)`, `airflowTo(FACE)` if `hasAirflow`, `zoneTo(TEMP_LEFT, LO)`, `zoneTo(TEMP_RIGHT, LO)` if `dualZone`. `atMax` = the then-reported values of `AC, RECIRC, WIND_LEVEL`, the three `BLOW_*` if `hasAirflow`, `TEMP_LEFT`, and `TEMP_RIGHT` if `dualZone`. Restore: if `before[AUTO] == 1` → `fanTo(Fan.Auto)` and skip fan/airflow; else `toggleTo(AUTO, off)` if reported, `fanTo(Level(before[WIND_LEVEL]))`, `airflowTo(AirflowMode.from(...))` if that's one of the four modes; then `toggleTo(AC/RECIRC, before)` and `zoneTo` each zone's `before` raw. Each part only if its signals are in `before`. A `Halt` returns null/false. Codec: lines `v=1`, `before.<SIGNAL>=<int>`, `atMax.<SIGNAL>=<int>`; unknown names ignored; no `atMax` entries → null.

- [ ] **Step 1: Write the failing tests** (`runTest`; WK2 features; `FakeVehicleBus()` baseline = AUTO on, A/C on, recirc off, fan 15, airflow all 0, 68/68)

```kotlin
`engage drives every target and records before and after` // acOn, recircOn, fan Level(7), airflow FACE, both Temp.Lo; before == baseline values of SNAPSHOT_SIGNALS; atMax[TEMP_LEFT] == -2
`engage never sends MAX_AC or CLIMATE_POWER`
`restore after engage from AUTO turns AUTO back on and the zones to 68` // autoOn, tempLeft/Right Degrees(68), recirc off   [Review Focus 3]
`restore from manual puts back fan airflow and toggles`  // start AUTO 0, WIND 2, FEET, AC 0, RECIRC 0 -> engage -> restore -> Fan.Level(2), FEET, acOn false, recircOn false
`restore leaves a signal it never saw alone`              // fake without RECIRC reported -> no RECIRC sent during restore   [Review Focus 4]
`restore hits an exact celsius setpoint`                  // RawStepBus(TEMP_UNIT 0, TEMP_LEFT 40), record before TEMP_LEFT=44 -> raw 44
`engage on a car without airflow setters leaves airflow`  // features without AIRFLOW_* (CommandTable minus them) -> no AIRFLOW_* sent, atMax has no BLOW_*
`engage already at every target sends nothing`            // state at MAX already -> sent empty, record non-null   [Review Focus 5]
`a fan that stops rising counts as its limit`             // DeafBus dropping FAN_UP, manual fan 4 -> record non-null, atMax[WIND_LEVEL] == 4
`engage stopped by the driver returns null`               // DeafBus dropping RECIRC, stop=DRIVER at t=500
`verdict`                                                 // true right after engage; false after inject WIND_LEVEL 5; null on ClimateState.EMPTY   [Review Focus 1]
`onTap`                                                    // (false,false)->ENGAGE, (true,false)->RESTORE, (_,true)->IGNORE   [Review Focus 2]
`codec round trip, and garbage is null`
```

- [ ] **Step 2: Run** `./gradlew :bus:testDebugUnitTest --tests '*SynthMaxAcTest*'`. Expected: compile failure.
- [ ] **Step 3: Implement `SynthMaxAc`** with a KDoc that cites §8 and says why the exit rule compares against `atMax` (what the car reported once MAX settled, so a car whose fan tops out below 7 isn't "left" the moment MAX finishes).
- [ ] **Step 4: Run** `./gradlew :bus:testDebugUnitTest`. Expected: PASS.
- [ ] **Step 5: Commit** `bus: synthesized MAX A/C, engage and restore`.

### Task 4: Service wiring, store and the debug switch

**Files:**
- Create: `app/src/main/kotlin/com/wk2/climate/app/MaxAcStore.kt`
- Modify: `app/src/main/kotlin/com/wk2/climate/app/ClimateBarService.kt`

**Interfaces:**
- Consumes: Tasks 2 and 3.
- Produces: `class MaxAcStore(context) { val record: StateFlow<MaxRecord?>; fun set(record: MaxRecord?) }` (prefs `max_ac`, key `record`, `SynthMaxAc.encode/decode`, same shape as `ThemeStore`).

No JVM test (Android-only, as ruled for `ThemeStore`).

- [ ] **Step 1: `MaxAcStore`.**
- [ ] **Step 2: Effective kind.** `private val forceSynthMax = MutableStateFlow(false)`; `private fun maxKind(f: Features)`: SYNTHESIZED if `forceSynthMax.value && f.maxAc == NATIVE`, else `f.maxAc`.
- [ ] **Step 3: The tap.** In `driverSend`, a `Command.MAX_AC` on a SYNTHESIZED car goes to `onSynthMax()` and returns before `bus.send`. Any other module-7 command also sets the synth run's stop flow to `DRIVER`. `onSynthMax()` uses `SynthMaxAc.onTap(record != null, synthJob?.isActive == true)`: ENGAGE launches `engage` and stores a non-null result; RESTORE launches `restore` then always clears the store; IGNORE logs. One `synthJob`, one `synthStop`, in the connection's scope.
- [ ] **Step 4: Leaving MAX.** A collector launched in `onServiceConnected` over `combine(bus.state, maxStore.record)`: when no synth run is active and `record?.verdict(state) == false`, log "synthesized MAX ended: <signal> changed" and `maxStore.set(null)`. This also handles a stored record on connect.
- [ ] **Step 5: The tile.** `PanelContent` passes `maxAcActive = if (maxKind(features) == SYNTHESIZED) record != null else null` (collect `maxStore.record` and `forceSynthMax` as state).
- [ ] **Step 6: Debug switch.** In `onServiceConnected`, register a receiver for `com.android.wk2climate.SYNTH_MAX` with permission `android.permission.DUMP` (`registerReceiver(r, filter, permission, null, RECEIVER_EXPORTED)` on API 33+, `registerReceiver(r, filter, permission, null)` below; minSdk is 26), setting `forceSynthMax` from `getBooleanExtra("on", false)` and logging it; unregister in `teardown()`.
- [ ] **Step 7: Logs** for engage (before/atMax), restore (done or stopped), ignore, drop.
- [ ] **Step 8: Run** `./gradlew assembleDebug testDebugUnitTest`. Expected: BUILD SUCCESSFUL.
- [ ] **Step 9: Commit** `app: synthesized MAX A/C on cars without the native command`.

### Task 5: Docs

**Files:**
- Modify: `README.md` (MAX A/C on the PA family; test count); spec status → implemented; `C:\CodeProjects\7870-wiki\14-Supported-Vehicles.md` ("What differs" MAX note, KL footnote)

- [ ] **Step 1:** README: one sentence where the vehicle support is described: cars without the native command get a synthesized MAX A/C that restores the previous settings on a second press; the debug switch is documented in one line for testers (`adb shell am broadcast -a com.android.wk2climate.SYNTH_MAX --ez on true`). Update the test count from the suite's output.
- [ ] **Step 2:** Wiki: replace "On the rest, the MAX A/C tile is left out for now. A planned version …" with what now happens, marked untested on a car without the native command; drop "MAX A/C is not available yet" from the KL footnote. Commit in the wiki repo; **do not push** until the owner confirms (ruling: the public list should describe a released build).
- [ ] **Step 3: Run** `./gradlew assembleDebug testDebugUnitTest`. Expected: BUILD SUCCESSFUL.
- [ ] **Step 4: Commit** `docs: synthesized MAX A/C`.

## After the plan (owner, on the truck)

`adb shell am broadcast -a com.android.wk2climate.SYNTH_MAX --ez on true`, then: MAX engages (fan 7, face, A/C, recirc, LO); MAX again restores; MAX then a fan tap ends MAX with no restore; MAX then an app restart keeps the tile lit and a second MAX restores. Then a pre-release for the KL owner on #10.
