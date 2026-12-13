package app.aaps.pump.diaconn.di

import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.diaconn.api.DiaconnCloud
import app.aaps.pump.diaconn.api.DiaconnHttpCloud
import app.aaps.pump.diaconn.api.diaconnAppUid
import app.aaps.pump.diaconn.api.diaconnHttpEngine
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob

/** The Diaconn cloud: one client for every platform, on the platform's HTTP engine ([diaconnHttpEngine]). */
@BindingContainer
object DiaconnCloudBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun diaconnCloud(aapsLogger: AAPSLogger, preferences: Preferences, config: Config): DiaconnCloud =
        DiaconnHttpCloud(
            http = HttpClient(diaconnHttpEngine),
            aapsLogger = aapsLogger,
            appUid = { preferences.diaconnAppUid() },
            appVersion = { config.VERSION_NAME },
            scope = CoroutineScope(aapsIoDispatcher + SupervisorJob())
        )
}
