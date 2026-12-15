package app.aaps.pump.danars.services

import app.aaps.core.data.model.BS
import app.aaps.core.data.time.SystemTimeZone
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.concurrent.sleepBlocking
import app.aaps.core.interfaces.di.ApplicationScope
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.DetailedBolusInfoStorage
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpSuspendSync
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.queue.Command
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.events.EventInitializationChanged
import app.aaps.core.interfaces.rx.events.EventProfileChangeRequested
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.core.ui.CoreUiStrings
import app.aaps.pump.dana.DanaPump
import app.aaps.pump.dana.DanaStrings
import app.aaps.pump.dana.alerts.DanaAlerts
import app.aaps.pump.dana.comm.RecordTypes
import app.aaps.pump.dana.events.EventDanaRNewStatus
import app.aaps.pump.dana.keys.DanaIntKey
import app.aaps.pump.danars.DanaRSPlugin
import app.aaps.pump.danars.comm.DanaRSPacket
import app.aaps.pump.danars.comm.DanaRSPacketAPSBasalSetTemporaryBasal
import app.aaps.pump.danars.comm.DanaRSPacketAPSHistoryEvents
import app.aaps.pump.danars.comm.DanaRSPacketAPSSetEventHistory
import app.aaps.pump.danars.comm.DanaRSPacketBasalGetBasalRate
import app.aaps.pump.danars.comm.DanaRSPacketBasalGetProfileNumber
import app.aaps.pump.danars.comm.DanaRSPacketBasalSetCancelTemporaryBasal
import app.aaps.pump.danars.comm.DanaRSPacketBasalSetProfileBasalRate
import app.aaps.pump.danars.comm.DanaRSPacketBasalSetProfileNumber
import app.aaps.pump.danars.comm.DanaRSPacketBasalSetTemporaryBasal
import app.aaps.pump.danars.comm.DanaRSPacketBolusGet24CIRCFArray
import app.aaps.pump.danars.comm.DanaRSPacketBolusGetBolusOption
import app.aaps.pump.danars.comm.DanaRSPacketBolusGetCIRCFArray
import app.aaps.pump.danars.comm.DanaRSPacketBolusGetCalculationInformation
import app.aaps.pump.danars.comm.DanaRSPacketBolusGetStepBolusInformation
import app.aaps.pump.danars.comm.DanaRSPacketBolusSet24CIRCFArray
import app.aaps.pump.danars.comm.DanaRSPacketBolusSetExtendedBolus
import app.aaps.pump.danars.comm.DanaRSPacketBolusSetExtendedBolusCancel
import app.aaps.pump.danars.comm.DanaRSPacketBolusSetStepBolusStart
import app.aaps.pump.danars.comm.DanaRSPacketBolusSetStepBolusStop
import app.aaps.pump.danars.comm.DanaRSPacketEtcKeepConnection
import app.aaps.pump.danars.comm.DanaRSPacketGeneralGetPumpCheck
import app.aaps.pump.danars.comm.DanaRSPacketGeneralGetShippingInformation
import app.aaps.pump.danars.comm.DanaRSPacketGeneralInitialScreenInformation
import app.aaps.pump.danars.comm.DanaRSPacketGeneralSetHistoryUploadMode
import app.aaps.pump.danars.comm.DanaRSPacketHistory
import app.aaps.pump.danars.comm.DanaRSPacketHistoryAlarm
import app.aaps.pump.danars.comm.DanaRSPacketHistoryBasal
import app.aaps.pump.danars.comm.DanaRSPacketHistoryBloodGlucose
import app.aaps.pump.danars.comm.DanaRSPacketHistoryBolus
import app.aaps.pump.danars.comm.DanaRSPacketHistoryCarbohydrate
import app.aaps.pump.danars.comm.DanaRSPacketHistoryDaily
import app.aaps.pump.danars.comm.DanaRSPacketHistoryPrime
import app.aaps.pump.danars.comm.DanaRSPacketHistoryRefill
import app.aaps.pump.danars.comm.DanaRSPacketHistorySuspend
import app.aaps.pump.danars.comm.DanaRSPacketOptionGetPumpTime
import app.aaps.pump.danars.comm.DanaRSPacketOptionGetPumpUTCAndTimeZone
import app.aaps.pump.danars.comm.DanaRSPacketOptionGetUserOption
import app.aaps.pump.danars.comm.DanaRSPacketOptionSetPumpTime
import app.aaps.pump.danars.comm.DanaRSPacketOptionSetPumpUTCAndTimeZone
import app.aaps.pump.danars.comm.DanaRSPacketOptionSetUserOption
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.offsetAt
import kotlin.math.abs
import kotlin.math.min
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

