package app.aaps.plugins.source.libre2.di

import android.content.Context
import app.aaps.core.interfaces.logging.LoggerUtils
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.plugins.source.libre2.ble.Libre2LinkTimer
import app.aaps.plugins.source.libre2.ble.Libre2WakeAlarm
import app.aaps.plugins.source.libre2.platform.AndroidLibre2AppLog
import app.aaps.plugins.source.libre2.platform.AndroidLibre2Files
import app.aaps.plugins.source.libre2.platform.AndroidLibre2HealthConnect
import app.aaps.plugins.source.libre2.platform.AndroidLibre2Phone
import app.aaps.plugins.source.libre2.ports.Libre2AppLog
import app.aaps.plugins.source.libre2.ports.Libre2Files
import app.aaps.plugins.source.libre2.ports.Libre2HealthExport
import app.aaps.plugins.source.libre2.ports.Libre2Phone
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** The Libre 2 on Android, with what it needs of the phone. */
@ContributesTo(AppScope::class)
@BindingContainer(includes = [Libre2Registration::class])
object Libre2AndroidRegistration {

    @Provides
    fun files(context: Context): Libre2Files = AndroidLibre2Files { context.filesDir }

    @Provides
    fun appLog(loggerUtils: LoggerUtils): Libre2AppLog = AndroidLibre2AppLog { loggerUtils.logDirectory }

    @Provides
    fun phone(context: Context): Libre2Phone = AndroidLibre2Phone(context)

    /** One for the app, because it keeps the last answer about the permission. */
    @Provides
    @SingleIn(AppScope::class)
    fun healthExport(context: Context, preferences: Preferences): Libre2HealthExport = AndroidLibre2HealthConnect(context, preferences)

    @Provides
    fun linkTimer(context: Context): Libre2LinkTimer = Libre2WakeAlarm(context.applicationContext)
}

/** What an instrumented test needs from the Libre 2 driver, read from the app's own graph (as `EquilAccessors`). */
@ContributesTo(AppScope::class)
interface Libre2Accessors {

    val libre2EmulatorHost: Libre2EmulatorHost
}
