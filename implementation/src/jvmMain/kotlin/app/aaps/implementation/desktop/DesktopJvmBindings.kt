package app.aaps.implementation.desktop

import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.L
import app.aaps.core.interfaces.sharedPreferences.KeyValueStore
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.implementation.desktop.secure.DesktopStorage
import app.aaps.implementation.desktop.secure.KeyVault
import app.aaps.implementation.logging.AAPSLoggerDesktop
import app.aaps.shared.impl.utils.DateUtilImpl
import app.aaps.shared.impl.utils.JvmDateFormatPlatform
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/**
 * The platform bindings every desktop JVM build needs and no window is part of.
 *
 * The counterpart of what `:app` states on Android and `IosPlatformBindings` on Apple. The bindings
 * that belong to one desktop app - its `Config` and how it shows a notification - are in that app's
 * own container, for example `DesktopPlatformBindings` in `:desktop:shell`.
 *
 * `@ContributesTo(AppScope::class)`, so a graph does not have to include it by name.
 *
 * The database is deliberately **not** here: each graph names its own file, so a future probe graph
 * cannot write into the app's data.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object DesktopJvmBindings {

    /** Console for now, and a rotating file beside the database for afterwards. */
    @Provides
    @SingleIn(AppScope::class)
    // `L` is deferred: it reads Preferences, which needs a logger. See IosPlatformBindings.
    fun logger(logConfig: () -> L): AAPSLogger = AAPSLoggerDesktop(logConfig = logConfig)

    /**
     * The encrypted settings store next to the database, which `PreferencesImpl` sits on unchanged.
     * Opened by `main` before the graph (see [DesktopStorage]), so this hands out that same store.
     */
    @Provides
    @SingleIn(AppScope::class)
    fun keyValueStore(): KeyValueStore = DesktopStorage.open().store

    /** Where the keys are: the OS key store, or files where there is none. */
    @Provides
    @SingleIn(AppScope::class)
    fun keyVault(): KeyVault = DesktopStorage.open().vault

    @Provides
    @SingleIn(AppScope::class)
    fun dateUtil(): DateUtil = DateUtilImpl(JvmDateFormatPlatform())
}