/**
 * The commands of a Dana RS or Dana-i, on top of [BLEComm]. One for the app; the plugin uses it while it runs.
 *
 * It was an Android service, bound by the plugin, only to get its fields filled. The graph fills them now, after
 * construction (member injection), so the tests can still build it with no arguments and set what they need.
 */
@SingleIn(AppScope::class)
class DanaRSService @Inject constructor() {

    @Inject lateinit var aapsLogger: AAPSLogger
    @Inject lateinit var rxBus: RxBus
    @Inject lateinit var preferences: Preferences
    @Inject lateinit var rh: TextResolver
    @Inject lateinit var commandQueue: CommandQueue
    @Inject lateinit var danaRSPlugin: DanaRSPlugin
    @Inject lateinit var danaPump: DanaPump
    @Inject lateinit var activePlugin: ActivePlugin
    @Inject lateinit var danaAlerts: DanaAlerts
    @Inject lateinit var bleComm: BLEComm
    @Inject lateinit var pumpSync: PumpSync
    @Inject lateinit var dateUtil: DateUtil
    @Inject lateinit var bolusProgressData: BolusProgressData
    @Inject lateinit var detailedBolusInfoStorage: DetailedBolusInfoStorage
    @Inject lateinit var pumpEnactResultProvider: () -> PumpEnactResult
    @Inject @ApplicationScope lateinit var appScope: CoroutineScope
    @Inject lateinit var danaRSPacketAPSBasalSetTemporaryBasal: () -> DanaRSPacketAPSBasalSetTemporaryBasal
    @Inject lateinit var danaRSPacketAPSHistoryEvents: () -> DanaRSPacketAPSHistoryEvents
    @Inject lateinit var danaRSPacketAPSSetEventHistory: () -> DanaRSPacketAPSSetEventHistory
    @Inject lateinit var danaRSPacketBasalGetBasalRate: () -> DanaRSPacketBasalGetBasalRate
    @Inject lateinit var danaRSPacketBasalGetProfileNumber: () -> DanaRSPacketBasalGetProfileNumber
    @Inject lateinit var danaRSPacketBasalSetCancelTemporaryBasal: () -> DanaRSPacketBasalSetCancelTemporaryBasal
    @Inject lateinit var danaRSPacketBasalSetProfileBasalRate: () -> DanaRSPacketBasalSetProfileBasalRate
    @Inject lateinit var danaRSPacketBasalSetProfileNumber: () -> DanaRSPacketBasalSetProfileNumber
    @Inject lateinit var danaRSPacketBasalSetTemporaryBasal: () -> DanaRSPacketBasalSetTemporaryBasal
    @Inject lateinit var danaRSPacketBolusGet24CIRCFArray: () -> DanaRSPacketBolusGet24CIRCFArray
    @Inject lateinit var danaRSPacketBolusGetBolusOption: () -> DanaRSPacketBolusGetBolusOption
    @Inject lateinit var danaRSPacketBolusGetCalculationInformation: () -> DanaRSPacketBolusGetCalculationInformation
    @Inject lateinit var danaRSPacketBolusGetCIRCFArray: () -> DanaRSPacketBolusGetCIRCFArray
    @Inject lateinit var danaRSPacketBolusGetStepBolusInformation: () -> DanaRSPacketBolusGetStepBolusInformation
    @Inject lateinit var danaRSPacketBolusSet24CIRCFArray: () -> DanaRSPacketBolusSet24CIRCFArray
    @Inject lateinit var danaRSPacketBolusSetExtendedBolus: () -> DanaRSPacketBolusSetExtendedBolus
    @Inject lateinit var danaRSPacketBolusSetExtendedBolusCancel: () -> DanaRSPacketBolusSetExtendedBolusCancel
    @Inject lateinit var danaRSPacketBolusSetStepBolusStart: () -> DanaRSPacketBolusSetStepBolusStart
    @Inject lateinit var danaRSPacketBolusSetStepBolusStop: () -> DanaRSPacketBolusSetStepBolusStop
    @Inject lateinit var danaRSPacketEtcKeepConnection: () -> DanaRSPacketEtcKeepConnection
    @Inject lateinit var danaRSPacketGeneralGetPumpCheck: () -> DanaRSPacketGeneralGetPumpCheck
    @Inject lateinit var danaRSPacketGeneralGetShippingInformation: () -> DanaRSPacketGeneralGetShippingInformation
    @Inject lateinit var danaRSPacketGeneralInitialScreenInformation: () -> DanaRSPacketGeneralInitialScreenInformation
    @Inject lateinit var danaRSPacketGeneralSetHistoryUploadMode: () -> DanaRSPacketGeneralSetHistoryUploadMode
    @Inject lateinit var danaRSPacketOptionGetPumpTime: () -> DanaRSPacketOptionGetPumpTime
    @Inject lateinit var danaRSPacketOptionGetPumpUTCAndTimeZone: () -> DanaRSPacketOptionGetPumpUTCAndTimeZone
    @Inject lateinit var danaRSPacketOptionGetUserOption: () -> DanaRSPacketOptionGetUserOption
    @Inject lateinit var danaRSPacketOptionSetPumpTime: () -> DanaRSPacketOptionSetPumpTime
    @Inject lateinit var danaRSPacketOptionSetPumpUTCAndTimeZone: () -> DanaRSPacketOptionSetPumpUTCAndTimeZone
    @Inject lateinit var danaRSPacketOptionSetUserOption: () -> DanaRSPacketOptionSetUserOption
    @Inject lateinit var danaRSPacketHistoryAlarm: () -> DanaRSPacketHistoryAlarm
    @Inject lateinit var danaRSPacketHistoryBasal: () -> DanaRSPacketHistoryBasal
    @Inject lateinit var danaRSPacketHistoryBloodGlucose: () -> DanaRSPacketHistoryBloodGlucose
    @Inject lateinit var danaRSPacketHistoryBolus: () -> DanaRSPacketHistoryBolus
    @Inject lateinit var danaRSPacketHistoryCarbohydrate: () -> DanaRSPacketHistoryCarbohydrate
    @Inject lateinit var danaRSPacketHistoryDaily: () -> DanaRSPacketHistoryDaily
    @Inject lateinit var danaRSPacketHistoryPrime: () -> DanaRSPacketHistoryPrime
    @Inject lateinit var danaRSPacketHistoryRefill: () -> DanaRSPacketHistoryRefill
    @Inject lateinit var danaRSPacketHistorySuspend: () -> DanaRSPacketHistorySuspend

