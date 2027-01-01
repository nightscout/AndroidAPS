package app.aaps.pump.medtrum.services

import app.aaps.core.data.model.BS
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.concurrent.aapsIoDispatcher
import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.DetailedBolusInfoStorage
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.ble.DeviceId
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.CoreUiStrings
import app.aaps.pump.medtrum.MedtrumPump
import app.aaps.pump.medtrum.MedtrumStrings
import app.aaps.pump.medtrum.alerts.MedtrumAlerts
import app.aaps.pump.medtrum.ble.CommandResult
import app.aaps.pump.medtrum.ble.MedtrumConnection
import app.aaps.pump.medtrum.code.ConnectionState
import app.aaps.pump.medtrum.comm.enums.AlarmState
import app.aaps.pump.medtrum.comm.enums.MedtrumPumpState
import app.aaps.pump.medtrum.comm.packets.ActivatePacket
import app.aaps.pump.medtrum.comm.packets.CancelBolusPacket
import app.aaps.pump.medtrum.comm.packets.CancelTempBasalPacket
import app.aaps.pump.medtrum.comm.packets.ClearPumpAlarmPacket
import app.aaps.pump.medtrum.comm.packets.GetRecordPacket
import app.aaps.pump.medtrum.comm.packets.MedtrumPacket
import app.aaps.pump.medtrum.comm.packets.PrimePacket
import app.aaps.pump.medtrum.comm.packets.ResumePumpPacket
import app.aaps.pump.medtrum.comm.packets.SetBasalProfilePacket
import app.aaps.pump.medtrum.comm.packets.SetBolusPacket
import app.aaps.pump.medtrum.comm.packets.SetPatchPacket
import app.aaps.pump.medtrum.comm.packets.SetTempBasalPacket
import app.aaps.pump.medtrum.comm.packets.SetTimePacket
import app.aaps.pump.medtrum.comm.packets.SetTimeZonePacket
import app.aaps.pump.medtrum.comm.packets.StopPatchPacket
import app.aaps.pump.medtrum.comm.packets.SynchronizePacket
import app.aaps.pump.medtrum.keys.MedtrumBooleanKey
import app.aaps.pump.medtrum.keys.MedtrumIntKey
import app.aaps.pump.medtrum.keys.MedtrumStringKey
import app.aaps.pump.medtrum.keys.MedtrumStringNonKey
import app.aaps.pump.medtrum.util.MedtrumSnUtil
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** How a bolus ended. [MedtrumPump.bolusAmountDelivered] says what the patch gave. */
enum class BolusEnd {

    /** The patch gave it, or it was stopped. */
    ENDED,

    /** The patch did not take it. */
    NOT_GIVEN,

    /** The patch may have it, and it could not be reached. AAPS counts the whole amount until the next read. */
    NOT_KNOWN
}

/**
 * What the driver does with the patch: the commands of the queue, the history, and what follows from a state of the patch.
 *
 * It runs from the plugin's start to its stop. The link is in [MedtrumConnection].
 */
