package app.aaps.desktop.shell.di

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.notifications.SystemNotificationPlatform
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.desktop.shell.appIconResource
import app.aaps.desktop.shell.config.DesktopClientConfig
import app.aaps.desktop.shell.loadAwtAppIcon
import app.aaps.desktop.shell.platform.DesktopSystemNotificationPlatform
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/**
 * The bindings that make this desktop app the AAPSClient: its `Config`, and system notifications
 * through the tray (AWT).
 *
 * The bindings every desktop JVM build shares - the logger, the settings store, the key vault and
 * `DateUtil` - are in `DesktopJvmBindings` in `:implementation`.
 *
 * `@ContributesTo(AppScope::class)`, so the graph does not have to include it by name.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object DesktopPlatformBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun config(): Config = DesktopClientConfig()

    @Provides
    @SingleIn(AppScope::class)
    fun systemNotificationPlatform(logger: AAPSLogger, config: Config, rh: TextResolver): SystemNotificationPlatform =
        DesktopSystemNotificationPlatform(logger, rh.gs(config.appName), loadAwtAppIcon(appIconResource(config)))

}