    val isConnected: Boolean
        get() = bleComm.isConnected

    val isConnecting: Boolean
        get() = bleComm.isConnecting

    fun connect(from: String, address: String): Boolean {
        return bleComm.connect(from, address)
    }

    fun stopConnecting() {
        bleComm.stopConnecting()
    }

    fun disconnect(from: String) {
        bleComm.disconnect(from)
    }

    fun sendMessage(message: DanaRSPacket) {
        bleComm.sendMessage(message)
    }

    suspend fun readPumpStatus() {
        try {
            val pump = activePlugin.activePump
            rxBus.send(EventPumpStatusChanged(rh.gs(DanaStrings.gettingpumpsettings)))
            sendMessage(danaRSPacketEtcKeepConnection()) // test encryption for v3 & BLE
            if (!bleComm.isConnected) return
            sendMessage(danaRSPacketGeneralGetShippingInformation()) // serial no
            sendMessage(danaRSPacketGeneralGetPumpCheck()) // firmware
            sendMessage(danaRSPacketBasalGetProfileNumber())
            sendMessage(danaRSPacketBolusGetBolusOption()) // isExtendedEnabled
            sendMessage(danaRSPacketBasalGetBasalRate()) // basal profile, basalStep, maxBasal
            sendMessage(danaRSPacketBolusGetCalculationInformation()) // target
            if (danaPump.profile24) sendMessage(danaRSPacketBolusGet24CIRCFArray())
            else sendMessage(danaRSPacketBolusGetCIRCFArray())
            sendMessage(danaRSPacketOptionGetUserOption()) // Getting user options
            rxBus.send(EventPumpStatusChanged(rh.gs(DanaStrings.gettingpumpstatus)))
            aapsLogger.debug(LTag.PUMPCOMM, "sending InitialScreenInformation")
            sendMessage(danaRSPacketGeneralInitialScreenInformation())
            aapsLogger.debug(LTag.PUMPCOMM, "InitialScreenInformation done, sending StepBolusInformation")
            rxBus.send(EventPumpStatusChanged(rh.gs(DanaStrings.gettingbolusstatus)))
            sendMessage(danaRSPacketBolusGetStepBolusInformation()) // last bolus, bolusStep, maxBolus
            // A message with no answer ends the link, and the messages after it are not sent. So with the link still up,
            // every answer is in. Without this check a link lost during the read counted as a connection, with the
            // values of the read before (real Dana-i, Bluetooth switched off, 2026-12-11).
            if (!bleComm.isConnected) {
                aapsLogger.warn(LTag.PUMPCOMM, "The link ended during the status read: the pump was not read")
                return
            }
            danaPump.lastConnection = now()
            val profile = pumpSync.expectedPumpState().profile
            if (profile != null && abs(danaPump.currentBasal - profile.getBasal()) >= pump.pumpDescription.basalStep) {
                rxBus.send(EventPumpStatusChanged(rh.gs(DanaStrings.gettingpumpsettings)))
                if (!danaRSPlugin.isThisProfileSet(profile) && !commandQueue.isRunning(Command.CommandType.BASAL_PROFILE)) {
                    rxBus.send(EventProfileChangeRequested())
                }
            }
            rxBus.send(EventPumpStatusChanged(rh.gs(DanaStrings.gettingpumptime)))
            if (danaPump.usingUTC) sendMessage(danaRSPacketOptionGetPumpUTCAndTimeZone())
            else sendMessage(danaRSPacketOptionGetPumpTime())
            var timeDiff = (danaPump.pumpTime - now()) / 1000L
            if (danaPump.pumpTime == 0L) {
                // initial handshake was not successful
                // de-initialize pump
                danaPump.reset()
                rxBus.send(EventDanaRNewStatus())
                rxBus.send(EventInitializationChanged())
                return
            }
            aapsLogger.debug(LTag.PUMPCOMM, "Pump time difference: $timeDiff seconds")
            // phone timezone
            val offsetInMilliseconds = SystemTimeZone.current().offsetAt(Clock.System.now()).totalSeconds * 1000L
            val offset = offsetInMilliseconds.milliseconds.inWholeHours.toInt()
            if (bleComm.isConnected && (abs(timeDiff) > 3 || danaPump.usingUTC && offset != danaPump.zoneOffset)) {
                if (abs(timeDiff) > LARGE_TIME_DIFFERENCE_SECONDS) {
                    aapsLogger.debug(LTag.PUMPCOMM, "Pump time difference: $timeDiff seconds - large difference")
                    //If time-diff is very large, warn user until we can synchronize history readings properly
                    danaAlerts.timeDifference(large = true)

                    //de-initialize pump
                    danaPump.reset()
                    rxBus.send(EventDanaRNewStatus())
                    rxBus.send(EventInitializationChanged())
                    return
                } else {
                    when {
                        danaPump.usingUTC      -> {
                            sendMessage(danaRSPacketOptionSetPumpUTCAndTimeZone().with(dateUtil.now(), offset))
                        }

                        danaPump.protocol >= 5 -> { // can set seconds
                            sendMessage(danaRSPacketOptionSetPumpTime().with(dateUtil.now()))
                        }

                        else                   -> {
                            waitForWholeMinute() // Dana can set only whole minute
                            // add 10sec to be sure we are over minute (will be cut off anyway)
                            sendMessage(danaRSPacketOptionSetPumpTime().with(dateUtil.now() + T.secs(10).msecs()))
                        }
                    }
                    if (danaPump.usingUTC) sendMessage(danaRSPacketOptionGetPumpUTCAndTimeZone())
                    else sendMessage(danaRSPacketOptionGetPumpTime())
                    timeDiff = (danaPump.pumpTime - now()) / 1000L
                    aapsLogger.debug(LTag.PUMPCOMM, "Pump time difference: $timeDiff seconds")
                }
            }
            // The pump clock is right, or AAPS set it: a large difference from before has ended
            if (abs(timeDiff) <= LARGE_TIME_DIFFERENCE_SECONDS) danaAlerts.timeDifference(large = false)
            rxBus.send(EventPumpStatusChanged(rh.gs(CoreUiStrings.reading_pump_history)))
            // The history has the exact times of a stop of the pump; the status only ends what the history did not
            if (loadEvents().success)
                PumpSuspendSync.followStatus(pumpSync, aapsLogger, danaPump.pumpSuspended, dateUtil.now(), danaPump.pumpType(), danaPump.serialNumber)
            // RS doesn't provide exact timestamp = rely on history
            val expectedState = pumpSync.expectedPumpState()
            val eb = expectedState.extendedBolus
            danaPump.fromExtendedBolus(eb)
            val tbr = expectedState.temporaryBasal
            danaPump.fromTemporaryBasal(tbr)
            rxBus.send(EventDanaRNewStatus())
            rxBus.send(EventInitializationChanged())
            danaAlerts.dailyTotal(danaPump.dailyTotalUnits, danaPump.maxDailyTotalUnits)
        } catch (e: Exception) {
            aapsLogger.error(LTag.PUMPCOMM, "Unhandled exception", e)
        }
        aapsLogger.debug(LTag.PUMPCOMM, "Pump status loaded")
    }

