# Theme Setting Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A setup-screen control choosing AUTO / LIGHT / DARK, followed live by the bar, panel and seat menus.

**Architecture:** `:design` owns `ThemeMode` and `Palette.forMode`. `:ui`'s bar and panel take a `palette` instead of deriving one. `:app` persists the mode in `ThemeStore`, and `ClimateBarService` resolves the palette once per composition.

**Tech Stack:** Kotlin, Jetpack Compose, SharedPreferences, JUnit 4.

**Spec:** `docs/superpowers/specs/2026-11-27-theme-setting-design.md`

## Global Constraints

- AUTO must behave exactly as today: `Palette.forNight(isNight)`, unreported is NIGHT.
- Never synthesise an `ILLUMINATION` value; bus state is untouched.
- The setup screen itself stays `Palette.NIGHT`.
- Every target at least `Dimens.minTarget` (96dp).
- User-facing copy lives in `strings.xml`; Kotlin source stays ASCII.

## Review Focus

- Fresh install, nothing saved -> AUTO, so existing installs see no change. `ThemeStore` reads through `fromName(null)`; tested in Task 1.
- Unknown saved string (an enum renamed later) -> AUTO, not a crash. Tested in Task 1.
- LIGHT with illumination unreported -> DAY (manual beats the safety default; the driver asked for it). Test in Task 1.
- Changing the mode while the panel or a seat menu is open -> it recolours live (each window collects the theme flow). Checked on device in Task 3.
- Setup preview bar keeps drawing NIGHT-for-unknown as before. Covered by Task 2 passing `Palette.forNight(ClimateState.EMPTY.isNight)`.

---

### Task 1: ThemeMode and Palette.forMode

**Files:**
- Create: `design/src/main/kotlin/com/wk2/climate/design/ThemeMode.kt`
- Modify: `design/src/main/kotlin/com/wk2/climate/design/Colors.kt` (companion, next to `forNight`)
- Test: `ui/src/test/kotlin/com/wk2/climate/ui/ThemeModePaletteTest.kt` (`:design` has no test source set; `IlluminationPaletteTest` sits in `:ui` for the same reason)

**Interfaces:**
- Produces: `enum class ThemeMode { AUTO, LIGHT, DARK }` with `companion fun fromName(name: String?): ThemeMode` (null or unknown -> AUTO); `Palette.forMode(mode: ThemeMode, isNight: Boolean?): Palette`.

- [ ] **Step 1: Write the failing tests**: `auto follows illumination` (null->NIGHT, false->DAY, true->NIGHT, all `assertSame`); `light is day whatever the car reports` (null/false/true -> DAY); `dark is night whatever the car reports` (null/false/true -> NIGHT); `an unknown or missing saved name reads as auto` (`fromName(null)`, `fromName("SEPIA")` -> AUTO; `fromName("DARK")` -> DARK).
- [ ] **Step 2: Run** `./gradlew :ui:testDebugUnitTest --tests '*ThemeModePaletteTest*'`. Expected: compile failure.
- [ ] **Step 3: Implement** both. `fromName` uses `entries.firstOrNull { it.name == name } ?: AUTO`.
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `design: a theme mode that can override illumination`

### Task 2: Bar and panel take their palette

**Files:**
- Modify: `ui/src/main/kotlin/com/wk2/climate/ui/bar/ClimateBar.kt:42-57`
- Modify: `ui/src/main/kotlin/com/wk2/climate/ui/panel/ClimatePanel.kt:45-53`
- Modify: `app/src/main/kotlin/com/wk2/climate/app/ClimateBarService.kt` (`ClimateBar(` ~469, `ClimatePanel(` ~862)
- Modify: `app/src/main/kotlin/com/wk2/climate/app/SetupActivity.kt` (`BarPreview`)
- Modify: `harness/src/main/kotlin/com/wk2/climate/harness/HarnessActivity.kt` (`ClimatePanel(` x2, `ClimateBar(`)

**Interfaces:**
- Produces: `ClimateBar(palette: Palette, state, ...)` and `ClimatePanel(palette: Palette, state, ...)`. `palette` is the first parameter, matching `SeatMenu`.

- [ ] **Step 1:** Add the parameter and drop the local `val palette = Palette.forNight(...)` in both. Move the day/night comment in `ClimateBar` to the KDoc: the caller chooses, see `Palette.forMode`.
- [ ] **Step 2:** Callers pass `Palette.forNight(state.isNight)` for now (harness: its existing `palette`; setup preview: `Palette.forNight(ClimateState.EMPTY.isNight)`). Behaviour is unchanged.
- [ ] **Step 3: Run** `./gradlew assembleDebug testDebugUnitTest`. Expected: BUILD SUCCESSFUL, all tests pass.
- [ ] **Step 4: Commit** `ui: the bar and the panel take their palette from the caller`

### Task 3: ThemeStore, service wiring, setup control

**Files:**
- Create: `app/src/main/kotlin/com/wk2/climate/app/ThemeStore.kt`
- Modify: `app/src/main/kotlin/com/wk2/climate/app/ClimateBarService.kt`
- Modify: `app/src/main/kotlin/com/wk2/climate/app/SetupActivity.kt` (ready branch of `VehicleSetup`)
- Modify: `app/src/main/res/values/strings.xml`
- Modify: `README.md` (one line under the setup screen description)

**Interfaces:**
- Consumes: `ThemeMode`, `ThemeMode.fromName`, `Palette.forMode` (Task 1); `palette` params (Task 2).
- Produces: `class ThemeStore(context: Context)` with `val mode: StateFlow<ThemeMode>` and `fun set(mode: ThemeMode)`. Prefs file `"theme"`, key `"mode"`, stored as `mode.name`, `commit()`. Listener held in a field, as in `VehicleStore`.

- [ ] **Step 1:** Write `ThemeStore`, modelled on `VehicleStore`.
- [ ] **Step 2:** Service: hold a `ThemeStore` created next to `store` (~line 209). In the bar, panel and seat-menu composables, `val theme by themeStore.mode.collectAsState()` and pass `Palette.forMode(theme, state.isNight)`.
- [ ] **Step 3:** Setup: after the switch loop and before the buttons, `Mono(palette, getString(R.string.setup_theme))`, then a `ThemeRow` of three equal-weight segments, `Dimens.minTarget` tall, in one bordered `RoundedCornerShape(Dimens.radiusTile)` row. Selected: `palette.accent` fill, `palette.accentInk` label. Others: `palette.surface`/`surfaceRaised` when pressed, `palette.ink` label. Tap -> `themeStore.set(mode)`. Labels from strings `setup_theme_auto` "AUTO", `setup_theme_light` "LIGHT", `setup_theme_dark` "DARK"; header `setup_theme` "THEME". Body copy `setup_theme_hint`: "Auto follows your headlights: light with them off, dark with them on." shown under the header in `inkMuted`.
- [ ] **Step 4: Run** `./gradlew assembleDebug testDebugUnitTest`. Expected: BUILD SUCCESSFUL, all tests pass.
- [ ] **Step 5:** README: mention the theme choice in the setup-screen paragraph and update the test count from the Gradle output.
- [ ] **Step 6: Commit** `setup: choose AUTO, LIGHT or DARK for the bar and the panel`
- [ ] **Step 7:** Push the branch; the owner verifies on the head unit (each mode, and switching while the panel is open).
