package app.aaps.pump.danar.services

import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.SystemClock
import app.aaps.core.data.model.IDs
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.di.ApplicationScope
import app.aaps.core.interfaces.di.MetroMemberInjector
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.rfcomm.RfcommSocket
import app.aaps.core.interfaces.pump.rfcomm.RfcommTransport
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventAppExit
import app.aaps.core.interfaces.rx.events.EventBTChange
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.core.interfaces.rx.events.EventShowSnackbar
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.objects.workflow.MetroService
import app.aaps.core.ui.CoreUiStrings
import app.aaps.pump.dana.DanaPump
import app.aaps.core.interfaces.pump.PumpSuspendSync
import app.aaps.pump.dana.R
import app.aaps.pump.dana.alerts.DanaAlerts
import app.aaps.pump.dana.comm.RecordTypes
import app.aaps.pump.dana.keys.DanaStringNonKey
import app.aaps.pump.danar.SerialIOThread
import app.aaps.pump.danar.comm.MessageBase
import app.aaps.pump.danar.comm.MessageHashTableBase
import app.aaps.pump.danar.comm.MsgBolusStop
import app.aaps.pump.danar.comm.MsgHistoryAlarm
import app.aaps.pump.danar.comm.MsgHistoryBasalHour
import app.aaps.pump.danar.comm.MsgHistoryBolus
import app.aaps.pump.danar.comm.MsgHistoryCarbo
import app.aaps.pump.danar.comm.MsgHistoryDailyInsulin
import app.aaps.pump.danar.comm.MsgHistoryError
import app.aaps.pump.danar.comm.MsgHistoryGlucose
import app.aaps.pump.danar.comm.MsgHistoryRefill
import app.aaps.pump.danar.comm.MsgHistorySuspend
import app.aaps.pump.danar.comm.MsgPCCommStart
import app.aaps.pump.danar.comm.MsgPCCommStop
import dev.zacsweers.metro.HasMemberInjections
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.IOException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Created by mike on 28.01.2018.
 */
// Metro reads this class now that interop is on. It is subclassable, so it must declare that its
// injected fields are meant to be filled.
@HasMemberInjections
abstract class AbstractDanaRExecutionService : MetroService() {

    // Android constructs this service, so [MetroService] fills these fields in onCreate from the same
    // map the messages it builds use. A subclass missing from that map fails by name on start.
    @Inject lateinit var injector: MetroMemberInjector
    @Inject lateinit var aapsLogger: AAPSLogger
    @Inject lateinit var rxBus: RxBus
    @Inject lateinit var preferences: Preferences
    @Inject lateinit var context: Context
    @Inject lateinit var rh: ResourceHelper
    @Inject lateinit var danaPump: DanaPump
    @Inject lateinit var dateUtil: DateUtil
    @Inject lateinit var pumpSync: PumpSync
    @Inject lateinit var persistenceLayer: PersistenceLayer
    @Inject lateinit var activePlugin: ActivePlugin
    @Inject lateinit var notificationManager: NotificationManager
    @Inject lateinit var pumpEnactResultProvider: () -> PumpEnactResult
    @Inject lateinit var rfcommTransport: RfcommTransport
    @Inject lateinit var bolusProgressData: BolusProgressData
    @Inject lateinit var danaAlerts: DanaAlerts
    @Inject @ApplicationScope lateinit var appScope: CoroutineScope

    // Service lifetime. appScope above is the application scope and must not be cancelled here.
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    // These are read/written across the connect() worker thread, the reader thread, the BT/app-exit
    // observers (io scheduler), disconnect(), and the command methods - @Volatile for visibility.
    @Volatile protected var mRfcommSocket: RfcommSocket? = null
    @Volatile var isConnecting = false
        protected set
    @Volatile protected var mHandshakeInProgress = false
    @Volatile protected var mSerialIOThread: SerialIOThread? = null
    // "Device not found" is shown once, then not again until the device has been found. The queue tries
    // to connect about every second, and a message for every try covered the screen.
    @Volatile private var deviceNotFoundShown = false
    protected var mBinder: IBinder? = null
    abstract fun messageHashTable(): MessageHashTableBase

