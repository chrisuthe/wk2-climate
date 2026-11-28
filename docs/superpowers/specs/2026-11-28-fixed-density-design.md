# Fixed-size bar under "Smallest width" — design

**Status:** approved 2026-11-28 (owner: "pin the density and we'll see what feedback we get"); released in v0.3.0 (PR #11). The truck check below is still open.
**Prompted by:** [#10](https://github.com/chrisuthe/wk2-climate/issues/10): an owner raises
Android's developer setting *Smallest width* so other apps get bigger, and the climate
controls skew.

## Intent

Our windows look exactly as they do today whatever *Smallest width* (or the system font
size) is set to. Other apps still grow; ours don't.

## What was found (emulator `wk2_panel`, 1080 × 1920, 160 dpi, 2026-11-28)

- Everything we draw is in dp at the system's current density. At 216 dpi
  (*Smallest width* 800 dp) the 1080 × 227 bar is 1.35× too big: the passenger seat,
  volume and part of the passenger temperature fall off the right edge.
- Drawing the bar's composition with `LocalDensity` set to the device's built-in
  density (`DisplayMetrics.DENSITY_DEVICE_STABLE`) makes it pixel-identical to today at
  216 and 280 dpi (throwaway spike in the harness).
- Android's navigation-bar area grows with the setting (32 px → 43 px on the emulator),
  so on the head unit the 227 px bar area becomes about 306 px.

## Approaches

1. **Ignore the setting for our windows (chosen by the owner).** Fixed density for the
   bar, the climate window and the seat menus; cover whatever height the bar area grows
   to.
2. A scaling option. Rejected: a taller, same-width area can't hold 1080 × 227 without
   squashing or cropping.

## Design

- **One fixed density**, `DENSITY_DEVICE_STABLE / 160` with font scale 1 (my call: a
  bigger system font would overflow the bar's fixed tiles just the same). Every overlay's
  composition gets it through `LocalDensity`, and every pixel size the service computes
  (bar height, seat menu size and position) uses it.
- **The bar window covers the whole bar area:** its height is the larger of the design
  height (227 at the fixed density) and the framework's `navigation_bar_height` at the
  current density. The bar is drawn at its design size at the bottom of that window; any
  extra height above it is plain bar surface, which takes touches so nothing of the
  factory bar can be hit. A bar area *smaller* than the design (other hardware) still
  gets the design height and the existing warning.
- **The seat menus** sit above the bar window, wherever its top now is.
- **The climate window** is unchanged: it already fills the app area Android reports,
  which shrinks with the setting, and it scrolls if its content doesn't fit.
- The setup screen is an ordinary activity and scales like any app.

## Checks

- Unit tests for the density and the window-height rule.
- On the truck: `adb shell wm density 216`, then the bar, the climate window and a seat
  menu look and work as before with nothing of the factory bar showing; then
  `adb shell wm density reset`.
- Feedback from the #10 owner.
