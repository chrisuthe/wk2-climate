package com.wk2.climate.ui

import androidx.compose.ui.graphics.vector.PathParser
import com.wk2.climate.bus.TempUnit
import com.wk2.climate.ui.chrome.ChromeTarget
import com.wk2.climate.ui.chrome.LaunchStep
import com.wk2.climate.ui.chrome.LauncherContract
import com.wk2.climate.ui.chrome.LauncherContract.PKG
import com.wk2.climate.ui.chrome.statusCentre
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The launcher contract, the status bar's centre text, and the chrome glyphs. */
class ChromeTest {

    private fun first(target: ChromeTarget) = LauncherContract.steps(target).first()

    @Test
    fun `every nav button tries aaos-launcher-7870's own activity first`() {
        assertEquals(
            LaunchStep.Start("android.intent.action.MAIN", "android.intent.category.HOME", PKG, "com.android.car.carlauncher.CarLauncher"),
            first(ChromeTarget.HOME),
        )
        assertEquals(
            LaunchStep.Start("com.android.car.carlauncher.ACTION_APP_GRID", null, PKG, "com.android.car.carlauncher.AppGridActivity"),
            first(ChromeTarget.APPS),
        )
        assertEquals("com.chrisuthe.aaoslauncher.dialer.CarDialerActivity", (first(ChromeTarget.PHONE) as LaunchStep.Start).cls)
        assertEquals(
            LaunchStep.Start("android.car.intent.action.MEDIA_TEMPLATE", null, PKG, "com.chrisuthe.aaoslauncher.media.MediaCenterActivity"),
            first(ChromeTarget.MEDIA),
        )
        assertEquals(
            "com.chrisuthe.aaoslauncher.notifications.NotificationDrawerActivity",
            (first(ChromeTarget.NOTIFICATIONS) as LaunchStep.Start).cls,
        )
        assertEquals(PKG, "com.chrisuthe.aaoslauncher")
    }

    @Test
    fun `every target falls back to something that is not the launcher`() {
        for (target in ChromeTarget.entries) {
            val steps = LauncherContract.steps(target)
            assertTrue("$target has no fallback", steps.any { it !is LaunchStep.Start || it.pkg != PKG })
        }
        assertEquals(LaunchStep.Start("android.intent.action.DIAL"), LauncherContract.steps(ChromeTarget.PHONE).last())
        assertEquals(LaunchStep.LaunchPackage("io.music_assistant.client"), LauncherContract.steps(ChromeTarget.MEDIA).last())
        assertEquals(LaunchStep.GlobalHome, LauncherContract.steps(ChromeTarget.HOME).last())
        assertEquals(LaunchStep.GlobalNotifications, LauncherContract.steps(ChromeTarget.NOTIFICATIONS).last())
        assertEquals(LaunchStep.Start("android.settings.SETTINGS"), first(ChromeTarget.SETTINGS))
    }

    @Test
    fun `the screen in front lights its nav button`() {
        assertEquals(ChromeTarget.HOME, LauncherContract.activeNav(PKG, LauncherContract.CAR_LAUNCHER))
        assertEquals(ChromeTarget.APPS, LauncherContract.activeNav(PKG, LauncherContract.APP_GRID))
        assertEquals(ChromeTarget.PHONE, LauncherContract.activeNav(PKG, LauncherContract.DIALER))
        assertEquals(ChromeTarget.MEDIA, LauncherContract.activeNav(PKG, LauncherContract.MEDIA_CENTER))
        assertEquals(ChromeTarget.MEDIA, LauncherContract.activeNav("io.music_assistant.client", "anything"))
        assertNull(LauncherContract.activeNav("com.google.android.apps.maps", "MapsActivity"))
        assertNull(LauncherContract.activeNav(null, null))
    }

    @Test
    fun `the centre shows time and outside temperature in the truck's unit`() {
        assertEquals("5:41 \u00B7 28\u00B0F", statusCentre("5:41", 28, TempUnit.FAHRENHEIT))
        assertEquals("5:41 \u00B7 -2\u00B0C", statusCentre("5:41", 28, TempUnit.CELSIUS))
        assertEquals("17:41", statusCentre("17:41", null, TempUnit.FAHRENHEIT))
    }

    @Test
    fun `every chrome glyph parses`() {
        for (g in ChromeGlyph.entries) {
            assertTrue("$g is empty", PathParser().parsePathString(g.path).toNodes().isNotEmpty())
        }
    }
}
