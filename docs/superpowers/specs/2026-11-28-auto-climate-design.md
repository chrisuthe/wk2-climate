# Auto climate at start — design

**Status:** approved 2026-11-28; released in v0.3.0 (PR #11). The first-build vehicle checks below are still open.

## Intent

When the truck starts, by key or by remote start, the owner wants the cabin
set up for the weather without touching anything: Max A/C on a hot day,
front defrost and heated seats on a cold one. The setup screen gets an
**AUTO CLIMATE AT START** section with two rules:

- **When it's hotter than** a threshold: apply the *hot* preset.
- **When it's colder than** a threshold: apply the *cold* preset.

Between the two thresholds nothing happens. Each preset is "only what you
tick": the owner picks the few controls that matter and everything else is
left exactly as the car has it.

## Goals

- Fire once on every start: a key start, a remote start, and a restart after
  a short stop (a fuel stop) all count.
- Decide on the outside temperature the truck reports (`U_TEMP_OUT`).
- Two rules, each with an on/off switch, a threshold in °F and a preset.
- Validation so the rules can never overlap: with both on, the hot threshold
  is always at least 1°F above the cold one.
- Presets offer only controls this car has (`Features.has`).
- Apply by pressing the same commands a driver would, checking the car's
  reported state after each press, so the result is what the car reports
  rather than what we hoped we sent.

## Non-goals

- Cabin temperature. There is no cabin reading on the bus the head unit can
  see (settled 2026-11-28, see *Evidence*). The trigger reads through one
  `temperature reading` seam so an OBD-dongle source (HVAC module DID
  `0xD01E` on `0x783/0x503`, unverified on the WK2) can be added later
  without touching the rules, the presets or the UI.
- Running climate while the truck is off, scheduling, or re-applying during
  a drive. One decision per start.
- Rear-zone controls in presets. The WK2 has no rear zone.
- A °C setup screen. Thresholds and preset temperatures are entered and
  shown in °F. The car's display unit doesn't matter: both readings and
  setpoints are converted (see *Units*).

## Anti-goals (would make this a failure even if it works)

- **Fighting the driver.** If the driver changes the climate while a preset
  is being applied, applying stops at once and nothing is retried. Two
  detectors, both in the design below: any climate command from our own bar,
  panel or seat menu; and, for changes made anywhere else (the factory
  `com.syu.air` screen), the control being stepped moving *away* from its
  target.
- **Firing mid-drive.** A service restart in the middle of a drive (an app
  update, a crash) must not count as a start.
- **Guessing state.** Every press is decided from the car's reported state.
  Nothing is synthesised into `ClimateState`; a control whose state the car
  has not reported is skipped, not pressed blind.
- **Leaving the climate system off or half-set silently.** The preset never
  sends `CLIMATE_POWER`. A run that stops early says so.

## Evidence the design rests on

Captured on the truck 2026-11-27/28 (two natural sleep/wake cycles, plus a
key start):

- **ACC is on MAIN, `U_ACC_ON` = code 50** (`7870-Projects/data/U_MAIN_table.txt`).
  `com.syu.ms` flips it and other processes react within milliseconds.
- **Key off:** ACC goes 0, the screen stays on for about 5 minutes, then
  `com.syu.ms` puts the unit to sleep. **Start:** the unit wakes
  (`WAKE_REASON_POWER_BUTTON`) in the same millisecond ACC goes 1.
- So a stop under ~5 minutes never turns the screen off; **ACC 0→1 is the
  only signal that catches every start.**
- Our process survived both sleeps and was never force-stopped.
- The unit sometimes cold-boots instead of waking (uptime 6 min after one
  start on 2026-11-27). Then the service starts fresh with ACC already 1.
- Remote start turns the screen on (owner). ACC during remote start is
  assumed 1, not yet observed.
- Not yet proven: that our own MAIN registration receives code 50. We have
  never registered it. The first build logs every ACC change to prove it.

Cabin temperature, settled the same day: the decoder box's messages for car
374 (`com.syu.ms` handler `k0.ec`) were decompiled and read live. The A/C
message `0x21` carries flags, fan, both setpoints and seat levels, nothing
else; the box resends everything it has on a `0x90` request, and no message
carries a cabin value.

## Approaches

**Detecting a start**

1. **ACC 0→1, plus a fresh boot (chosen).** Covers wake, fuel stops and cold
   boots. Needs code 50 registered and one guard against a mid-drive
   restart.
2. Screen on (`ACTION_SCREEN_ON`). Rejected: misses every stop shorter than
   ~5 minutes, which the owner explicitly wants to count.
3. Boot only. Rejected: the unit usually sleeps and wakes rather than boots.

**Applying a preset**

1. **Closed loop (chosen).** For each ticked control: read state, send one
   command, wait for the car to report the change, repeat until it matches.
   Robust to the toggle/cycle/macro behaviour (seat heat cycles `0→3→1→0`,
   AUTO and the macros move the fan and airflow).
2. Open loop: compute a fixed command list and send it with delays.
   Rejected: one dropped or reordered command and every later toggle is
   inverted, with no way to notice.

## Design

### `:bus` — pure logic, tested with `FakeVehicleBus` and virtual time

**`Signal.ACC_ON(0, 50)`.** Registered with everything else. It joins
`missingSignals` like any other signal, so `RefreshRetry` nags for it on
connect. Whether re-registration makes the vendor push it is one of the
first-build checks.

**Units.** Everything inside the feature is °F.

- *Outside temperature* gets one decoder in `:bus`, `outsideF(raw: Int?): Int?`,
  replacing `ClimateBarService.outsideF` (the panel header uses it too).
  From the vendor's parser for car 374 (`k0.ec`, message `0x27`, verified in
  code, not yet on the vehicle in °C mode): `raw == 0` or null is no
  reading; **bit 28 is the unit flag, not a validity flag**; the low 16 bits
  minus 1000 are tenths of a degree in that unit. So bit 28 set gives
  `(low16 − 1000) / 10` °F, and bit 28 clear gives `(low16 − 1000) / 10` °C,
  converted to °F and rounded. The existing window check (`OUTSIDE_F_MIN..MAX`)
  stays. The old comment in `ClimateBarService` calling bit 28 "validity" is
  corrected.
