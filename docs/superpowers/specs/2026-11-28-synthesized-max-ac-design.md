# Synthesized MAX A/C — design

**Status:** implemented on `feat/auto-climate` (plan: `../plans/2026-11-28-synthesized-max-ac.md`); not yet tried on a vehicle.
**Builds on:** `2026-10-26-multi-vehicle-design.md` §8 (the behaviour, approved
2026-10-26) and `2026-11-28-auto-climate-design.md` (the closed-loop runner).
**Prompted by:** [#10](https://github.com/chrisuthe/wk2-climate/issues/10), a
2019 Cherokee (KL) owner for whom everything works except MAX A/C.

## Intent

Cars whose profile has no native MAX A/C command (the Cherokee KL and the other
56 Wrangler-class ids) get a MAX A/C tile anyway. Pressing it drives the car to
MAX with ordinary commands; pressing it again puts everything back.

## What it does (from §8, unchanged)

- **Engage:** fan to maximum, airflow to FACE (if the car has the direct
  airflow setters), A/C on, both temperatures to LO, recirculation on. Each step
  is driven from live state.
- **Press again:** restore exactly the prior AUTO, fan level, airflow, A/C,
  recirculation and both temperatures.
- **Leaving MAX ends it without restoring:** once the sequence has settled, if
  any value MAX set is reported off its target, MAX ends and the snapshot is
  dropped.
- **The snapshot survives a restart.** On start, if the car no longer reports
  the MAX targets, it is dropped rather than restored.
- **The tile lights from our own state**, since the car has no MAX reading to
  drive it.
- **The WK2 is unchanged:** it keeps its native command.

## Approach

Built on `feat/auto-climate` (owner, 2026-11-28), because its `PresetRunner`
already does "drive these controls to these values, confirming each press".

1. **The engine gets raw targets (my call).** `PresetRunner`'s step functions
   become a small internal engine that drives a control *to* a value in either
   direction: a toggle on or off, a zone to an exact raw setpoint, the fan to a
   level 0–7 or AUTO, the airflow to a mode. `PresetRunner.apply` keeps its
   API and tests, and maps a `Preset` onto the engine. MAX and its restore are
   two more callers. Restore needs off-direction toggles and exact raw
   setpoints (a °C car's half degrees, fan 0), which `Preset` can't express.
2. **One capability, three kinds (my call).** `Features.maxAc` is `NATIVE`
   (the table has `MAX_AC`), `SYNTHESIZED` (no `MAX_AC`, but A/C and both fan
   steps), or `NONE`. The panel's MODE row shows the MAX tile for `NATIVE` or
   `SYNTHESIZED`.
3. **The service owns the press.** A MAX tap on a `SYNTHESIZED` car never
   reaches the bus: `ClimateBarService` engages or restores instead. Any other
   climate tap stops an engage or restore in progress, the same driver-touch
   rule as auto climate.

## Design

### `:bus`

- `MaxAcKind { NATIVE, SYNTHESIZED, NONE }` and `Features.maxAc`.
- `MaxSnapshot(auto, fan raw, airflow, ac, recirc, temp left raw, temp right
  raw)`, taken from `ClimateState`, with a text codec like `AutoClimateCodec`.
  A value the car never reported is left unset and is not restored.
- `SynthMaxAc`:
  - `engage(bus, features, stop): MaxSnapshot?` takes the snapshot first, then
    drives the MAX targets. Order: A/C, recirc, fan 7, FACE, both zones to LO.
    The fan step goes as high as the car goes: a step that stops changing
    counts as its limit.
  - `restore(bus, features, snapshot, stop)`: AUTO first, then, if AUTO was
    off, fan and airflow, then A/C, recirc, and both zones.
  - `stillAtMax(state, features): Boolean` is the exit rule, in one place: does
    the car still report every target MAX set?
- All of it tested with `FakeVehicleBus` and virtual time. That covers engage,
  restore, exit on a changed value, a dropped snapshot on start, a car without
  airflow setters, and a °C car's exact setpoints.

### `:app`

- `MaxAcStore`: SharedPreferences `max_ac`, holding the snapshot or nothing,
  shaped like `ThemeStore`.
- `ClimateBarService`:
  - A MAX tap on a synthesized car: no snapshot means engage, a snapshot means
    restore. One run at a time, in the connection's scope, with a stop flow
    like auto climate's.
  - After a run settles, a collector checks `stillAtMax` on every state
    change; false drops the snapshot. On connect, a stored snapshot with
    `stillAtMax` false is dropped.
  - The panel gets `maxAcActive` for the tile: the snapshot exists, on a
    synthesized car.
  - Logs each engage, restore and drop, with the reason.
- **A debug switch for the WK2 (my call):** an adb broadcast,
  `com.android.wk2climate.SYNTH_MAX --ez on true|false`, guarded by
  `android.permission.DUMP` as the probe's receivers are. It treats the WK2 as
  `SYNTHESIZED` until the service restarts. It is never persisted and has no
  UI. It is the only way to try this on the truck, since the WK2 has the native
  command.

### `:ui`

- `modeRows` shows `MAX_AC` when `features.maxAc != NONE`.
- `ClimatePanel` and `PanelMode` take `maxAcActive: Boolean?`: null means use
  `state.maxAcOn` (native), otherwise light the tile from it.

## Non-goals

- **Auto-climate presets on synthesized cars (my call).** The preset editor's
  Max A/C item stays native-only for now. A preset MAX would need its own
  snapshot, and its own answer to "what does pressing the tile do after a
  preset engaged MAX". That's a follow-up if the KL owner asks.
- Synthesized max defrost or other composites (§8).

## Checks

- Unit tests as above, and the full suite green.
- On the WK2 with the debug switch: engage, restore, exit by touching the fan,
  and a restart mid-MAX.
- The KL owner's report on #10 after a pre-release.

## Docs

The wiki's Supported Vehicles "What differs" note on MAX A/C, the KL rows'
footnote, and the README.
