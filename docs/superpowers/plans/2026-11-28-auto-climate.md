# Auto Climate at Start Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** On every truck start, read the outside temperature once and, if it is hotter or colder than the owner's thresholds, apply that rule's preset by pressing the car's own commands closed-loop.

**Architecture:** All decisions live in `:bus` as pure Kotlin tested with `FakeVehicleBus` and virtual time: an outside-temperature decoder, a start detector, the config model with its validation and codec, a closed-loop preset runner, and one suspend function that runs a start end to end. `:app` adds a SharedPreferences store, wires ACC and the runner into `ClimateBarService`, and adds the setup section and preset editor to `SetupActivity`.

**Tech Stack:** Kotlin, Jetpack Compose (no Material), kotlinx-coroutines 1.10.2 (+ `kotlinx-coroutines-test`), JUnit 4.13.2.

**Spec:** `docs/superpowers/specs/2026-11-28-auto-climate-design.md`

## Global Constraints

- Branch `feat/auto-climate` (already created from `feat/theme-setting`).
- Commits never mention Claude, AI or any model; no `Co-Authored-By` lines. Never stage `gradle.properties` (owner's local change).
- Nothing is synthesised into `ClimateState`; every press is decided from reported state.
- The feature never sends `Command.CLIMATE_POWER`.
- Everything inside the feature is °F. Thresholds −30..120, defaults hot 80 / cold 40, both off. Comparisons strict: hot fires when `outsideF > hot`, cold when `outsideF < cold`.
- With both rules on, `hot >= cold + 1` always.
- Timings: settle 5 000 ms after a start; wait up to 60 000 ms for an outside reading; `STEP_TIMEOUT_MS = 1_500`; `MAX_PRESSES_PER_STEP = 30`; `RUN_CAP_MS = 45_000`; `BOOT_WINDOW_MS = 180_000`.
- Only climate commands (module 7) from our own UI count as the driver taking over; volume, HOME, BACK, opening the panel or a seat menu do not.
- Copy follows the existing setup strings' voice; all user-visible text is in `app/src/main/res/values/strings.xml` with names `setup_auto_*` (setup screen) and `auto_*` (toasts).
- Test command for the whole suite: `./gradlew assembleDebug testDebugUnitTest`. `:bus` alone: `./gradlew :bus:test`.

## Review Focus

1. **Stored thresholds that overlap** (old prefs, hand edits, a codec bug) with both rules on: the config read back must not overlap — decode turns cold off. Test in Task 4.
2. **Cold at the top of its range, then hot turned on**: a valid pair must still exist, so cold's range stops at 119 and hot's at −29. Test in Task 3.
3. **The driver taps a climate control during the 5 s settle**, before any press: the run must stop without sending anything. Test in Task 6.
4. **Climate reported off at start**: the run is skipped and `CLIMATE_POWER` is never sent. Test in Task 6.
5. **The car in °C**: outside temperature still decodes to °F, and a 72 °F preset lands on 22.0 °C. Tests in Tasks 1 and 5.

---

### Task 1: Outside temperature decoder

**Files:**
- Create: `bus/src/main/kotlin/com/wk2/climate/bus/OutsideTemp.kt`
- Test: `bus/src/test/kotlin/com/wk2/climate/bus/OutsideTempTest.kt`
- Modify: `app/src/main/kotlin/com/wk2/climate/app/ClimateBarService.kt` (`outsideF` ~line 950 and its KDoc, `OUTSIDE_F_MIN/MAX` ~line 1150)

**Interfaces:**
- Produces: `object OutsideTemp { const val MIN_F = -60; const val MAX_F = 160; fun outsideF(raw: Int?): Int? }`

- [ ] **Step 1: Write the failing tests**

```kotlin
class OutsideTempTest {
    @Test fun `fahrenheit reading with bit 28 set`() = assertEquals(86, OutsideTemp.outsideF(0x10000744))      // 1860
    @Test fun `celsius reading with bit 28 clear converts to F`() = assertEquals(68, OutsideTemp.outsideF(1200)) // 20.0 C
    @Test fun `negative celsius`() = assertEquals(-4, OutsideTemp.outsideF(800))                                // -20.0 C
    @Test fun `zero and null are no reading`() { assertNull(OutsideTemp.outsideF(0)); assertNull(OutsideTemp.outsideF(null)) }
    @Test fun `out of window is no reading`() = assertNull(OutsideTemp.outsideF(0x10000000 or (1000 + 2000))) // 200 F
}
```

- [ ] **Step 2: Run** `./gradlew :bus:test --tests '*OutsideTempTest*'`. Expected: compile failure (`OutsideTemp` unresolved).
- [ ] **Step 3: Implement `OutsideTemp.outsideF`.** null or 0 → null. Tenths = `(raw and 0xFFFF) - 1000`. Bit 28 set: F = tenths / 10.0; clear: F = tenths / 10.0 × 9 / 5 + 32. Round half away from zero (`Math.round` on the double is fine for these cases; use `kotlin.math.roundToInt`). Outside `MIN_F..MAX_F` → null. KDoc: cite `com.syu.ms` handler `k0.ec`, message `0x27`, and that bit 28 is the unit flag (Fahrenheit), code-verified, °C path not yet observed on the vehicle.
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Replace the service's decoder.** `ClimateBarService.outsideF(state)` becomes `OutsideTemp.outsideF(state[Signal.TEMP_OUT])`: delete the private function, its `TempUnit` check, the old KDoc that calls bit 28 a validity flag, and `OUTSIDE_F_MIN/MAX`; update the one call site (`outsideF = outsideF(state)` in `PanelContent`). Remove imports this orphans.
- [ ] **Step 6: Run** `./gradlew assembleDebug testDebugUnitTest`. Expected: BUILD SUCCESSFUL.
- [ ] **Step 7: Commit** `bus: decode outside temperature in either unit` (the two bus files and the service).

### Task 2: ACC signal and start detection

**Files:**
- Modify: `bus/src/main/kotlin/com/wk2/climate/bus/Signal.kt` (MAIN block), `bus/src/main/kotlin/com/wk2/climate/bus/ClimateState.kt` (other-modules block)
- Create: `bus/src/main/kotlin/com/wk2/climate/bus/StartDetector.kt`
- Test: `bus/src/test/kotlin/com/wk2/climate/bus/StartDetectorTest.kt`; extend `ClimateStateTest.kt`

**Interfaces:**
- Produces: `Signal.ACC_ON(0, 50)`; `ClimateState.accOn: Boolean?` (null when unreported, `raw == 1` otherwise); `class StartDetector(uptimeAtConnectMs: Long, bootWindowMs: Long = BOOT_WINDOW_MS) { fun onAcc(value: Int): Boolean; companion object { const val BOOT_WINDOW_MS = 180_000L } }` — returns true when this report is a start.

- [ ] **Step 1: Write the failing tests**

```kotlin
class StartDetectorTest {
    private fun fresh() = StartDetector(uptimeAtConnectMs = 60_000)     // just booted
    private fun late() = StartDetector(uptimeAtConnectMs = 3_600_000)   // mid-drive restart
    @Test fun `off then on is a start`() { val d = late(); assertFalse(d.onAcc(0)); assertTrue(d.onAcc(1)) }
    @Test fun `fuel stop 1-0-1 fires again`() { val d = late(); d.onAcc(0); assertTrue(d.onAcc(1)); assertFalse(d.onAcc(0)); assertTrue(d.onAcc(1)) }
    @Test fun `first report on after a fresh boot is a start`() = assertTrue(fresh().onAcc(1))
    @Test fun `first report on after a long uptime is not`() = assertFalse(late().onAcc(1))
    @Test fun `boot window edge`() { assertTrue(StartDetector(179_999).onAcc(1)); assertFalse(StartDetector(180_000).onAcc(1)) }
    @Test fun `repeated on is not a second start`() { val d = fresh(); d.onAcc(1); assertFalse(d.onAcc(1)) }
}
// ClimateStateTest additions
@Test fun `accOn is null until reported`() = assertNull(ClimateState.EMPTY.accOn)
@Test fun `accOn reads 1 as on`() { assertEquals(true, ClimateState.of(Signal.ACC_ON to 1).accOn); assertEquals(false, ClimateState.of(Signal.ACC_ON to 0).accOn) }
```

- [ ] **Step 2: Run** `./gradlew :bus:test --tests '*StartDetectorTest*' --tests '*ClimateStateTest*'`. Expected: compile failure.
- [ ] **Step 3: Implement.** `ACC_ON(0, 50)` with a KDoc citing `U_ACC_ON` (`7870-Projects/data/U_MAIN_table.txt`) and the 2026-11-28 capture (off → screen on ~5 min → sleep; wake in the same ms as on). Not `diagnostic`: it joins `missingSignals`. `StartDetector` keeps the last value (null initially); a start is `last == 0 && value == 1`, or `last == null && value == 1 && uptimeAtConnectMs < bootWindowMs`. KDoc in the `SeatMenuLatch` style: why ACC and not screen-on, the cold-boot case, the mid-drive-restart guard.
- [ ] **Step 4: Run** the same command, then `./gradlew :bus:test`. Expected: PASS; existing `missingSignals`/table-integrity tests still pass (fix any test that enumerates `Signal.entries` counts by updating its expected count, nothing else).
- [ ] **Step 5: Commit** `bus: ACC signal and start detection`.

### Task 3: Config model, presets and threshold rules

**Files:**
- Create: `bus/src/main/kotlin/com/wk2/climate/bus/AutoClimate.kt`
- Test: `bus/src/test/kotlin/com/wk2/climate/bus/AutoClimateConfigTest.kt`, `PresetTest.kt`

**Interfaces:**
- Produces:
```kotlin
enum class RuleSide { HOT, COLD }
sealed interface TempTarget { data object Lo : TempTarget; data object Hi : TempTarget; data class Degrees(val f: Int) : TempTarget } // f in 60..84
sealed interface FanTarget { data object Auto : FanTarget; data class Level(val step: Int) : FanTarget }             // step in 1..7
enum class SeatTarget { HEAT_LOW, HEAT_HIGH, COOL_LOW, COOL_HIGH }
enum class PresetItem { TEMPERATURE, FAN, AIRFLOW, MAX_AC, FRONT_DEFROST, REAR_DEFROST, DRIVER_SEAT, PASSENGER_SEAT, WHEEL_HEAT }
data class Preset(
    val temperature: TempTarget? = null, val fan: FanTarget? = null, val airflow: AirflowMode? = null,
    val maxAc: Boolean = false, val frontDefrost: Boolean = false, val rearDefrost: Boolean = false,
    val driverSeat: SeatTarget? = null, val passengerSeat: SeatTarget? = null, val wheelHeat: Boolean = false,
) {
    fun normalised(): Preset
    fun ticked(): List<PresetItem>                       // PresetItem declaration order
    fun ownedBy(item: PresetItem): PresetItem?           // e.g. FAN -> MAX_AC when maxAc; null if free
}
// SeatSide is the existing enum in SeatMenuLatch.kt
fun PresetItem.available(features: Features): Boolean
fun SeatTarget.available(side: SeatSide, features: Features): Boolean   // heat needs SEAT_HEAT_*, cool needs SEAT_VENT_* for that side
data class Rule(val enabled: Boolean, val thresholdF: Int, val preset: Preset = Preset())
data class Nudge(val side: RuleSide, val movedToF: Int)
data class AutoClimateConfig(val hot: Rule = Rule(false, 80), val cold: Rule = Rule(false, 40)) {
    fun range(side: RuleSide): IntRange
    fun withThreshold(side: RuleSide, f: Int): AutoClimateConfig          // clamps into range(side)
    fun withEnabled(side: RuleSide, on: Boolean): Pair<AutoClimateConfig, Nudge?>
    fun withPreset(side: RuleSide, preset: Preset): AutoClimateConfig     // stores preset.normalised()
    fun rule(side: RuleSide): Rule
    fun ruleFor(outsideF: Int): RuleSide?
    companion object { const val MIN_F = -30; const val MAX_F = 120 }
}
```

- [ ] **Step 1: Write the failing tests** (names and assertions; build configs with the functions above)

```kotlin
// AutoClimateConfigTest
`defaults are both off at 80 and 40`
`hot range is cold+1..120 when cold is on, -29..120 when off`         // range(HOT) == 41..120 with cold on at 40
`cold range is -30..hot-1 when hot is on, -30..119 when off`
`threshold clamps into range`                                          // withThreshold(HOT, 10) with cold on at 40 -> 41; withThreshold(COLD, 500) -> 119 (hot off)
`enabling hot over an overlapping cold nudges hot`                     // cold on 60, hot saved 50 -> hot 61, Nudge(HOT, 61)
`enabling with no overlap returns no nudge`
`cold at 119 then enabling hot still leaves a valid pair`              // -> hot 120, Nudge(HOT, 120)   [Review Focus 2]
`disabling keeps threshold and preset`
`ruleFor is strict`                                                    // hot on 80: 81 -> HOT, 80 -> null; cold on 40: 39 -> COLD, 40 -> null
`ruleFor ignores disabled rules`
// PresetTest
`max ac clears temperature fan airflow and front defrost`
`front defrost clears fan and airflow but keeps temperature`
`fan auto clears airflow`
`normalised clamps degrees to 60..84 and fan to 1..7`
`ticked lists items in declaration order`
`ownedBy names the macro that owns an item`                            // maxAc: TEMPERATURE->MAX_AC; frontDefrost: FAN->FRONT_DEFROST; fan Auto: AIRFLOW->FAN
`availability follows features`                                        // wk2 = VehicleCatalog.bundled()[2687350]!!.table; allYes(wk2): every item available; answers with SEAT_VENT = false: DRIVER_SEAT still available, COOL_LOW/COOL_HIGH not available for either side
```

- [ ] **Step 2: Run** `./gradlew :bus:test --tests '*AutoClimateConfigTest*' --tests '*PresetTest*'`. Expected: compile failure.
- [ ] **Step 3: Implement.** Ranges: `HOT = (if cold.enabled cold.thresholdF + 1 else MIN_F + 1)..MAX_F`, `COLD = MIN_F..(if hot.enabled hot.thresholdF - 1 else MAX_F - 1)`. `withEnabled(side, true)` clamps that side's threshold into its range and returns a `Nudge` only if it moved. `normalised()`: `maxAc` wins over `frontDefrost`; `maxAc` → temperature/fan/airflow null; `frontDefrost` → fan/airflow null; `fan == Auto` → airflow null; `airflow` of `NONE`/`UNKNOWN` → null. Availability by command: TEMPERATURE needs `TEMP_L_UP`+`TEMP_L_DOWN`; FAN needs `FAN_UP`+`FAN_DOWN` (`FanTarget.Auto` also needs `AUTO`); AIRFLOW needs `features.hasAirflow`; the macros and toggles need their command; a seat item is available when any `SeatTarget` is available for its side.
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `bus: auto climate rules, presets and threshold validation`.

### Task 4: Config codec

**Files:**
- Create: `bus/src/main/kotlin/com/wk2/climate/bus/AutoClimateCodec.kt`
- Test: `bus/src/test/kotlin/com/wk2/climate/bus/AutoClimateCodecTest.kt`

**Interfaces:**
- Consumes: Task 3 types.
- Produces: `object AutoClimateCodec { fun encode(config: AutoClimateConfig): String; fun decode(text: String?): AutoClimateConfig }`

Format (my call, no JSON library on the JVM test classpath): one `key=value` per line, first line `v=1`. Keys per side, prefixed `hot.`/`cold.`: `enabled` (`0|1`), `threshold` (int), `temp` (`LO|HI|<int>`), `fan` (`AUTO|<int>`), `airflow` (`AirflowMode` name), `maxAc`, `frontDefrost`, `rearDefrost`, `wheelHeat` (`0|1`), `driverSeat`, `passengerSeat` (`SeatTarget` name). Absent key = field default.

- [ ] **Step 1: Write the failing tests**

```kotlin
`round trip keeps every field`                 // a config with every field set on both sides; decode(encode(c)) == c
`null empty and garbage decode to defaults`    // null, "", "\u0000xyz" -> AutoClimateConfig()
`unknown keys and bad values are ignored`      // "v=1\nhot.enabled=1\nhot.threshold=abc\nhot.fan=TURBO\nzzz=1" -> hot enabled at 80, fan null
`decoded presets are normalised`               // hot.maxAc=1 with hot.fan=3 -> fan null
`overlapping thresholds with both on turn cold off`  // hot on 40, cold on 60 -> cold.enabled false, thresholds kept   [Review Focus 1]
`thresholds clamp to -30..120 on decode`
```

- [ ] **Step 2: Run** `./gradlew :bus:test --tests '*AutoClimateCodecTest*'`. Expected: compile failure.
- [ ] **Step 3: Implement** encode/decode; decode builds each `Rule` field by field, then applies `normalised()`, the −30..120 clamp, and the overlap repair (cold off).
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `bus: auto climate config codec`.

### Task 5: Closed-loop preset runner

**Files:**
- Create: `bus/src/main/kotlin/com/wk2/climate/bus/PresetRunner.kt`
- Test: `bus/src/test/kotlin/com/wk2/climate/bus/PresetRunnerTest.kt`, plus test-only buses in `bus/src/test/kotlin/com/wk2/climate/bus/TestBuses.kt`:
  - `DeafBus(fake: FakeVehicleBus, deaf: Set<Command>)`: delegates to `fake`, dropping the commands in `deaf`, to model a control that never responds.
  - `RawStepBus(initial: ClimateState)`: applies only `TEMP_L/R_UP/DOWN` as raw ±1 with no clamping, because `FakeVehicleBus` clamps setpoints to the °F range 60..84 and can't model a °C car.

**Interfaces:**
- Consumes: Task 3 types; `VehicleBus`, `Features`, `ClimateState` derived properties, `Temp`, `Fan`, `SeatLevel`, `AirflowMode`.
- Produces:
```kotlin
enum class StopReason { DRIVER, ACC_OFF, DISCONNECTED, TIMEOUT }
data class RunResult(val applied: Set<PresetItem>, val skipped: Set<PresetItem>, val stoppedBy: StopReason?)
object PresetRunner {
    const val STEP_TIMEOUT_MS = 1_500L; const val MAX_PRESSES_PER_STEP = 30; const val RUN_CAP_MS = 45_000L
    suspend fun apply(
        bus: VehicleBus, features: Features, preset: Preset, stop: StateFlow<StopReason?>,
        stepTimeoutMs: Long = STEP_TIMEOUT_MS, runCapMs: Long = RUN_CAP_MS,   // overridable for tests only
    ): RunResult
}
fun TempTarget.inUnit(unit: TempUnit): Temp            // Degrees(72) in CELSIUS -> Temp.Degrees(22.0f, CELSIUS)
```

Behaviour the tests pin (spec *Applying*):
- Order: MAX_AC / FRONT_DEFROST, TEMPERATURE (driver zone, then passenger if `features.dualZone` and it still differs), FAN, AIRFLOW, REAR_DEFROST, WHEEL_HEAT, DRIVER_SEAT, PASSENGER_SEAT.
- One press = check `stop`, `bus.send`, then wait up to `STEP_TIMEOUT_MS` for the state to differ from before (or `stop` to become non-null). Timeout → the item is skipped; the run continues.
- An item is skipped without pressing when it isn't `available(features)`, or when its current value can't be read: `Temp.Unavailable`, `Fan.Unavailable`, `SeatLevel.UNAVAILABLE`, or (for toggles and airflow) a signal never reported (`!state.has(signal)`). An airflow currently `NONE`/`UNKNOWN` is still pressed from.
- Stepped controls know the value each press should produce (temperature ±1 raw step with LO/HI ends as in `FakeVehicleBus.stepTemp`; fan +1/−1, or any `Fan.Level` when leaving AUTO; seats `OFF→HIGH→LOW→OFF`). Any other reported value → `stoppedBy = DRIVER`.
- `stop` non-null at any check → return at once with that reason. Whole run wrapped in `RUN_CAP_MS` → `TIMEOUT`.
- Celsius: `TempTarget.Degrees(f).inUnit(CELSIUS)` = `(f − 32) × 5 / 9` rounded to the nearest 0.5.

- [ ] **Step 1: Write the failing tests** (`runTest`; `FakeVehicleBus()` (baseline: AUTO on, 68/68 °F, `SYNC` 1 = zones independent) unless noted; `Features.allYes(VehicleCatalog.bundled()[2687350]!!.table)`; `stop = MutableStateFlow<StopReason?>(null)`)

```kotlin
`empty preset sends nothing`                                   // sent.isEmpty(), RunResult(emptySet(), emptySet(), null)
`an item already at target counts as applied with no press`    // fan Auto on the AUTO baseline -> applied {FAN}, nothing sent
`temperature steps both zones to target`                       // Degrees(72) -> tempLeft & tempRight Degrees(72f, FAHRENHEIT); 4 TEMP_L_UP + 4 TEMP_R_UP
`temperature to LO and HI`                                     // Lo: ends Temp.Lo; Hi: ends Temp.Hi
`celsius car lands on the converted setpoint`                  // RawStepBus(TEMP_UNIT 0, POWER 1, SYNC 1, TEMP_LEFT/RIGHT raw 40 = 20.0 C), Degrees(72) -> both Temp.Degrees(22.0f, CELSIUS)  [Review Focus 5]
`inUnit converts to the nearest half degree`                   // Degrees(72)->22.0, Degrees(84)->29.0, Degrees(60)->15.5 (CELSIUS); FAHRENHEIT unchanged; Lo/Hi -> Temp.Lo/Temp.Hi
`fan auto from manual`                                         // inject AUTO 0, WIND_LEVEL 2 -> autoOn true
`fan level from auto leaves auto then steps`                   // baseline AUTO, Level(5) -> fan == Fan.Level(5), autoOn false
`max ac turns on once`                                         // maxAcOn true, exactly one MAX_AC sent
`front defrost then temperature HI`                            // frontDefrostOn, tempLeft Hi
`seat heat low takes two presses`                              // SEAT_HEAT_L 0 -> LOW: two SEAT_HEAT_L sent, seatHeatL LOW
`seat cool high over heat`                                     // inject SEAT_HEAT_L 3; COOL_HIGH -> seatVentL HIGH, seatHeatL OFF
`airflow uses the direct setter`                               // airflow FEET -> one AIRFLOW_FEET
`unavailable command is skipped`                               // features without WHEEL_HEAT -> skipped == {WHEEL_HEAT}, nothing sent for it
`unreported signal is skipped without pressing`                // FakeVehicleBus(ClimateState.of(POWER to 1, AUTO to 0)) with temperature target -> skipped TEMPERATURE, no TEMP_* sent
`a control that never answers times out and the run continues` // DeafBus dropping REAR_DEFROST; rearDefrost + wheelHeat -> skipped {REAR_DEFROST}, wheelHeatOn true; virtual time advanced >= 1_500
`driver moving the stepped control elsewhere stops the run`    // DeafBus dropping TEMP_L_UP (so the runner is waiting); Degrees(80); inject TEMP_LEFT 66 at t=500 -> stoppedBy DRIVER; exactly one TEMP_L_UP sent
`stop flag stops a waiting press`                              // DeafBus dropping TEMP_L_UP; stop.value = ACC_OFF at t=500 -> stoppedBy ACC_OFF at currentTime 500
`run cap`                                                      // DeafBus dropping TEMP_L_*, FAN_*, WHEEL_HEAT; preset temperature + fan Level(5) (from manual) + wheelHeat; runCapMs = 2_000 -> stoppedBy TIMEOUT at currentTime 2_000
`never sends climate power`                                    // every test above: CLIMATE_POWER !in sent  (assert in a shared helper)
```

- [ ] **Step 2: Run** `./gradlew :bus:test --tests '*PresetRunnerTest*'`. Expected: compile failure.
- [ ] **Step 3: Implement `PresetRunner.apply`** and `TempTarget.inUnit`. The waiting primitive is `withTimeoutOrNull(STEP_TIMEOUT_MS) { combine(bus.state, stop) { s, r -> s to r }.first { (s, r) -> r != null || s != before } }`. Keep each item's logic a private function; no item logic in the public signature.
- [ ] **Step 4: Run** the same command, then `./gradlew :bus:test`. Expected: PASS.
- [ ] **Step 5: Commit** `bus: closed-loop preset runner`.

### Task 6: One start, end to end

**Files:**
- Create: `bus/src/main/kotlin/com/wk2/climate/bus/AutoClimateStart.kt`
- Test: `bus/src/test/kotlin/com/wk2/climate/bus/AutoClimateStartTest.kt`

**Interfaces:**
- Consumes: Tasks 1, 3, 5.
- Produces:
```kotlin
sealed interface Outcome {
    data object Disabled : Outcome                                  // both rules off: returns at once, no waiting
    data object NoOutsideTemp : Outcome
    data class NoRule(val outsideF: Int) : Outcome
    data class NothingToApply(val side: RuleSide) : Outcome         // no ticked item available on this car
    data class ClimateOff(val side: RuleSide) : Outcome             // includes no climate data / disconnected at decision time
    data class Applied(val side: RuleSide, val outsideF: Int, val applied: Set<PresetItem>, val skipped: Set<PresetItem>) : Outcome
    data class Stopped(val side: RuleSide?, val reason: StopReason) : Outcome
}
object AutoClimateStart {
    const val SETTLE_MS = 5_000L; const val OUTSIDE_WAIT_MS = 60_000L
    suspend fun run(bus: VehicleBus, features: Features, config: AutoClimateConfig, stop: StateFlow<StopReason?>): Outcome
}
```

Sequence: `Disabled` check → `delay(SETTLE_MS)` (racing `stop`) → wait for `OutsideTemp.outsideF(state[TEMP_OUT])` non-null up to `OUTSIDE_WAIT_MS` (racing `stop`) → `ruleFor` → available ticked items empty → `NothingToApply` → `connected && hasClimateData && powerOn` else `ClimateOff` → `PresetRunner.apply` → `Applied` or `Stopped`.

- [ ] **Step 1: Write the failing tests**

```kotlin
`both rules off returns Disabled without waiting`               // currentTime == 0
`hot day applies the hot preset`                                // TEMP_OUT = 0x10000000 or (1000+900) (90 F), hot on 80 maxAc -> Applied(HOT, 90, {MAX_AC}, {}), maxAcOn
`mild day is NoRule`                                            // 60 F, hot 80 / cold 40 -> NoRule(60)
`no outside reading within 60 s`                                // no TEMP_OUT -> NoOutsideTemp at currentTime == 65_000
`a late outside reading still decides`                          // inject TEMP_OUT at t=30_000 -> Applied
`climate off skips and never sends power`                       // POWER 0 -> ClimateOff(HOT); sent has no CLIMATE_POWER   [Review Focus 4]
`driver tap during settle stops before any press`               // stop = DRIVER at t=1_000 -> Stopped(null, DRIVER); sent.isEmpty()   [Review Focus 3]
`nothing available on this car`                                 // preset only wheelHeat, features without WHEEL_HEAT -> NothingToApply(HOT)
```

- [ ] **Step 2: Run** `./gradlew :bus:test --tests '*AutoClimateStartTest*'`. Expected: compile failure.
- [ ] **Step 3: Implement `AutoClimateStart.run`.**
- [ ] **Step 4: Run** `./gradlew :bus:test`. Expected: PASS.
- [ ] **Step 5: Commit** `bus: run auto climate for one start`.

### Task 7: Store and service wiring

**Files:**
- Create: `app/src/main/kotlin/com/wk2/climate/app/AutoClimateStore.kt`
- Modify: `app/src/main/kotlin/com/wk2/climate/app/ClimateBarService.kt`; `app/src/main/res/values/strings.xml`

**Interfaces:**
- Consumes: Tasks 2, 4, 6.
- Produces: `class AutoClimateStore(context: Context) { val config: StateFlow<AutoClimateConfig>; fun update(change: (AutoClimateConfig) -> AutoClimateConfig) }` — prefs file `auto_climate`, key `config`, value `AutoClimateCodec.encode`, `commit()`, listener held in a field (same shape as `ThemeStore`).

No JVM test (Android-only; the codec is tested in Task 4), as ruled for `ThemeStore`.

- [ ] **Step 1: `AutoClimateStore`.**
- [ ] **Step 2: Driver-touch wrapper.** `private fun driverSend(command: Command)`: if `command.module == Signal.MODULE_CANBUS`, set the active run's stop flow to `StopReason.DRIVER`; then `bus.send(command)`. Use it at the four UI call sites (bar `onCommand`, seat `Direct` slot send in `onSeatButton`, seat menu `onCommand`, panel `onCommand`).
- [ ] **Step 3: `followAutoClimate()`**, launched in `onServiceConnected`'s scope next to `followVehicle()`. Creates `StartDetector(SystemClock.elapsedRealtime())`; collects `bus.state.map { it.accOn }.distinctUntilChanged().filterNotNull()`; logs every change (`"ACC on"`/`"ACC off"`); on off sets the active stop flow to `ACC_OFF`; when `onAcc` returns true (log why: "start: ACC 0->1" or "start: fresh boot, uptime Ns"), cancels any previous run job and launches a child job with a new `MutableStateFlow<StopReason?>(null)` that runs `AutoClimateStart.run(bus, readyFeatures() ?: return, autoStore.config.value, stop)`, logs the outcome, and toasts it. A collector on `bus.connected` sets `DISCONNECTED` when it goes false. Log if `features` is not ready at start ("start ignored: vehicle not ready").
- [ ] **Step 4: Toasts.** `Toast.makeText(this, text, Toast.LENGTH_LONG).show()` on the main dispatcher. Strings:
  - `auto_applied` "%1$s preset applied (%2$d°F outside)"
  - `auto_applied_skipped` "%1$s preset applied (%2$d°F outside), %3$d skipped"
  - `auto_stopped_driver` "Auto climate stopped: you took over"
  - `auto_stopped` "Auto climate stopped"
  - `auto_skipped_climate_off` "Auto climate skipped: climate is off"
  - `auto_skipped_no_outside` "Auto climate skipped: no outside temperature"
  - `auto_side_hot` "Hot-day", `auto_side_cold` "Cold-day"
  - `Disabled`, `NoRule`, `NothingToApply`: no toast, log only.
- [ ] **Step 5: Run** `./gradlew assembleDebug testDebugUnitTest`. Expected: BUILD SUCCESSFUL.
- [ ] **Step 6: Commit** `app: run auto climate on each start`.

### Task 8: Setup section and preset editor

**Files:**
- Modify: `app/src/main/kotlin/com/wk2/climate/app/SetupActivity.kt`; `app/src/main/res/values/strings.xml`; `README.md`

**Interfaces:**
- Consumes: `AutoClimateStore` (Task 7), Task 3 config functions and `PresetItem.available` / `Preset.ownedBy` / `SeatTarget.available`.

No JVM test (Compose screen in `:app`); verified by build and on the head unit.

- [ ] **Step 1: Scroll.** The Ready branch's content becomes scrollable (`verticalScroll` on a column of its own; keep the outer `Arrangement.Center` for the other states).
- [ ] **Step 2: Section.** Under `ThemeRow`: `Mono(setup_auto_title)` "AUTO CLIMATE AT START", hint `setup_auto_hint` "Sets the climate once each time the truck starts, by the outside temperature.", then one `AutoRuleRow` per side (HOT then COLD): `SwitchRow` (`setup_auto_hot` "When it's hotter than", `setup_auto_cold` "When it's colder than"); a stepper "− 80°F +" with both buttons at `Dimens.minTarget`, each disabled at the end of `config.range(side)`, writing via `withThreshold`; a summary line (ticked item labels joined by " · ", or `setup_auto_nothing` "Nothing chosen"); an EDIT button (`setup_auto_edit`). Toggling the switch uses `withEnabled`; a returned `Nudge` shows `setup_auto_nudged` "Moved to %1$d°F so the two rules don't overlap." under that row until the next change.
- [ ] **Step 3: Editor page.** Activity-local `var editing by remember { mutableStateOf<RuleSide?>(null) }`; non-null shows the editor instead of the ready page, and BACK (`OnBackPressedDispatcher`) returns. Title `setup_auto_edit_hot` "Hot-day preset" / `setup_auto_edit_cold` "Cold-day preset". One row per `PresetItem` with `available(features)`, in declaration order: a tick plus a value control — temperature stepper (LO, 60..84, HI); fan segmented (AUTO, 1–7; AUTO only if `AUTO` available); airflow segmented (4 modes); seats segmented over `SeatTarget.available` entries; macros/toggles are tick only. A row with `ownedBy(item) != null` is greyed with `setup_auto_owned` "%1$s sets this." Every change writes `withPreset(side, …)` immediately. Item labels: `setup_auto_item_*` ("Temperature", "Fan", "Airflow", "Max A/C", "Front defrost", "Rear defrost", "Driver seat", "Passenger seat", "Heated wheel").
- [ ] **Step 4: README.** Setup-screen paragraph mentions auto climate at start; update the test count line to the numbers the suite prints.
- [ ] **Step 5: Run** `./gradlew assembleDebug testDebugUnitTest`. Expected: BUILD SUCCESSFUL.
- [ ] **Step 6: Commit** `setup: auto climate at start, with a preset editor`.

---

## After the plan (owner, on the truck)

The spec's *First-build vehicle checks* 1–6, from the service log (`adb logcat -s ClimateBarService`). Remote start (check 4) is still unobserved: if ACC stays 0 during a remote start, the spec's amendment (a screen-on input to `StartDetector`) is a follow-up change, not part of this plan.