    abstract suspend fun updateBasalsInPump(profile: Profile): Boolean
    abstract suspend fun getPumpStatus()
    abstract fun loadEvents(): PumpEnactResult?
    abstract fun bolus(detailedBolusInfo: DetailedBolusInfo): Boolean
    abstract fun highTempBasal(percent: Int, durationInMinutes: Int): Boolean // Rv2 only
    abstract fun tempBasalShortDuration(percent: Int, durationInMinutes: Int): Boolean // Rv2 only
    abstract fun tempBasal(percent: Int, durationInHours: Int): Boolean
    abstract fun tempBasalStop(): Boolean
    abstract fun extendedBolus(insulin: Double, durationInHalfHours: Int): Boolean
    abstract fun extendedBolusStop(): Boolean
    abstract fun setUserOptions(): PumpEnactResult?

    override fun onCreate() {
        super.onCreate()
        // Service lifetime scope on IO, like the io scheduler used before, cancelled in onDestroy
        // like the CompositeDisposable was cleared. UNDISPATCHED because RxBus has no replay, so a
        // scheduled collector could miss an event sent before it starts.
        rxBus.toFlow(EventBTChange::class)
            .collectResilient(scope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { event ->
                if (event.state === EventBTChange.Change.DISCONNECT) {
                    aapsLogger.debug(LTag.PUMP, "Device was disconnected " + event.deviceName) //Device was disconnected
                    if (preferences.get(DanaStringNonKey.RName) == event.deviceName) {
                        mSerialIOThread?.disconnect("BT disconnection broadcast")
                        rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTED))
                    }
                }
            }
        rxBus.toFlow(EventAppExit::class)
            .collectResilient(scope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) {
                aapsLogger.debug(LTag.PUMP, "EventAppExit received")
                mSerialIOThread?.disconnect("Application exit")
                stopSelf()
            }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent): IBinder? {
        return mBinder
    }

    override fun onStartCommand(intent: Intent, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    val isConnected: Boolean
        get() = mRfcommSocket?.isConnected == true
    val isHandshakeInProgress: Boolean
        get() = isConnected && mHandshakeInProgress

    fun finishHandshaking() {
        mHandshakeInProgress = false
        rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.CONNECTED, 0))
    }

    fun disconnect(from: String) {
        mSerialIOThread?.disconnect(from)
        mRfcommSocket = null
        mSerialIOThread = null
    }

    fun stopConnecting() {
        mSerialIOThread?.disconnect("stopConnecting")
    }

    /**
     * Sends [message] to the pump and waits for its answer.
     *
     * @return true only when the pump answered and did not refuse. `failed` alone does not say it: only an answer sets it,
     * so a message with no link, or with a lost answer, had `failed` false and a write was taken as done.
     */
    protected fun sendToPump(message: MessageBase): Boolean {
        val serialIOThread = mSerialIOThread ?: return false
        serialIOThread.sendMessage(message)
        return message.isReceived && !message.failed
    }

    /**
     * Whether the pump gives [basal] after a profile write. [written]: the pump answered the write and took it. With no
     * answer the pump may have taken it all the same, so its basal, read back with [read], tells. Taken as failed, such a
     * write rang a false alarm; taken as done when it never reached the pump, AAPS ran a basal the pump did not give.
     */
    protected fun pumpGivesBasal(written: Boolean, read: MessageBase, basal: Array<Double>): Boolean {
        if (written) return true
        if (!sendToPump(read)) return false
        val onPump = danaPump.pumpProfiles?.getOrNull(danaPump.activeProfile) ?: return false
        return basal.indices.all { abs(onPump[it] - basal[it]) < BASAL_TOLERANCE }
    }

    fun connect() {
        if (isConnecting) return
        Thread(Runnable {
            mHandshakeInProgress = false
            isConnecting = true
            getSocketForSelectedPump()
            if (mRfcommSocket == null) {
                isConnecting = false
                return@Runnable  // Device not found
            }
            try {
                mRfcommSocket?.connect()
            } catch (e: IOException) {
                if (e.message?.contains("socket closed") == true) {
                    aapsLogger.error("Unhandled exception", e)
                }
            }
            if (isConnected) {
                mSerialIOThread?.disconnect("Recreate SerialIOThread")
                mSerialIOThread = SerialIOThread(aapsLogger, mRfcommSocket!!, messageHashTable(), danaPump)
                mHandshakeInProgress = true
                rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.HANDSHAKING, 0))
            }
            isConnecting = false
        }).start()
    }

    fun getSocketForSelectedPump() {
        val deviceName = preferences.get(DanaStringNonKey.RName)
        mRfcommSocket = rfcommTransport.getSocketForDevice(deviceName)
        if (mRfcommSocket == null) {
            if (!deviceNotFoundShown) rxBus.send(EventShowSnackbar(rh.gs(R.string.devicenotfound), EventShowSnackbar.Type.Error))
            deviceNotFoundShown = true
        } else deviceNotFoundShown = false
    }

    fun bolusStop() {
        aapsLogger.debug(LTag.PUMP, "bolusStop >>>>> @ ${bolusProgressData.state.value?.delivered?.cU ?: 0.0}")
        val stop = MsgBolusStop(injector)
        danaPump.bolusStopForced = true
        if (isConnected) {
            sendToPump(stop)
            // Bound the retries: re-check the connection each iteration and cap at 10s so a lost stop
            // ack or a link drop mid-stop can't spin this thread forever.
            val giveUpAt = System.currentTimeMillis() + 10 * 1000L
            while (!danaPump.bolusStopped && isConnected && System.currentTimeMillis() < giveUpAt) {
                sendToPump(stop)
                SystemClock.sleep(200)
            }
            if (!danaPump.bolusStopped) {
                aapsLogger.warn(LTag.PUMP, "bolusStop: no stop confirmation (connected=$isConnected) — forcing stopped after timeout")
                danaPump.bolusStopped = true
            }
        } else {
            danaPump.bolusStopped = true
        }
    }

    fun loadHistory(type: Byte): PumpEnactResult {
        val result = pumpEnactResultProvider()
        if (!isConnected) return result
        val msg: MessageBase = when (type) {
            RecordTypes.RECORD_TYPE_ALARM     -> MsgHistoryAlarm(injector)
            RecordTypes.RECORD_TYPE_BASALHOUR -> MsgHistoryBasalHour(injector)
            RecordTypes.RECORD_TYPE_BOLUS     -> MsgHistoryBolus(injector)
            RecordTypes.RECORD_TYPE_CARBO     -> MsgHistoryCarbo(injector)
            RecordTypes.RECORD_TYPE_DAILY     -> MsgHistoryDailyInsulin(injector)
            RecordTypes.RECORD_TYPE_ERROR     -> MsgHistoryError(injector)
            RecordTypes.RECORD_TYPE_GLUCOSE   -> MsgHistoryGlucose(injector)
            RecordTypes.RECORD_TYPE_REFILL    -> MsgHistoryRefill(injector)
            RecordTypes.RECORD_TYPE_SUSPEND   -> MsgHistorySuspend(injector)

            else                              -> error("Unsupported type")
        }
        danaPump.historyDoneReceived = false
        sendToPump(MsgPCCommStart(injector))
        SystemClock.sleep(400)
        sendToPump(msg)
        // A real Korean DanaR sends its records and no "done" (2026-11-10): the read waited until the pump dropped the
        // link about 100 s later, and the queue with it. Its records came about every 50 ms, so a quiet link is the end.
        val completed = waitForHistoryDone(endWhenQuietFor = HISTORY_QUIET_MS)
        SystemClock.sleep(200)
        sendToPump(MsgPCCommStop(injector))
        if (completed) result.success(true).comment("OK")
        else result.success(false).comment(CoreUiStrings.connection_error)
        return result
    }

    /**
     * Waits until the pump says the history upload is done, or the link is gone.
     *
     * Capped at 5 minutes, like DanaRS. Without the cap, a lost "history done" message on a link that
     * still reported connected kept this loop, and so the whole command queue, busy forever (#5209).
     *
     * @param endWhenQuietFor when not null, it also ends when the pump has sent nothing for this long
     * @return false when the history is not complete: the link ended before the pump was done, or the time limit was reached
     */
    protected fun waitForHistoryDone(endWhenQuietFor: Long? = null): Boolean {
        val startWait = System.currentTimeMillis()
        while (!danaPump.historyDoneReceived && mRfcommSocket?.isConnected == true) {
            val now = System.currentTimeMillis()
            if (now - startWait > T.mins(5).msecs()) {
                aapsLogger.error(LTag.PUMPCOMM, "Timeout waiting for history done")
                return false
            }
            if (endWhenQuietFor != null && now - max(startWait, mSerialIOThread?.lastMessageAt ?: 0) > endWhenQuietFor) {
                aapsLogger.debug(LTag.PUMPCOMM, "No history done, but the pump sent nothing for $endWhenQuietFor ms: the history is read")
                return true
            }
            SystemClock.sleep(100)
        }
        if (!danaPump.historyDoneReceived) aapsLogger.warn(LTag.PUMPCOMM, "The link ended during the history read")
        return danaPump.historyDoneReceived
    }

    fun waitForWholeMinute() {
        while (true) {
            val time = dateUtil.now()
            val timeToWholeMinute = 60000 - time % 60000
            if (timeToWholeMinute !in 3000..59800) break
            rxBus.send(EventPumpStatusChanged(rh.gs(R.string.waitingfortimesynchronization, (timeToWholeMinute / 1000).toInt())))
            SystemClock.sleep(min(timeToWholeMinute, 100))
        }
    }

    suspend fun doSanityCheck() {
        PumpSuspendSync.followStatus(pumpSync, aapsLogger, danaPump.pumpSuspended, dateUtil.now(), activePlugin.activePump.model(), activePlugin.activePump.serialNumber())
        val (temporaryBasal, extendedBolus) = pumpSync.expectedPumpState()

        // Temporary basal. A stop of the pump is the record of the line above, not a temp basal of the pump.
        if (temporaryBasal?.type == PumpSync.TemporaryBasalType.PUMP_SUSPEND) {
            // nothing to compare
        } else if (temporaryBasal != null) {
            if (danaPump.isTempBasalInProgress) {
                if (temporaryBasal.rate != danaPump.tempBasalPercent.toDouble()
                    || abs(temporaryBasal.timestamp - danaPump.tempBasalStart) > START_TOLERANCE_MS
                ) { // Close current temp basal
                    notificationManager.post(NotificationId.UNSUPPORTED_ACTION_IN_PUMP, TextRef.AndroidRes(app.aaps.pump.danar.R.string.unsupported_action_in_pump))
                    aapsLogger.error(LTag.PUMP, "Different temporary basal found running AAPS: " + (temporaryBasal.toString() + " DanaPump " + danaPump.temporaryBasalToString()))
                    pumpSync.syncTemporaryBasalWithPumpId(
                        danaPump.tempBasalStart,
                        PumpRate(danaPump.tempBasalPercent.toDouble()),
                        danaPump.tempBasalDuration,
                        false,
                        PumpSync.TemporaryBasalType.NORMAL,
                        danaPump.tempBasalStart,
                        activePlugin.activePump.model(),
                        activePlugin.activePump.serialNumber()
                    )
                }
            } else {
                pumpSync.syncStopTemporaryBasalWithPumpId(
                    dateUtil.now(),
                    dateUtil.now(),
                    activePlugin.activePump.model(),
                    activePlugin.activePump.serialNumber()
                )
                notificationManager.post(NotificationId.UNSUPPORTED_ACTION_IN_PUMP, TextRef.AndroidRes(app.aaps.pump.danar.R.string.unsupported_action_in_pump))
                aapsLogger.error(LTag.PUMP, "Temporary basal should not be running. Sending stop to AAPS")
            }
        } else {
            if (danaPump.isTempBasalInProgress) { // Create new
                val start = startInAaps(danaPump.tempBasalStart) { from, to -> persistenceLayer.getTemporaryBasalsStartingFromTimeToTime(from, to, true).map { it.ids } }
                pumpSync.syncTemporaryBasalWithPumpId(
                    start,
                    PumpRate(danaPump.tempBasalPercent.toDouble()),
                    danaPump.tempBasalDuration,
                    false,
                    PumpSync.TemporaryBasalType.NORMAL,
                    start,
                    activePlugin.activePump.model(),
                    activePlugin.activePump.serialNumber()
                )
                notificationManager.post(NotificationId.UNSUPPORTED_ACTION_IN_PUMP, TextRef.AndroidRes(app.aaps.pump.danar.R.string.unsupported_action_in_pump))
                aapsLogger.error(LTag.PUMP, "Temporary basal should be running: DanaPump " + danaPump.temporaryBasalToString())
            }
        }
        // Extended bolus
        if (extendedBolus != null) {
            if (danaPump.isExtendedInProgress) {
                if (extendedBolus.rate != danaPump.extendedBolusAbsoluteRate
                    || abs(extendedBolus.timestamp - danaPump.extendedBolusStart) > START_TOLERANCE_MS
                ) { // Close current extended
                    notificationManager.post(NotificationId.UNSUPPORTED_ACTION_IN_PUMP, TextRef.AndroidRes(app.aaps.pump.danar.R.string.unsupported_action_in_pump))
                    aapsLogger.error(LTag.PUMP, "Different extended bolus found running AAPS: " + (extendedBolus.toString() + " DanaPump " + danaPump.extendedBolusToString()))
                    pumpSync.syncExtendedBolusWithPumpId(
                        danaPump.extendedBolusStart,
                        PumpRate(danaPump.extendedBolusAmount),
                        danaPump.extendedBolusDuration,
                        activePlugin.activePump.isFakingTempsByExtendedBoluses,
                        // Its own start, as setExtendedBolus does. The temp basal's start was 0 with no temp basal, and a
                        // second extended bolus set on the pump only updated the ended record of the first one.
                        danaPump.extendedBolusStart,
                        activePlugin.activePump.model(),
                        activePlugin.activePump.serialNumber()
                    )
                }
            } else {
                pumpSync.syncStopExtendedBolusWithPumpId(
                    dateUtil.now(),
                    dateUtil.now(),
                    activePlugin.activePump.model(),
                    activePlugin.activePump.serialNumber()
                )
                notificationManager.post(NotificationId.UNSUPPORTED_ACTION_IN_PUMP, TextRef.AndroidRes(app.aaps.pump.danar.R.string.unsupported_action_in_pump))
                aapsLogger.error(LTag.PUMP, "Extended bolus should not be running. Sending stop to AAPS")
            }
        } else {
            if (danaPump.isExtendedInProgress) { // Create new
                notificationManager.post(NotificationId.UNSUPPORTED_ACTION_IN_PUMP, TextRef.AndroidRes(app.aaps.pump.danar.R.string.unsupported_action_in_pump))
                aapsLogger.error(LTag.PUMP, "Extended bolus should not be running:  DanaPump " + danaPump.extendedBolusToString())
                val start = startInAaps(danaPump.extendedBolusStart) { from, to -> persistenceLayer.getExtendedBolusesStartingFromTimeToTime(from, to, true).map { it.ids } }
                pumpSync.syncExtendedBolusWithPumpId(
                    start,
                    PumpRate(danaPump.extendedBolusAmount),
                    danaPump.extendedBolusDuration,
                    activePlugin.activePump.isFakingTempsByExtendedBoluses,
                    start,
                    activePlugin.activePump.model(),
                    activePlugin.activePump.serialNumber()
                )
            }
        }
    }

    /**
     * The start under which AAPS already knows what the pump runs, or [pumpStart] when it does not know it.
     *
     * The pump gives no start, only how many seconds ago it was, so the start of one and the same temp basal or extended
     * bolus differs by a second or so from one read to the next. The start is also its pump id. After the same pump was
     * unpaired and paired again AAPS runs neither, and with a start that is one second off it did not find its record: it
     * stored a new one from the pairing on, and did not count what the pump gave before.
     *
     * A record with a pump end id is another one, which the pump ended or a later one replaced. The last record without
     * one is what the pump runs: only the change of pump ended it in AAPS.
     */
    private suspend fun startInAaps(pumpStart: Long, recorded: suspend (from: Long, to: Long) -> List<IDs>): Long {
        val pumpType = activePlugin.activePump.model().id
        val pumpSerial = activePlugin.activePump.serialNumber()
        return recorded(pumpStart - START_TOLERANCE_MS, pumpStart + START_TOLERANCE_MS)
            .lastOrNull { it.endId == null && it.pumpType == pumpType && it.pumpSerial == pumpSerial }
            ?.pumpId ?: pumpStart
    }

    protected companion object {

        /** Two starts not further apart than this are one start, see [startInAaps]. */
        const val START_TOLERANCE_MS = 10_000L

        /** The records of a history read come about every 50 ms; this long with nothing means the pump has sent them all. */
        const val HISTORY_QUIET_MS = 10_000L

        /** The pump keeps a rate in hundredths of a unit; the record sent to it adds 0.00001 against a cut. */
        const val BASAL_TOLERANCE = 0.005

        /** A pump clock off by more than this (1.5 h) is not set by AAPS: the user sets it on the pump. */
        const val LARGE_TIME_DIFFERENCE_SECONDS = 60 * 60 * 1.5
    }
}
