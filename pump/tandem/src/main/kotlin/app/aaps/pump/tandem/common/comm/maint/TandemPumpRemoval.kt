package app.aaps.pump.tandem.common.comm.maint

import app.aaps.core.interfaces.di.ApplicationScope
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.pump.tandem.common.events.EventPumpForceDisconnect
import app.aaps.pump.tandem.R
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.common.keys.TandemLongNonPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemStringPreferenceKey
import app.aaps.pump.tandem.common.util.TandemPumpUtil
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Removes the paired pump from AAPS, also when the pump cannot be reached (acceptance rule D9).
 *
 * 1. Try the pump: a temp basal AAPS started is cancelled through the queue. A Mobi keeps a temp basal until it
 *    ends, and after the removal AAPS has no link to stop it.
 * 2. Disconnect, remove the Bluetooth bond and clear the pairing data.
 * 3. End what AAPS counts from this pump (`PumpSync.connectNewPump`) and clear the driver state.
 * 4. If the pump was not reached, tell the user until when its temp basal may still run.
 *
 * It runs in the application scope, so it ends also when the screen that started it goes away.
 */
@SingleIn(AppScope::class)
@Inject
class TandemPumpRemoval(
    private val aapsLogger: AAPSLogger,
    private val rxBus: RxBus,
    private val commandQueue: CommandQueue,
    private val pumpSync: PumpSync,
    private val preferences: Preferences,
    private val tandemPumpUtil: TandemPumpUtil,
    private val tandemPumpStatus: TandemPumpStatus,
    private val notificationManager: NotificationManager,
    private val rh: ResourceHelper,
    private val dateUtil: DateUtil,
    @ApplicationScope private val appScope: CoroutineScope
) {

    /** Removes the pump; [onDone] is called on the main thread at the end. */
    fun removePump(onDone: () -> Unit) {
        appScope.launch {
            aapsLogger.info(LTag.PUMP, "Removing the pump")

            val tempBasalEnd = stopTempBasalOnPump()

            // Read the address before the pairing data is cleared.
            val oldAddress = preferences.get(TandemStringPreferenceKey.PumpAddress)

            // TandemPumpConnector.disconnectFromPump closes the link and drops the cached manager.
            rxBus.send(EventPumpForceDisconnect())
            delay(DISCONNECT_WAIT_MS)

            withContext(Dispatchers.Main) {
                tandemPumpUtil.removeAndroidBond(oldAddress)
                tandemPumpUtil.clearAllPairingData()
            }

            pumpSync.connectNewPump()
            tandemPumpStatus.resetPumpSettings()
            preferences.remove(TandemLongNonPreferenceKey.LastTbrId)

            if (tempBasalEnd != null) {
                aapsLogger.warn(LTag.PUMP, "The pump was not reached. Its temp basal may run until ${dateUtil.timeString(tempBasalEnd)}")
                notificationManager.post(
                    id = NotificationId.PUMP_ERROR,
                    text = rh.gs(R.string.tandem_removed_not_reached, dateUtil.timeString(tempBasalEnd)),
                    level = NotificationLevel.URGENT,
                    sound = AlarmSound.URGENT_ALARM
                )
            }

            aapsLogger.info(LTag.PUMP, "The pump is removed, ready for a new pairing")
            withContext(Dispatchers.Main) { onDone() }
        }
    }

    /**
     * Cancels the temp basal that AAPS has for this pump. Returns the end time of the temp basal when the pump could
     * not be reached, so it may still run; null when nothing runs any more.
     */
    private suspend fun stopTempBasalOnPump(): Long? {
        val tempBasal = pumpSync.expectedPumpState().temporaryBasal ?: return null
        if (tempBasal.end <= dateUtil.now()) return null

        aapsLogger.info(LTag.PUMP, "Removing the pump: cancel its temp basal first")
        val result = commandQueue.cancelTempBasal(enforceNew = true)
        if (result.success) return null

        aapsLogger.warn(LTag.PUMP, "Removing the pump: the temp basal could not be cancelled (${result.comment})")
        return tempBasal.end
    }

    private companion object {

        /** Time for the disconnect to go through the event bus before the bond is removed (as before: 1 s). */
        const val DISCONNECT_WAIT_MS = 1_000L
    }
}