    fun loadEvents(): PumpEnactResult {
        if (!danaRSPlugin.isInitialized()) {
            val result = pumpEnactResultProvider().success(false)
            result.comment = "pump not initialized"
            return result
        }
        sleepBlocking(1000)
        val msg = danaRSPacketAPSHistoryEvents().with(danaPump.readHistoryFrom)
        aapsLogger.debug(LTag.PUMPCOMM, "Loading event history from: " + dateUtil.dateAndTimeString(danaPump.readHistoryFrom))
        sendMessage(msg)
        val startWait = now()
        while (!danaPump.historyDoneReceived && bleComm.isConnected) {
            if (now() - startWait > T.mins(5).msecs()) {
                aapsLogger.error(LTag.PUMPCOMM, "Timeout waiting for history events")
                break
            }
            sleepBlocking(100)
        }
        danaPump.readHistoryFrom = if (danaPump.lastEventTimeLoaded != 0L) danaPump.lastEventTimeLoaded - T.mins(1).msecs() else 0
        aapsLogger.debug(LTag.PUMPCOMM, "Events loaded")
        rxBus.send(EventPumpStatusChanged(rh.gs(DanaStrings.gettingpumpstatus)))
        sendMessage(danaRSPacketGeneralInitialScreenInformation())
        // A link lost during the read: the history was not read, and the pump was not reached
        if (!bleComm.isConnected) {
            aapsLogger.warn(LTag.PUMPCOMM, "The link ended during the history read")
            return pumpEnactResultProvider().success(false)
        }
        danaPump.lastConnection = now()
        return pumpEnactResultProvider().success(msg.success())
    }

