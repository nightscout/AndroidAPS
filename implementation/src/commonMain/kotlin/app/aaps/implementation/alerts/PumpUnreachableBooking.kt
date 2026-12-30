package app.aaps.implementation.alerts

import app.aaps.core.data.model.RM
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.alerts.AlertLifetime
import app.aaps.core.interfaces.alerts.Alerts
import app.aaps.core.interfaces.alerts.CoreAlert
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.configuration.awaitInitialized
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.di.ApplicationScope
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.pump.VirtualPump
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.IntKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch

/**
 * The pump unreachable alarm of a phone that does not let AAPS run at a time (iOS): booked at the last contact with the
 * pump plus the threshold of the alarm, and booked again at every contact.
 *
 * The check in [LocalAlertUtilsImpl] needs AAPS to run. On an iPhone it runs when a sensor or a pump sends something. With
 * Bluetooth off and the phone locked nothing comes, and also nothing after the user closed AAPS, so the check never rang.
 * The phone rings this booking by itself. While AAPS runs, the booking and the check raise the same alert.
 *
 * Android does not start it: there the check runs on time.
 */
@SingleIn(AppScope::class)
@Inject
class PumpUnreachableBooking(
    private val aapsLogger: AAPSLogger,
    private val preferences: Preferences,
    private val activePlugin: ActivePlugin,
    private val persistenceLayer: PersistenceLayer,
    private val loop: Loop,
    private val config: Config,
    private val dateUtil: DateUtil,
    private val rxBus: RxBus,
    private val alerts: Alerts,
    @ApplicationScope private val scope: CoroutineScope
) {

    private var started = false

    /** The time the alarm is booked for by this process, or null when it has booked none. */
    private var bookedAt: Long? = null

    fun start() {
        if (started || !config.APS) return
        started = true
        scope.launch {
            // Before the end of the app start there is no active pump
            while (!config.awaitInitialized()) aapsLogger.debug(LTag.CORE, "Pump unreachable booking waits for the app start")
            merge(
                // The queue sends it at the end of each run, whether it reached the pump or not
                rxBus.toFlow(EventPumpStatusChanged::class).filter { it.status == EventPumpStatusChanged.Status.DISCONNECTED }.map { },
                persistenceLayer.observeChanges(RM::class).map { },
                preferences.observe(BooleanKey.AlertPumpUnreachable).map { },
                preferences.observe(IntKey.AlertsPumpUnreachableThreshold).map { }
            ).onStart { emit(Unit) }.collect {
                try {
                    update()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    aapsLogger.error(LTag.CORE, "Pump unreachable alarm not booked", e)
                }
            }
        }
    }

    /** Books the alarm for the last contact with the pump, or takes it back. Internal for the test. */
    internal suspend fun update() {
        val now = dateUtil.now()
        // Not in the future: the user can set the phone's clock back
        val lastContact = activePlugin.activePump.lastDataTime.value.coerceAtMost(now)
        if (!isWatched(lastContact)) {
            alerts.unschedule(CoreAlert.PUMP_UNREACHABLE.source, CoreAlert.PUMP_UNREACHABLE.key)
            bookedAt = null
            return
        }
        val at = lastContact + T.mins(preferences.get(IntKey.AlertsPumpUnreachableThreshold).toLong()).msecs()
        // The time has come: the booking rings, or has rung. Booked again it would ring at each try to reach the pump.
        if (at <= now) return
        // The check may have asked the pump long ago, or never. Then it does not see that the pump is back.
        if (alerts.active.value.any { it.source == CoreAlert.PUMP_UNREACHABLE.source && it.key == CoreAlert.PUMP_UNREACHABLE.key })
            CoreAlert.PUMP_UNREACHABLE.resolve(alerts)
        if (at == bookedAt) return
        val text = InterfacesStrings.alert_pump_unreachable_text.withArgs(dateUtil.timeString(lastContact))
        if (alerts.schedule(CoreAlert.PUMP_UNREACHABLE.alert(AlertLifetime.CONDITION, text, raisedAt = at), at)) bookedAt = at
        else aapsLogger.error(LTag.CORE, "Pump unreachable alarm not booked: the phone cannot book it")
    }

    /** The same cases as in the check: the user wants the alarm, and the pump is a real one that should be connected. */
    private suspend fun isWatched(lastContact: Long): Boolean =
        preferences.get(BooleanKey.AlertPumpUnreachable) &&
            // No contact yet, or no pod: nothing to count from
            lastContact > 0 &&
            activePlugin.activePump.selectedActivePump() !is VirtualPump &&
            loop.runningMode() != RM.Mode.DISCONNECTED_PUMP
}