@SingleIn(AppScope::class)
@Inject
class MedtrumService(
    private val aapsLogger: AAPSLogger,
    private val injector: MetroMemberInjector,
    private val rxBus: RxBus,
    private val preferences: Preferences,
    private val rh: TextResolver,
    private val commandQueue: CommandQueue,
    private val medtrumPump: MedtrumPump,
    private val medtrumAlerts: MedtrumAlerts,
    private val connection: MedtrumConnection,
    private val notificationManager: NotificationManager,
    private val pumpSync: PumpSync,
    private val detailedBolusInfoStorage: DetailedBolusInfoStorage,
    private val dateUtil: DateUtil,
    private val ch: ConcentrationHelper,
    private val profileFunction: ProfileFunction,
    private val bolusProgressData: BolusProgressData
) {

    /** From [start] to [stop]. */
    @Volatile private var scope: CoroutineScope? = null

    val isConnected: Boolean get() = connection.isConnected
    val isConnecting: Boolean get() = connection.isConnecting

    fun start() {
        scope?.cancel()
        val scope = CoroutineScope(SupervisorJob() + aapsIoDispatcher + CoroutineExceptionHandler { _, e -> aapsLogger.error(LTag.PUMP, "Medtrum work failed", e) })
        this.scope = scope
        connection.onClockSet = { timeUpdateNotification(true) }
        connection.allowLinks(true)

        fun <T> Flow<T>.each(action: suspend (T) -> Unit) = collectResilient(scope, aapsLogger, LTag.PUMP) { action(it) }

        preferences.observe(MedtrumStringNonKey.SnInput).drop(1).each {
            aapsLogger.debug(LTag.PUMPCOMM, "Serial number changed, reporting new pump!")
            medtrumPump.loadUserSettingsFromSP()
            medtrumPump.deviceType = MedtrumSnUtil().getDeviceTypeFromSerial(medtrumPump.pumpSN).value
            medtrumPump.resetPatchParameters()
            pumpSync.connectNewPump()
            medtrumPump.setFakeTBRIfNotSet()
        }
        preferences.observe(MedtrumIntKey.MedtrumPumpExpiryWarningHours).drop(1).each {
            medtrumPump.loadUserSettingsFromSP()
            updateAlerts()
        }
        // The settings that the patch keeps. The maximums are set in U and the patch counts them in patch units, so another
        // concentration sends them again too.
        merge(
            preferences.observe(MedtrumStringKey.MedtrumAlarmSettings).drop(1).map { },
            preferences.observe(MedtrumBooleanKey.MedtrumPatchExpiration).drop(1).map { },
            preferences.observe(MedtrumIntKey.MedtrumHourlyMaxInsulin).drop(1).map { },
            preferences.observe(MedtrumIntKey.MedtrumDailyMaxInsulin).drop(1).map { },
            profileFunction.runningICfg.map { it?.concentration }.filterNotNull().distinctUntilChanged().drop(1).map { }
        ).each {
            medtrumPump.loadUserSettingsFromSP()
            updateAlerts()
            if (medtrumPump.isPatchActive && !commandQueue.setUserOptions().success)
                notificationManager.post(NotificationId.PUMP_SETTINGS_FAILED, MedtrumStrings.pump_setting_failed)
        }
        medtrumPump.pumpStateFlow.each { handlePumpStateUpdate(it) }
        // When the answer to the activation was lost, the number of the patch can come just after its fault
        medtrumPump.patchIdFlow.drop(1).each { if (it != 0L && medtrumPump.isPatchDead) handlePumpStateUpdate(medtrumPump.pumpState) }
        medtrumPump.connectionStateFlow.each { handleConnectionStateChange(it) }
        medtrumPump.warningsFlow.each { updateAlerts() }
        // The hour of the expiry warning comes with no event
        scope.launch {
            while (true) {
                delay(EXPIRY_CHECK_INTERVAL)
                updateAlerts()
            }
        }
    }

    /** Leaves nothing behind: no link, no work and no alert (acceptance D1). */
    suspend fun stop() {
        scope?.cancel()
        scope = null
        connection.allowLinks(false)
        connection.close("driver stop")
        medtrumAlerts.resolveAll()
    }

    /** Queues a follow-up of the command that runs now. It is in the queue before that command ends (acceptance D4). */
    private fun queueNext(block: suspend () -> Unit) {
        scope?.launch(start = CoroutineStart.UNDISPATCHED) { block() }
    }

    private fun status(text: String) = rxBus.send(EventPumpStatusChanged(text))

    // --- Commands ---

    /**
     * Sends a command that may reach the patch twice. When it was not sent or its answer was lost, it goes out once more on
     * a new link.
     */
    private suspend fun request(limit: Duration = COMMAND_LIMIT, packet: () -> MedtrumPacket): CommandResult {
        val first = connection.send(packet(), limit)
        if (first == CommandResult.DONE || first == CommandResult.REFUSED || !connection.reconnect(RECONNECT_LIMIT)) return first
        return connection.send(packet(), limit)
    }

    private suspend fun done(packet: () -> MedtrumPacket): Boolean = request(packet = packet) == CommandResult.DONE

    /**
     * Sends a command that changes the basal. The patch gives each basal that it starts a new number. When the answer was
     * lost, the status on a new link says with this number whether the patch did it (acceptance D7).
     */
    private suspend fun changeBasal(packet: MedtrumPacket): CommandResult {
        val before = medtrumPump.lastBasalSequence
        val patch = medtrumPump.patchId
        val result = connection.send(packet)
        if (result != CommandResult.UNKNOWN || !connection.reconnect(RECONNECT_LIMIT)) return result
        val changed = medtrumPump.patchId == patch && medtrumPump.lastBasalSequence > before
        aapsLogger.info(LTag.PUMPCOMM, "The answer to ${packet::class.simpleName} was lost, the patch did it: $changed")
        return if (changed) CommandResult.DONE else CommandResult.NOT_SENT
    }

    /** The patch wizard, before the patch is active (acceptance D2). */
    suspend fun startPrime(): Boolean =
        connection.send(PrimePacket(injector)) == CommandResult.DONE || medtrumPump.pumpState in MedtrumPumpState.PRIMING..MedtrumPumpState.EJECTED

    /**
     * The patch wizard. The patch says that it is active some seconds before it answers. When only the answer is lost, the
     * patch is active all the same: the status on the next link gives its id (#5829).
     *
     * @param concentration the concentration of the insulin in the new patch, from the insulin chosen in the
     * patch wizard. Null when no insulin was chosen: then the concentration of the running profile is used.
     */
    suspend fun startActivate(concentration: Double?): Boolean {
        val pumpProfile = pumpSync.expectedPumpState().profile ?: run {
            aapsLogger.error(LTag.PUMP, "startActivate: no requested profile, cannot activate patch")
            return false
        }
        val bytes = medtrumPump.buildMedtrumProfileArray(pumpProfile) ?: run {
            aapsLogger.error(LTag.PUMP, "startActivate: failed to build basal byte array")
            return false
        }
        val result = connection.send(ActivatePacket(injector, bytes, concentration ?: ch.concentration)) {
            medtrumPump.pumpStateFlow.first { it == MedtrumPumpState.ACTIVE || it == MedtrumPumpState.ACTIVE_ALT }
            delay(ANSWER_AFTER_ACTIVE)
        }
        // The answer also gives the id of the patch and its start time. When it was lost, the status gives them: on a new
        // link it is a part of the login, on this one it is asked for.
        if (result == CommandResult.UNKNOWN) {
            if (connection.isConnected) connection.send(SynchronizePacket(injector)) else connection.reconnect(RECONNECT_LIMIT)
        }
        if (result == CommandResult.UNKNOWN && medtrumPump.isPatchActive) {
            aapsLogger.warn(LTag.PUMPCOMM, "The patch is active, the answer to the activation was lost")
            medtrumPump.actualBasalProfile = bytes
            return true
        }
        return result == CommandResult.DONE
    }

    /** The first status read of a new patch, through the queue. It takes over the link of the wizard and closes it. */
    fun patchActivated() = queueNext { commandQueue.readStatus(rh.gs(MedtrumStrings.step_activate_complete)) }

    suspend fun deactivatePatch(): Boolean {
        val basalIsNormal = !medtrumPump.tempBasalInProgress || done { CancelTempBasalPacket(injector) }
        // Make sure we have all events of this patch if possible. Also after a refusal: the user can then only discard it.
        loadEvents()
        if (!basalIsNormal) return false
        val result = connection.send(StopPatchPacket(injector))
        if (result == CommandResult.UNKNOWN) connection.reconnect(RECONNECT_LIMIT)
        return result == CommandResult.DONE || medtrumPump.pumpState == MedtrumPumpState.STOPPED
    }

    /** For the queue. */
    fun connect(from: String) = connection.connect(from)

    /** The queue closes its own link. The link of the patch wizard is not its link, until the new patch is active. */
    fun disconnect(from: String) {
        if (connection.openedByWizard && !medtrumPump.isPatchActive) aapsLogger.debug(LTag.PUMP, "The patch wizard uses the link, not closed from: $from")
        else connection.disconnect(from)
    }

    /** The patch wizard has its own link until the new patch is active (acceptance D2). */
    fun openWizardLink(from: String) = connection.connect(from, byWizard = true)

    /** Ends the link of the wizard. From the activation on the link is the queue's. */
    fun closeWizardLink(from: String) {
        if (!medtrumPump.isPatchActive) connection.disconnect(from)
    }

    /** The base that the user chose in the wizard's scan. */
    fun useBase(device: DeviceId, serial: Long) = connection.useDevice(device, serial)

    /** A patch that takes no command any more is only forgotten: its base refuses the login. */
    suspend fun discardPatch() {
        connection.close("discard")
        medtrumPump.pumpState = MedtrumPumpState.STOPPED
    }

    /**
     * The user removes the base from AAPS. The patch on it is not stopped. Nothing of it is counted or shown any more. It goes
     * on to its end also when the user leaves the screen meanwhile.
     */
    suspend fun forgetBase(): Unit = withContext(NonCancellable) {
        connection.close("unpair")
        // The change of the state makes the driver report that no insulin runs, as a record without a base. AAPS must know by
        // then that the base is gone: it refuses a record from another pump than the one it knows, and shows a card about it.
        withContext(aapsIoDispatcher) { pumpSync.connectNewPump() }
        medtrumPump.forgetBase()
        medtrumAlerts.patchRemoved()
        notificationManager.dismiss(NotificationId.PATCH_NOT_ACTIVE)
    }

    /** False when the patch did not give all that was asked. */
    suspend fun readPumpStatus(): Boolean {
        status(rh.gs(MedtrumStrings.getting_pump_status))
        updateTimeIfNeeded(false)
        // Check if there is active bolus but it is not being monitored
        // if so wait for bolus and show progress
        if (!medtrumPump.bolusDone) {
            val detailedBolusInfo = detailedBolusInfoStorage.findDetailedBolusInfo(medtrumPump.bolusStartTime, medtrumPump.bolusAmountToBeDelivered)
            if (detailedBolusInfo != null) {
                detailedBolusInfoStorage.add(detailedBolusInfo) // Reinsert
            }
            if (detailedBolusInfo?.bolusType == BS.Type.SMB) {
                status(rh.gs(CoreUiStrings.smb_bolus_u, detailedBolusInfo.insulin))
            } else {
                status(rh.gs(CoreUiStrings.bolus_u_min, detailedBolusInfo?.insulin ?: 0.0))
            }
            followBolus()
        }
        return loadEvents()
    }

    fun timeUpdateNotification(updateSuccess: Boolean) {
        medtrumAlerts.timeNotSet(medtrumPump.pumpSN, active = !updateSuccess)
        if (updateSuccess) {
            aapsLogger.debug(LTag.PUMPCOMM, "Pump time updated")
            notificationManager.post(
                NotificationId.INSIGHT_DATE_TIME_UPDATED, // :---)
                rh.gs(CoreUiStrings.pump_time_updated),
            )
        } else {
            aapsLogger.error(LTag.PUMPCOMM, "Failed to update pump time")
        }
    }

    suspend fun updateTimeIfNeeded(needLoadHistory: Boolean = true): Boolean {
        // Note we only check timeZone here, time is updated each connection attempt if needed, because the pump requires it to be checked
        // But we don't check timeZone each time, therefore we do it here (if needed)
        var result = true
        if (medtrumPump.pumpTimeZoneOffset != dateUtil.getTimeZoneOffsetMinutes(dateUtil.now())) {
            result = done { SetTimePacket(injector) } && done { SetTimeZonePacket(injector) }
            timeUpdateNotification(result)
        } else medtrumAlerts.timeNotSet(medtrumPump.pumpSN, active = false)
        // Do this here, because TBR can be cancelled due to time change by connect flow
        if (needLoadHistory && result) {
            result = loadEvents()
        }
        if (result) medtrumPump.needCheckTimeUpdate = false
        return result
    }

    suspend fun loadEvents(): Boolean {
        status(rh.gs(MedtrumStrings.getting_pump_status))
        val result = syncRecords()
        if (result) {
            aapsLogger.debug(LTag.PUMPCOMM, "Events loaded")
            settleBolus()
            medtrumPump.lastConnection = dateUtil.now()
        } else {
            aapsLogger.error(LTag.PUMPCOMM, "Failed to load events")
        }
        // Update ui text to getting pump status (indicating syncing records is finished)
        status(rh.gs(MedtrumStrings.getting_pump_status))
        return result
    }

    suspend fun clearAlarms(): Boolean {
        if (!loadEvents()) return false // Make sure we have all events before clearing alarms
        val code = when (medtrumPump.pumpState) {
            MedtrumPumpState.HOURLY_MAX_SUSPENDED -> ALARM_HOURLY_MAX_CLEAR_CODE
            MedtrumPumpState.DAILY_MAX_SUSPENDED  -> ALARM_DAILY_MAX_CLEAR_CODE
            else                                  -> null
        }
        if (!medtrumPump.pumpState.isSuspendedByPump()) return true
        if (code != null && !done { ClearPumpAlarmPacket(injector, code) }) return false
        // Resume suspended pump
        return done { ResumePumpPacket(injector) }
    }

    suspend fun setUserSettings(): Boolean {
        status(rh.gs(MedtrumStrings.setting_pump_settings))
        return done { SetPatchPacket(injector, ch.concentration) }
    }

    suspend fun setTempBasal(absoluteRate: Double, durationInMinutes: Int): Boolean {
        var result = CommandResult.DONE
        if (medtrumPump.tempBasalInProgress) result = changeBasal(CancelTempBasalPacket(injector))
        if (result == CommandResult.DONE) result = changeBasal(SetTempBasalPacket(injector, absoluteRate, durationInMinutes))
        queueBasalRecords()
        return result == CommandResult.DONE
    }

    suspend fun cancelTempBasal(): Boolean {
        val result = changeBasal(CancelTempBasalPacket(injector))
        queueBasalRecords()
        return result == CommandResult.DONE
    }

    suspend fun updateBasalsInPump(profile: Profile): Boolean {
        val bytes = medtrumPump.buildMedtrumProfileArray(profile) ?: return false
        // Update basal affects the TBR records (the pump will cancel the TBR, set our basal profile, and resume the TBR in a new record)
        // Cancel any TBR in progress
        var result = CommandResult.DONE
        if (medtrumPump.tempBasalInProgress) result = changeBasal(CancelTempBasalPacket(injector))
        if (result == CommandResult.DONE) {
            // Written again when the answer was lost: the status does not say which profile the patch runs. The packet stores it.
            result = request { SetBasalProfilePacket(injector, bytes) }
        }
        queueBasalRecords()
        return result == CommandResult.DONE
    }

    /** The records of the basals that ended, for the AAPS history. Through the queue: a new link may be needed. */
    private fun queueBasalRecords() = queueNext {
        commandQueue.loadEvents()
        status(rh.gs(MedtrumStrings.getting_temp_basal_status))
    }

    // --- Bolus ---

    /** The user stopped the bolus of now. Set as the first thing of a stop, so a bolus that is not sent yet is not sent. */
    @Volatile private var stopRequested = false

    /** Counts the boluses. A stop belongs to one of them: it can wake up after its bolus has ended and the next one has started. */
    @Volatile private var bolusNumber = 0

    /** The link on which the bolus of now was sent, see [settleBolus]. */
    private var bolusLink: Int? = null

    suspend fun setBolus(detailedBolusInfo: DetailedBolusInfo): BolusEnd {
        val end = giveBolus(detailedBolusInfo)
        // [stopBolus] marks the bolus when it has seen the end, which can be later than here. The caller reads the mark now.
        if (stopRequested) medtrumPump.bolusStopped = true
        return end
    }

    private suspend fun giveBolus(detailedBolusInfo: DetailedBolusInfo): BolusEnd {
        bolusNumber++
        // First, also before a refusal: the caller reads the amount and the stop of this bolus, not of the one before
        medtrumPump.bolusAmountDelivered = 0.0
        medtrumPump.bolusStopped = false
        medtrumPump.bolusStopConfirmed = false
        medtrumPump.bolusErrorReason = null
        stopRequested = false
        if (!canSetBolus()) return BolusEnd.NOT_GIVEN

        // A bolus before this one, whose end was not read, is decided first. Only one is kept.
        if (medtrumPump.bolusNotSettled && !loadEvents()) {
            medtrumPump.bolusErrorReason = rh.gs(MedtrumStrings.bolus_error_reason_unable_to_send_command)
            return BolusEnd.NOT_GIVEN
        }

        val insulin = detailedBolusInfo.insulin
        val before = medtrumPump.currentSequenceNumber
        val sentAt = dateUtil.now()
        val link = connection.linkNumber
        val sent = connection.send(SetBolusPacket(injector, insulin), onlyIf = { !stopRequested && !bolusProgressData.isStopPressed })
        if (sent == CommandResult.NOT_SENT || sent == CommandResult.REFUSED) {
            aapsLogger.error(LTag.PUMPCOMM, "Failed to set bolus: $sent")
            medtrumPump.bolusStopped = stopRequested || bolusProgressData.isStopPressed
            medtrumPump.bolusErrorReason = rh.gs(
                when {
                    medtrumPump.bolusStopped                                                                 -> MedtrumStrings.bolus_error_reason_user
                    sent == CommandResult.REFUSED && AlarmState.PUMP_LOW_BATTERY in medtrumPump.activeAlarms -> MedtrumStrings.low_battery_no_bolus
                    else                                                                                     -> MedtrumStrings.bolus_error_reason_unable_to_send_command
                }
            )
            bolusProgressData.updateProgress(percent = 0, status = TextRef.Literal(""))
            queueNext { commandQueue.readStatus(rh.gs(MedtrumStrings.bolus_error)) }
            return BolusEnd.NOT_GIVEN
        }

        // From here on AAPS counts the whole amount, until the record of the patch or [settleBolus] says what it gave
        val start = if (sent == CommandResult.DONE) dateUtil.now() else sentAt
        bolusLink = link
        countBolus(detailedBolusInfo, start)

        if (sent == CommandResult.UNKNOWN) {
            aapsLogger.warn(LTag.PUMPCOMM, "The answer to the bolus was lost, asking the patch")
            // The status on the new link sets [MedtrumPump.bolusDone] to false when the bolus runs
            if (!connection.reconnect(BOLUS_RECONNECT_LIMIT)) return notKnown()
            if (medtrumPump.bolusDone) return if (loadEvents() && !medtrumPump.bolusNotSettled) endOfLostBolus() else notKnown()
        }

        return if (followBolus(before)) {
            queueNext {
                commandQueue.loadEvents()
                status(rh.gs(MedtrumStrings.getting_bolus_status))
            }
            BolusEnd.ENDED
        } else notKnown()
    }

    /** The bolus whose answer was lost is over, and its record was read, or there is none. */
    private fun endOfLostBolus(): BolusEnd {
        if (medtrumPump.bolusAmountDelivered > 0.0) return BolusEnd.ENDED
        medtrumPump.bolusErrorReason = rh.gs(MedtrumStrings.bolus_error_reason_unable_to_send_command)
        return BolusEnd.NOT_GIVEN
    }

    private fun notKnown(): BolusEnd {
        aapsLogger.error(LTag.PUMPCOMM, "The end of the bolus is not known, AAPS counts all of it until the next read")
        medtrumPump.bolusDone = true
        medtrumPump.bolusErrorReason = rh.gs(MedtrumStrings.bolus_error_reason_not_known)
        queueNext { commandQueue.readStatus(rh.gs(MedtrumStrings.bolus_error)) }
        return BolusEnd.NOT_KNOWN
    }

    private fun canSetBolus(): Boolean {
        val reason = when {
            !isConnected                     -> MedtrumStrings.bolus_error_reason_not_connected
            bolusProgressData.isStopPressed  -> MedtrumStrings.bolus_error_reason_user
            !medtrumPump.bolusDone           -> MedtrumStrings.bolus_error_reason_already_in_progress
            else                             -> return true
        }
        medtrumPump.bolusErrorReason = rh.gs(reason)
        medtrumPump.bolusStopped = bolusProgressData.isStopPressed
        aapsLogger.warn(LTag.PUMPCOMM, "Not setting bolus: ${medtrumPump.bolusErrorReason}")
        return false
    }

    private suspend fun countBolus(info: DetailedBolusInfo, start: Long) {
        medtrumPump.bolusStartTime = start
        medtrumPump.bolusAmountToBeDelivered = info.insulin
        medtrumPump.notSettledBolus = start
        info.timestamp = start // Make sure the timestamp is set to the start of the bolus
        detailedBolusInfoStorage.add(info) // will be picked up on reading history
        val newRecord = pumpSync.addBolusWithTempId(
            timestamp = start,
            amount = PumpInsulin(info.insulin),
            temporaryId = start,
            type = info.bolusType,
            pumpType = medtrumPump.pumpType(),
            pumpSerial = medtrumPump.pumpSN.toString(radix = 16)
        )
        if (newRecord) aapsLogger.debug(LTag.PUMPCOMM, "set bolus: **NEW** EVENT BOLUS (tempId) ${dateUtil.dateAndTimeString(start)} ($start) Bolus: ${info.insulin}U ")
        else aapsLogger.error(LTag.PUMPCOMM, "Bolus with tempId $start already exists")
    }

    /**
     * Shows the progress of the bolus until it has ended, and brings a lost link up again. [sequenceBefore] is the newest
     * record before the bolus.
     *
     * @return false when the link did not come up again, or the bolus does not go on, so it is not known how it ends
     */
    private suspend fun followBolus(sequenceBefore: Int = medtrumPump.currentSequenceNumber): Boolean {
        var lastProgress = medtrumPump.bolusProgressLastTimeStamp
        var silentChecks = 0
        var shown: Double? = null
        var quietSince = dateUtil.now()
        var stoppedOnLink: Int? = null
        var givenAtClose: Double? = null
        while (!medtrumPump.bolusDone && !(medtrumPump.bolusStopped && medtrumPump.bolusStopConfirmed)) {
            delay(100.milliseconds)
            if (medtrumPump.bolusProgressLastTimeStamp != lastProgress) {
                lastProgress = medtrumPump.bolusProgressLastTimeStamp
                quietSince = dateUtil.now()
                silentChecks = 0
            }
            when {
                !isConnected                                         ->
                    if (!connection.reconnect(BOLUS_RECONNECT_LIMIT)) return false

                // The user's stop found no link, and the bolus still runs
                medtrumPump.bolusStopped && !medtrumPump.bolusStopConfirmed && stoppedOnLink != connection.linkNumber -> {
                    stoppedOnLink = connection.linkNumber
                    medtrumPump.bolusStopConfirmed = connection.send(CancelBolusPacket(injector), STOP_ANSWER_LIMIT) == CommandResult.DONE
                }

                // A long bolus can be quiet for more than 20 s near its end
                dateUtil.now() - quietSince > QUIET_BOLUS_MS         -> {
                    aapsLogger.warn(LTag.PUMPCOMM, "No bolus progress for 20 seconds")
                    quietSince = dateUtil.now()
                    if (++silentChecks > MAX_SILENT_CHECKS) {
                        connection.close("no bolus progress")
                        silentChecks = 0
                        // A new link did not help: the patch says that the bolus runs, but it gives nothing. The queue must not wait
                        // for that without end. The next read asks the patch again.
                        if (medtrumPump.bolusAmountDelivered == givenAtClose) return false
                        givenAtClose = medtrumPump.bolusAmountDelivered
                    }
                }
            }
            val delivered = medtrumPump.bolusAmountDelivered
            if (delivered != shown) {
                bolusProgressData.updateProgress(PumpInsulin(delivered))
                shown = delivered
            }
        }
        if (!medtrumPump.bolusDone) {
            // A bolus that has given something reports its end. One that has given nothing does not.
            withTimeoutOrNull(STOP_REPORT_LIMIT) { awaitBolusEnd() }
            if (medtrumPump.stoppedBolusGaveNothing()) bolusGaveNothing()
        }
        medtrumPump.bolusDone = true
        // The number of its record comes with the report of the end, or right after it
        withTimeoutOrNull(RECORD_LIMIT) { while (medtrumPump.bolusNotSettled && medtrumPump.currentSequenceNumber <= sequenceBefore) delay(50.milliseconds) }
        return true
    }

    /**
     * Decides a bolus that AAPS still counts with its whole amount, after all records were read. Its record sets the amount,
     * see [GetRecordPacket]. With no record, the patch gave nothing of it. This is sure only when the status came on a newer
     * link than the bolus: then the bolus can not be on its way any more, and it does not run.
     */
    private suspend fun settleBolus() {
        if (!medtrumPump.bolusNotSettled || !medtrumPump.bolusDone || bolusLink == connection.linkNumber) return
        aapsLogger.warn(LTag.PUMPCOMM, "The patch has no record of the bolus at ${dateUtil.dateAndTimeString(medtrumPump.notSettledBolus)}: it gave nothing")
        bolusGaveNothing()
    }

    /** The patch has no record of a bolus of which it gave nothing. So the record in AAPS is set to 0 U here. */
    private suspend fun bolusGaveNothing() {
        if (!medtrumPump.bolusNotSettled) return
        val start = medtrumPump.notSettledBolus
        // Taken out of the storage, so it is not used for another bolus
        val info = detailedBolusInfoStorage.findDetailedBolusInfo(start, 0.0)
        val syncOk = pumpSync.syncBolusWithTempId(
            timestamp = start,
            amount = PumpInsulin(0.0),
            temporaryId = start,
            type = info?.bolusType,
            pumpId = start,
            pumpType = medtrumPump.pumpType(),
            pumpSerial = medtrumPump.pumpSN.toString(radix = 16)
        )
        medtrumPump.bolusAmountDelivered = 0.0
        medtrumPump.notSettledBolus = 0L
        aapsLogger.debug(LTag.PUMPCOMM, "set bolus: **SYNC** EVENT BOLUS (tempId) ${dateUtil.dateAndTimeString(start)} ($start) Bolus: 0.0U SyncOK: $syncOk")
    }

    /** From another thread than the bolus. It tries again when the link is lost, because the patch goes on with the bolus. */
    suspend fun stopBolus() {
        aapsLogger.debug(LTag.PUMPCOMM, "bolusStop >>>>> @ ${bolusProgressData.state.value?.delivered?.cU ?: 0.0}")
        val bolus = bolusNumber
        stopRequested = true
        medtrumPump.bolusErrorReason = rh.gs(MedtrumStrings.bolus_error_reason_user)
        val confirmed = withTimeoutOrNull(STOP_LIMIT) {
            while (!medtrumPump.bolusDone && bolus == bolusNumber) {
                // The end of the bolus shows too that it has stopped
                if (isConnected && connection.send(CancelBolusPacket(injector), STOP_ANSWER_LIMIT, onlyIf = { bolus == bolusNumber }) { awaitBolusEnd() } == CommandResult.DONE)
                    return@withTimeoutOrNull true
                delay(STOP_RETRY_PAUSE)
            }
            false
        }
        aapsLogger.debug(LTag.PUMPCOMM, "bolusStop: ${if (confirmed == true) "confirmed" else if (confirmed == false) "the bolus had ended" else "not confirmed"}")
        if (bolus != bolusNumber) return // The next bolus runs, and nobody has stopped that one
        medtrumPump.bolusStopConfirmed = confirmed == true
        medtrumPump.bolusStopped = true
    }

    private suspend fun awaitBolusEnd() {
        while (!medtrumPump.bolusDone) delay(50.milliseconds)
    }

    // --- History ---

    /** This gets the history records from the pump */
    private suspend fun syncRecords(): Boolean {
        // The base refuses a record that is asked for with no patch number
        if (medtrumPump.patchId == 0L) {
            aapsLogger.debug(LTag.PUMP, "syncRecords: AAPS has no active patch, no records to read")
            return true
        }
        aapsLogger.debug(LTag.PUMP, "syncRecords: called!, syncedSequenceNumber: ${medtrumPump.syncedSequenceNumber}, currentSequenceNumber: ${medtrumPump.currentSequenceNumber}")
        var allRead = true
        var refused = 0
        for (sequence in (medtrumPump.syncedSequenceNumber + 1)..medtrumPump.currentSequenceNumber) {
            status(rh.gs(MedtrumStrings.syncing_records, (medtrumPump.currentSequenceNumber - sequence + 1)))
            when (request(RECORD_LIMIT_LONG) { GetRecordPacket(injector, sequence) }) {
                CommandResult.DONE    -> {
                    // The record that was left out may be the one of the bolus. AAPS then keeps counting all of it.
                    if (!allRead) medtrumPump.notSettledBolus = 0L
                    allRead = true
                }

                CommandResult.REFUSED -> {
                    // Record may be broken for unknown reasons, try the next one, and stop at the second
                    allRead = false
                    aapsLogger.error(LTag.PUMPCOMM, "Failed to sync record $sequence, refused: ${++refused}")
                    if (refused == 1) medtrumAlerts.recordSkipped(medtrumPump.patchId, sequence)
                    else return false
                }

                else                  -> return false
            }
        }
        return allRead
    }

    // --- What follows from a state of the patch ---

    private suspend fun handlePumpStateUpdate(state: MedtrumPumpState) {
        when (state) {
            MedtrumPumpState.NONE,
            MedtrumPumpState.STOPPED              -> {
                medtrumPump.clearWarnings()
                medtrumAlerts.patchRemoved()
                if (medtrumPump.pumpSN != 0L) postPatchNotActive()
                medtrumPump.setFakeTBRIfNotSet()

                // Reset sequence numbers, make sure AAPS history can be synced properly on next activation
                medtrumPump.resetPatchParameters()
            }

            MedtrumPumpState.IDLE,
            MedtrumPumpState.FILLED,
            MedtrumPumpState.PRIMING,
            MedtrumPumpState.PRIMED,
            MedtrumPumpState.EJECTING,
            MedtrumPumpState.EJECTED              -> {
                medtrumPump.clearWarnings()
                medtrumPump.setFakeTBRIfNotSet()
            }

            MedtrumPumpState.ACTIVE,
            MedtrumPumpState.ACTIVE_ALT           ->
                notificationManager.dismiss(NotificationId.PATCH_NOT_ACTIVE)

            MedtrumPumpState.LOW_BG_SUSPENDED,
            MedtrumPumpState.LOW_BG_SUSPENDED2,
            MedtrumPumpState.AUTO_SUSPENDED,
            MedtrumPumpState.HOURLY_MAX_SUSPENDED,
            MedtrumPumpState.DAILY_MAX_SUSPENDED,
            MedtrumPumpState.SUSPENDED,
            MedtrumPumpState.PAUSED               ->
                // Pump will report proper TBR for this from loadEvents()
                queueNext { commandQueue.loadEvents() }

            MedtrumPumpState.OCCLUSION,
            MedtrumPumpState.EXPIRED,
            MedtrumPumpState.RESERVOIR_EMPTY,
            MedtrumPumpState.PATCH_FAULT,
            MedtrumPumpState.PATCH_FAULT2,
            MedtrumPumpState.BASE_FAULT,
            MedtrumPumpState.BATTERY_OUT,
            MedtrumPumpState.NO_CALIBRATION       -> if (medtrumPump.isDeadBeforeActivation) {
                // The wizard says what is wrong. The card stays for a user who leaves the wizard now.
                postPatchNotActive()
                medtrumPump.setFakeTBRIfNotSet()
            } else {
                notificationManager.dismiss(NotificationId.PATCH_NOT_ACTIVE)
                // Get pump status, use readStatus here as for loadEvents() we cannot be sure callback is executed
                queueNext {
                    commandQueue.readStatus(rh.gs(CoreUiStrings.device_changed))
                    // Make sure a 0 temp is set
                    medtrumPump.setFakeTBRIfNotSet()
                }
            }
        }
        updateAlerts()
    }

    private fun postPatchNotActive() =
        notificationManager.post(NotificationId.PATCH_NOT_ACTIVE, MedtrumStrings.patch_not_active, level = NotificationLevel.IMPORTANT)

    /**
     * Raises what the patch reports now and ends what is over. After an app start too, from the stored state.
     *
     * A patch that AAPS did not activate has no alert. The user is at the patch wizard then, and the wizard shows what is
     * wrong. Before, a used patch that was tried again rang in the middle of the wizard (2026-12-31).
     */
    private fun updateAlerts() {
        val alarms = if (medtrumPump.isDeadBeforeActivation) emptySet() else medtrumPump.activeAlarms
        medtrumAlerts.update(medtrumPump.pumpSN, alarms, expiryReminderDue()) { commandQueue.clearAlarms().success }
        val restarted = medtrumPump.isRestarted && medtrumPump.patchId != 0L
        if (restarted) aapsLogger.error(LTag.PUMP, "The primed patch started again by itself, it is ${medtrumPump.pumpState}")
        medtrumAlerts.patchRestarted(medtrumPump.pumpSN, restarted)
    }

    private fun handleConnectionStateChange(connectionState: ConnectionState) {
        if (!medtrumPump.isPatchActive) return
        rxBus.send(
            EventPumpStatusChanged(
                when (connectionState) {
                    ConnectionState.CONNECTED     -> EventPumpStatusChanged.Status.CONNECTED
                    ConnectionState.DISCONNECTED  -> EventPumpStatusChanged.Status.DISCONNECTED
                    ConnectionState.CONNECTING    -> EventPumpStatusChanged.Status.CONNECTING
                    ConnectionState.DISCONNECTING -> EventPumpStatusChanged.Status.DISCONNECTING
                }
            )
        )
    }

    /** The hour of the user's expiry warning has passed, and the patch still runs. */
    private fun expiryReminderDue(): Boolean =
        medtrumPump.desiredPatchExpiration && medtrumPump.isPatchActive && medtrumPump.patchStartTime != 0L &&
            dateUtil.now() >= medtrumPump.patchStartTime + T.hours(medtrumPump.desiredPumpWarningExpiryThresholdHours.toLong()).msecs()

    private companion object {

        const val ALARM_HOURLY_MAX_CLEAR_CODE = 4
        const val ALARM_DAILY_MAX_CLEAR_CODE = 5
        const val QUIET_BOLUS_MS = 20_000L
        const val MAX_SILENT_CHECKS = 3

        val COMMAND_LIMIT = 60.seconds
        val RECORD_LIMIT_LONG = 120.seconds
        val EXPIRY_CHECK_INTERVAL = 300.seconds

        /** A patch that is active answers the activation within 4 s (two real activations, 2026-12-30). */
        val ANSWER_AFTER_ACTIVE = 15.seconds

        /** How long a command waits for a new link to see what became of it. */
        val RECONNECT_LIMIT = 60.seconds
        val BOLUS_RECONNECT_LIMIT = 120.seconds

        val STOP_LIMIT = 30.seconds
        val STOP_ANSWER_LIMIT = 10.seconds
        val STOP_RETRY_PAUSE = 500.milliseconds

        /** A real patch confirmed a stop after 0.8 s. The report of the end comes with it. */
        val STOP_REPORT_LIMIT = 5.seconds
        val RECORD_LIMIT = 2.seconds
    }
}