    fun setUserSettings(): PumpEnactResult {
        // The write sends back what the options screen does not show (the refill amount, the cannula volume, the target,
        // the language) as the pump gave it at the last read, hours ago maybe. A real Dana-i2's refill amount followed
        // its reservoir (158 at 158.1 U, 103 at 103.2 U, 2026-12-02 to 12-04), so they are read again first. Without
        // them the write could set old values, so nothing is written.
        val read = danaRSPacketOptionGetUserOption()
        sendMessage(read)
        if (!read.isReceived || !read.success()) {
            aapsLogger.error(LTag.PUMPCOMM, "User options not read before the write: nothing written")
            return pumpEnactResultProvider().success(false)
        }
        val message = danaRSPacketOptionSetUserOption()
        sendMessage(message)
        val done = message.success()
        if (done) message.written?.let { danaPump.userOptionsWritten(it) }
        return pumpEnactResultProvider().success(done)
    }

    fun bolus(detailedBolusInfo: DetailedBolusInfo): Boolean {
        if (!isConnected) return false
        if (bolusProgressData.isStopPressed) return false
        rxBus.send(EventPumpStatusChanged(rh.gs(DanaStrings.startingbolus)))
        val preferencesSpeed = preferences.get(DanaIntKey.BolusSpeed)
        danaPump.bolusDone = false
        danaPump.bolusingDetailedBolusInfo = detailedBolusInfo
        danaPump.bolusStopped = false
        danaPump.bolusStopForced = false
        danaPump.bolusProgressLastTimeStamp = dateUtil.now()
        val start = danaRSPacketBolusSetStepBolusStart().with(detailedBolusInfo.insulin, preferencesSpeed, algorithm = detailedBolusInfo.bolusType == BS.Type.SMB)
        val bolusStart = dateUtil.now()
        var connectionBroken = false
        if (detailedBolusInfo.insulin > 0) {
            if (!danaPump.bolusStopped) {
                sendMessage(start)
            } else {
                return false
            }
            while (!danaPump.bolusStopped && !start.failed && !danaPump.bolusDone && !connectionBroken) {
                sleepBlocking(100)
                if (now() - danaPump.bolusProgressLastTimeStamp > 15 * 1000L) { // if I didn't receive status for more than 20 sec expecting broken comm
                    connectionBroken = true
                    aapsLogger.debug(LTag.PUMPCOMM, "Communication stopped")
                    bleComm.disconnect("Communication stopped")
                }
            }
        }
        danaPump.bolusingDetailedBolusInfo = null
        // The pump answers a stop before it ends the bolus: a real Dana-i gave one more step, then DELIVERY_COMPLETE
        if (danaPump.bolusStopped && !danaPump.bolusDone && !start.failed && !connectionBroken) {
            val giveUpAt = dateUtil.now() + BOLUS_END_AFTER_STOP
            while (!danaPump.bolusDone && isConnected && dateUtil.now() < giveUpAt) sleepBlocking(100)
        }
        // We saw the bolus end (delivered or stopped), so now is the time the pump writes to the BOLUS record
        if ((danaPump.bolusDone || danaPump.bolusStopped) && !start.failed && !connectionBroken)
            updateStoredBolusTime(detailedBolusInfo, dateUtil.now())
        var speed = 12
        when (preferencesSpeed) {
            0 -> speed = 12
            1 -> speed = 30
            2 -> speed = 60
        }
        val bolusDurationInMSec = (detailedBolusInfo.insulin * speed * 1000).toLong()
        // A bolus whose end the pump reported gives no more insulin: wait only a moment for its history record. Only a
        // bolus whose end was not seen waits until the whole amount must have been given. A stopped bolus waited for
        // that too, about 25 s after a stop of 2 U.
        val expectedEnd =
            if (danaPump.bolusDone) min(bolusStart + bolusDurationInMSec + 2000, dateUtil.now() + 2000)
            else bolusStart + bolusDurationInMSec + 2000
        while (now() < expectedEnd) {
            val waitTime = expectedEnd - now()
            bolusProgressData.updateProgress(bolusProgressData.state.value?.percent ?: 0, DanaStrings.waitingforestimatedbolusend.withArgs(waitTime / 1000), bolusProgressData.state.value?.delivered ?: PumpInsulin(0.0))
            sleepBlocking(1000)
        }
        // do not call loadEvents() directly, reconnection may be needed
        appScope.launch(start = CoroutineStart.UNDISPATCHED) {
            commandQueue.loadEvents()
            // reread bolus status
            rxBus.send(EventPumpStatusChanged(rh.gs(DanaStrings.gettingbolusstatus)))
            sendMessage(danaRSPacketBolusGetStepBolusInformation()) // last bolus
            bolusProgressData.updateProgress(100, InterfacesStrings.disconnecting, bolusProgressData.state.value?.delivered ?: PumpInsulin(0.0))
            rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTING))
        }
        return !start.failed && !connectionBroken
    }

    /**
     * `DanaRSPlugin.deliverTreatment` stores the bolus info with the estimated end time, because the pump
     * writes the BOLUS record at the end of the bolus. A stopped bolus ends earlier. Then the history
     * reading did not find the stored info (it looks only 1 minute around the record time), and the
     * bolus type and the link to the bolus wizard were lost.
     */
    internal fun updateStoredBolusTime(detailedBolusInfo: DetailedBolusInfo, endTime: Long) {
        // Finding removes the stored record, a copy with the real end time is stored again
        val stored = detailedBolusInfoStorage.findDetailedBolusInfo(detailedBolusInfo.timestamp, detailedBolusInfo.insulin) ?: return
        if (abs(stored.timestamp - endTime) > T.secs(1).msecs())
            aapsLogger.debug(LTag.PUMPCOMM, "Bolus ended at ${dateUtil.dateAndTimeAndSecondsString(endTime)}, estimated ${dateUtil.dateAndTimeAndSecondsString(stored.timestamp)}")
        detailedBolusInfoStorage.add(stored.copy().also { it.timestamp = endTime })
    }

    fun bolusStop() {
        aapsLogger.debug(LTag.PUMPCOMM, "bolusStop >>>>> @${bolusProgressData.state.value?.delivered?.cU ?: 0.0}")
        val stop = danaRSPacketBolusSetStepBolusStop()
        danaPump.bolusStopForced = true
        if (isConnected) {
            sendMessage(stop)
            // Bound the retries: re-check the connection each iteration and cap at 10s so a lost stop
            // ack or a link drop mid-stop can't spin this thread forever.
            val giveUpAt = now() + 10 * 1000L
            while (!danaPump.bolusStopped && isConnected && now() < giveUpAt) {
                sendMessage(stop)
                sleepBlocking(200)
            }
            if (!danaPump.bolusStopped) {
                aapsLogger.warn(LTag.PUMPCOMM, "bolusStop: no stop confirmation (connected=$isConnected) — forcing stopped after timeout")
                danaPump.bolusStopped = true
            }
        } else {
            danaPump.bolusStopped = true
        }
    }

    /**
     * Reads the pump history until AAPS has what the pump now runs, as [isKnown] tells, at most [HISTORY_READS] times.
     * AAPS takes Dana temp basals and extended boluses only from the history. A command the pump refused is read once.
     * A fixed 4.5 s wait after one read was here: it cost 4.5 s on each command, and a read that missed the record was
     * not read again.
     * @param accepted the pump answered the command with OK
     */
    private suspend fun loadEventsUntil(accepted: Boolean, isKnown: (PumpSync.PumpState) -> Boolean): PumpSync.PumpState {
        var reads = 0
        var state: PumpSync.PumpState
        do {
            loadEvents()
            reads++
            state = pumpSync.expectedPumpState()
        } while (accepted && !isKnown(state) && reads < HISTORY_READS && isConnected)
        if (accepted && !isKnown(state)) aapsLogger.warn(LTag.PUMPCOMM, "The pump history has no record of the command after $reads reads")
        return state
    }

    suspend fun tempBasal(percent: Int, durationInHours: Int): Boolean {
        if (!isConnected) return false
        val status = danaRSPacketGeneralInitialScreenInformation()
        sendMessage(status)
        if (status.failed) return false
        if (status.isTempBasalInProgress) {
            rxBus.send(EventPumpStatusChanged(rh.gs(DanaStrings.stoppingtempbasal)))
            sendMessage(danaRSPacketBasalSetCancelTemporaryBasal())
            delay(500)
        }
        rxBus.send(EventPumpStatusChanged(rh.gs(DanaStrings.settingtempbasal)))
        val msgTBR = danaRSPacketBasalSetTemporaryBasal().with(percent, durationInHours)
        sendMessage(msgTBR)
        delay(200)
        val tbr = loadEventsUntil(msgTBR.success()) { it.temporaryBasal?.let { tbr -> !tbr.isAbsolute && tbr.rate.toInt() == percent } == true }.temporaryBasal
        danaPump.fromTemporaryBasal(tbr)
        rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTING))
        return msgTBR.success()
    }

    suspend fun highTempBasal(percent: Int): Boolean {
        val status = danaRSPacketGeneralInitialScreenInformation()
        sendMessage(status)
        if (status.failed) return false
        if (status.isTempBasalInProgress) {
            rxBus.send(EventPumpStatusChanged(rh.gs(DanaStrings.stoppingtempbasal)))
            sendMessage(danaRSPacketBasalSetCancelTemporaryBasal())
            delay(500)
        }
        rxBus.send(EventPumpStatusChanged(rh.gs(DanaStrings.settingtempbasal)))
        val msgTBR = danaRSPacketAPSBasalSetTemporaryBasal().with(percent)
        sendMessage(msgTBR)
        val tbr = loadEventsUntil(msgTBR.success()) { it.temporaryBasal?.let { tbr -> !tbr.isAbsolute && tbr.rate.toInt() == percent } == true }.temporaryBasal
        danaPump.fromTemporaryBasal(tbr)
        rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTING))
        return msgTBR.success()
    }

    suspend fun tempBasalShortDuration(percent: Int, durationInMinutes: Int): Boolean {
        if (durationInMinutes != 15 && durationInMinutes != 30) {
            aapsLogger.error(LTag.PUMPCOMM, "Wrong duration param")
            return false
        }
        val status = danaRSPacketGeneralInitialScreenInformation()
        sendMessage(status)
        if (status.failed) return false
        if (status.isTempBasalInProgress) {
            rxBus.send(EventPumpStatusChanged(rh.gs(DanaStrings.stoppingtempbasal)))
            sendMessage(danaRSPacketBasalSetCancelTemporaryBasal())
            delay(500)
        }
        rxBus.send(EventPumpStatusChanged(rh.gs(DanaStrings.settingtempbasal)))
        val msgTBR = danaRSPacketAPSBasalSetTemporaryBasal().with(percent)
        sendMessage(msgTBR)
        val tbr = loadEventsUntil(msgTBR.success()) { it.temporaryBasal?.let { tbr -> !tbr.isAbsolute && tbr.rate.toInt() == percent } == true }.temporaryBasal
        aapsLogger.debug(LTag.PUMPCOMM, "Expected TBR found: $tbr")
        danaPump.fromTemporaryBasal(tbr)
        rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTING))
        return msgTBR.success()
    }

    suspend fun tempBasalStop(): Boolean {
        if (!isConnected) return false
        rxBus.send(EventPumpStatusChanged(rh.gs(DanaStrings.stoppingtempbasal)))
        val msgCancel = danaRSPacketBasalSetCancelTemporaryBasal()
        sendMessage(msgCancel)
        val tbr = loadEventsUntil(msgCancel.success()) { it.temporaryBasal == null }.temporaryBasal
        danaPump.fromTemporaryBasal(tbr)
        rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTING))
        return msgCancel.success()
    }

    suspend fun extendedBolus(insulin: Double, durationInHalfHours: Int): Boolean {
        if (!isConnected) return false
        rxBus.send(EventPumpStatusChanged(rh.gs(DanaStrings.settingextendedbolus)))
        val msgExtended = danaRSPacketBolusSetExtendedBolus().with(insulin, durationInHalfHours)
        sendMessage(msgExtended)
        delay(200)
        val eb = loadEventsUntil(msgExtended.success()) { it.extendedBolus?.let { eb -> abs(eb.amount - insulin) < EXTENDED_AMOUNT_TOLERANCE } == true }.extendedBolus
        danaPump.fromExtendedBolus(eb)
        rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTING))
        return msgExtended.success()
    }

    suspend fun extendedBolusStop(): Boolean {
        if (!isConnected) return false
        rxBus.send(EventPumpStatusChanged(rh.gs(DanaStrings.stoppingextendedbolus)))
        val msgStop = danaRSPacketBolusSetExtendedBolusCancel()
        sendMessage(msgStop)
        val eb = loadEventsUntil(msgStop.success()) { it.extendedBolus == null }.extendedBolus
        danaPump.fromExtendedBolus(eb)
        rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTING))
        return msgStop.success()
    }

    suspend fun updateBasalsInPump(profile: Profile): Boolean {
        if (!isConnected) return false
        rxBus.send(EventPumpStatusChanged(rh.gs(DanaStrings.updatingbasalrates)))
        val basal = danaPump.buildDanaRProfileRecord(profile)
        val msgSet = danaRSPacketBasalSetProfileBasalRate().with(0, basal)
        sendMessage(msgSet)
        val msgActivate = danaRSPacketBasalSetProfileNumber().with(0)
        sendMessage(msgActivate)
        if (danaPump.profile24) {
            val msgProfile = danaRSPacketBolusSet24CIRCFArray().with(profile)
            sendMessage(msgProfile)
        }
        readPumpStatus()
        rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTING))
        return msgSet.success()
    }

    fun loadHistory(type: Byte): PumpEnactResult {
        val result = pumpEnactResultProvider()
        if (!isConnected) return result
        var msg: DanaRSPacketHistory? = null
        when (type) {
            RecordTypes.RECORD_TYPE_ALARM     -> msg = danaRSPacketHistoryAlarm()
            RecordTypes.RECORD_TYPE_PRIME     -> msg = danaRSPacketHistoryPrime()
            RecordTypes.RECORD_TYPE_BASALHOUR -> msg = danaRSPacketHistoryBasal()
            RecordTypes.RECORD_TYPE_BOLUS     -> msg = danaRSPacketHistoryBolus()
            RecordTypes.RECORD_TYPE_CARBO     -> msg = danaRSPacketHistoryCarbohydrate()
            RecordTypes.RECORD_TYPE_DAILY     -> msg = danaRSPacketHistoryDaily()
            RecordTypes.RECORD_TYPE_GLUCOSE   -> msg = danaRSPacketHistoryBloodGlucose()
            RecordTypes.RECORD_TYPE_REFILL    -> msg = danaRSPacketHistoryRefill()
            RecordTypes.RECORD_TYPE_SUSPEND   -> msg = danaRSPacketHistorySuspend()
        }
        if (msg != null) {
            sendMessage(danaRSPacketGeneralSetHistoryUploadMode().with(1))
            sleepBlocking(200)
            sendMessage(msg)
            val startWait = now()
            while (!msg.done && isConnected) {
                if (now() - startWait > T.mins(5).msecs()) {
                    aapsLogger.error(LTag.PUMPCOMM, "Timeout waiting for history done")
                    break
                }
                sleepBlocking(100)
            }
            sleepBlocking(200)
            sendMessage(danaRSPacketGeneralSetHistoryUploadMode().with(0))
        }
        result.success = msg?.success() == true
        return result
    }


    /** The phone's clock, not [dateUtil]: these waits count real time, also in a test that fixes the date. */
    private fun now(): Long = Clock.System.now().toEpochMilliseconds()

    private suspend fun waitForWholeMinute() {
        while (true) {
            val time = dateUtil.now()
            val timeToWholeMinute = 60000 - time % 60000
            if (timeToWholeMinute !in 300..59800) break
            rxBus.send(EventPumpStatusChanged(rh.gs(DanaStrings.waitingfortimesynchronization, (timeToWholeMinute / 1000).toInt())))
            delay(min(timeToWholeMinute, 100))
        }
    }

    companion object {

        /** How long the pump may take to end a bolus after it answered the stop. A real Dana-i took about 0.6 s. */
        private const val BOLUS_END_AFTER_STOP = 5000L

        /** How many times a command's history is read before AAPS goes on without its record. */
        private const val HISTORY_READS = 3

        /** Half the extended bolus step of the Dana pumps. */
        private const val EXTENDED_AMOUNT_TOLERANCE = 0.025

        /** A pump clock off by more than this (1.5 h) is not set by AAPS: the user sets it on the pump. */
        private const val LARGE_TIME_DIFFERENCE_SECONDS = 60 * 60 * 1.5
    }
}