- *Setpoints* are already decoded per unit by `Temp.from`. A preset target in
  °F is converted for a car in °C to the nearest 0.5 °C step, which is what
  `TEMP_*_UP/DOWN` move by in Celsius. LO and HI are unit-free.

**Start detection: `StartDetector`.** Pure, with an injected clock, in the
style of `SeatMenuLatch`.

- Inputs: each reported ACC value, and the device uptime when the service
  connected.
- A start is reported when ACC goes from 0 to 1.
- A start is also reported on the first ACC=1 after service start **only if**
  device uptime at connect was under `BOOT_WINDOW` (3 minutes, my call: the
  service binds within about a minute of boot on this unit). That's the
  cold-boot case. Later than that, a first ACC=1 is a mid-drive restart and
  is ignored.
- If ACC is never reported at all, nothing fires. The feature logs it and
  stays quiet rather than guessing.
- ACC 1→0 cancels a run in progress.

**The rules: `AutoClimateConfig`.**

```
AutoClimateConfig(hot: Rule, cold: Rule)
Rule(enabled: Boolean, thresholdF: Int, preset: Preset)
```

- Thresholds are whole °F, **−30..120** (my call: the owner's truck sees
  sub-zero winters, so the range goes below 0). Defaults: hot 80, cold 40,
  both off, empty presets.
- `ruleFor(config, outsideF): Rule?` returns the hot rule when it's enabled
  and `outsideF > hot.thresholdF`, the cold rule when it's enabled and
  `outsideF < cold.thresholdF`, otherwise null. Strict comparisons: "hotter
  than 80" does not fire at 80.
- Validation, all pure functions, tested:
  - with both rules on, `hot.thresholdF >= cold.thresholdF + 1`, always;
  - the hot stepper's minimum is `cold + 1` when cold is on, the cold
    stepper's maximum is `hot − 1` when hot is on, so an overlap can't be
    entered;
  - turning a rule on when its saved threshold would overlap moves *that
    rule's* threshold to the nearest valid value and returns a note for the
    UI ("Moved to 41°F so it stays above the cold rule");
  - a rule that's off keeps its threshold and preset untouched;
  - thresholds clamp to −30..120.

