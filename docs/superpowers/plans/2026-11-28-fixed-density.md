# Fixed-Size Bar Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The bar, climate window and seat menus keep their exact size whatever Android's *Smallest width* or font size is set to.

**Architecture:** A pure helper in `:ui` gives the fixed `Density` and the bar window's height rule. `ComposeOverlayHost` provides that density to every overlay's composition, and `ClimateBarService` uses it for every pixel size it computes; the bar sits at the bottom of a window that covers the whole navigation-bar area.

**Tech Stack:** Kotlin, Jetpack Compose, JUnit 4.

**Spec:** `docs/superpowers/specs/2026-11-28-fixed-density-design.md`

## Global Constraints

- Branch `feat/auto-climate`. Commits never mention Claude, AI or any model; no `Co-Authored-By`. Never stage `gradle.properties`.
- Fixed density = `DisplayMetrics.DENSITY_DEVICE_STABLE / 160f`, font scale `1f`.
- Bar window height = max(design height at the fixed density, `navigation_bar_height` px at the current density); the bar at the bottom; extra height is bar surface and takes touches.
- At the default setting everything must be pixel-identical to today (227 px bar, same seat-menu placement).

## Review Focus

1. **Default setting on the WK2:** nav bar 227 px, design 227 px → window 227 px, nothing moves. Test in Task 1.
2. **Hardware with a smaller nav-bar dimen (emulator 32 px):** window stays at the design height. Test in Task 1.
3. **No `navigation_bar_height` resource at all:** design height. Test in Task 1.
4. **The extra band above the bar** must consume touches (no tap reaches the factory bar under it) — the band is part of our window, so it does; check on the truck.
5. **The seat menu** must sit on top of the taller bar window, not over the band. Covered by Task 2 using the same height function; check on the truck.

---

### Task 1: The fixed density and the window-height rule

**Files:**
- Create: `ui/src/main/kotlin/com/wk2/climate/ui/OverlayDensity.kt`
- Test: `ui/src/test/kotlin/com/wk2/climate/ui/OverlayDensityTest.kt`

**Interfaces:**
- Produces: `object OverlayDensity { fun fixed(stableDpi: Int): Density; fun barWindowHeightPx(designPx: Int, navBarPx: Int?): Int }`

- [ ] **Step 1: Write the failing tests**

```kotlin
`fixed density ignores the user's setting`   // fixed(160) == Density(1f, 1f); fixed(240).density == 1.5f; fixed(240).fontScale == 1f
`the default WK2 window is the design height` // barWindowHeightPx(227, 227) == 227
`a taller bar area is covered`                // barWindowHeightPx(227, 306) == 306
`a smaller or missing bar area keeps the design height` // (227, 32) == 227; (227, null) == 227; (227, 0) == 227
```

- [ ] **Step 2: Run** `./gradlew :ui:testDebugUnitTest --tests '*OverlayDensityTest*'`. Expected: compile failure.
- [ ] **Step 3: Implement** with a KDoc citing the spec and the emulator measurements.
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `ui: a fixed overlay density and the bar window's height rule`.

### Task 2: Use it in the overlays and the service

**Files:**
- Modify: `app/src/main/kotlin/com/wk2/climate/app/ComposeOverlayHost.kt` (`show` wraps `content` in `CompositionLocalProvider(LocalDensity provides …)`); `ClimateBarService.kt` (`designBarHeightPx`, seat-menu params, `barWindowParams`, `BarContent`, `warnIfNavInsetDisagrees`, logs); `README.md`

No JVM test (Android-only); Task 1 covers the rule.

- [ ] **Step 1:** `ComposeOverlayHost` takes the density (constructor parameter `density: Density`, built once in the service from `DisplayMetrics.DENSITY_DEVICE_STABLE`) and provides it to `content`.
- [ ] **Step 2:** In the service, one `private val fixedDensity` and `private fun px(dp: Dp): Int` using it; `designBarHeightPx`, the seat menu's width/height/x use it. `private fun barWindowHeightPx()` = `OverlayDensity.barWindowHeightPx(designBarHeightPx(), navBarHeightPx())`, where `navBarHeightPx()` reads `navigation_bar_height` (null when absent). `barWindowParams` and the seat menu's `top` use `barWindowHeightPx()`.
- [ ] **Step 3:** `BarContent` draws `ClimateBar` inside a `Box(Modifier.fillMaxSize().background(palette.surface), contentAlignment = Alignment.BottomStart)`, with the same palette the bar uses.
- [ ] **Step 4:** `warnIfNavInsetDisagrees` warns only when the bar area is *smaller* than the design; a larger one is logged at info as "bar area taller than the design (display size setting?), covering it".
- [ ] **Step 5:** README: one sentence that the bar, climate window and seat menus keep their size whatever *Smallest width* or font size is set to; update the test count.
- [ ] **Step 6: Run** `./gradlew assembleDebug testDebugUnitTest`. Expected: BUILD SUCCESSFUL.
- [ ] **Step 7: Commit** `app: keep the bar, climate window and seat menus their size under display-size changes`.

## After the plan (owner, on the truck)

`adb shell wm density 216`: the bar, the climate window and a seat menu look as before, no factory bar strip shows, a tap in the band above the bar does nothing; then `adb shell wm density reset`.
