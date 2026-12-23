package app.aaps.pump.ap550s.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager as AndroidNotificationManager
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import app.aaps.core.data.configuration.Constants
import app.aaps.core.data.model.GV
import app.aaps.core.data.model.BS
import app.aaps.core.data.pump.defs.BasalUpdateResult
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.Action
import app.aaps.core.data.ue.Sources
import app.aaps.core.data.ue.ValueWithUnit
import app.aaps.core.interfaces.alerts.LocalAlertUtils
import app.aaps.core.interfaces.aps.IobTotal
import app.aaps.core.interfaces.aps.Loop
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.db.ProcessedTbrEbData
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.logging.UserEntryLogger
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.profile.ProfileFunction
import app.aaps.core.interfaces.profile.ProfileUtil
import app.aaps.pump.ap550s.database.Ap550HistoryRecordDao
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.queue.Command
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventAppExit
import app.aaps.core.interfaces.rx.events.EventBTChange
import app.aaps.pump.ap550s.events.EventBolusStart
import app.aaps.pump.ap550s.events.EventCurrentBasalChange
import app.aaps.pump.ap550s.events.EventGetCfgChangeRecord
import app.aaps.pump.ap550s.events.EventGetOtherLog
import app.aaps.pump.ap550s.events.EventGetResetVentRecord
import app.aaps.core.interfaces.rx.events.EventInitializationChanged
import app.aaps.core.interfaces.rx.events.EventPumpStatusChanged
import app.aaps.core.interfaces.rx.events.EventShowSnackbar
import app.aaps.pump.ap550s.events.EventUISPumpStatusChanged
import app.aaps.pump.ap550s.keys.Ap550BooleanKey
import app.aaps.pump.ap550s.keys.Ap550BooleanNonKey
import app.aaps.pump.ap550s.keys.Ap550IntNonKey
import app.aaps.pump.ap550s.keys.Ap550LongNonKey
import app.aaps.pump.ap550s.keys.Ap550StringNonKey
import app.aaps.core.interfaces.ui.UiInteraction
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.utils.notify
import app.aaps.core.utils.waitMillis
import app.aaps.core.objects.workflow.MetroService
import app.aaps.database.AppRepository
import app.aaps.database.entities.GlucoseValue
import app.aaps.pump.ap550s.AP550Pump
import app.aaps.pump.ap550s.AP550PumpPlugin
import app.aaps.pump.ap550s.BLEStateReceiver
import app.aaps.pump.ap550s.R
import app.aaps.pump.ap550s.comm.MessageBase
import app.aaps.pump.ap550s.utils.CRC
import app.aaps.pump.ap550s.comm.MessageHashTableAP550
import app.aaps.pump.ap550s.comm.MsgBgReadingsDataFromTime
import app.aaps.pump.ap550s.comm.MsgBolusStart
import app.aaps.pump.ap550s.comm.MsgBolusStop
import app.aaps.pump.ap550s.comm.MsgBumpLog
import app.aaps.pump.ap550s.comm.MsgCfgChangeIndexSync
import app.aaps.pump.ap550s.comm.MsgCfgChangeRecordSync
import app.aaps.pump.ap550s.comm.MsgCheckValue
import app.aaps.pump.ap550s.comm.MsgDisconnectBle
import app.aaps.pump.ap550s.comm.MsgErrorArray
import app.aaps.pump.ap550s.comm.MsgGetBolusTempbasalLog
import app.aaps.pump.ap550s.comm.MsgGetBolusTempbasalLogIndex
import app.aaps.pump.ap550s.comm.MsgGetLogIndex
import app.aaps.pump.ap550s.comm.MsgHistoryAlarm
import app.aaps.pump.ap550s.comm.MsgHistoryBasalHour
import app.aaps.pump.ap550s.comm.MsgHistoryBasalModify
import app.aaps.pump.ap550s.comm.MsgHistoryBolus
import app.aaps.pump.ap550s.comm.MsgHistoryCarbo
import app.aaps.pump.ap550s.comm.MsgHistoryDailyInsulin
import app.aaps.pump.ap550s.comm.MsgHistoryError
import app.aaps.pump.ap550s.comm.MsgHistoryGlucose
import app.aaps.pump.ap550s.comm.MsgHistoryParamModify
import app.aaps.pump.ap550s.comm.MsgHistoryRefill
import app.aaps.pump.ap550s.comm.MsgHistorySuspend
import app.aaps.pump.ap550s.comm.MsgHostId
import app.aaps.pump.ap550s.comm.MsgInitConnPairingCode
import app.aaps.pump.ap550s.comm.MsgInitConnStatusBasic
import app.aaps.pump.ap550s.comm.MsgInitConnStatusBolus
import app.aaps.pump.ap550s.comm.MsgInitConnStatusTime
import app.aaps.pump.ap550s.comm.MsgRemainingInsulin
import app.aaps.pump.ap550s.comm.MsgResetVentRecordIndexSync
import app.aaps.pump.ap550s.comm.MsgResetVentRecordSync
import app.aaps.pump.ap550s.comm.MsgSetCarbsEntry
import app.aaps.pump.ap550s.comm.MsgSetExtendedBolusStart
import app.aaps.pump.ap550s.comm.MsgSetExtendedBolusStop
import app.aaps.pump.ap550s.comm.MsgSetPumpMute
import app.aaps.pump.ap550s.comm.MsgSetSingleBasalProfile
import app.aaps.pump.ap550s.comm.MsgSetTempBasalAbsoluteStart
import app.aaps.pump.ap550s.comm.MsgSetTempBasalStart
import app.aaps.pump.ap550s.comm.MsgSetTempBasalStop
import app.aaps.pump.ap550s.comm.MsgSetTime
import app.aaps.pump.ap550s.comm.MsgSettingActiveProfile
import app.aaps.pump.ap550s.comm.MsgSettingBasal
import app.aaps.pump.ap550s.comm.MsgSettingGlucose
import app.aaps.pump.ap550s.comm.MsgSettingMaxValues
import app.aaps.pump.ap550s.comm.MsgSettingMeal
import app.aaps.pump.ap550s.comm.MsgSettingProfileRatios
import app.aaps.pump.ap550s.comm.MsgSettingPumpTime
import app.aaps.pump.ap550s.comm.MsgSettingShippingInfo
import app.aaps.pump.ap550s.comm.MsgStatus
import app.aaps.pump.ap550s.comm.MsgStatusBasic
import app.aaps.pump.ap550s.comm.MsgStatusBolusExtended
import app.aaps.pump.ap550s.comm.MsgStatusPumpMute
import app.aaps.pump.ap550s.comm.MsgStatusTempBasal
import app.aaps.pump.ap550s.comm.MsgStatusTempBasalAbsolute
import app.aaps.pump.ap550s.comm.MsgStopInjection
import app.aaps.pump.ap550s.comm.MsgTempBasalHistory
import app.aaps.pump.ap550s.comm.RecordTypes
import app.aaps.pump.ap550s.comm.Ap550MessageDeps
import app.aaps.pump.libap550s_sdk.UiSurgicalSDK
import app.aaps.pump.ap550s.database.DatabaseHelper
import app.aaps.pump.ap550s.defs.ConnectStatus
import app.aaps.pump.ap550s.events.EventAP550CheckState
import app.aaps.pump.ap550s.events.EventAP550NewBG
import app.aaps.pump.ap550s.events.EventAP550NewStatus
import app.aaps.pump.ap550s.events.EventAP550Reconnect
import app.aaps.pump.ap550s.events.EventBlePair
import app.aaps.pump.ap550s.events.EventProfileNeedsUpdate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.apache.commons.lang3.StringUtils
import java.lang.reflect.InvocationTargetException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.Timer
import java.util.TimerTask
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Provider
import kotlin.math.abs
import kotlin.math.min

import app.aaps.core.data.model.TE
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.interfaces.configuration.ConfigBuilder
import app.aaps.pump.ap550s.events.EventAlarmListToXiaozhi
import app.aaps.pump.ap550s.events.EventBumpProfileSetOk
import app.aaps.pump.ap550s.events.EventLastBolus
import app.aaps.pump.ap550s.events.EventPumpSuspendedChange
import app.aaps.core.objects.constraints.ConstraintObject
import app.aaps.pump.ap550s.database.Ap550HistoryRecord
import app.aaps.pump.ap550s.events.EventBolusChange
import app.aaps.pump.ap550s.events.EventDosageChange
import app.aaps.pump.ap550s.events.EventMaxValue
import app.aaps.pump.ap550s.utils.ConnectUtil

/**
 * Identifier reported by pre-DCN18 firmware on AP550_DEVICE_ID. Those pumps are not supported and
 * are refused during connect; DCN18 and newer firmware uses a different identifier and encrypted
 * communication.
 */
private const val PRE_DCN18_VERSION_STRING = "CY8CKIT-062 PSoC 6 BLE Pioneer Kit"

class AP550ExecutionService : MetroService() {

    @Inject lateinit var aapsLogger: AAPSLogger
    @Inject lateinit var rxBus: RxBus
    @Inject lateinit var context: Context
    @Inject lateinit var resourceHelper: ResourceHelper
    @Inject lateinit var ap550Pump: AP550Pump
    @Inject lateinit var fabricPrivacy: FabricPrivacy
    @Inject lateinit var dateUtil: DateUtil
    @Inject lateinit var profileFunction: ProfileFunction
    @Inject lateinit var ap550PumpPlugin: AP550PumpPlugin
    @Inject lateinit var commandQueue: CommandQueue
    @Inject lateinit var pumpSync: PumpSync
    @Inject lateinit var dataUtil: DateUtil
    @Inject lateinit var uiInteraction: UiInteraction
    @Inject lateinit var rh: ResourceHelper
    @Inject lateinit var uel: UserEntryLogger
    @Inject lateinit var profileUtil: ProfileUtil
    @Inject lateinit var bolusProgressData: BolusProgressData
    @Inject lateinit var notificationManager: NotificationManager
    @Inject lateinit var preferences: Preferences

    @Inject lateinit var localAlertUtils: LocalAlertUtils
    @Inject lateinit var activePlugin: ActivePlugin
    @Inject lateinit var constraintChecker: ConstraintsChecker
    @Inject lateinit var loop: Loop
    @Inject lateinit var repository: AppRepository
    @Inject lateinit var persistenceLayer: PersistenceLayer
    @Inject lateinit var pumpEnactResultProvider: Provider<PumpEnactResult>
    @Inject lateinit var processedTbrEbData: ProcessedTbrEbData
    @Inject lateinit var ap550HistoryRecordDao: Ap550HistoryRecordDao


    @Inject lateinit var messageHashTableAP550: MessageHashTableAP550
    @Inject lateinit var messageDeps: Ap550MessageDeps

    private val uiSurgicalSDK: UiSurgicalSDK = UiSurgicalSDK.getInstance()
    private var key: ByteArray? = null
    private var mReadBuff = ByteArray(0)

    @Inject lateinit var connectUtil: ConnectUtil
    @Inject lateinit var configBuilder: ConfigBuilder

    // Service lifetime. Cancelled in onDestroy.
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    // Core calls (PersistenceLayer, PumpSync, CommandQueue, IobCobCalculator, LocalAlertUtils) are
    // suspend on this branch. Message handlers run on the BLE callback thread and hand their
    // persistence/sync work off to Ap550MessageDeps.messageSyncScope (see MessageBase.launchSync)
    // instead of blocking the callback. The runBlocking calls left in this service only run on the
    // service's own background threads and the command executor, never on the BLE callback thread.
    // Nothing here runs on the main thread.

    protected var mDevName: String? = null
    protected var mDevMac: String? = null
    protected var mBinder: IBinder? = null

    //protected BluetoothSocket mRfcommSocket;
    protected var mBTDevice: BluetoothDevice? = null
    protected val AP550_SERVICE_UUID = UUID.fromString("00004d35-0000-1000-8000-00805f9b34fb")
    protected val AP550_DEVICE_ID = UUID.fromString("0000180A-0000-1000-8000-00805F9B34FB")
    protected val AP550_DATA_TX_GATT_CHARACTERISTIC_UUID =
        UUID.fromString("0000ffe8-0000-1000-8000-00805f9b34fb")
    val AP550_DATA_RX_GATT_CHARACTERISTIC_UUID =
        UUID.fromString("0000ffe8-0000-1000-8000-00805f9b34fb")
    protected val CLIENT_CHARACTERISTIC_CONFIG =
        UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    protected val AP550_DATA_DCN_GATT_CHARACTERISTIC_UUID =
        UUID.fromString("00002A27-0000-1000-8000-00805F9B34FB")
    protected var mHandshakeInProgress = false
    private var mtuExchangeSuccess = false
    protected var lastApproachingDailyLimit: Long = 0

    @Volatile
    private var mConnectionState = BluetoothProfile.STATE_DISCONNECTING
    private var processedMessage: MessageBase? = null
    private val handler: Handler? = null
    private var sDatabaseHelper: DatabaseHelper? = null
    private var timer: Timer? = null
    private val liveExecutor = Executors.newSingleThreadScheduledExecutor()
    private var pumpStatusTask: ScheduledFuture<*>? = null
    private var connectStatusTimer: Timer? = null
    private var task: TimerTask? = null
    private var connectStatusTask: TimerTask? = null

    private var localBleSwitchReceiver: BroadcastReceiver? = null

    private var lastConnectStatus: Boolean = false
    var isPairSuccess: Boolean = false
    var timeZoneChanged = false

    // Reconnect right after the service starts
    private var lastReconnect: Long = 0

    // First status query one minute after the service starts
    private var lastquerytime: Long = System.currentTimeMillis() - 1 * 60 * 1000

    private var lastcheckCGMtime: Long = System.currentTimeMillis()

    private val scheduledExecutor = Executors.newScheduledThreadPool(1)
    private var onceSchedule = false
    var isBolusStart = false  // Has the bolus already started

    inner class LocalBinder : Binder() {

        val serviceInstance: AP550ExecutionService
            get() = this@AP550ExecutionService
    }

