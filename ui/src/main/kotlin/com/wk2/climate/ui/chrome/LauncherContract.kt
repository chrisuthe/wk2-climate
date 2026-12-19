package com.wk2.climate.ui.chrome

/** What a chrome button opens. */
enum class ChromeTarget { HOME, APPS, PHONE, MEDIA, NOTIFICATIONS, SETTINGS, BRIGHTNESS, BLUETOOTH }

/** One way to open a [ChromeTarget]; the service tries them in order until one starts. */
sealed interface LaunchStep {
    /** `startActivity` with `FLAG_ACTIVITY_NEW_TASK`. */
    data class Start(
        val action: String,
        val category: String? = null,
        val pkg: String? = null,
        val cls: String? = null,
    ) : LaunchStep

    /** The package's own launch intent, if it is installed. */
    data class LaunchPackage(val pkg: String) : LaunchStep

    data object GlobalHome : LaunchStep
    data object GlobalNotifications : LaunchStep
}

/**
 * The aaos-launcher-7870 contract (applicationId `com.chrisuthe.aaoslauncher`,
 * every activity exported), and what to fall back to when it is not
 * installed. Kept as plain strings so it is testable on the JVM.
 */
object LauncherContract {
    const val PKG = "com.chrisuthe.aaoslauncher"
    const val MUSIC_ASSISTANT = "io.music_assistant.client"

    const val CAR_LAUNCHER = "com.android.car.carlauncher.CarLauncher"
    const val APP_GRID = "com.android.car.carlauncher.AppGridActivity"
    const val DIALER = "com.chrisuthe.aaoslauncher.dialer.CarDialerActivity"
    const val MEDIA_CENTER = "com.chrisuthe.aaoslauncher.media.MediaCenterActivity"
    const val NOTIFICATION_DRAWER = "com.chrisuthe.aaoslauncher.notifications.NotificationDrawerActivity"

    const val ACTION_MAIN = "android.intent.action.MAIN"
    const val CATEGORY_HOME = "android.intent.category.HOME"
    const val ACTION_APP_GRID = "com.android.car.carlauncher.ACTION_APP_GRID"
    const val ACTION_DIAL = "android.intent.action.DIAL"
    const val ACTION_MEDIA_TEMPLATE = "android.car.intent.action.MEDIA_TEMPLATE"
    const val ACTION_SETTINGS = "android.settings.SETTINGS"
    const val ACTION_DISPLAY_SETTINGS = "android.settings.DISPLAY_SETTINGS"
    const val ACTION_BLUETOOTH_SETTINGS = "android.settings.BLUETOOTH_SETTINGS"

    fun steps(target: ChromeTarget): List<LaunchStep> = when (target) {
        ChromeTarget.HOME -> listOf(
            LaunchStep.Start(ACTION_MAIN, CATEGORY_HOME, PKG, CAR_LAUNCHER),
            LaunchStep.Start(ACTION_MAIN, CATEGORY_HOME),
            LaunchStep.GlobalHome,
        )
        ChromeTarget.APPS -> listOf(
            LaunchStep.Start(ACTION_APP_GRID, pkg = PKG, cls = APP_GRID),
            LaunchStep.Start(ACTION_APP_GRID),
            // Without a grid, home is where the apps are.
            LaunchStep.GlobalHome,
        )
        ChromeTarget.PHONE -> listOf(
            LaunchStep.Start(ACTION_MAIN, pkg = PKG, cls = DIALER),
            LaunchStep.Start(ACTION_DIAL),
        )
        ChromeTarget.MEDIA -> listOf(
            LaunchStep.Start(ACTION_MEDIA_TEMPLATE, pkg = PKG, cls = MEDIA_CENTER),
            LaunchStep.LaunchPackage(MUSIC_ASSISTANT),
        )
        ChromeTarget.NOTIFICATIONS -> listOf(
            LaunchStep.Start(ACTION_MAIN, pkg = PKG, cls = NOTIFICATION_DRAWER),
            LaunchStep.GlobalNotifications,
        )
        ChromeTarget.SETTINGS -> listOf(LaunchStep.Start(ACTION_SETTINGS))
        ChromeTarget.BRIGHTNESS -> listOf(
            LaunchStep.Start(ACTION_DISPLAY_SETTINGS),
            LaunchStep.Start(ACTION_SETTINGS),
        )
        ChromeTarget.BLUETOOTH -> listOf(
            LaunchStep.Start(ACTION_BLUETOOTH_SETTINGS),
            LaunchStep.Start(ACTION_SETTINGS),
        )
    }

    /**
     * Which nav button the window now in front belongs to, for its pill, or
     * null when it is none of them. Read off accessibility window-state events.
     */
    fun activeNav(pkg: String?, cls: String?): ChromeTarget? = when {
        cls == CAR_LAUNCHER -> ChromeTarget.HOME
        cls == APP_GRID -> ChromeTarget.APPS
        cls == DIALER -> ChromeTarget.PHONE
        cls == MEDIA_CENTER || pkg == MUSIC_ASSISTANT -> ChromeTarget.MEDIA
        else -> null
    }
}
