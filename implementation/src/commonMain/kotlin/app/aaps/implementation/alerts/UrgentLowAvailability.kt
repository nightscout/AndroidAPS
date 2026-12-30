package app.aaps.implementation.alerts

import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventConfigBuilderChange
import app.aaps.core.interfaces.source.readsSensorItself
import app.aaps.core.keys.BooleanNonKey
import app.aaps.core.keys.interfaces.Preferences
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

/**
 * Whether the urgent low alarm ([app.aaps.core.interfaces.alerts.BgAlert.URGENT_LOW]) exists on this phone
 * (`_docs/ALARMS.md`, decision 20).
 *
 * It exists only while AAPS reads the sensor itself. Then no other app has the readings, and only AAPS can ring for a low.
 * With another app as the BG source, that app can ring for the same low. The user had to stop two alarms, and could not
 * turn off the one of AAPS.
 *
 * A client has no BG source of its own, so it does what its master does ([BooleanNonKey.MasterReadsSensor]).
 *
 * The alarm ([BgAlarmsImpl]) and the alert settings ([BgAlertCatalogue]) both ask here.
 */
@SingleIn(AppScope::class)
@Inject
class UrgentLowAvailability(
    private val activePlugin: ActivePlugin,
    private val preferences: Preferences,
    private val config: Config,
    private val rxBus: RxBus
) {

    fun isAvailable(): Boolean =
        if (config.AAPSCLIENT) preferences.get(BooleanNonKey.MasterReadsSensor) else activePlugin.readsSensorItself()

    /** Emits when the answer of [isAvailable] can be different: another BG source here, or on the master. */
    fun changes(): Flow<Unit> = merge(
        rxBus.toFlow(EventConfigBuilderChange::class).map { },
        preferences.observe(BooleanNonKey.MasterReadsSensor).map { }
    )
}