**Presets: `Preset`.** Every field is optional: null means "leave as is".

| Item | Values | Command(s) |
|---|---|---|
| Temperature (both zones) | LO, 60..84 °F, HI | `TEMP_L_*`, `TEMP_R_*` |
| Fan | AUTO, 1..7 | `AUTO`, `FAN_UP/DOWN` |
| Airflow | face, face+feet, feet, feet+glass | `AIRFLOW_*` (direct) |
| Max A/C | on | `MAX_AC` |
| Front defrost | on | `FRONT_DEFROST` |
| Rear defrost | on | `REAR_DEFROST` |
| Driver seat | heat low/high, cool low/high | `SEAT_HEAT_L`, `SEAT_VENT_L` |
| Passenger seat | heat low/high, cool low/high | `SEAT_HEAT_R`, `SEAT_VENT_R` |
| Heated wheel | on | `WHEEL_HEAT` |

The macros own other controls, so a preset can't ask for both:

- **Max A/C** owns temperature, fan and airflow (it drives LO, fan 7, face).
  Ticking it clears and greys those three.
- **Front defrost** owns fan and airflow (fan 6, glass). Ticking it clears
  and greys those two. Temperature stays available, so "defrost at HI" works.
- **Max A/C and front defrost** exclude each other; the car toggles one off
  when the other turns on.
- **Fan AUTO** owns airflow, so it greys airflow.
- **Seat heat and seat cool** are one choice per seat, because the car makes
  them mutually exclusive.

`Preset.normalised()` enforces these rules, so a hand-edited or stale saved
preset is fixed on load, not trusted.

**Applying: `PresetRunner`.** A suspend function over `VehicleBus` with an
injected clock, like `RefreshRetry`.

- **Order** (macros first, because they move other controls):
  1. Max A/C or front defrost, to on.
  2. Temperature: driver zone, then passenger zone if it differs (on a
     synced car the driver change already moves both).
  3. Fan: AUTO to on, or exit AUTO and step to the level.
  4. Airflow: one direct setter.
  5. Rear defrost, heated wheel: toggle to on.
  6. Seats: cycle heat or cool to the target level.
- **Each step:** read the derived state, send one command if it doesn't
  match, then wait up to `STEP_TIMEOUT` (1.5 s, my call) for the state to
  change. Steps that need several presses (temperature, fan, seat cycles)
  repeat this, with a cap of 30 presses per step.
- **A step is skipped, not forced,** when its signal is unreported or reads
  as unavailable (`Temp.Unavailable`, `Fan.Unavailable`,
  `SeatLevel.UNAVAILABLE`), when the command isn't in `Features`, or when it
  times out. The run carries on with the next step.
- **The run stops** on driver touch, ACC off, bus disconnect, or an overall
  cap of 45 s (my call).
- **Driver change outside our UI** (my call): during a step, the runner knows
  which value its press should move a stepped control to (temperature, fan
  level, seat cycle). If the reported value lands anywhere else, that's the
  driver, and the run stops with "you took over". A toggle step ends the
  moment it reaches its target, so it has nothing to judge. Side effects of
  the macros on *other* controls are not judged; only the control currently
  being stepped is.
- It returns an `Outcome`: done, done with some steps skipped (which ones),
  stopped (why), or nothing to do.

**Preconditions, checked before the run starts:**

- The bus is connected and `hasClimateData` is true.
- Climate power is on. If the car reports climate off, the run is skipped
  and says so; it never turns the system on.
- Outside temperature is valid. The runner waits up to 60 s after the start
  for `outsideF` to become non-null (on a cold boot it can arrive late), and
  skips with a note if it never does.
- A short settle of 5 s after the start before deciding (my call), so the
  wake burst of frames from the box has landed.

