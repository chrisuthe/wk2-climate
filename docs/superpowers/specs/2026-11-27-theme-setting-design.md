# Theme setting — design

**Status:** approved 2026-11-27; released in v0.3.0 (PR #11).

## Intent

The bar, panel and seat menu switch day/night on the vehicle's `ILLUMINATION`
signal: headlights off is DAY, on is NIGHT, unreported is NIGHT. The owner wants
to be able to override that from the setup screen: **AUTO** (today's
behaviour), **LIGHT** (always DAY) or **DARK** (always NIGHT).

## Goals / non-goals

- Goal: a three-way theme control on the ready-state setup screen, saved as it
  is tapped, followed live by the bar, the panel and both seat menus.
- Non-goal: theming the setup screen itself. It stays NIGHT.
- Anti-goal: forcing a theme by synthesising an `ILLUMINATION` value into
  vehicle state. Bus state stays exactly what the car reported.

## Approaches

1. **Pass the palette in (chosen).** `ClimateBar` and `ClimatePanel` take a
   `palette` parameter, as `SeatMenu` already does; the service resolves it once
   from the mode and `state.isNight`.
2. Rewrite `isNight` in the state handed to the UI. Rejected: it fakes a vehicle
   reading, which the codebase explicitly refuses to do (`Palette.forNight`).
3. A `CompositionLocal` for the palette. Rejected: implicit, and the codebase
   passes `palette` explicitly everywhere else.

## Design

- `:design` — `enum class ThemeMode { AUTO, LIGHT, DARK }` and
  `Palette.forMode(mode, isNight)`; AUTO delegates to `forNight`. Unit-tested.
- `:app` — `ThemeStore`: one SharedPreferences key in its own file, a
  `StateFlow<ThemeMode>`, change listener, same shape as `VehicleStore`. Not in
  `VehicleStore`, because the theme is not per-car.
- `:ui` — `ClimateBar` and `ClimatePanel` gain a `palette` parameter and stop
  computing it.
- `ClimateBarService` — collects the theme and passes
  `Palette.forMode(theme, state.isNight)` to the bar, panel and seat menu.
- `HarnessActivity` and the setup preview pass a palette explicitly
  (`forNight` / the setup screen's NIGHT).
- `SetupActivity` — below the feature switches, a `THEME` label and a segmented
  row `AUTO | LIGHT | DARK`, 96dp tall, selected segment in accent.

## Left to the builder

Exact copy, the segmented control's styling within the existing tokens.