    /**
     * Promotes the service to a foreground service with type connectedDevice.
     *
     * On Android 14+ that type requires the BLUETOOTH_CONNECT runtime permission to be granted.
     * The service is bound at app start, before the user can grant anything, so the permission may
     * still be missing here. In that case we skip the promotion: the service keeps running as a
     * bound service, and [connect] promotes it once the permission is granted.
     */
    private fun maybeStartForeground() {
        if (ActivityCompat.checkSelfPermission(
                this, Manifest.permission.BLUETOOTH_CONNECT
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            aapsLogger!!.warn(
                LTag.PUMPBTCOMM,
                "BLUETOOTH_CONNECT not granted yet, skipping foreground promotion"
            )
            return
        }
        aapsLogger!!.debug(LTag.PUMPBTCOMM, "Test_ble_connect startForeground")
        val channelId = "ap550_service_channel"
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("AP550 Pump Service")
            .setContentText("AP550 Pump Service is running...")
            .setSmallIcon(R.drawable.reconnect)
            .build()
        // Android 8.0+ requires a notification channel
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "AP550 Pump Service",
                AndroidNotificationManager.IMPORTANCE_LOW
            )
            (getSystemService(NOTIFICATION_SERVICE) as AndroidNotificationManager)
                .createNotificationChannel(channel)
        }
        try {
            startForeground(1, notification)
        } catch (e: IllegalStateException) {
            // Android 12+ throws ForegroundServiceStartNotAllowedException (a subclass) when a
            // background app calls this. Reconnects are often started by the keep-alive alarm in
            // the background, so this is a normal case: the service stays a bound service and the
            // next promotion attempt from the foreground retries.
            aapsLogger!!.warn(LTag.PUMPBTCOMM, "Foreground promotion rejected by the system", e)
        } catch (e: SecurityException) {
            // The permission was revoked between the check above and the call.
            aapsLogger!!.warn(LTag.PUMPBTCOMM, "Foreground promotion lost the permission race", e)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        aapsLogger!!.debug(LTag.PUMPBTCOMM, "Test_ble_connect onStartCommand")
        return START_STICKY
    }

    override fun onBind(intent: Intent): IBinder? {
        return mBinder
    }