Note on staleness: the outside reading at start can still be the value from
the last drive, because the vendor caches it and the bus only emits changes.
That's accepted. It's the same number the truck shows on its own display at
that moment, and a heat-soaked reading after a short stop errs toward the
hot rule, which suits summer.

### `:app`

**`AutoClimateStore`.** Shaped like `ThemeStore`: its own SharedPreferences
file (`auto_climate`), a `StateFlow<AutoClimateConfig>`, a change listener
held in a field, `commit()` on write. The config is stored as one JSON
string; unknown or invalid content reads as the defaults. It is head-unit
wide, not per car: items the car lacks are hidden in the editor and skipped
at apply time.

**`ClimateBarService`.**

- Feeds ACC values and the connect-time uptime
  (`SystemClock.elapsedRealtime()`) into `StartDetector`, on the
  connection's scope.
- On a start, runs the decision and `PresetRunner` in a child coroutine,
  cancelled on ACC off, disconnect or teardown.
- Every `bus.send` that comes from the bar, panel or seat menu goes through
  one wrapper that also cancels a run in progress. That's the driver-touch
  abort. Only climate commands (module 7) cancel (my call): volume, HOME,
  BACK and opening the panel or a seat menu do not.
- Logs, under the existing tag: every ACC change, each start and why it
  counted, the decision (outside °F, which rule or none), each step's result,
  and the outcome.

**Feedback.** A short `Toast` from the service when a run finishes, for
example "Cold-start preset applied", "Cold-start preset: 2 items skipped",
"Auto climate stopped: you took over". Nothing is shown when no rule matched.
(My call: a toast needs no new window and no bar layout change.)

**`SetupActivity`.**

- The ready page gets a scroll, since it no longer fits a 1920-tall screen
  once this section is added.
- Under THEME: `AUTO CLIMATE AT START` and a one-line hint ("Sets the climate
  once each time the truck starts, by the outside temperature.").
- Two rows, HOT then COLD. Each has:
  - the enable switch (the existing `SwitchRow` style);
  - a threshold stepper, "Hotter than 80°F" / "Colder than 40°F", using
    −/+ buttons at `Dimens.minTarget`, clamped as above;
  - a one-line summary of the ticked items ("Max A/C · Driver seat cool
    high") or "Nothing chosen";
  - an EDIT button.
- A validation note under a row when enabling moved its threshold.

**Preset editor.** A full page inside `SetupActivity` (an activity-local
screen state, so BACK returns to the ready page). One row per item the car
has, in the table's order. Each row has a tick and its value control:
segmented choices for fan, airflow and seats, a stepper for temperature.
Greyed rows say why ("Max A/C sets this"). Changes save as they're made, as
the rest of the setup screen does.

### Strings

New strings in `app/src/main/res/values/strings.xml`, named `setup_auto_*`.
Exact copy is left to the builder within the voice of the existing setup
strings.

## First-build vehicle checks

These can't be proven off the truck. The first build logs enough to settle
each, and the plan must leave room to adjust after them:

1. Our MAIN registration receives `U_ACC_ON` changes on key off and key on.
2. A fuel-stop restart (off and back on inside a minute) produces 1→0→1.
3. A cold boot fires exactly once, and a service restart mid-drive does not
   fire.
4. A remote start reports ACC=1 and the HVAC accepts commands during it.
   Being checked before planning (owner remote-starts the truck on Wi-Fi and
   the head unit's log is read). If ACC stays 0 during remote start, this
   design is amended before the plan is written: `StartDetector` gains a
   screen-on input that counts as a start only while ACC is 0, and a later
   ACC 0→1 in the same session does not fire again.
5. Each preset item reaches its target on the WK2, with the step timeout and
   press caps holding.
6. Optional: with the truck's display switched to °C, outside temperature
   decodes to the same °F value, and a preset temperature lands on the
   matching °C setpoint.

## Left to the builder

- Class and file names beyond those named here, and the JSON shape.
- Exact copy, the stepper's hold-to-repeat behaviour, and the editor's layout
  within the existing `Dimens`, `Palette` and `Type` tokens.
- How the service's child coroutine is structured, within: one run at a
  time, cancelled by the conditions above.
- README and test-count updates.