    override fun onCreate() {
        super.onCreate()
        mBinder = LocalBinder()
        rxBus.toFlow(EventBTChange::class)
            .collectResilient(scope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { event ->
                if (event.state === EventBTChange.Change.DISCONNECT) {
                    aapsLogger.debug(
                        LTag.PUMP, "Device was disconnected " + event.deviceName
                    ) //Device was disconnected
                    if (Build.VERSION.SDK_INT > Build.VERSION_CODES.R) {
                        if (ActivityCompat.checkSelfPermission(
                                this, Manifest.permission.BLUETOOTH_CONNECT
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            return@collectResilient
                        }
                    }
                    if (mBTDevice != null && mBTDevice!!.name != null && mBTDevice!!.name == event.deviceName) {
                        //disconnect("BT disconnection broadcast");
                        rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTED))
                    }
                }
            }
        rxBus.toFlow(EventAppExit::class)
            .collectResilient(scope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) {
                aapsLogger.debug(LTag.PUMP, "EventAppExit received")
                disconnect("Application exit")
                stopSelf()
            }

        rxBus.toFlow(EventCurrentBasalChange::class)
            .collectResilient(scope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) {
                sendMessage(MsgStatusBasic(messageDeps))
                sendMessage(MsgSettingBasal(messageDeps))
            }

        rxBus.toFlow(EventBolusStart::class)
            .collectResilient(scope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) {
                sendMessage(MsgStatus(messageDeps))
            }

        rxBus.toFlow(EventPumpStatusChanged::class)
            .collectResilient(scope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { event ->
                when (event.status) {
                    EventPumpStatusChanged.Status.DISCONNECTED -> {
                        aapsLogger.debug(LTag.PUMP, "Test_ble_connect: EventPumpStatusChanged: rxBus.toFlow, lastConnectStatus=$lastConnectStatus disconnect")
                        // The QueueWorker sends DISCONNECTED when the queue is drained, but ap550
                        // ignores that request and keeps the link. Only log a real disconnect
                        // (isConnected is false), so the connection history shows no false entries.
                        if (lastConnectStatus && !isConnected) {
                            ap550Pump.scanStatusRecord(ConnectStatus.Disconnected)
                            // lastConnectStatus = false
                        }
                    }

                    EventPumpStatusChanged.Status.CONNECTED -> {
                        aapsLogger.debug(LTag.PUMP, "Test_ble_connect:EventPumpStatusChanged: rxBus.toFlow, ap550Pump.paired=${ap550Pump.paired}, isConnected=$isConnected, Connected")
                        if (ap550Pump.paired && isConnected) {
                            ap550Pump.scanStatusRecord(ConnectStatus.Connected)
                            // lastConnectStatus = true
                        }
                    }
                    else -> {}
                }
            }

        rxBus.toFlow(EventAP550Reconnect::class)
            .collectResilient(scope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) {
                aapsLogger.debug(LTag.PUMP, "Test_ble_connect:EventAP550Reconnect: ap550Pump.paired=${ap550Pump.paired}, isConnected=$isConnected")
                if (System.currentTimeMillis() - lastReconnect > 2 * 60 * 1000) {
                    aapsLogger.debug(LTag.PUMP, "Reconnect by EventAP550Reconnect")
                    lastReconnect = System.currentTimeMillis()
                    connect("reconnected")
                }
            }

        rxBus.toFlow(EventAP550CheckState::class)
            .collectResilient(scope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) {
                val now = System.currentTimeMillis()
                val agoMinutes = ((now - ap550Pump.lastConnection) / 60.0 / 1000.0).toInt()
                aapsLogger.debug(LTag.PUMP, "Test_ble_connect:CHECKSTATE paired=${ap550Pump.paired}, isConnected=$isConnected, CHECKSTATE")
                aapsLogger.debug(LTag.PUMP, "Test_ble_connect:CHECKSTATE last communication time agoMinutes=$agoMinutes")
                // Last connection more than 5 min ago, and last query more than 2 min ago
                // The function checks whether the pump is connected and paired. If so, it queries;
                // otherwise it sends a reconnect broadcast.
                if (now - ap550Pump.lastConnection > 5 * 60 * 1000 && System.currentTimeMillis() - lastquerytime > 2 * 60 * 1000) {
                    if (ap550Pump.paired && isConnected) {
                        // The status query talks to the pump, so it must go through CommandQueue and
                        // run one command at a time with bolus/temp basal. Update lastquerytime here
                        // (as handleQueryPumpStatus did when called directly) so the keep-alive
                        // alarm does not enqueue the same read again while it waits in the queue.
                        val lastQueryAgoMs = now - lastquerytime
                        lastquerytime = now
                        aapsLogger.debug(LTag.PUMP,
                            "KeepAlive: queuing READSTATUS via CommandQueue, lastConnectionAgoMinutes=$agoMinutes, lastQueryAgoMs=$lastQueryAgoMs, paired=true, isConnected=true")
                        scope.launch {
                            val queueStart = System.currentTimeMillis()
                            val result = commandQueue.readStatus(AP550PumpPlugin.KEEP_ALIVE_STATUS_REASON)
                            aapsLogger.debug(LTag.PUMP,
                                "KeepAlive: queued READSTATUS finished, success=${result.success}, comment=${result.comment}, waitedMs=${System.currentTimeMillis() - queueStart}")
                        }
                    } else {
                        // No pump conversation on this branch (disconnect bookkeeping and reconnect
                        // broadcast); keep it synchronous so the reconnect watchdog is unchanged.
                        aapsLogger.debug(LTag.PUMP,
                            "KeepAlive: not eligible for queued READSTATUS (paired=${ap550Pump.paired}, isConnected=$isConnected) -> direct handleQueryPumpStatus()")
                        handleQueryPumpStatus()
                    }
                } else {
                    aapsLogger.debug(LTag.PUMP,
                        "KeepAlive: skip, lastConnectionAgoMs=${now - ap550Pump.lastConnection}, lastQueryAgoMs=${now - lastquerytime}")
                }

                // Daily pump TDD pull, triggered at the day rollover. Rate-limited, so the pump does not crash;
                val today = LocalDate.now(ZoneId.systemDefault())
                val lastSyncDate = preferences.get(Ap550StringNonKey.LastPumpTddSyncDate)
                val lastAttempt = preferences.get(Ap550LongNonKey.LastPumpTddFetchAttemptTime)
                val withinWindow = now - lastAttempt < 3 * 60 * 60 * 1000L
                if (today.toString() != lastSyncDate && !withinWindow) {
                    preferences.put(Ap550LongNonKey.LastPumpTddFetchAttemptTime, now)
                    fetchPumpTddToRawSp()
                }
            }

        rxBus.toFlow(EventBlePair::class)
            .collectResilient(scope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { event ->
                if (event.status) {
                    aapsLogger.debug(LTag.PUMP, "Test_ble_connect: EventBlePair: rxBus.toFlow, Paired")
                    isPairSuccess = true
                    // Right after the Bluetooth pairing succeeds, queue a pump status read
                    scope.launch { commandQueue.readStatus("paired success") }
                } else {
                    aapsLogger.debug(LTag.PUMP, "Test_ble_connect: EventBlePair: rxBus.toFlow, NoPair")
                    isPairSuccess = false
                }
                // As soon as Bluetooth connects, check for a 550SE. A 550SE uses percent mode only.
                val nameValue = preferences.getIfExists(Ap550StringNonKey.BtDeviceName)
                if (nameValue != null) {
                    if(nameValue.contains("E")){
                        preferences.put(Ap550BooleanKey.BasalIsPercent, true)
                        ap550PumpPlugin.pumpDescription.tempBasalStyle  = PumpDescription.PERCENT // A 550SE only has percent
                    }
                }

            }

        rxBus.toFlow(EventUISPumpStatusChanged::class)
            .collectResilient(scope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { event ->
                aapsLogger.debug(LTag.PUMP, "EventUISPumpStatusChanged: rxBus.toFlow, isConnected=${event.status}")
                if (event.status) {
                    aapsLogger.debug(LTag.PUMP, "EventUISPumpStatusChanged: isConnected=${event.status}")
                    if(syncPumpTime()){  // Fetch the bolus record right after a reconnect
                        bolusRecord("fetch bolus record after reconnect")
                    }
                }

            }
        rxBus.toFlow(EventBolusStart::class)
            .collectResilient(scope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { event ->
                isBolusStart = event.bolusStart
                aapsLogger.debug(LTag.PUMP, "EventBolusStart: rxBus.toFlow, isBolusStart=$isBolusStart")
            }

        rxBus.toFlow(EventGetOtherLog::class)
            .collectResilient(scope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { event ->
                if (event.logType == 0) {
                    sendMessage(MsgBumpLog(messageDeps, 0))
                } else if (event.logType == 2) {
                    sendMessage(MsgGetBolusTempbasalLog(messageDeps, 2))
                } else {
                    aapsLogger.debug(LTag.PUMP, "EventGetOtherLog: rxBus.toFlow, logType=${event.logType}")
                }
            }

        rxBus.toFlow(EventGetResetVentRecord::class)
            .collectResilient(scope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { event ->
                sendMessage(MsgResetVentRecordSync(messageDeps, event.recordIndex))
                aapsLogger.debug(LTag.PUMP, "receive EventGetResetVentRecord: recordIndex=${event.recordIndex}")
            }
        rxBus.toFlow(EventGetCfgChangeRecord::class)
            .collectResilient(scope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { event ->
                sendMessage(MsgCfgChangeRecordSync(messageDeps, event.recordIndex))
                aapsLogger.debug(LTag.PUMP, "receive EventGetCfgChangeRecord: recordIndex=${event.recordIndex}")
            }

        val macAddress = preferences.get(Ap550StringNonKey.MacAddress)
        if (!StringUtils.isEmpty(macAddress)) {
            isPairSuccess = true
        }
        aapsLogger.debug(LTag.PUMP, "Test_ble_connect: onCreate isPairSuccess=${isPairSuccess}")
        BLEStateReceiver.register(applicationContext)
        localBleSwitchReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == "com.localbroadcast.BLE_SWITCH") {
                    val reason = intent.getStringExtra("reason")
                    if (isConnected && reason == "bluetooth is off") {
                        disconnect("bluetooth is off")
                        rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTED))
                    }
                }
            }
        }
        if(preferences.get(Ap550BooleanKey.BasalIsPercent)){
            ap550PumpPlugin.pumpDescription.tempBasalStyle = PumpDescription.PERCENT
        }else{
            ap550PumpPlugin.pumpDescription.tempBasalStyle = PumpDescription.ABSOLUTE
        }
        aapsLogger.debug(LTag.PUMP, "Test_ble_connect: onCreate ap550PumpPlugin.pumpDescription.tempBasalStyle=${ap550PumpPlugin.pumpDescription.tempBasalStyle}")

        val filter = IntentFilter()
        filter.addAction("com.localbroadcast.BLE_SWITCH")
        LocalBroadcastManager.getInstance(this)
            .registerReceiver(localBleSwitchReceiver as BroadcastReceiver, filter)
        rxBus.send(EventAP550Reconnect())
        maybeStartForeground()
        // On service start, load the pairing data from SP into ap550Pump
        ap550Pump.device_name_for_pair = preferences.get(Ap550StringNonKey.BtDeviceName)
        ap550Pump.mac_address_for_pair = preferences.get(Ap550StringNonKey.MacAddress)
        ap550Pump.sn_for_pair = preferences.get(Ap550StringNonKey.SerialNumber)
        // Restore the in-memory serial number too, so sync calls right after
        // reconnect (before the pump answers Shipping Info) carry the right serial.
        // Empty on first bind, so nothing is set then.
        if (StringUtils.isNotEmpty(ap550Pump.sn_for_pair)) {
            ap550Pump.serialNumber = ap550Pump.sn_for_pair
        }
        // On the first bind, read the reset/vent history index and store it in SP
        if (StringUtils.isEmpty(ap550Pump.sn_for_pair)) {
            ap550Pump.pumpIsFirstBindForVentResetRecord = true
            ap550Pump.pumpIsFirstBindForCfgChangeRecord = true
        }
    }

    // Fetch the pump daily totals into the global raw SP. loadHistory blocks and busy-waits, so it
    // must never run on the main thread. @Synchronized stops two concurrent pump talks. The
    // in-hospital / pump-off guard lives on the upload side.
    @Synchronized
    fun fetchPumpTddToRawSp(): Boolean {
        // The in-hospital / pump-off guard is handled on the upload side (handlePumpTdd)
        if (!isConnected || !ap550Pump!!.paired) {
            aapsLogger!!.debug(LTag.PUMP, "TDD upload - fetch skipped: pump not connected or not paired(connected=$isConnected, paired=${ap550Pump!!.paired})")
            return false
        }
        loadHistory(RecordTypes.RECORD_TYPE_DAILY)
        val zone = ZoneId.systemDefault()
        val startOfToday = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
        val startOfYesterday = startOfToday - 24L * 60 * 60 * 1000
        val sixMonthsAgo = startOfToday - 180 * 24 * 60 * 60 * 1000L
        // Fetch the last 6 months, today excluded. "Contains yesterday" is the real success test,
        // because loadHistory can report a false success. SQL filters the lower bound by index.
        val fetched = runBlocking { ap550HistoryRecordDao.allFromByType(sixMonthsAgo, RecordTypes.RECORD_TYPE_DAILY) }
            .filter { it.timestamp < startOfToday }
        val hasYesterday = fetched.any { it.timestamp in startOfYesterday until startOfToday }
        if (hasYesterday) {
            val arr = JSONArray()
            fetched.forEach { rec ->
                arr.put(JSONObject()
                    .put("timestamp", rec.timestamp)
                    .put("basal", rec.dailyBasal)
                    .put("bolus", rec.dailyBolus))
            }
            aapsLogger!!.debug(LTag.PUMP,"TDD upload - fetched pump daily totals: ${fetched.size} records, " +
                    "oldest=${dateUtil!!.dateAndTimeAndSecondsString(fetched.minOf { it.timestamp })}, " +
                    "newest=${dateUtil!!.dateAndTimeAndSecondsString(fetched.maxOf { it.timestamp })}")
            preferences.put(Ap550StringNonKey.CloudPumpTddRaw, arr.toString())
            preferences.put(Ap550StringNonKey.LastPumpTddSyncDate, LocalDate.now(zone).toString())
        } else {
            aapsLogger!!.debug(LTag.PUMP, "TDD upload - the fetched pump daily totals hold no yesterday data")
        }
        return hasYesterday
    }


    /**
     * Writes a suspend/resume therapy event from a non-suspend SDK callback.
     * See the note on [scope] for why this blocks.
     */
    private fun pumpSyncInsert(
        timestamp: Long,
        type: TE.Type,
        note: String? = null,
        pumpId: Long? = null,
        pumpType: PumpType,
        pumpSerial: String
    ) = runBlocking {
        pumpSync.insertTherapyEventIfNewWithTimestamp(timestamp, type, note, pumpId, pumpType, pumpSerial)
    }

    private fun updatePumpData() {
        if (timer == null) {
            timer = Timer()
        }
        if (task == null) {
            task = object : TimerTask() {
                override fun run() {
                    aapsLogger!!.debug(LTag.PUMPBTCOMM, "Test_ble_connect updatePumpData timer")
                    if (isConnected) {
                        try {
                            aapsLogger!!.debug(LTag.PUMP, "Test_pumpStatus updatePumpData")
                            pumpStatus
                        } catch (e: Exception) {
                            aapsLogger!!.error("Unhandled exception", e)
                        }
                        rxBus!!.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.CONNECTED))
                    } else {
                        aapsLogger!!.debug(LTag.PUMPBTCOMM, "BT is not connected")
                    }
                }
            }
        }
        if (isConnected) {
            if (timer != null && task != null) {
                timer!!.schedule(task, (5 * 60 * 1000).toLong(), (5 * 60 * 1000).toLong())
            }
        } else {
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "BT is not connected")
        }
    }

    private fun query550PumpStatus() {
        try {
            aapsLogger!!.debug(LTag.PUMP, "Query 550 pump status")
            ap550Pump?.scanStatusRecord(ConnectStatus.Connected)
            sendMessage(MsgSettingMaxValues(messageDeps))
            if (syncPumpTime()) {
                sendMessage(MsgStatus(messageDeps))
                tempbasalRecord()
                bolusRecord("query pump status")
                sendMessage(MsgInitConnStatusBasic(messageDeps))     // Ask whether the pump is suspended
            }
            /* *************** Do not delete this code! It is the reset/fill history upload for Cloud; not added for now ****************
            if(now - preferences.get(Ap550LongNonKey.MsgHistoryRefill) > 59*60*1000){   // Sync the reset/fill history once per hour
                sendMessage(MsgHistoryRefill(injector!!))
                preferences.put(Ap550LongNonKey.MsgHistoryRefill, now)
                rxBus!!.send(EventRefillHistory())
            }
            */
            val statusBasic = MsgStatusBasic(messageDeps)
            sendMessage(statusBasic)
            if (statusBasic.isReceived && !statusBasic.failed) {
                val now = System.currentTimeMillis()
                ap550Pump!!.lastConnection = now
                preferences.put(Ap550LongNonKey.LastConnection, now)
            }
            sendMessage(MsgErrorArray(messageDeps))
            // Read the basal change log / other logs
            if (preferences.get(Ap550BooleanNonKey.IsGetLogIndex) == false || ap550Pump!!.basicIndex < 0 || ap550Pump!!.otherIndex < 0) {
                aapsLogger!!.debug(LTag.PUMPCOMM, "IsGetLogIndex=${preferences.get(Ap550BooleanNonKey.IsGetLogIndex)} otherIndex=${ap550Pump!!.otherIndex} basicIndex=${ap550Pump!!.basicIndex}")
                val mesGetLogIndex = MsgGetLogIndex(messageDeps)
                sendMessage(mesGetLogIndex)
            } else {
                val msgBumpLog = MsgBumpLog(messageDeps, 1)
                sendMessage(msgBumpLog)
            }

            // Read the bolus / temp basal log
//                if (sp?.getBoolean("IsGetBolusTempbasalLogIndex", false) == false || ap550Pump!!.bolusIndex < 0 || ap550Pump!!.tempBasalIndex < 0) {
//                    aapsLogger!!.debug(LTag.PUMPCOMM, "IsGetBolusTempbasalLogIndex=${sp?.getBoolean("IsGetBolusTempbasalLogIndex", false)} otherIndex=${ap550Pump!!.bolusIndex} basicIndex=${ap550Pump!!.tempBasalIndex}")
//                    val msgGetBolusTempbasalLogIndex = MsgGetBolusTempbasalLogIndex(injector!!)
//                    sendMessage(msgGetBolusTempbasalLogIndex)
//                } else {
//                    val msgGetBolusTempbasalLog = MsgGetBolusTempbasalLog(injector!!, 1)
//                    sendMessage(msgGetBolusTempbasalLog)
//                }

            // For DCN20
            // TODO
            if (ap550Pump!!.pumpVersionString != "2300") {
                val resetventrecordindexmsg = MsgResetVentRecordIndexSync(messageDeps)
                sendMessage(resetventrecordindexmsg)
                val cfgchangerecordindexmsg = MsgCfgChangeIndexSync(messageDeps)
                sendMessage(cfgchangerecordindexmsg)
                val statuspumpMute = MsgStatusPumpMute(messageDeps)
                sendMessage(statuspumpMute)
            }
            // Wait for handler-side persistence before callers react to the refreshed status.
            runBlocking { messageDeps.awaitPendingMessageSync() }
        } catch (e: Exception) {
            aapsLogger!!.error("Unhandled exception", e)
        }
    }

    private fun tempbasalRecord(): Boolean {
        if (!isConnected) return false
        // Let previously queued handler-side persistence finish so the query start is computed from
        // the same DB/preference state the old synchronous handlers left behind.
        runBlocking { messageDeps.awaitPendingMessageSync() }
        val now = System.currentTimeMillis()
        val lastestTempBasalTime = runBlocking {
            val disconnectStart = preferences.get(Ap550LongNonKey.TempBasalRunningTimestamp)
            if (preferences.get(Ap550BooleanNonKey.IsTempBasalRunningAfterDisconnect) &&
                disconnectStart > 0
            ) {
                // TBR was running when the link dropped. Even if AAPS already considers its duration
                // elapsed, start from its exact timestamp so a pump-side early cancel can be read back.
                disconnectStart
            } else {
                pumpSync.expectedPumpState().temporaryBasal
                    ?.takeIf { it.pumpSerial == ap550Pump.serialNumber }
                    ?.timestamp
                    ?: persistenceLayer
                        .getTemporaryBasalsStartingFromTime(now - 48 * 60 * 60 * 1000L, true)
                        .lastOrNull {
                            it.ids.pumpType == PumpType.AP550S &&
                                it.ids.pumpSerial == ap550Pump.serialNumber
                        }?.timestamp
            }
        }
        val tempBasalSynMsg = if (lastestTempBasalTime == null) {
            MsgTempBasalHistory(messageDeps, System.currentTimeMillis() - 5 * 60 * 60 * 1000)   // Fetch the pump temp basal history of the last 5 hours
        } else {
            if (preferences.get(Ap550BooleanNonKey.IsTempBasalRunningAfterDisconnect)) {
                aapsLogger?.debug(LTag.PUMPCOMM, "Fetch the latest temp basal record, lastestTempBasalTime - 13 * 1000: ${lastestTempBasalTime-13 * 1000}")
                MsgTempBasalHistory(messageDeps, lastestTempBasalTime - 13 * 1000)   // Fetch the latest temp basal record of the pump
            } else {
                aapsLogger?.debug(LTag.PUMPCOMM, "Fetch the latest temp basal record, lastestTempBasalTime: $lastestTempBasalTime")
                MsgTempBasalHistory(messageDeps, lastestTempBasalTime)   // Fetch the latest temp basal record of the pump
            }

        }
        sendMessage(tempBasalSynMsg)
        return true
    }

    fun bolusRecord(reason: String) {
        aapsLogger?.debug(LTag.PUMPCOMM, "Fetch bolus record - reason: $reason, isBolusStart = $isBolusStart")
        if (isBolusStart) return
        // Let previously queued handler-side persistence finish before reading the newest records.
        runBlocking { messageDeps.awaitPendingMessageSync() }
        // The default query start is two hours ago
        val twoHoursAgo = System.currentTimeMillis() - 2 * 60 * 60 * 1000
        // Start of the newest bolus and end of the newest extended bolus
        val newestBolusTime = runBlocking { persistenceLayer.getNewestBolus() }?.timestamp ?: twoHoursAgo
        // End of the newest extended bolus of this pump, including one that already finished.
        // Only records ending after twoHoursAgo can move the query start past the 2h default, so
        // the ones active at twoHoursAgo plus every one started since then cover it exactly.
        val newestExtendedBolusEndTime = runBlocking {
            val serial = ap550Pump.serialNumber
            (persistenceLayer.getExtendedBolusesActiveAt(twoHoursAgo) +
                persistenceLayer.getExtendedBolusesStartingFromTime(twoHoursAgo, true))
                .filter { it.ids.pumpType == PumpType.AP550S && it.ids.pumpSerial == serial }
                .maxOfOrNull { it.end }
        } ?: twoHoursAgo
        val queryStartTime = maxOf(newestBolusTime, newestExtendedBolusEndTime, twoHoursAgo)
        aapsLogger?.debug(LTag.PUMPCOMM, "Fetch bolus record - queryStartTime = $queryStartTime")
        // Send the sync message
        val bolusSynMsg = MsgRemainingInsulin(messageDeps, queryStartTime)
        sendMessage(bolusSynMsg)
    }

    private fun syncPumpTime(): Boolean {
        var syncSuccess = false
        val now = System.currentTimeMillis()
        if (ap550Pump!!.lastSyncPumpTime + 60 * 60 * 1000L < now || !ap550PumpPlugin!!.isInitialized() || ap550Pump!!.isNewPump || timeZoneChanged) {
            if (setPumpTime()) syncSuccess = true
            timeZoneChanged = false
            aapsLogger!!.debug(LTag.PUMP, "Test_ble_connect: 1h schedule time update")
        }
        return syncSuccess
    }

    private fun handleQueryPumpStatus() {
        lastquerytime = System.currentTimeMillis()
        handleQueryPumpStatusInternal()
    }

    /**
     * Entry point for the keep-alive READSTATUS command: runs the exact same logic as
     * [handleQueryPumpStatus] on the CommandQueue executor. [lastquerytime] is left alone because
     * the keep-alive handler already updated it when it queued the command, preserving the original
     * rate limit timing.
     */
    fun runKeepAliveStatusQuery() {
        val start = System.currentTimeMillis()
        aapsLogger?.debug(LTag.PUMP,
            "KeepAlive: runKeepAliveStatusQuery start on CommandQueue executor, paired=${ap550Pump?.paired}, isConnected=$isConnected, lastConnectStatus=$lastConnectStatus, lastquerytime=$lastquerytime")
        try {
            handleQueryPumpStatusInternal()
        } finally {
            aapsLogger?.debug(LTag.PUMP,
                "KeepAlive: runKeepAliveStatusQuery end, elapsedMs=${System.currentTimeMillis() - start}, paired=${ap550Pump?.paired}, isConnected=$isConnected, lastConnectStatus=$lastConnectStatus, lastquerytime=$lastquerytime")
        }
    }

    private fun handleQueryPumpStatusInternal() {
        aapsLogger?.debug(LTag.PUMP, "Test_ble_connect: handleQueryPumpStatus 5min schedule onceSchedule=$onceSchedule")
        try {
            aapsLogger?.debug(LTag.PUMP, "Test_ble_connect: handleQueryPumpStatus 5min schedule " +
                    "ap550Pump.paired=${ap550Pump!!.paired}, " +
                    "isConnected=$isConnected, " +
                    "lastConnectStatus=$lastConnectStatus")
            if (ap550Pump!!.paired && isConnected) {
                aapsLogger?.debug(LTag.PUMP, "Test_ble_connect: handleQueryPumpStatus to query550PumpStatus")
                query550PumpStatus()
                aapsLogger?.debug(LTag.PUMP, "KeepAlive: query550PumpStatus completed, paired=${ap550Pump!!.paired}, isConnected=$isConnected")
                // The bolus-started flag can only be cleared when the last bolus started more than
                // 5 minutes ago. A bolus is normally finished within 5 minutes.
                if (System.currentTimeMillis() - ap550Pump!!.lastBolusStartTimestamp > 5*60*1000L){
                    aapsLogger?.debug(LTag.PUMP, "Test_ble_connect: handleQueryPumpStatus: Bolus not started for 5 minutes, resetting bolus status")
                    isBolusStart = false   // Reset bolus status
                }
                if (!lastConnectStatus) {
                    // Pump disconnected -> connected
                    aapsLogger?.debug(LTag.PUMP, "Pump connection changed - last connection state was: $lastConnectStatus, disconnected -> connected!")
                    val pumpConnectedStatusErrorString = context?.getString(R.string.aaps_pump_connected)
                    if (pumpConnectedStatusErrorString != null) {
                        ap550Pump?.pumpType()?.let {
                            ap550Pump?.serialNumber?.let { it1 ->
                                runBlocking {
                                    pumpSync?.insertAnnouncement(
                                        pumpConnectedStatusErrorString,
                                        null,
                                        it,
                                        it1
                                    )
                                }
                            }
                        }
                    }
                }

                rxBus?.send(EventUISPumpStatusChanged(true))
                lastConnectStatus = true
                aapsLogger?.debug(LTag.PUMP, "KeepAlive: connected branch done, EventUISPumpStatusChanged(true) sent, lastConnectStatus=true")

            } else {
                ap550Pump?.scanStatusRecord(ConnectStatus.Disconnected)
                if (lastConnectStatus) {
                    // Pump connected -> disconnected
                    aapsLogger?.debug(LTag.PUMP, "Pump connection changed - last connection state was: $lastConnectStatus, connected -> disconnected!")
                    val pumpDisconnectedStatusErrorString = context?.getString(R.string.aaps_pump_disconnected)
                    if (pumpDisconnectedStatusErrorString != null) {
                        ap550Pump?.pumpType()?.let {
                            ap550Pump?.serialNumber?.let { it1 ->
                                runBlocking {
                                    pumpSync?.insertAnnouncement(
                                        pumpDisconnectedStatusErrorString,
                                        null,
                                        it,
                                        it1
                                    )
                                }
                            }
                        }
                    }
                }
                // If the pairing failed but the link connected, force the Bluetooth link down and
                // wait for the next connection. This guards the odd case where isConnected is not
                // reset after Bluetooth drops.
                if(!ap550Pump!!.paired && isConnected){
                    aapsLogger?.debug(LTag.PUMP, "Test_ble_connect:BLE connected, but pair failed")
                    disconnect("BLE connected, but pair failed")
                }
                rxBus?.send(EventUISPumpStatusChanged(false))
                rxBus?.send(EventAP550Reconnect())
                aapsLogger?.debug(LTag.PUMP, "Reconnect by handleQueryPumpStatus")
                lastConnectStatus = false
                aapsLogger?.debug(LTag.PUMP, "KeepAlive: disconnected branch done, EventUISPumpStatusChanged(false)/EventAP550Reconnect sent, lastConnectStatus=false")
            }
        } catch (e: Exception) {
            e.printStackTrace()
            aapsLogger?.debug(LTag.PUMP, "Timer exception occurred!")
            aapsLogger?.debug(LTag.PUMP, "KeepAlive: handleQueryPumpStatus exception: ${e.javaClass.simpleName}: ${e.message}")
            ap550Pump?.scanStatusRecord("Timer Exception")
        }
    }

    private fun handleQueryCGM() {
        val bgReading = runBlocking { persistenceLayer.getLastGlucoseValue() } ?: return
        aapsLogger?.debug(LTag.PUMP, "Test_ble_connect: handleQueryCGM, disconnect time over than 5min")
        if (bgReading.timestamp +  T.mins(8).msecs() < System.currentTimeMillis()) {
            runBlocking { localAlertUtils.checkStaleBGAlert() }
        }
    }

    private fun sendAuthentication() {
        val pairingCode = preferences.get(Ap550StringNonKey.PairingCode)
        aapsLogger!!.debug(LTag.PUMPBTCOMM, "Test_ble_connect sendAuthentication pairingCode=$pairingCode")
        if (!StringUtils.isEmpty(pairingCode) && pairingCode.length == 6) {
            val value = pairingCode.toInt()
            val msgInitConnPairingCode = MsgInitConnPairingCode(messageDeps, value)
            sendMessage(msgInitConnPairingCode)
            val msgHostId = MsgHostId(messageDeps)
            sendMessage(msgHostId)
        }
    }

    val pumpStatus: Unit
        get() {
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "Test_ble_connect pumpStatus start mtuExchangeSuccess=$mtuExchangeSuccess")
            if(!mtuExchangeSuccess) {
                return
            }
            try {
                rxBus!!.send(EventPumpStatusChanged(resourceHelper!!.gs(R.string.ap550_ble_connection_authentication)))
                aapsLogger!!.debug(LTag.PUMPBTCOMM, "Test_ble_connect pumpStatus start ap550Pump!!.paired=${ap550Pump!!.paired}")
                if (!ap550Pump!!.paired) {
                    aapsLogger!!.debug(LTag.PUMPBTCOMM, "Test_ble_connect pumpStatus paired failed BT connect is not authentication")
                    return
                }
                checkPumpVersion()
                aapsLogger!!.debug(LTag.PUMPBTCOMM, "Test_ble_connect pumpStatus paired success")
                rxBus!!.send(EventPumpStatusChanged(resourceHelper!!.gs(R.string.getting_pump_status)))

                val msgInitConnStatusBolus = MsgInitConnStatusBolus(messageDeps)
                val msgInitConnStatusBasic = MsgInitConnStatusBasic(messageDeps)
                val exStatusMsg = MsgStatusBolusExtended(messageDeps)
                val checkValue = MsgCheckValue(messageDeps)

                if (ap550Pump!!.isNewPump) {
                    sendMessage(checkValue)
                    if (!checkValue.isReceived) {
                        return
                    }
                }
                if (ap550Pump!!.isFirstConnect) {    // On the first connection, set the time right away
                    aapsLogger!!.debug(LTag.PUMP, "setPumpTime isFirstConnect")
                    ap550Pump!!.isFirstConnect = false
                    sendMessage(MsgSetTime(messageDeps, dateUtil?.now()!!))
                    sendMessage(MsgSettingPumpTime(messageDeps, ))
                    val timeDiff = (ap550Pump!!.getPumpTime() - System.currentTimeMillis()) / 1000L
                    if (abs(timeDiff) > 10) {
                        resourceHelper.let {
                            notificationManager.post(
                                NotificationId.INSIGHT_DATE_TIME_UPDATED,
                                it.gs(R.string.pump_time_updated_failed),
                                NotificationLevel.URGENT,
                                validMinutes = 60
                            )
                        }
                        ap550Pump!!.lastSyncPumpTime = System.currentTimeMillis()
                    } else {
                        notificationManager.dismiss(NotificationId.INSIGHT_DATE_TIME_UPDATED)
                        resourceHelper.let {
                            notificationManager.post(
                                NotificationId.INSIGHT_DATE_TIME_UPDATED,
                                it.gs(R.string.pump_time_updated),
                                NotificationLevel.INFO,
                                validMinutes = 30
                            )
                        }
                    }
                }
                handleQueryPumpStatus()
                // alarmForQueryPumpStatus()       // Start the 15 s timer
                onceSchedule = true
                val now = System.currentTimeMillis()
                if (ap550Pump!!.lastSettingsRead + 60 * 60 * 1000L < now || !ap550PumpPlugin!!.isInitialized() || ap550Pump!!.isNewPump) {
                    aapsLogger!!.debug(LTag.PUMP, "Test_Basal_Setting ap550Pump.lastSettingsRead: ${ap550Pump!!.lastSettingsRead} ap550PumpPlugein.isInitialized: ${ap550PumpPlugin!!.isInitialized()}" +
                            " ap550Pump.isNewPump: ${ap550Pump!!.isNewPump}")
                    rxBus!!.send(EventPumpStatusChanged(resourceHelper!!.gs(R.string.getting_pump_settings)))
                    sendMessage(MsgSettingActiveProfile(messageDeps))
                    sendMessage(MsgSettingShippingInfo(messageDeps))
                    // sendMessage(MsgSettingMeal(injector!!))
                    if(now- (preferences.get(Ap550LongNonKey.LastGetBasalTimestamp) ?: 0) > 60*60*1000){
                        aapsLogger!!.debug(LTag.PUMPCOMM, "Test_Basal_Setting Basal mismatch 0")
                        sendMessage(MsgSettingBasal(messageDeps))
                        preferences.put(Ap550LongNonKey.LastGetBasalTimestamp, now)
                    }
                    ap550Pump!!.lastSettingsRead = now
                }

                sendMessage(msgInitConnStatusBolus)
                sendMessage(msgInitConnStatusBasic)

                if (preferences.get(Ap550BooleanKey.BasalIsPercent) == true) {
                    rxBus!!.send(EventPumpStatusChanged(resourceHelper!!.gs(R.string.getting_temp_basal_status)))                   // Percent
                    val tempStatusMsg = MsgStatusTempBasal(messageDeps)
                    sendMessage(tempStatusMsg)
                } else {
                    val tempStatusAbsoluteMsg =
                        MsgStatusTempBasalAbsolute(messageDeps)                                            // absolue
                    rxBus!!.send(EventPumpStatusChanged(resourceHelper!!.gs(R.string.getting_temp_basal_absolute_status)))
                    sendMessage(tempStatusAbsoluteMsg)
                }

                rxBus!!.send(EventPumpStatusChanged(resourceHelper!!.gs(R.string.getting_extended_bolus_status)))
                sendMessage(exStatusMsg)
                rxBus!!.send(EventPumpStatusChanged(resourceHelper!!.gs(R.string.getting_bolus_status)))

                // Both checks below compare this against raw pump values, so it has to be the profile
                // as the pump sees it: the effective profile adjusted for insulin concentration.
                val profile = runBlocking { profileFunction!!.getProfile() }?.toPump()
                if (profile != null && Math.abs(ap550Pump!!.currentBasal - profile.getBasal()) >= ap550PumpPlugin!!.pumpDescription.basalStep) {
                    aapsLogger!!.debug(LTag.PUMPCOMM, "Test_Basal_Setting ap550Pump!!.currentBasal=${ap550Pump!!.currentBasal} profile.getBasal()=${profile.getBasal()}")
                    rxBus!!.send(EventPumpStatusChanged(resourceHelper!!.gs(R.string.getting_pump_settings)))
                    if(now- (preferences.get(Ap550LongNonKey.LastGetBasalTimestamp) ?: 0) > 60*60*1000){
                        aapsLogger!!.debug(LTag.PUMPCOMM, "Test_Basal_Setting Basal mismatch 1")
                        sendMessage(MsgSettingBasal(messageDeps))
                        preferences.put(Ap550LongNonKey.LastGetBasalTimestamp, now)
                    }

                    if (!ap550PumpPlugin!!.isThisProfileSet(profile) && !commandQueue.isRunning(
                            Command.CommandType.BASAL_PROFILE
                        )
                    ) {
                        rxBus!!.send(EventProfileNeedsUpdate())
                    }
                } else if (profile != null) {
                    notificationManager.dismiss(NotificationId.FAILED_UPDATE_PROFILE)
                }

                // Let handler-side persistence from the status messages above finish before the
                // status events are broadcast and before this call returns to its caller.
                runBlocking { messageDeps.awaitPendingMessageSync() }

                if (ap550Pump!!.getPumpTime() == 0L) {
                    ap550Pump!!.reset()
                    rxBus!!.send(EventAP550NewStatus())
                    rxBus!!.send(EventInitializationChanged())
                    return
                }

                rxBus!!.send(EventAP550NewStatus())
                rxBus!!.send(EventInitializationChanged())
                //NSUpload.uploadDeviceStatus();
                if (ap550Pump!!.dailyTotalUnits > ap550Pump!!.maxDailyTotalUnits * Constants.DAILY_RESERVOIR_LIMIT_WARNING) {
                    aapsLogger!!.debug(
                        LTag.PUMP,
                        "Approaching daily limit: " + ap550Pump!!.dailyTotalUnits + "/" + ap550Pump!!.maxDailyTotalUnits
                    )
                    if (System.currentTimeMillis() > lastApproachingDailyLimit + 30 * 60 * 1000) {
                        notificationManager.post(
                            NotificationId.APPROACHING_DAILY_LIMIT,
                            resourceHelper.gs(R.string.approaching_daily_limit),
                            NotificationLevel.URGENT
                        )
                        runBlocking {
                            pumpSync.insertAnnouncement(
                                resourceHelper.gs(R.string.approaching_daily_limit) + ": " + String.format(
                                    "%.3f", ap550Pump!!.dailyTotalUnits
                                ) + "/" + ap550Pump!!.maxDailyTotalUnits + "U",
                                null,
                                PumpType.AP550S,
                                ap550Pump!!.serialNumber
                            )
                        }
                        lastApproachingDailyLimit = System.currentTimeMillis()
                    }
                } else {
                    notificationManager.dismiss(NotificationId.APPROACHING_DAILY_LIMIT)
                }

                if (preferences.get(Ap550BooleanNonKey.IsGetLogIndex) == false || ap550Pump!!.basicIndex < 0 || ap550Pump!!.otherIndex < 0) {
                    aapsLogger!!.debug(LTag.PUMPCOMM, "IsGetLogIndex=${preferences.get(Ap550BooleanNonKey.IsGetLogIndex)} otherIndex=${ap550Pump!!.otherIndex} basicIndex=${ap550Pump!!.basicIndex}")
                    val mesGetLogIndex = MsgGetLogIndex(messageDeps)
                    sendMessage(mesGetLogIndex)
                }

            } catch (e: Exception) {
                aapsLogger!!.error("Unhandled exception", e)
            }
        }

    private var reconnectLastTime: Long = 0

    // Connect attempts run here, one at a time. The attempt waits for the MTU exchange (up to 10 s)
    // and the version read (up to 5 s), and those waits must not block the caller: the command
    // queue calls connect() from its loop and has to keep sending its once-per-second status
    // events while the attempt runs, like it does for the DanaRS and Medtrum drivers.
    private val connectExecutor = Executors.newSingleThreadExecutor()

    /** The running connect attempt, so a caller that needs the link can wait for it to finish. */
    private var connectAttempt: Future<*>? = null

    /**
     * True from the connect() call until the attempt finished, on the attempt's own thread or on
     * the caller's. This is what [isConnecting] reports. Android never reports STATE_CONNECTING
     * in the GATT callback, and the attempt itself runs on a background thread, so a separate
     * flag is the only honest source for it.
     */
    @Volatile
    private var connectAttemptRunning = false

    /** Upper bound for waiting on a connect attempt. An attempt takes at most ~15 s (MTU + version read). */
    private val joinConnectAttemptTimeoutSec = 30L
    ////////////////////////////////////////////////////////////////////////////////////////////////////
    fun connect(reason: String) {
        // Keep skipping the watchdog: the bluetooth radio was just toggled, so an immediate connect
        // would fail anyway. The next "Connection needed" call retries once the radio is back.
        if(reason == "watchdog") {
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "connect reason: $reason")
            return
        }
        // The common CommandExecutor (the old QueueWorker) calls this with "Connection needed" once a
        // second while the pump is disconnected. The old fork skipped those calls here and needed a
        // custom QueueWorker to reconnect with a special reason. That is not possible any more, so the
        // call is honoured instead; the rate limit below keeps the retry pace at one attempt per 12
        // seconds, like the old "Reconnect by 15s" queue loop did.
        // By now the permission must be granted (the connect below needs it too), so this is
        // the moment the bound service becomes a foreground service after a late grant.
        maybeStartForeground()
        // Reconnect at most once every 12 seconds
        if(System.currentTimeMillis() - reconnectLastTime < 12 * 1000)
        {
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "connect: too soon")
            return
        }
        // One attempt at a time. While an attempt runs, isConnecting stays true, so the command
        // queue waits instead of calling connect() again.
        if (connectAttemptRunning) {
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "connect: attempt already running")
            return
        }
        reconnectLastTime = System.currentTimeMillis()
        // Tell the rest of the driver the link is being dialled. isConnecting() below reports the
        // attempt flag; this keeps the internal state honest for disconnected()/disconnecting().
        mConnectionState = STATE_CONNECTING
        connectAttemptRunning = true
        val closeOldLink = !disconnected()
        connectAttempt = try {
            connectExecutor.submit {
                try {
                    if (closeOldLink) {
                        aapsLogger!!.debug(LTag.PUMPBTCOMM, "connect: Trying to disconnect")
                        disconnect("connect status is disconnected")
                        SystemClock.sleep(500)
                    }
                    aapsLogger!!.debug(LTag.PUMPBTCOMM, "connect: Trying to connect disconnected")
                    bTGATTForSelectedPump
                } finally {
                    // The attempt body can leave early (bad MAC, missing permission, failed MTU or
                    // version read). Clear the connecting state so the queue can try again.
                    if (mConnectionState != STATE_CONNECTED) mConnectionState = STATE_DISCONNECTED
                    // Set last: isConnected() and isConnecting() report on this flag.
                    connectAttemptRunning = false
                }
            }
        } catch (e: Exception) {
            // Only when the service is shutting down. Undo, so the queue can retry later.
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "connect: submit failed: ${e.message}")
            connectAttemptRunning = false
            mConnectionState = STATE_DISCONNECTED
            null
        }
    }

    /**
     * Waits until the running connect attempt has finished (link up or attempt given up).
     *
     * [connect] returns before the link is up, so a caller that needs the result right away -
     * the pairing wizard - waits for the attempt this way instead.
     */
    fun joinConnectAttempt() {
        try {
            connectAttempt?.get(joinConnectAttemptTimeoutSec, TimeUnit.SECONDS)
        } catch (e: Exception) {
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "joinConnectAttempt: ${e.message}")
        }
    }

    fun disconnectCommand() {
        val msgDisconnectBle = MsgDisconnectBle(messageDeps)
        sendMessage(msgDisconnectBle)
    }
    // Helper that checks the Bluetooth address format
    private fun isValidBluetoothAddress(address: String?): Boolean {
        if (address.isNullOrEmpty()) return false

        // Standard Bluetooth MAC format: XX:XX:XX:XX:XX:XX (six pairs of hex digits)
        val pattern = "([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}".toRegex()
        return pattern.matches(address)
    }

    fun stopResumePump(status: Int): PumpEnactResult {
        val result = pumpEnactResultProvider()
        if (!isConnected) {
            aapsLogger?.error(LTag.PUMPBTCOMM, "stopResumePump: Bluetooth is not connected")
            return result.success(false).enacted(false).comment(rh!!.gs(R.string.ap550_bt_not_connected))
        }
        val msgStopInjection = MsgStopInjection(messageDeps, status)
        sendMessage(msgStopInjection)
        return when {
            !msgStopInjection.isReceived -> {
                aapsLogger?.error(LTag.PUMPBTCOMM, "stopResumePump: the pump did not answer, communication timeout")
                result.success(false).enacted(false).comment(rh!!.gs(R.string.ap550_pump_no_response))
            }
            msgStopInjection.controlResult == 0 -> {
                aapsLogger?.error(LTag.PUMPBTCOMM, "stopResumePump: pump control failed, injection status=${msgStopInjection.pumpInjectionStatus}")
                result.success(false).enacted(false).comment(rh!!.gs(R.string.ap550_pump_control_failed))
            }
            else -> {
                aapsLogger?.debug(LTag.PUMPBTCOMM, "stopResumePump: control ok, injection status=${msgStopInjection.pumpInjectionStatus}")
                result.success(true).enacted(true).comment("OK")
            }
        }
    }

    fun mutePump() {
        // The pump is muted: turn the mute off
         if(ap550Pump?.pumpMuteStatus == true){
             val msgPumpMute = MsgSetPumpMute(messageDeps, 0)  // 0: unmute, 1: mute
             sendMessage(msgPumpMute)
         } else {
             val msgPumpMute = MsgSetPumpMute(messageDeps, 1)
             sendMessage(msgPumpMute)
         }
    }

    protected val bTGATTForSelectedPump: Unit
        get() {

            mDevMac = ap550Pump?.mac_address_for_pair
            mDevName = ap550Pump?.device_name_for_pair
            if(StringUtils.isEmpty(mDevName) || mDevName == "" || StringUtils.isEmpty(mDevMac) || mDevMac == "")
            {
                ap550Pump?.device_name_for_pair = preferences.get(Ap550StringNonKey.BtDeviceName)
                ap550Pump?.mac_address_for_pair = preferences.get(Ap550StringNonKey.MacAddress)
                ap550Pump?.sn_for_pair = preferences.get(Ap550StringNonKey.SerialNumber)
                aapsLogger?.debug(LTag.PUMPBTCOMM, "mDevName = " + mDevName)
                aapsLogger?.debug(LTag.PUMPBTCOMM, "mDevMac = " + mDevMac)
                aapsLogger?.debug(LTag.PUMPBTCOMM, "ap550Pump?.device_name_for_pair = " + ap550Pump?.device_name_for_pair)
                aapsLogger?.debug(LTag.PUMPBTCOMM, "ap550Pump?.mac_address_for_pair = " + ap550Pump?.mac_address_for_pair)
                aapsLogger?.debug(LTag.PUMPBTCOMM, "ap550Pump?.sn_for_pair = " + ap550Pump?.sn_for_pair)
            }
            mDevMac = ap550Pump?.mac_address_for_pair
            mDevName = ap550Pump?.device_name_for_pair
            // Check whether the MAC address is empty or invalid
            if (StringUtils.isEmpty(mDevMac) || mDevMac == "" || !isValidBluetoothAddress(mDevMac)) {
                aapsLogger!!.debug(LTag.PUMPBTCOMM, "No correct MAC address saved for pump")
                return
            }
            // mBluetoothAdapter = BluetoothAdapter.getDefaultAdapter()
            val bluetoothManager = getSystemService(BLUETOOTH_SERVICE) as BluetoothManager
            val mBluetoothAdapter = bluetoothManager.adapter
            aapsLogger?.debug(LTag.PUMPBTCOMM, "mDevName=$mDevName, mDevMac=$mDevMac mBluetoothAdapter != null=${mBluetoothAdapter!= null}")
            if (mBluetoothAdapter != null && !StringUtils.isEmpty(mDevMac)) {
                mBTDevice = mBluetoothAdapter.getRemoteDevice(mDevMac)
                if (Build.VERSION.SDK_INT > Build.VERSION_CODES.R) {
                    aapsLogger!!.debug(
                        LTag.PUMPBTCOMM,
                        "connect: Checking if we have permissions to connect"
                    )
                    if (ActivityCompat.checkSelfPermission(
                            this, Manifest.permission.BLUETOOTH_CONNECT
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        aapsLogger!!.debug(
                            LTag.PUMPBTCOMM,
                            "connect: We do not have permissions to connect  return"
                        )
                        return
                    }
                }

                mBluetoothDeviceName = mBTDevice!!.getName()
                mBluetoothDeviceAddress = mBTDevice!!.getAddress()
                aapsLogger!!.debug(LTag.PUMPBTCOMM, "connect: Trying to create a new connection.")
                if (Build.VERSION.SDK_INT > Build.VERSION_CODES.R) {
                    if (ActivityCompat.checkSelfPermission(
                            this, Manifest.permission.BLUETOOTH_CONNECT
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        return
                    }
                }
                aapsLogger!!.debug(
                    LTag.PUMPBTCOMM,
                    "connect: Trying to create a new connection. mBTDevice!!.connectGatt"
                )
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    aapsLogger!!.debug(
                        LTag.PUMPBTCOMM,
                        "connect: Trying to create a new connection. mBTDevice!!.connectGatt. BluetoothDevice.TRANSPORT_LE"
                    )
                    mBluetoothGatt = mBTDevice!!.connectGatt(
                        applicationContext, false, mGattCallback, BluetoothDevice.TRANSPORT_LE
                    )
                } else {
                    aapsLogger!!.debug(
                        LTag.PUMPBTCOMM,
                        "connect: Trying to create a new connection. mBTDevice!!.connectGatt. BluetoothDevice.TRANSPORT_CLASSIC"
                    )
                    mBluetoothGatt =
                        mBTDevice!!.connectGatt(applicationContext, false, mGattCallback)
                }

                aapsLogger!!.debug(LTag.PUMPBTCOMM, "connect: Trying to create a new connection, mtuExchangeSuccess=$mtuExchangeSuccess")
                // Wait for the MTU exchange
                // Wait at most 10 seconds. Leave the loop early if the MTU exchange succeeds.
                for (i in 0..19) {
                    if (mtuExchangeSuccess) {
                        val isSuccess = readVersion()
                        aapsLogger!!.debug(LTag.PUMPBTCOMM, "readVersion $isSuccess")

                        if (!isSuccess) {
                            aapsLogger!!.debug(LTag.PUMPBTCOMM, "readVersion timeout")
                            mHandshakeInProgress = false
                            disconnect("readVersion timeout")
                            return
                        }
                        if (ap550Pump!!.pumpVersionString == PRE_DCN18_VERSION_STRING) {
                            aapsLogger!!.error(
                                LTag.PUMPBTCOMM,
                                "connect: refusing pump with pre-DCN18 firmware: ${ap550Pump!!.pumpVersionString}"
                            )
                            rxBus.send(
                                EventShowSnackbar(
                                    resourceHelper!!.gs(R.string.ap550_pump_firmware_too_old_connect),
                                    EventShowSnackbar.Type.Error
                                )
                            )
                            mHandshakeInProgress = false
                            disconnect("unsupported pump firmware (before DCN18)")
                            return
                        }
                        aapsLogger!!.debug(LTag.PUMPBTCOMM, "DCN18 pump, read the dynamic key, pumpVersionString=${ap550Pump!!.pumpVersionString}")
                        readMessage()
                        aapsLogger!!.debug(LTag.PUMPBTCOMM, "MTU exchange success ap550Pump!!.paired=${ap550Pump!!.paired}")
                        if (!ap550Pump!!.paired) {
                            sendAuthentication()
                        }
                        break
                    } else {
                        SystemClock.sleep(500)
                    }
                    if (i >= 19 && !mtuExchangeSuccess) {
                        mHandshakeInProgress = false
                        disconnect("MTU exchange failed")
                        aapsLogger!!.debug(LTag.PUMPBTCOMM, "connect failed")
                        return
                    }
                }

            } else {
                rxBus.send(EventShowSnackbar(resourceHelper!!.gs(R.string.no_bt_adapter), EventShowSnackbar.Type.Error))
                aapsLogger!!.debug(LTag.PUMPBTCOMM, "No bluetooth adapter found, please check device is paired")
                return
            }
            if (mBTDevice == null) {
                rxBus.send(EventShowSnackbar(resourceHelper!!.gs(R.string.device_not_found), EventShowSnackbar.Type.Error))
                return
            }
        }
    private val mGattCallback: BluetoothGattCallback = object : BluetoothGattCallback() {
        @Synchronized
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            mStatus = status // for display in system status
            if (status == 133) {
                error133++
            } else {
                error133 = 0
            }
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "onState change status = $status, newState = $newState")
            when (newState) {
                BluetoothProfile.STATE_CONNECTING -> {
                    mConnectionState = STATE_CONNECTING
                    aapsLogger!!.debug(LTag.PUMPBTCOMM, "onConnectionStateChange: State connecting.")
                    rxBus!!.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.CONNECTING, 0))
                }

                BluetoothProfile.STATE_CONNECTED -> if (status == 0) {
                    mConnectionState = STATE_CONNECTED
                    aapsLogger!!.debug(LTag.PUMPBTCOMM, "onConnectionStateChange: Connected to GATT server. ap550Pump!!.paired=${ap550Pump!!.paired} isConnected=$isConnected")
                    if (ap550Pump!!.paired) {
                        rxBus!!.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.CONNECTED, 0))
                    }
                    handleConnectedStateChange()
                } else {
                    aapsLogger!!.debug(LTag.PUMPBTCOMM, "Not accepting CONNECTED change as status code is: $status")
                    if (status == 133) {
                        aapsLogger!!.debug(LTag.PUMPBTCOMM, "Treating as disconnected due to error 133 count: $error133")
                    }
                }

                BluetoothProfile.STATE_DISCONNECTING -> {
                    mConnectionState = STATE_DISCONNECTING
                    aapsLogger!!.debug(LTag.PUMPBTCOMM, "onConnectionStateChange: State disconnecting.")
                    rxBus!!.send(
                        EventPumpStatusChanged(
                            EventPumpStatusChanged.Status.DISCONNECTING, 0
                        )
                    )
                }

                BluetoothProfile.STATE_DISCONNECTED -> {
                    aapsLogger!!.debug(LTag.PUMPBTCOMM, "onConnectionStateChange: State disconnected, mtuExchangeSuccess=$mtuExchangeSuccess.")
                    mConnectionState = STATE_DISCONNECTED
                    mReadBuff = byteArrayOf()
                    ap550Pump!!.paired = false
                    rxBus!!.send(
                        EventPumpStatusChanged(
                            EventPumpStatusChanged.Status.DISCONNECTED, 0
                        )
                    )
//                    handleTempBasalWhenDisconnect()
                    handleDisconnectedStateChange()
                }
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            super.onServicesDiscovered(gatt, status)
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "Services discovered start")
            if (status != BluetoothGatt.GATT_SUCCESS) {
                aapsLogger!!.debug(LTag.PUMPBTCOMM, "onServicesDiscovered received: $status")
                return
            }
            val gattService = mBluetoothGatt!!.getService(AP550_SERVICE_UUID)
            if (gattService == null) {
                listAvailableServices(mBluetoothGatt)
            } else {
                mCharacteristicReceiver = gattService.getCharacteristic(AP550_DATA_TX_GATT_CHARACTERISTIC_UUID)
                if (mCharacteristicReceiver == null) {
                    aapsLogger!!.debug(LTag.PUMPBTCOMM, "onServicesDiscovered: characteristic $AP550_DATA_TX_GATT_CHARACTERISTIC_UUID not found")
                }
                val charaProp = mCharacteristicReceiver?.properties
                if (charaProp != null) {
                    if (charaProp or BluetoothGattCharacteristic.PROPERTY_NOTIFY > 0) {
                        try {
                            if (Build.VERSION.SDK_INT > Build.VERSION_CODES.R) {
                                if (ActivityCompat.checkSelfPermission(
                                        this@AP550ExecutionService,
                                        Manifest.permission.BLUETOOTH_CONNECT
                                    ) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    return
                                }
                            }
                            mBluetoothGatt?.setCharacteristicNotification(mCharacteristicReceiver, true)
                            val ap550Descriptor = mCharacteristicReceiver?.getDescriptor(CLIENT_CHARACTERISTIC_CONFIG)
                            aapsLogger!!.debug(LTag.PUMPBTCOMM, "AP550 Bluetooth Notification Descriptor found: " + ap550Descriptor?.uuid)
                            if (ap550Descriptor != null) {
                                ap550Descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                            }
                            mBluetoothGatt!!.writeDescriptor(ap550Descriptor)
                        } catch (e: Exception) {
                            aapsLogger!!.debug(LTag.PUMPBTCOMM, "Error setting notification value descriptor: $e")
                        }
                    }
                }
                mCharacteristicSend = gattService.getCharacteristic(AP550_DATA_RX_GATT_CHARACTERISTIC_UUID)
                if (mCharacteristicSend == null) {
                    aapsLogger!!.debug(LTag.PUMPBTCOMM, "onServicesDiscovered: AP550 characteristic $AP550_DATA_RX_GATT_CHARACTERISTIC_UUID not found")
                    return
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    SystemClock.sleep(200)
//                    mtuExchangeSuccess = exchangeGattMtu(512)
                    exchangeGattMtu(512)
                }

                if (isConnected) {
                    mHandshakeInProgress = false
                }
            }
        }

        override fun onCharacteristicRead(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int
        ) {
            super.onCharacteristicRead(gatt, characteristic, status)
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "onCharacteristicRead " + characteristic.uuid)
            val bytes = characteristic.value
            for (i in bytes.indices) {
                aapsLogger!!.debug(LTag.PUMPBTCOMM, "onCharacteristicRead value " + bytes[i])
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int
        ) {
            super.onCharacteristicWrite(gatt, characteristic, status)
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "onCharacteristicWrite " + characteristic.uuid)
        }

        override fun onDescriptorRead(
            gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int
        ) {
            super.onDescriptorRead(gatt, descriptor, status)
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "onDescriptorRead " + descriptor.uuid)
            val bytes = descriptor.value
            for (i in bytes.indices) {
                aapsLogger!!.debug(LTag.PUMPBTCOMM, "onCharacteristicChanged value " + bytes[i])
            }
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int
        ) {
            super.onDescriptorWrite(gatt, descriptor, status)
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "onDescriptorWrite " + descriptor.uuid)
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            super.onMtuChanged(gatt, mtu, status)
            if(mtu > 128) {
                mtuExchangeSuccess = true
            }
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "onMtuChanged: " + "device name: " + mBluetoothDeviceName + ", device address: " + mBluetoothDeviceAddress + ", MTU = " + mtu + ", status = " + status)
        }

        override fun onReadRemoteRssi(gatt: BluetoothGatt, rssi: Int, status: Int) {
            super.onReadRemoteRssi(gatt, rssi, status)
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "onReadRemoteRssi " + getGattStatusMessage(status) + ": " + rssi)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic
        ) {
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "onCharacteristicChanged-- " + characteristic.uuid)
            if (characteristic == null || characteristic.value == null) {
                aapsLogger!!.debug(LTag.PUMPBTCOMM, "characteristic data is null")
            }

            aapsLogger!!.debug(LTag.PUMPBTCOMM, "DCN18的泵，pumpVersionString=${ap550Pump!!.pumpVersionString}")

            val newData = key?.let { uiSurgicalSDK.decryptData(characteristic.value, it) }
            val length = ((newData?.get(2)?.toInt() ?: return) and 0xFF) + 7
            val availableBytes = length

            // 打印解密后的数据
            newData?.let {
                aapsLogger!!.debug(
                    LTag.PUMPBTCOMM,
                    "Decrypted data: ${MessageBase.toHexString(it)}"
                )
            }

            newData?.let { appendToBuffer(it, availableBytes) }

            val extractedBuff = cutMessageFromBuffer()
            if (extractedBuff == null) {
                aapsLogger!!.debug(LTag.PUMPBTCOMM, "extractedBuff data is null ")
                return
            }
            val command =
                extractedBuff[5].toInt() and 0xFF or (extractedBuff[4].toInt() shl 8 and 0xFF00)
            val message: MessageBase =
                if (processedMessage != null && processedMessage!!.command == command) (processedMessage)!! else {
                    // get it from hash table
                    messageHashTableAP550.findMessage(command)
                }
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "Test_ble_connect <<<<< " + message.messageName + " " + MessageBase.toHexString(extractedBuff))

            // process the message content. A corrupted frame must not take down the app:
            // handleMessage runs on the BLE callback thread, so any parse error is contained
            // here and the frame is dropped. Frames are already length/CRC validated in
            // cutMessageFromBuffer(); a variant shorter than the parser expects surfaces as
            // IndexOutOfBoundsException and is logged as a warning. notify() must still run in
            // every case, otherwise the sender thread blocks in waitMillis() for the timeout.
            message.isReceived = true
            try {
                message.handleMessage(extractedBuff)
            } catch (e: IndexOutOfBoundsException) {
                aapsLogger!!.warn(LTag.PUMPBTCOMM, "Frame too short for ${message.messageName} (${extractedBuff.size} bytes), dropped")
            } catch (e: Exception) {
                aapsLogger!!.error(LTag.PUMPBTCOMM, "handleMessage threw for ${message.messageName}", e)
            } finally {
                synchronized(message) { message.notify() }
            }
        }
    }

    /**
     * Displays all services and characteristics for debugging purposes.
     *
     * @param bluetoothGatt BLE gatt profile.
     */
    private fun listAvailableServices(bluetoothGatt: BluetoothGatt?) {
        aapsLogger!!.debug(LTag.PUMPBTCOMM, "Listing available services:")
        for (service in bluetoothGatt!!.services) {
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "Service: " + service.uuid.toString())
            for (characteristic in service.characteristics) {
                aapsLogger!!.debug(LTag.PUMPBTCOMM, "|-- Characteristic: " + characteristic.uuid.toString())
            }
        }
    }

    private fun exchangeGattMtu(mtu: Int): Boolean {
        var retry = 5
        var status = false
        while (false == status && retry > 0) {
            if (Build.VERSION.SDK_INT > Build.VERSION_CODES.R) {
                if (ActivityCompat.checkSelfPermission(
                        this, Manifest.permission.BLUETOOTH_CONNECT
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    return status
                }
            }
            status = mBluetoothGatt!!.requestMtu(mtu)
            if (status) {
                break
            } else {
                retry--
            }
        }
        val dataLog = formatForRootLocale(
            "[%1\$s | %2\$s] %3\$s request, MTU: %4\$d, Status: %5\$d",
            mBluetoothDeviceName,
            mBluetoothDeviceAddress,
            "Exchange GATT MTU",
            mtu,
            if (status) 0x00 else 0x01
        )
        aapsLogger!!.debug(LTag.PUMPBTCOMM, dataLog)
        return status
    }

    @Synchronized
    private fun handleConnectedStateChange() {
        if (mBluetoothGatt != null) {
            val result =
                if (Build.VERSION.SDK_INT > Build.VERSION_CODES.R && ActivityCompat.checkSelfPermission(
                        this, Manifest.permission.BLUETOOTH_CONNECT
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    return
                } else {
                    mBluetoothGatt!!.discoverServices()
                }
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "discover services: $result")
        } else {
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "Wanted to discover services but gatt was null!")
        }
    }

    private fun getGattStatusMessage(status: Int): String {
        val statusMessage: String
        statusMessage = if (status == BluetoothGatt.GATT_SUCCESS) {
            "SUCCESS"
        } else if (status == BluetoothGatt.GATT_FAILURE) {
            "FAILED"
        } else if (status == BluetoothGatt.GATT_WRITE_NOT_PERMITTED) {
            "NOT PERMITTED"
        } else if (status == 133) {
            "Found the strange 133 bug"
        } else {
            "UNKNOWN ($status)"
        }
        return statusMessage
    }

    @Synchronized
    private fun handleDisconnectedStateChange() {
        mtuExchangeSuccess = false
        disconnect("disconnect")
        // Clear it on disconnect, so the next connection does not reuse it
        // ap550Pump?.mac_address_for_pair = ""
        // ap550Pump?.device_name_for_pair = ""
        // ap550Pump?.sn_for_pair          = ""
        aapsLogger!!.debug(LTag.PUMPBTCOMM, "BLE disconnected in ble callback")
    }

    private fun handleTempBasalWhenDisconnect() {
        val nowTimestamp = dateUtil!!.now()
        // Runs off the caller thread on the same single lane as message handler persistence, so the
        // DB read happens after any previously queued handler sync and in arrival order relative to
        // MsgTempBasalHistory's preference writes.
        messageDeps.messageSyncScope.launch {
            val runningTempBasal = processedTbrEbData.getTempBasalIncludingConvertedExtended(nowTimestamp)
            if (runningTempBasal != null) {
                preferences.put(Ap550BooleanNonKey.IsTempBasalRunningAfterDisconnect, true)
                val timestamp = runningTempBasal.timestamp
                val serialNumber = runningTempBasal.ids.pumpSerial
                val duration =runningTempBasal.duration
                aapsLogger!!.debug("A running basal found at pump disconnect, time: $timestamp, duration: $duration, pump serial: $serialNumber")
                preferences.put(Ap550LongNonKey.TempBasalRunningTimestamp, timestamp)
                preferences.put(Ap550LongNonKey.TempBasalRunningDisconnectTimestamp, nowTimestamp)
                preferences.put(Ap550StringNonKey.TempBasalRunningSerialNumber, serialNumber!!)
                preferences.put(Ap550LongNonKey.TempBasalRunningDuration, duration)
            }
        }
    }

    // True when the GATT link is up AND the connect attempt (MTU exchange, version read,
    // authentication) has finished, so messages can actually be sent. The GATT callback sets
    // STATE_CONNECTED on link up only; the attempt flag covers the rest. Before the connect
    // went async, connect() blocked the caller until the attempt was done, which had the same
    // effect.
    val isConnected: Boolean
        get() = mConnectionState == STATE_CONNECTED && !connectAttemptRunning

    private enum class DISCOVERED {
        NULL, PENDING, COMPLETE
    }


    @Synchronized
    fun readVersion() : Boolean {
        // A disconnect from another thread (stopConnecting on queue timeout, user disconnect) can
        // close the link while this attempt is still waiting. Give up quietly instead of crashing.
        if (mBluetoothGatt == null) return false
        // Read the pump DCN
        val deviceDcnService = mBluetoothGatt!!.getService(AP550_DEVICE_ID)
        if (deviceDcnService == null) {
            listAvailableServices(mBluetoothGatt)
            return false
        } else {
            val dcnCharacteristic = deviceDcnService.getCharacteristic(AP550_DATA_DCN_GATT_CHARACTERISTIC_UUID)
            if (dcnCharacteristic == null) {
                aapsLogger!!.debug(LTag.PUMPBTCOMM, "onServicesDiscovered: characteristic $AP550_DATA_DCN_GATT_CHARACTERISTIC_UUID not found")
                return false
            }
            if (Build.VERSION.SDK_INT > Build.VERSION_CODES.R) {
                if (ActivityCompat.checkSelfPermission(
                        this@AP550ExecutionService,
                        Manifest.permission.BLUETOOTH_CONNECT
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    return false
                }
            }
            mBluetoothGatt!!.readCharacteristic(dcnCharacteristic)
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "Reading device version characteristic")

            // Wait up to 5 seconds, checking every 500 ms
            val startTime = System.currentTimeMillis()
            val timeout = 5000 // 5 second timeout
            var count = 0

            while (System.currentTimeMillis() - startTime < timeout) {
                synchronized(dcnCharacteristic) {
                    try {
                        count++
                        dcnCharacteristic.waitMillis(500)
                    } catch (e: InterruptedException) {
                        aapsLogger!!.error(LTag.PUMPBTCOMM, "readVersion InterruptedException", e)
                        return false
                    }
                }

                if (dcnCharacteristic.value != null) {
                    val versionBytes = dcnCharacteristic.value
                    val version = String(versionBytes, Charsets.UTF_8)
                    ap550Pump!!.pumpVersionString = version
                    aapsLogger!!.debug(LTag.PUMPBTCOMM, "Device version: $version")
                    return true
                }

                aapsLogger!!.error(LTag.PUMPBTCOMM, "Read version count $count")
            }
            return false
        }
    }

    @Synchronized
    fun readMessage() {
        if (mConnectionState != BluetoothProfile.STATE_CONNECTED) {
            aapsLogger!!.error(LTag.PUMPBTCOMM, "GATT not connected on readMessage")
            return
        }

        if (mCharacteristicSend == null || mBluetoothGatt == null) {
            aapsLogger!!.error(LTag.PUMPBTCOMM, "GATT or Characteristic is NULL")
            return
        }

        try {
            val isSuccess =
                if (Build.VERSION.SDK_INT > Build.VERSION_CODES.R &&
                    ActivityCompat.checkSelfPermission(
                        this, Manifest.permission.BLUETOOTH_CONNECT
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    aapsLogger!!.error(LTag.PUMPBTCOMM, "Bluetooth permission not granted")
                    return
                } else {
                    mBluetoothGatt!!.readCharacteristic(mCharacteristicSend)
                }

            aapsLogger!!.debug(LTag.PUMPBTCOMM, "readCharacteristic initiated, isSuccess = $isSuccess")

            // Wait for the read to finish
            synchronized(mCharacteristicSend!!) {
                try {
                    mCharacteristicSend!!.waitMillis(2000) // Wait up to 2 seconds
                } catch (e: InterruptedException) {
                    aapsLogger!!.error(LTag.PUMPBTCOMM, "readMessage InterruptedException", e)
                }
            }

            // Check whether the read succeeded
            if (mCharacteristicSend!!.value != null) {
                val value = mCharacteristicSend!!.value
                key = value
            } else {
                aapsLogger!!.error(LTag.PUMPBTCOMM, "No data received from characteristic")
            }

        } catch (e: Exception) {
            aapsLogger!!.error(LTag.PUMPBTCOMM, "readMessage exception: ", e)
        }
    }

    @Synchronized
    fun sendMessage(message: MessageBase?) {
        if (mConnectionState != BluetoothProfile.STATE_CONNECTED) {
            aapsLogger!!.error(LTag.PUMPBTCOMM, "GATT not connected on sendMessage")
            return
        }
        processedMessage = message
        val messageBytes = message!!.rawMessageBytes
        aapsLogger!!.debug(LTag.PUMPBTCOMM, "Test_ble_connect >>>>> " + message.messageName + " " + MessageBase.toHexString(messageBytes))
        val desc = message.messageClassName
        if (!desc.isNullOrEmpty()) {
            ap550Pump?.scanStatusRecord(desc)
        }
        Thread.sleep(200)
        if (mCharacteristicSend == null || mBluetoothGatt == null) {
            aapsLogger!!.error(LTag.PUMPBTCOMM, "GATT or Characteristic is NULL")
            return
        }
        try {
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "DCN18的泵, pumpVersionString=${ap550Pump!!.pumpVersionString}")
            val encryptmessageBytes = key?.let { uiSurgicalSDK.encryptData(messageBytes, it) }
            mCharacteristicSend!!.value = encryptmessageBytes
            val isSuccess =
                if (Build.VERSION.SDK_INT > Build.VERSION_CODES.R && ActivityCompat.checkSelfPermission(
                        this, Manifest.permission.BLUETOOTH_CONNECT
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    return
                } else {
                    mBluetoothGatt!!.writeCharacteristic(mCharacteristicSend)
                }
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "isSuccess = $isSuccess")
        } catch (e: Exception) {
            aapsLogger!!.error(LTag.PUMPBTCOMM, "sendMessage write exception: ", e)
        }
        if (message.messageName != "CMD_DISCONNECT_BLE" && message.messageName != "CMD_SEND_HOST_ID") {
            synchronized(message) {
                try {
                    message.waitMillis(2000)
                } catch (e: InterruptedException) {
                    aapsLogger!!.error(LTag.PUMPBTCOMM, "sendMessage InterruptedException", e)
                }
            }
        }

        // 等待泵的回复消息
        if (!message.isReceived) {
            message.handleMessageNotReceived()
            val desc = message.messageClassName
            if (!desc.isNullOrEmpty()) {
                ap550Pump?.scanStatusRecord("Not Received: $desc")
            }
            aapsLogger!!.error(LTag.PUMPBTCOMM, "Test_ble_connect Reply not received " + message.messageName)
            if (message.command == 0xF0F1) {
                ap550Pump!!.isNewPump = false
                aapsLogger!!.debug(LTag.PUMPBTCOMM, "Old firmware detected")
            }
        }
    }
    private fun appendToBuffer(newData: ByteArray, gotBytes: Int) {
        // add newData to mReadBuff
        val newReadBuff = ByteArray(mReadBuff.size + gotBytes)
        System.arraycopy(mReadBuff, 0, newReadBuff, 0, mReadBuff.size)
        System.arraycopy(newData, 0, newReadBuff, mReadBuff.size, gotBytes)
        mReadBuff = newReadBuff
    }

    private fun cutMessageFromBuffer(): ByteArray? {
        return if (mReadBuff.size > 1 && mReadBuff[0] == 0x7E.toByte() && mReadBuff[1] == 0x7E.toByte()) {
            val length = (mReadBuff[2].toInt() and 0xFF) + 7
            // Check if we have enough data
            if (mReadBuff.size < length) {
                return null
            }
            if (mReadBuff[length - 2] != 0x2E.toByte() || mReadBuff[length - 1] != 0x2E.toByte()) {
                mReadBuff = byteArrayOf()
                aapsLogger!!.error("wrong packet lenght=" + length + " data " + MessageBase.toHexString(mReadBuff))
                //disconnect("wrong packet");
                return null
            }
            val crc: Short = CRC.getCrc16(mReadBuff, 3, length - 7)
            val crcByte0 = (crc.toInt() and 0xFF).toByte()
            val crcByte1 = (crc.toInt() shr 8 and 0xFF).toByte()
            val crcByte0received = mReadBuff[length - 4]
            val crcByte1received = mReadBuff[length - 3]
            if (crcByte0 != crcByte0received || crcByte1 != crcByte1received) {
                aapsLogger!!.error(
                    "CRC Error" + String.format("%02x ", crcByte0) + String.format(
                        "%02x ", crcByte1
                    ) + String.format("%02x ", crcByte0received) + String.format(
                        "%02x ", crcByte1received
                    )
                )
                //disconnect("crc error");
                mReadBuff = byteArrayOf()
                return null
            }
            // Packet is verified here. extract data
            val extractedBuff = ByteArray(length)
            System.arraycopy(mReadBuff, 0, extractedBuff, 0, length)
            // remove extracted data from read buffer
            val unprocessedData = ByteArray(mReadBuff.size - length)
            System.arraycopy(mReadBuff, length, unprocessedData, 0, unprocessedData.size)
            mReadBuff = unprocessedData
            extractedBuff
        } else {
            aapsLogger!!.error("Wrong beginning of packet len=" + mReadBuff.size + "    " + MessageBase.toHexString(mReadBuff))
            //disconnect("Wrong beginning of packet");
            mReadBuff = byteArrayOf()
            null
        }
    }

    // True while a connect attempt runs, from the connect() call until the attempt finished. The
    // command queue relies on this to keep its once-per-second status events going and to not send
    // commands while the attempt is still setting the link up.
    val isConnecting: Boolean
        get() = connectAttemptRunning

    fun disconnecting(): Boolean {
        return mConnectionState == STATE_DISCONNECTING
    }

    fun disconnected(): Boolean {
        return mConnectionState == STATE_DISCONNECTED
    }

    val isHandshakeInProgress: Boolean
        get() = isConnected && mHandshakeInProgress

    fun finishHandshaking() {
        mHandshakeInProgress = false
    }

    fun disconnect(reason: String): Boolean {
        if (mBluetoothGatt != null) {
            // refreshDeviceCache(mBluetoothGatt)
            mConnectionState = STATE_DISCONNECTED
            mtuExchangeSuccess = false
            if (Build.VERSION.SDK_INT > Build.VERSION_CODES.R) {
                if (ActivityCompat.checkSelfPermission(
                        this, Manifest.permission.BLUETOOTH_CONNECT
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    return false
                }
            }
            mBluetoothGatt!!.disconnect()
            handleTempBasalWhenDisconnect()
            SystemClock.sleep(100)
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "mBluetoothGatt is not null")
        } else {
            mConnectionState = STATE_DISCONNECTED
            mtuExchangeSuccess = false
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "mBluetoothGatt is null")
            return false
        }
        //Creating a new instance of GATT before connect
        if (mBluetoothGatt != null) {
            mBluetoothGatt!!.close() // Disposing off previous connection resources
            mBluetoothGatt = null
        }
        if (timer != null) {
            timer!!.cancel()
        }
        if (task != null) {
            task!!.cancel()
        }
        return try {
            System.runFinalization()
            timer = null
            task = null
            ap550Pump!!.paired = false
            // Force the connection state to disconnected
            mConnectionState = BluetoothProfile.STATE_DISCONNECTED
            mtuExchangeSuccess = false
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "Disconnected: $reason")
            true
        } catch (e: Exception) {
            aapsLogger!!.debug(LTag.PUMPBTCOMM, e.message!!)
            false
        }
    }

    fun checkPumpVersion(): Boolean {
        sendMessage(MsgInitConnStatusTime(messageDeps))
        val aapsDcnVersion = preferences.get(Ap550IntNonKey.DcnVersion)
        aapsLogger!!.debug(LTag.PUMPBTCOMM, "versionPairCheck appsDcnVersion:" + aapsDcnVersion + " ap550Pump.getPumpVersionCode1():" + ap550Pump!!.pumpVersionCode1)
        return ap550Pump!!.pumpVersionCode1 == aapsDcnVersion
    }

    /**
     * Method to clear the device cache
     *
     * @param gatt
     * @return boolean
     */
    private fun refreshDeviceCache(gatt: BluetoothGatt?): Boolean {
        try {
            val refresh = gatt!!.javaClass.getMethod("refresh")
            if (refresh != null) {
                return refresh.invoke(gatt) as Boolean
            }
        } catch (ex: Exception) {
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "An exception occurred while refreshing device")
        }
        return false
    }

    private fun unpairDevice(device: BluetoothDevice): Boolean {
        return try {
            invokeBluetoothDeviceMethod(device, "removeBond") as Boolean
        } catch (e: Exception) {
            false
        }
    }

    fun stopConnecting() {
        disconnect("stopConnecting")
        // Raise a reconnect failed alarm; no popup while not paired
        var sn_for_pair: String = ""
        sn_for_pair = preferences.get(Ap550StringNonKey.SerialNumber)
        if (!StringUtils.isEmpty(sn_for_pair)) {
            notificationManager.post(
                NotificationId.PUMP_UNREACHABLE,
                resourceHelper!!.gs(R.string.ap550s_connect_fail),
                NotificationLevel.URGENT,
                sound = AlarmSound.ALARM
            )
        }
    }

    fun startOtherActivity() {
        val componentName = ComponentName("com.sisensing.sisensingcgm", "com.sisensing.launcher.LauncherActivity")
        val intent = Intent().setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        intent.component = componentName
        context?.startActivity(intent)
        Log.d("PullAPP", "run")
    }

    fun tempBasal(percent: Int, durationInHours: Int): Boolean {
        if (!isConnected) return false
        if (setPumpTime()) {
            tempbasalRecord()   // pull temp basal records before setting a temp basal
        }
        if (ap550Pump!!.isTempBasalInProgress) {
            rxBus!!.send(EventPumpStatusChanged(resourceHelper!!.gs(R.string.stopping_temp_basal)))
            val stop = MsgSetTempBasalStop(messageDeps)
            sendMessage(stop)
            if (!stop.isReceived || stop.failed) {
                aapsLogger!!.warn(LTag.PUMP, "tempBasal: stop failed (received=${stop.isReceived}, failed=${stop.failed})")
                return false
            }
            // Confirm the old temp basal is really gone instead of blindly sleeping 500 ms.
            val afterStop = MsgStatusTempBasal(messageDeps)
            sendMessage(afterStop)
            if (ap550Pump!!.isTempBasalInProgress) {
                aapsLogger!!.warn(
                    LTag.PUMP,
                    "tempBasal: stop not confirmed (received=${afterStop.isReceived}, failed=${afterStop.failed}, inProgress=${ap550Pump!!.isTempBasalInProgress})"
                )
                return false
            }
        }
        rxBus!!.send(EventPumpStatusChanged(resourceHelper!!.gs(R.string.setting_temp_basal)))

        val start = MsgSetTempBasalStart(messageDeps, percent, durationInHours)
        sendMessage(start)
        val status = MsgStatusTempBasal(messageDeps)
        sendMessage(status)
        if (!start.isReceived || start.failed) {
            aapsLogger!!.warn(
                LTag.PUMP,
                "tempBasal: start failed (received=${start.isReceived}, failed=${start.failed}, err=${ap550Pump!!.basalStartErrorCode})"
            )
            return false
        }
        //rxBus.send(new EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTING));
        return status.isReceived && !status.failed
    }

    fun tempBasalAbsolute(absoluteRate: Double, durationInHours: Int): Boolean {
        if (!isConnected) return false
        if (setPumpTime()) {
            tempbasalRecord()   // pull temp basal records before setting a temp basal
        }
        if (ap550Pump!!.isTempBasalInProgress) {
            rxBus!!.send(EventPumpStatusChanged(resourceHelper!!.gs(R.string.stopping_temp_basal)))
            val stop = MsgSetTempBasalStop(messageDeps)
            sendMessage(stop)
            if (!stop.isReceived || stop.failed) {
                aapsLogger!!.warn(LTag.PUMP, "tempBasalAbsolute: stop failed (received=${stop.isReceived}, failed=${stop.failed})")
                return false
            }
            // Confirm the old temp basal is really gone instead of blindly sleeping 500 ms.
            // Use the percent status query here: it replies regardless of whether the TBR running on
            // the pump is percent- or absolute-style, and its first byte carries the in-progress bit.
            val afterStop = MsgStatusTempBasal(messageDeps)
            sendMessage(afterStop)
            if (ap550Pump!!.isTempBasalInProgress) {
                aapsLogger!!.warn(
                    LTag.PUMP,
                    "tempBasalAbsolute: stop not confirmed (received=${afterStop.isReceived}, failed=${afterStop.failed}, inProgress=${ap550Pump!!.isTempBasalInProgress})"
                )
                return false
            }
        }
        rxBus!!.send(EventPumpStatusChanged(resourceHelper!!.gs(R.string.setting_temp_basal)))
        val start = MsgSetTempBasalAbsoluteStart(messageDeps, absoluteRate, durationInHours)
        sendMessage(start)
        val status = MsgStatusTempBasalAbsolute(messageDeps)
        sendMessage(status)
        if (!start.isReceived || start.failed) {
            aapsLogger!!.warn(
                LTag.PUMP,
                "tempBasalAbsolute: start failed (received=${start.isReceived}, failed=${start.failed}, err=${ap550Pump!!.basalStartErrorCode})"
            )
            return false
        }
        //rxBus.send(new EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTING));
        return status.isReceived && !status.failed
    }

    fun tempBasalStop(): Boolean {
        if (!isConnected) return false
        rxBus!!.send(EventPumpStatusChanged(resourceHelper!!.gs(R.string.stopping_temp_basal)))
        sendMessage(MsgSetTempBasalStop(messageDeps))
        sendMessage(MsgStatusTempBasal(messageDeps))
        //rxBus.send(new EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTING));
        return true
    }

    fun getPumpExtendedBolusStatus() {
        aapsLogger!!.debug(LTag.PUMPBTCOMM, "Getting pump ExtendedBolus status")
        if (!isConnected) {
             return
        }
        sendMessage(MsgStatusBolusExtended(messageDeps))
    }

    fun extendedBolus(insulin: Double, durationInHalfHours: Int): Boolean {
        if (!isConnected) return false
        bolusRecord("Before AAPS extended bolus")     // pull all bolus records from the pump (including square wave and dual wave) before sending an extended bolus
        rxBus!!.send(EventPumpStatusChanged(resourceHelper!!.gs(R.string.setting_extended_bolus)))
        val start = MsgSetExtendedBolusStart(messageDeps, insulin, (durationInHalfHours and 0xFF).toByte())
        sendMessage(start)
        val status = MsgStatusBolusExtended(messageDeps)
        sendMessage(status)
        if (!start.isReceived || start.failed) {
            aapsLogger!!.warn(
                LTag.PUMP,
                "extendedBolus: start failed (received=${start.isReceived}, failed=${start.failed}, err=${ap550Pump!!.extendedBolusStartErrorCode})"
            )
            return false
        }
        //rxBus.send(new EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTING));
        return status.isReceived && !status.failed
    }

    fun extendedBolusStop(): Boolean {
        if (!isConnected) return false
        rxBus!!.send(EventPumpStatusChanged(resourceHelper!!.gs(R.string.stopping_extended_bolus)))
        val stop = MsgSetExtendedBolusStop(messageDeps)
        sendMessage(stop)
        val status = MsgStatusBolusExtended(messageDeps)
        sendMessage(status)
        if (!stop.isReceived || stop.failed) {
            aapsLogger!!.warn(LTag.PUMP, "extendedBolusStop: stop failed (received=${stop.isReceived}, failed=${stop.failed})")
            return false
        }
        if (!status.isReceived || status.failed) {
            aapsLogger!!.warn(LTag.PUMP, "extendedBolusStop: status not received")
            return false
        }
        //rxBus.send(new EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTING));
        return !ap550Pump!!.isExtendedInProgress
    }

    fun bolusStop() {
        aapsLogger!!.debug(
            LTag.PUMP,
            "bolusStop >>>>> @ " + (bolusProgressData.state.value?.delivered?.cU ?: 0.0)
        )
        val stop = MsgBolusStop(messageDeps)
        ap550Pump!!.bolusStopForced = true
        if (isConnected) {
            sendMessage(stop)
            // Bound the retries: re-check the connection each iteration and cap at 10s so a lost stop
            // ack or a link drop mid-stop can't spin this thread forever.
            val giveUpAt = System.currentTimeMillis() + 10 * 1000L
            while (!ap550Pump!!.bolusStopped && isConnected && System.currentTimeMillis() < giveUpAt) {
                sendMessage(stop)
                SystemClock.sleep(200)
            }
            if (!ap550Pump!!.bolusStopped) {
                aapsLogger!!.warn(
                    LTag.PUMP,
                    "bolusStop: no stop confirmation (connected=$isConnected) — forcing stopped after timeout"
                )
                ap550Pump!!.bolusStopped = true
            }
        } else {
            ap550Pump!!.bolusStopped = true
        }
    }

    fun loadHistory(type: Byte): PumpEnactResult {
        aapsLogger!!.debug(LTag.PUMP, "Ap550History")
        val result = pumpEnactResultProvider()
        if (!isConnected) return result
        var msg: MessageBase? = null
        when (type) {
            RecordTypes.RECORD_TYPE_ALARM -> msg = MsgHistoryAlarm(messageDeps)
            RecordTypes.RECORD_TYPE_BASALHOUR -> msg = MsgHistoryBasalHour(messageDeps)
            RecordTypes.RECORD_TYPE_BOLUS -> msg = MsgHistoryBolus(messageDeps)
            RecordTypes.RECORD_TYPE_CARBO -> msg = MsgHistoryCarbo(messageDeps)
            RecordTypes.RECORD_TYPE_DAILY -> msg = MsgHistoryDailyInsulin(messageDeps)
            RecordTypes.RECORD_TYPE_ERROR -> msg = MsgHistoryError(messageDeps)
            RecordTypes.RECORD_TYPE_GLUCOSE -> msg = MsgHistoryGlucose(messageDeps)
            RecordTypes.RECORD_TYPE_REFILL -> msg = MsgHistoryRefill(messageDeps)
            RecordTypes.RECORD_TYPE_SUSPEND -> msg = MsgHistorySuspend(messageDeps)
            RecordTypes.RECORD_TYPE_PARAMMODIFY -> msg = MsgHistoryParamModify(messageDeps)
            RecordTypes.RECORD_TYPE_BASALMODIFY -> msg = MsgHistoryBasalModify(messageDeps)
        }
        ap550Pump!!.historyDoneReceived = false
        //sendMessage(new MsgPCCommStart(injector));
        SystemClock.sleep(400)
        sendMessage(msg)
        while (!ap550Pump!!.historyDoneReceived && isConnected) {
            SystemClock.sleep(100)
        }
        SystemClock.sleep(200)
        //sendMessage(new MsgPCCommStop(injector));
        // History records are inserted off the BLE callback thread; wait for them before returning
        // so callers reading the history table right after loadHistory see every record.
        runBlocking { messageDeps.awaitPendingMessageSync() }
        result.success = true
        result.comment = "OK"
        return result
    }

    protected fun waitForWholeMinute() {
        while (true) {
            val time: Long = dateUtil?.now()!!
            val timeToWholeMinute = 60000 - time % 60000
            if (timeToWholeMinute > 59800 || timeToWholeMinute < 3000) break
            rxBus!!.send(
                EventPumpStatusChanged(
                    resourceHelper!!.gs(
                        R.string.waiting_for_time_synchronization,
                        (timeToWholeMinute / 1000).toInt()
                    )
                )
            )
            SystemClock.sleep(Math.min(timeToWholeMinute, 100))
        }
    }

    fun loadEvents(): PumpEnactResult? {
        return null
    }

    fun setPumpTime(): Boolean {
        if (!isConnected || !ap550Pump!!.paired) return false
        // Update the pump time before a bolus
        sendMessage(MsgSettingPumpTime(messageDeps, ))
        val now = System.currentTimeMillis()
        var timeDiff = (ap550Pump!!.getPumpTime() - now) / 1000L
        aapsLogger!!.debug(LTag.PUMP, "setPumpTime Pump time difference1: $timeDiff seconds  ap550Pump!!.getPumpTime()=${ap550Pump!!.getPumpTime()}")

        if (abs(timeDiff) > 10) {   // 10 seconds tolerance is allowed; it relates to the time spent storing a bolus, do not increase it lightly
            val pumpTime: LocalDateTime =
                Instant.ofEpochMilli(ap550Pump!!.getPumpTime()).atZone(ZoneId.systemDefault())
                    .toLocalDateTime()
            aapsLogger!!.debug(LTag.PUMP, "setPumpTime pumpTime=${pumpTime.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))}")
            if (pumpTime.year < 2026 || abs(timeDiff) < 24 * 60 * 60) {
                sendMessage(MsgSetTime(messageDeps, dateUtil?.now()!!))
                val formattedDate =
                    Instant.ofEpochMilli(dateUtil?.now()!!).atZone(ZoneId.systemDefault())
                        .toLocalDateTime()
                        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                aapsLogger!!.debug(LTag.PUMP, "setPumpTime Pump time1: $formattedDate")

                sendMessage(MsgSettingPumpTime(messageDeps, ))
                val formattedDate1 =
                    Instant.ofEpochMilli(ap550Pump!!.getPumpTime()).atZone(ZoneId.systemDefault())
                        .toLocalDateTime()
                        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
                timeDiff = (ap550Pump!!.getPumpTime() - System.currentTimeMillis()) / 1000L
                aapsLogger!!.debug(LTag.PUMP, "setPumpTime Pump time2: $formattedDate1")
                aapsLogger!!.debug(LTag.PUMP, "setPumpTime Pump time difference2: $timeDiff seconds")

                if (abs(timeDiff) > 10) {   // 10 seconds tolerance is allowed; it relates to the time spent storing a bolus, do not increase it lightly
                    if (abs(timeDiff) < 3 * 60) {
                        aapsLogger!!.debug(LTag.PUMP, "AAPS and pump differ by more than 10 seconds but less than 3 minutes")
                        return false
                    } else {
                        resourceHelper.let {
                            notificationManager.post(
                                NotificationId.INSIGHT_DATE_TIME_UPDATED,
                                it.gs(R.string.pump_time_updated_failed),
                                NotificationLevel.URGENT,
                                validMinutes = 60
                            )
                        }
                        ap550Pump!!.lastSyncPumpTime = System.currentTimeMillis()
                        return false
                    }
                } else {
                    notificationManager.dismiss(NotificationId.INSIGHT_DATE_TIME_UPDATED)
                    resourceHelper.let {
                        notificationManager.post(
                            NotificationId.INSIGHT_DATE_TIME_UPDATED,
                            it.gs(R.string.pump_time_updated),
                            NotificationLevel.INFO,
                            validMinutes = 30
                        )
                    }
                    return true
                }
            } else {
                resourceHelper.let {
                    notificationManager.post(
                        NotificationId.INSIGHT_DATE_TIME_UPDATED,
                        it.gs(R.string.pump_1h_time_change_requested),
                        NotificationLevel.URGENT,
                        validMinutes = 60
                    )
                }
                return false
            }
        }
        return true
    }

    fun bolus(
        amount: Double, carbs: Int, carbtime: Long, bolusId: Long, bolusType: BS.Type
    ): Boolean {
        if (!isConnected) return false
        if (bolusProgressData.isStopPressed) return false
        if (setPumpTime()) {  // update the pump time before a bolus; bolus history is pulled only if the update succeeds
            aapsLogger!!.debug(LTag.PUMP, "BolusRecord before Bolus")
            bolusRecord("Before AAPS bolus")     // pull the pump bolus history before delivering a bolus
        }
        ap550Pump!!.bolusingBolusId = bolusId
        ap550Pump!!.bolusDone = false
        val bolustype = when (bolusType) {
            BS.Type.NORMAL -> 0
            BS.Type.SMB -> 1
            BS.Type.PRIMING -> 2
        }
        val start = MsgBolusStart(messageDeps, amount, bolustype)
        ap550Pump!!.bolusStopped = false
        ap550Pump!!.bolusStopForced = false

        if (carbs > 0) {
            sendMessage(MsgSetCarbsEntry(messageDeps, carbtime, carbs))
        }
        if (amount > 0) {
            ap550Pump!!.bolusingBolusId = bolusId
            ap550Pump!!.bolusAmountToBeDelivered = amount
            if (!ap550Pump!!.bolusStopped && !bolusProgressData.isStopPressed) {
                sendMessage(start)
            } else {
                return false
            }
            while (!ap550Pump!!.bolusStopped && !start.failed) {
                // The wait here must be longer than 1 second, because the pump bolus delivery
                // depends on its 1-second interrupt. Waiting only 1 second is too tight, so we
                // use 3 seconds to avoid AAPS errors when the pump interrupt is late
                SystemClock.sleep(3000)
                if (System.currentTimeMillis() - ap550Pump!!.bolusProgressLastTimeStamp > 15 * 1000L) { // if i didn't receive status for more than 15 sec expecting broken comm
                    ap550Pump!!.bolusStopped = true
                    ap550Pump!!.bolusStopForced = true
                    aapsLogger!!.debug(LTag.PUMP, "Communication stopped")
                    ap550Pump!!.bolusStartErrorCode = 12 // communication error
                    runBlocking { pumpSync.insertAnnouncement(rh!!.gs(R.string.ap550_bolus_comm_interrupted), null, ap550Pump!!.pumpType(), ap550Pump!!.serialNumber) }
                }
            }
            SystemClock.sleep(300)
            ap550Pump!!.bolusingBolusId = -1L
            // bolus() runs inside CommandBolus.execute() on the single command executor. Awaiting an
            // enqueued READSTATUS here deadlocks the queue, so CommandBolus never finishes and the
            // bolus progress dialog never closes. Enqueue without waiting; the executor runs the
            // READSTATUS right after this command ends.
            scope.launch { commandQueue.readStatus("bolusOK") }
        }
        return !start.failed
    }

    fun carbsEntry(amount: Int): Boolean {
        if (!isConnected) return false
        val msg = MsgSetCarbsEntry(messageDeps, System.currentTimeMillis(), amount)
        sendMessage(msg)
        return true
    }

    fun highTempBasal(percent: Int, durationInMinutes: Int): Boolean {
        return false
    }

    fun tempBasalShortDuration(percent: Int, durationInMinutes: Int): Boolean {
        return false
    }

    fun updateBasalsInPump(profile: Profile?): BasalUpdateResult {
        if (!isConnected) return BasalUpdateResult.DISCONNECTED
        rxBus!!.send(EventPumpStatusChanged(resourceHelper!!.gs(R.string.updating_basal_rates)))
        val basal = ap550Pump!!.buildBasalProfileRecord(profile!!)
        val msgSet = MsgSetSingleBasalProfile(messageDeps, basal)
        sendMessage(msgSet)

        if (msgSet.isreceived && !msgSet.failed) {
            ap550Pump!!.lastSettingsRead = 0 // force read full settings
            ap550Pump!!.lastSyncPumpTime = 0
            //rxBus.send(new EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTING));
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "Test_ble_connect updateBasalsInPump get_pumpStatus")
            pumpStatus
            return BasalUpdateResult.SUCCESS
        } else if (msgSet.isreceived && msgSet.failed) {
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "Basal rate setting failed")
            return BasalUpdateResult.FAILED
        } else {
            aapsLogger!!.debug(LTag.PUMPBTCOMM, "No reply received from the pump")
            return BasalUpdateResult.DISCONNECTED
        }
    }

    fun setUserOptions(): PumpEnactResult? {
        return null
    }

    override fun onDestroy() {
        scope.cancel()
        if (timer != null) {
            timer!!.cancel()
        }
        if (task != null) {
            task!!.cancel()
        }
        timer = null
        task = null
        scheduledExecutor.shutdown()
        connectExecutor.shutdownNow()
        rxBus.send(EventPumpStatusChanged(EventPumpStatusChanged.Status.DISCONNECTED, 0))
        BLEStateReceiver.unregister(applicationContext)
        localBleSwitchReceiver?.let {
            LocalBroadcastManager.getInstance(this).unregisterReceiver(it)
        }
        super.onDestroy()
    }

    companion object {

        /** Broadcast sent when the pairing screen gives up waiting for the pump to answer. */
        const val BLUETOOTH_INTENT_ACTION_CONNECT_TIME_OUT = "AAPS.AP550S.Connect_Time_Out"

        @Volatile
        private var mBluetoothGatt: BluetoothGatt? = null

        @Volatile
        private var mCharacteristicReceiver: BluetoothGattCharacteristic? = null

        @Volatile
        private var mCharacteristicSend: BluetoothGattCharacteristic? = null
        private const val STATE_DISCONNECTED = BluetoothProfile.STATE_DISCONNECTED
        private const val STATE_DISCONNECTING = BluetoothProfile.STATE_DISCONNECTING
        private const val STATE_CONNECTING = BluetoothProfile.STATE_CONNECTING
        private const val STATE_CONNECTED = BluetoothProfile.STATE_CONNECTED

        // @Volatile
        // private val servicesDiscovered = DISCOVERED.NULL
        private var mStatus = -1
        private var error133 = 0
        private var mBluetoothDeviceAddress: String? = null
        private var mBluetoothDeviceName: String? = null
        fun formatForRootLocale(format: String?, vararg args: Any?): String {
            return String.format(Locale.ROOT, format!!, *args)
        }

        @Throws(
            ClassNotFoundException::class,
            NoSuchMethodException::class,
            IllegalAccessException::class,
            InvocationTargetException::class
        )
        private fun invokeBluetoothDeviceMethod(
            dev: BluetoothDevice, methodName: String, vararg args: Any
        ): Any {
            val c: Class<*> = dev.javaClass
            val m = c.getMethod(methodName)
            m.isAccessible = true
            return m.invoke(dev, *args)
        }

    }
}
