package app.aaps.pump.tandem.mobi

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.os.IBinder
import app.aaps.core.data.model.BS
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.pump.defs.TimeChangeType
import app.aaps.core.data.ue.LogSource
import app.aaps.core.interfaces.constraints.Constraint
import app.aaps.core.interfaces.constraints.PluginConstraints
import app.aaps.core.interfaces.di.PumpDriver
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.pump.BlePreCheck
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.PumpSync.TemporaryBasalType
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.pump.tandem.TandemLogSource
import app.aaps.pump.tandem.TandemMobiPumpModel
import app.aaps.pump.tandem.mobi.ui.icons.IcPluginTMobi
import kotlinx.coroutines.runBlocking
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef

import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.pump.tandem.R
import app.aaps.pump.common.PumpPluginAbstract
import app.aaps.pump.common.data.PumpStatus

import app.aaps.pump.common.sync.PumpSyncStorage
import app.aaps.pump.tandem.common.util.TandemProfileUtil
import app.aaps.pump.tandem.common.util.TandemPumpUtil


import app.aaps.pump.common.defs.PumpHistoryEntryGroup
import app.aaps.pump.common.defs.PumpTypeGroupConfig
import app.aaps.pump.common.defs.TempBasalPair
import app.aaps.pump.tandem.common.defs.BolusData
import app.aaps.pump.tandem.common.defs.PumpErrorType
import app.aaps.pump.common.defs.PumpDriverState
import app.aaps.pump.tandem.common.defs.PumpRunningState
import app.aaps.pump.tandem.common.driver.connector.commands.response.DataCommandResponse
import app.aaps.pump.common.driver.history.PumpHistoryPeriod
import app.aaps.pump.common.driver.refresh.PumpDataRefreshAction
import app.aaps.pump.common.driver.refresh.PumpDataRefreshCapable
import app.aaps.pump.common.driver.refresh.PumpDataRefreshType
import app.aaps.pump.tandem.common.events.EventPumpForceDisconnect
import app.aaps.pump.tandem.common.events.EventPumpConnectionParametersChanged
import app.aaps.pump.tandem.common.comm.TandemNotificationsProcessor
import app.aaps.pump.tandem.common.driver.TandemPumpStatus
import app.aaps.pump.tandem.mobi.driver.TandemMobiPumpDriverConfiguration
import app.aaps.pump.tandem.common.comm.history.HistoryRetriever
import app.aaps.pump.tandem.common.comm.qe.QualifyingEventHandler
import app.aaps.pump.tandem.common.data.defs.QuickBolusType
import app.aaps.pump.tandem.common.data.defs.RefreshData
import app.aaps.pump.tandem.common.data.defs.SiteReminderPreset
import app.aaps.pump.tandem.common.data.defs.TandemNotificationType
import app.aaps.pump.tandem.common.data.defs.TandemPumpSettingType
import app.aaps.pump.tandem.common.database.data.DbDataHandler
import app.aaps.pump.tandem.common.driver.connector.TandemPumpConnectionManager
import app.aaps.pump.tandem.common.driver.connector.def.ControlCommandResponse
import app.aaps.pump.tandem.common.driver.connector.def.TandemCustomCommand
import app.aaps.pump.tandem.common.driver.connector.response.AlarmStatusDto
import app.aaps.pump.tandem.common.driver.connector.response.AlertStatusDto
import app.aaps.pump.tandem.common.driver.connector.response.MalfunctionStatusDto
import app.aaps.pump.tandem.common.events.EventDatabaseAddQEData
import app.aaps.pump.tandem.common.events.EventHandleQualifyingEvent
import app.aaps.pump.tandem.common.events.EventRefreshPumpData
import app.aaps.pump.tandem.common.events.EventTBRCancelled
import app.aaps.pump.tandem.common.keys.TandemBooleanPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemIntNonPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemIntPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemIntentPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemLongNonPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemStringNonPreferenceKey
import app.aaps.pump.tandem.common.keys.TandemStringPreferenceKey
import app.aaps.pump.tandem.common.service.TandemService
import app.aaps.pump.tandem.mobi.ui.TandemUiController
import app.aaps.pump.tandem.mobi.ui.overview.MobiComposeContent
import com.jwoglom.pumpx2.pump.messages.models.InsulinUnit
import com.jwoglom.pumpx2.pump.messages.request.control.SetTempRateRequest
import com.jwoglom.pumpx2.pump.messages.response.control.StopTempRateResponse
import com.jwoglom.pumpx2.pump.messages.response.currentStatus.PumpGlobalsResponse
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntKey as MetroIntKey
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.times

/**
 * Created by andy on 04.02.2025.
 *
 * @author Andy Rozman (andy.rozman@gmail.com)
 */

/**
 * What a read of the temp basal found. [Unknown] is a read with no answer (or an error): the pump may or may not run a
 * temp basal, so it must never be taken as [NotRunning].
 */
private sealed interface TbrReadResult {

    data class Running(val tbr: TempBasalPair) : TbrReadResult
    data object NotRunning : TbrReadResult
    data object Unknown : TbrReadResult
}

@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@PumpDriver
@MetroIntKey(1140)
@SingleIn(AppScope::class)
@Inject
class TandemMobiPumpPlugin(
    aapsLogger: AAPSLogger,
    rxBus: RxBus,
    context: Context,
    preferences: Preferences,
    rh: ResourceHelper,
    val activePlugin: ActivePlugin,
    commandQueue: CommandQueue,
    val tandemPumpUtil: TandemPumpUtil,
    val pumpStatus: TandemPumpStatus,
    val qualifyingEventHandler: QualifyingEventHandler,
    dateUtil: DateUtil,
    pumpSync: PumpSync,
    pumpSyncStorage: PumpSyncStorage,
    val pumpConnectionManager: TandemPumpConnectionManager,
    tandemPumpDriverConfiguration: TandemMobiPumpDriverConfiguration,
    decimalFormatter: DecimalFormatter,
    val dbDataHandler: DbDataHandler,
    val historyRetriever: HistoryRetriever,
    val tandemUiController: TandemUiController,
    val resourceHelper: ResourceHelper,
    var blePreCheck: BlePreCheck,
    val tandemNotificationsProcessor: TandemNotificationsProcessor,
    pumpEnactResultProvider: () -> PumpEnactResult,
    bolusProgressData: BolusProgressData,
    notificationManager: NotificationManager
) : PumpPluginAbstract(
    pluginDescription = PluginDescription()
        .mainType(PluginType.PUMP)
        .composeContent { _ ->
            MobiComposeContent(
                pluginName = (activePlugin.activePumpInternal as? PluginBase)?.name ?: "",
                tandemPumpStatus = pumpStatus,
                aapsLogger = aapsLogger,
                resourceHelper = resourceHelper,
                tandemUiController = tandemUiController,
                blePreCheck = blePreCheck,
                preferences = preferences,
                rxBus = rxBus,
                tandemPumpUtil = tandemPumpUtil
            )
        }
        .icon(IcPluginTMobi)
        .pluginName(TextRef.AndroidRes(R.string.tandem_name_mobi_short))
        .description(TextRef.AndroidRes(R.string.description_pump_tandem_mobi)),
    pumpType = TandemMobiPumpModel,
    rh = rh,
    aapsLogger = aapsLogger,
    commandQueue = commandQueue,
    rxBus = rxBus,
    preferences = preferences,
    context = context,
    dateUtil = dateUtil,
    pumpSync = pumpSync,
    pumpSyncStorage = pumpSyncStorage,
    pumpDriverConfigurationInternal = tandemPumpDriverConfiguration,
    decimalFormatter = decimalFormatter,
    pumpEnactResultProvider = pumpEnactResultProvider,
    bolusProgressData = bolusProgressData,
    ownPreferences =
        TandemLongNonPreferenceKey.entries +
        TandemStringPreferenceKey.entries +
        TandemIntPreferenceKey.entries  +
        TandemBooleanPreferenceKey.entries +
        TandemStringNonPreferenceKey.entries +
        TandemIntNonPreferenceKey.entries,
    notificationManager = notificationManager
), Pump, PluginConstraints, PumpDataRefreshCapable {

    // variables for handling statuses and history
    private var tandemService: TandemService? = null
    private val versionInternal = TandemMobiPluginVersion()
    var newQuickBolusType : QuickBolusType? = null

    override val logSources: List<LogSource> = listOf(TandemLogSource)

    private var coroutineScope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())


    override suspend fun onStart() {
        aapsLogger.debug(LTag.PUMP, model().description + " started (Tandem Mobi) - $version - dev version: ${versionInternal.devVersion}")
        // dbDataHandler.databaseStatistics() // this is just in case we want to debug database

        PumpHistoryEntryGroup.filterByGroupConfig(PumpTypeGroupConfig.tMobi)
        PumpHistoryPeriod.doTranslation(resourceHelper)
        SiteReminderPreset.doTranslation(resourceHelper)
        TandemCustomCommand.doTranslation(resourceHelper)

        coroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

        super.onStart()
    }


    override suspend fun onStop() {
        coroutineScope.cancel()
        super.onStop()

        firstRun = true
        isDriverInitialized = false
        pumpStatus.clearTbr()
        pumpStatus.resetPumpSettings()
    }


    init {
        displayConnectionMessages = false
    }


    override fun initPumpStatusData() {

        if (preferences.getIfExists(TandemLongNonPreferenceKey.LastGoodPumpCommunicationTime) != null) {
            pumpStatus.lastConnection = preferences.get(TandemLongNonPreferenceKey.LastGoodPumpCommunicationTime)
            pumpStatus.previousConnection = pumpStatus.lastConnection
        }
        aapsLogger.debug(TAG, "initPumpStatusData: $pumpStatus")

        pumpType = TandemMobiPumpModel

        aapsLogger.debug(LTag.PUMP, "pumpDescription: $pumpDescription")

        pumpStatus.pumpDescription = this.pumpDescription

        // set first Tandem Pump Start
        if (preferences.getIfExists(TandemLongNonPreferenceKey.FirstPumpUse) == null)
            preferences.put(TandemLongNonPreferenceKey.FirstPumpUse, System.currentTimeMillis())

        if (preferences.getIfExists(TandemStringPreferenceKey.PumpSerial) != null) {
            val preference = preferences.get(TandemStringPreferenceKey.PumpSerial)
            if (preference.isNotEmpty()) {
                pumpStatus.serialNumber = preferences.get(TandemStringPreferenceKey.PumpSerial).toLong()
            }
        }

        if (preferences.getIfExists(TandemLongNonPreferenceKey.SiteReminderDateTime) != null) {
            val preference = preferences.get(TandemLongNonPreferenceKey.SiteReminderDateTime)
            pumpStatus.tandemSiteReminder = preference
            aapsLogger.debug(TAG, "initPumpStatusData: tandemSiteReminder pumpStatus.tandemSiteReminder: ${pumpStatus.tandemSiteReminder}")
        }

        // this is only thing that can change, by being configured
        if (preferences.getIfExists(TandemIntPreferenceKey.MaxBasal) != null) {
            val preference = preferences.get(TandemIntPreferenceKey.MaxBasal)
            pumpDescription.maxTempAbsolute = preference.toDouble()
            aapsLogger.debug(TAG, "initPumpStatusData: setPumpDescription maxTempAbsolute with value from settings: $preference")
        }

        pumpStatus.pumpType = TandemMobiPumpModel
    }

    override fun onStartScheduledPumpActions() {

        rxBus.toFlow(EventPumpConnectionParametersChanged::class)
            .collectResilient(coroutineScope, aapsLogger, TAG, start = CoroutineStart.UNDISPATCHED)
            { reconnectAfterDataChange() }

        rxBus.toFlow(EventPumpForceDisconnect::class)
            .collectResilient(coroutineScope, aapsLogger, TAG, start = CoroutineStart.UNDISPATCHED)
            {
                // Sent only when the pump is removed: the next pump must start with a full first read.
                firstRun = true
                isDriverInitialized = false
                pumpStatus.clearTbr()
                tandemService?.disconnectFromPump() ?: aapsLogger.warn(TAG, "EventPumpForceDisconnect: no service bound")
            }

        rxBus.toFlow(EventHandleQualifyingEvent::class)
            .collectResilient(coroutineScope, aapsLogger, TAG, start = CoroutineStart.UNDISPATCHED)
            { qualifyingEventHandler.handleEventReceivedFromPump(it) }

        rxBus.toFlow(EventRefreshPumpData::class)
            .collectResilient(coroutineScope, aapsLogger, TAG, start = CoroutineStart.UNDISPATCHED)
            { refreshAfterUI(it) }

        rxBus.toFlow(EventDatabaseAddQEData::class)
            .collectResilient(coroutineScope, aapsLogger, TAG, start = CoroutineStart.UNDISPATCHED)
            { dbDataHandler.addQualifyingEventRecords(it.eventEntities) }

        rxBus.toFlow(EventTBRCancelled::class)
            .collectResilient(coroutineScope, aapsLogger, TAG, start = CoroutineStart.UNDISPATCHED)
            { this.resetTbrInDatabaseWhenTbrCancelled(it ) }

        preferences.observe(TandemStringPreferenceKey.QuickBolusTypePref).drop(1).onEach {
            val value: String? = tandemPumpUtil.getStringPreferenceOrDefaultOrNull(TandemStringPreferenceKey.QuickBolusTypePref, null)
            aapsLogger.error(LTag.PUMP, "Quick Bolus Setting changed: $value")
            if (!value.isNullOrEmpty()) {
                newQuickBolusType = QuickBolusType.valueOf(value)
                scheduleNextRefreshAtSameTimeAsOtherType(refreshType = PumpDataRefreshType.Custom_2,
                                                         refreshTypeToCopy = PumpDataRefreshType.PumpStatus)
            }
        }.launchIn(coroutineScope)

        preferences.observe(TandemStringPreferenceKey.SharedConnectionData).drop(1).onEach {
            aapsLogger.error(TAG, "Preference Observe Changed: Shared Connection Data")
            checkIfConfigurationChanged()
        }.launchIn(coroutineScope)

        // check status every minute (if any status needs refresh we send readStatus command)
        startRefreshOfPumpCommands()

    }


    // this method handles changes only when user changes Shared Connection Data,
    // pairing through AAPS and reconnect there is handled with Events: EventPumpConnectionParametersChanged
    // and EventPumpForceDisconnect
    private fun checkIfConfigurationChanged() {

        aapsLogger.info(TAG, "Connect: Tandem Service: $tandemService")
        val service = tandemService ?: return

        val newConfig = service.prepareConfiguration()

        aapsLogger.info(TAG, "Connect: Config: $newConfig")

        if (!newConfig.useSharedConnection ||
            !newConfig.validSharedConfiguration ||
            newConfig.sharedConfigurationAlreadyApplied
        ) {
            return
        }

        service.reconnectWithDifferentConnectionData(newConfig)
    }


    override fun doCustomScheduledActions() {
        if (pumpStatus.tandemSiteReminder!=null && pumpStatus.tandemSiteReminder!!>0) {
            if (System.currentTimeMillis() > pumpStatus.tandemSiteReminder!!) {
                aapsLogger.error(TAG, "Show notification and delete")
                tandemPumpUtil.sendNotification(TandemNotificationType.SiteReminder)
                pumpStatus.tandemSiteReminder = null
                preferences.remove(TandemLongNonPreferenceKey.SiteReminderDateTime)
            }
        }
    }


    private suspend fun refreshAfterUI(refreshEvent: EventRefreshPumpData) {

        var statusChanged = false
        val currentTime = System.currentTimeMillis() - 5000
        var source = "UI"

        if (refreshEvent.refreshEvents.contains(RefreshData.PUMP_STATE_CHANGED)) {
            scheduleNextRefreshWithSpecifiedTime(PumpDataRefreshType.PumpStatus, currentTime)
            statusChanged = true
        }

        if (refreshEvent.refreshEvents.contains(RefreshData.PUMP_CANNULA_CHANGED) ||
            refreshEvent.refreshEvents.contains(RefreshData.PUMP_SITE_CHANGED)) {
            scheduleNextRefreshWithSpecifiedTime(PumpDataRefreshType.RemainingInsulin, currentTime)
            scheduleNextRefreshWithSpecifiedTime(PumpDataRefreshType.PumpStatus, currentTime)
            scheduleNextRefreshWithSpecifiedTime(PumpDataRefreshType.GetTemporaryBasal, currentTime)
            statusChanged = true
        }

        if (refreshEvent.refreshEvents.contains(RefreshData.PUMP_ALARMS)) {
            scheduleNextRefreshWithSpecifiedTime(PumpDataRefreshType.Custom_3, currentTime)
            statusChanged = true
            source = "Mobi QE"
        }

        // TODO we could extend here with pumpAlerts, so that we could autoconfirm certain events

        if (statusChanged) {
            if (!commandQueue.statusInQueue()) {
                commandQueue.readStatus("Status Refresh ($source)")
            }
        }
    }


    private suspend fun reconnectAfterDataChange() {

        aapsLogger.info(LTag.PUMP, "Internal pairing completed. Connecting with new credentials.")

        // Before the connect: the queue may read the status as soon as the handshake is done, before
        // connectWithConnectionData returns, and that read must be the full first one.
        isDriverInitialized = false
        firstRun = true

        val service = tandemService ?: return
        val newConfig = service.prepareConfiguration()

        if (!service.isMobiConfigurationStillValid(newConfig)) {
            aapsLogger.warn(LTag.PUMP, "Internal pairing completed, but configuration is invalid")
            return
        }

        if (service.connectWithConnectionData(newConfig) && !commandQueue.statusInQueue()) {
            // The driver is ready only after its first status read. After a first pairing AAPS asks for one when
            // the pump driver changes; after a removal and a new pairing nothing else would ask for it.
            commandQueue.readStatus("New pump paired")
        }
    }


    private fun refreshDataFull() {
        aapsLogger.info(LTag.PUMP, logPrefix + "refreshDataFull")
        initializePump(false)
    }


    override val serviceClass: Class<*>
        get() = TandemService::class.java


    val version: String = "${versionInternal.tandemModuleVersion} (${versionInternal.pumpX2Version})"


    override val pumpStatusData: PumpStatus
        get() = pumpStatus


    override fun applyBasalConstraints(absoluteRate: Constraint<Double>, profile: Profile): Constraint<Double> {
        // 1. Check if above 250% of profile rate
        val maxBasalBySettings = tandemPumpUtil.getIntPreferenceOrDefault(TandemIntPreferenceKey.MaxBasal)

        val allowedAmount = baseBasalRate.cU * 2.5 // 250% is max allowed

        val maxBasalRate = min(allowedAmount, maxBasalBySettings.toDouble())

        if (absoluteRate.value() > maxBasalRate) {
            if (maxBasalRate == allowedAmount) {
                absoluteRate.set(maxBasalRate,
                                 rh.gs(TextRef.AndroidRes(R.string.tandem_constraint_basal_rate_max_250), maxBasalRate, baseBasalRate.cU),
                                 this)
            } else {
                absoluteRate.set(maxBasalRate,
                                 rh.gs(TextRef.AndroidRes(R.string.tandem_constraint_basal_rate_on_pump), maxBasalBySettings),
                                 this)
            }
        }

        // 2. Check if below minimum allowed basal rate
        // Effective basal rate can be 0.0u/hr, 0.1u/hr, or greater, but not between 0.0-0.1u
        // (e.g., 0.05u/hr is not allowed as an effective basal rate)
        if (absoluteRate.value() > 0 && absoluteRate.value() < 0.1) {
            absoluteRate.set(0.0,
                             rh.gs(TextRef.AndroidRes(R.string.tandem_constraint_basal_rate_min_0_1u), absoluteRate.value()),
                             this)
        }

        return absoluteRate
    }


    override fun applyBasalPercentConstraints(percentRate: Constraint<Int>, profile: Profile): Constraint<Int> {

        val maxBasalBySettings = tandemPumpUtil.getIntPreferenceOrDefault(TandemIntPreferenceKey.MaxBasal)

        val requestedAmount = baseBasalRate.cU * (percentRate.value() / 100.0) // 250% is max allowed

        if (requestedAmount>maxBasalBySettings) {

            // A limit: round down, so the cap is never above the max basal. The small add keeps 149.99999 at 150.
            val percent = floor(maxBasalBySettings / baseBasalRate.cU * 100 + 1e-9).toInt()

            if (percent > SetTempRateRequest.MAX_PERCENT) {
                percentRate.set(
                    SetTempRateRequest.MAX_PERCENT,
                    rh.gs(TextRef.AndroidRes(R.string.tandem_constraint_basal_rate_percent), percentRate.value()),
                    this
                )
            } else {
                percentRate.set(
                    percent,
                    rh.gs(TextRef.AndroidRes(R.string.tandem_constraint_basal_rate_percent_max_pump), maxBasalBySettings),
                    this
                )
            }
        } else {
            if (percentRate.value() > SetTempRateRequest.MAX_PERCENT) {
                percentRate.set(
                    SetTempRateRequest.MAX_PERCENT,
                    rh.gs(TextRef.AndroidRes(R.string.tandem_constraint_basal_rate_percent), percentRate.value()),
                    this
                )
            }
        }

        return percentRate
    }


    override fun applyBolusConstraints(insulin: Constraint<Double>): Constraint<Double> {
        // pump-enforced minimum bolus

        // Check minimum bolus constraint
        if (insulin.value() > 0.0 && insulin.value() < MIN_BOLUS) {
            insulin.set(
                0.0,
                rh.gs(TextRef.AndroidRes(R.string.tandem_constraint_bolus_minimum), MIN_BOLUS),
                this
            )
        }

        // maximum value of max bolus limit
        val maxBolusBySettings = tandemPumpUtil.getIntPreferenceOrDefault(TandemIntPreferenceKey.MaxBolus)


        // Check maximum bolus setting
        insulin.setIfSmaller(
            maxBolusBySettings.toDouble(),
            rh.gs(TextRef.AndroidRes(R.string.tandem_constraint_bolus_maximum), maxBolusBySettings),
            this
        )

        insulin.setIfSmaller(
            TandemPumpUtil.MAX_BOLUS,
            rh.gs(TextRef.AndroidRes(R.string.tandem_constraint_bolus_maximum), maxBolusBySettings),
            this
        )

        return insulin

    }


    override var serviceConnection: ServiceConnection? = object : ServiceConnection {

        override fun onServiceDisconnected(name: ComponentName) {
            aapsLogger.info(LTag.PUMP, "Tandem Service is disconnected")
            tandemService = null
        }

        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            aapsLogger.info(LTag.PUMP, "Tandem Service is connected")

            val mLocalBinder = service as TandemService.LocalBinder
            tandemService = mLocalBinder.serviceInstance

            Thread {
                val tandemService = tandemService ?: return@Thread

                val configuration = tandemService.prepareConfiguration()

                aapsLogger.info(
                    LTag.PUMP,
                    "Trying to connect to pump: ${configuration.pumpAddress}"
                )

                val connectionStarted =
                    tandemService.connectWithConnectionData(configuration)

                aapsLogger.info(
                    LTag.PUMP,
                    "Pump connection started: $connectionStarted"
                )
            }.start()
        }
    }


    // Pump Interface
    /** With no paired pump the queue drops its commands. Else it waits for a link for 2 minutes and then raises an alarm. */
    override fun isConfigured(): Boolean = tandemPumpUtil.isPumpPaired()

    override fun isInitialized(): Boolean {
        if (displayConnectionMessages) aapsLogger.debug(LTag.PUMP, "isInitialized $isDriverInitialized")
        return isDriverInitialized && isConfigured()
    }

    override fun isSuspended(): Boolean {
        val suspended = (pumpStatus.pumpRunningState == PumpRunningState.Suspended)
        //aapsLogger.debug(LTag.PUMP, "DUB isSuspended - $suspended")
        return suspended
    }

    override fun isConnected(): Boolean {
        val status = tandemPumpUtil.driverStatus
        if (displayConnectionMessages) aapsLogger.debug(LTag.PUMP, logPrefix +"DUB isConnected [status=$status]")
        return status == PumpDriverState.Connected || status == PumpDriverState.Handshaking || status == PumpDriverState.ExecutingCommand
    }

    override fun isConnecting(): Boolean {
        val status = tandemPumpUtil.driverStatus
        val error = tandemPumpUtil.errorType

        // Limited override - PumpUnreachable only. It is LATCHED by onPumpCriticalError on
        // transient link failures (e.g. INSUFFICIENT_AUTHORIZATION /
        // CONNECTION_UPDATE_FAILED while separating from the pump) and is never cleared,
        // so letting it drive isConnecting() left the command queue stuck in its
        // "connecting" branch even after a successful reconnect. Any other latched error
        // keeps the legacy behavior.
        val unreachable = (error != null && error == PumpErrorType.PumpUnreachable)

        if (displayConnectionMessages) aapsLogger.debug(LTag.PUMP, logPrefix + "isConnecting [status=$status]")
        return status == PumpDriverState.Connecting && !unreachable
    }


    override fun isHandshakeInProgress(): Boolean {
        val status = tandemPumpUtil.driverStatus
        if (displayConnectionMessages)
            aapsLogger.debug(LTag.PUMP, "DUB isHandshakeInProgress - ${status==PumpDriverState.Handshaking}")

        return status == PumpDriverState.Handshaking
    }


    override val isFakingTempsByExtendedBoluses: Boolean
        get() = false


    override fun canHandleDST(): Boolean {
        return true
    }


    private var lastBusyLogged: Boolean? = null
    private var lastBusyLogMs = 0L

    override fun isBusy(): Boolean {
        // UI-workflow latch watchdog: START_ACTIONS/START_DATA latch preventQueueExecution;
        // releases happen on navigation-leave, tab dispose and lifecycle events. If every release
        // path is missed, the latch locks the Loop out indefinitely (2026-09-06: ~5.4h overnight,
        // no SMBs) - isQueueExecutionPrevented() auto-releases stale latches here.
        // preventConnect no longer exists in dev_4; preventReconnect is the remaining guard.
        val queuePrevented = pumpStatus.isQueueExecutionPrevented()
        val isBusy = tandemPumpUtil.preventReconnect || queuePrevented
        val now = System.currentTimeMillis()
        if (lastBusyLogged != isBusy || now - lastBusyLogMs > 60_000L) {
            val latchAgeMs = if (pumpStatus.preventQueueExecution) now - pumpStatus.preventQueueExecutionSinceMs else -1L
            aapsLogger.info(
                LTag.PUMP,
                "isBusy=$isBusy [preventReconnect=${tandemPumpUtil.preventReconnect}, " +
                    "preventQueueExecution=${pumpStatus.preventQueueExecution}, latchAgeMs=$latchAgeMs, " +
                    "driverStatus=${tandemPumpUtil.driverStatus}]"
            )
            lastBusyLogged = isBusy
            lastBusyLogMs = now
        }
        if (displayConnectionMessages) aapsLogger.debug(LTag.PUMP, "isBusy: $isBusy")
        return isBusy
    }


    override suspend fun getPumpStatus(reason: String) {
        aapsLogger.info(LTag.PUMP, "getPumpStatus [first_run=$firstRun]")

        if (firstRun) {
            initializePump(!isRefresh)
            firstRun = false
        } else {
            checkTempBasalAgainstPump()
            refreshAnyStatusThatNeedsToBeRefreshed()
        }
    }


    /**
     * Each status read after the first asks the pump once for its TBR (`TempRateRequest`). It only ends a TBR that AAPS
     * has and the pump no longer runs (for example when the answer to a cancel was lost). It does nothing when the
     * pump gives no answer, and nothing for a TBR the pump runs that AAPS does not have: `TempRateResponse` has no
     * `tempRateId`, so the pump history adds that one later. The end is "now", late by at most the time since the last
     * read.
     */
    private suspend fun checkTempBasalAgainstPump() {
        val inAaps = pumpSync.expectedPumpState().temporaryBasal ?: return
        // A stopped pump reports no TBR; its stop is a PUMP_SUSPEND record in AAPS, which must stay.
        if (inAaps.type == PumpSync.TemporaryBasalType.PUMP_SUSPEND) return
        // Not a record of this driver (it has no pump id): leave it.
        val pumpId = inAaps.pumpId ?: return

        val tbrRead = readTBR()
        if (tbrRead != TbrReadResult.NotRunning) return

        aapsLogger.warn(LTag.PUMP, "Status read: AAPS has a TBR (pumpId=$pumpId) that the pump does not run, it is ended now.")
        pumpSync.syncStopTemporaryBasalWithPumpId(
            timestamp = System.currentTimeMillis(),
            endPumpId = pumpId,
            pumpType = TandemMobiPumpModel,
            pumpSerial = serialNumber()
        )
        pumpStatus.currentTempBasalInternal = null
        preferences.remove(TandemLongNonPreferenceKey.LastTbrId)
    }


    fun resetStatusState() {
        firstRun = true
        isRefresh = true
    }



    // Custom Events used By Mobi:
    //   - Custom_1 - (simple pump status after UI)
    //   - Custom_2 - Set QuickBolus settings on pump
    //   - Custom_3 - Read Alarms
    private fun refreshAnyStatusThatNeedsToBeRefreshed(): Boolean {
        val statusRefresh = workWithStatusRefresh(
            PumpDataRefreshAction.GetData, null,
            null)!!

        if (!doWeHaveAnyStatusNeededRefereshing(statusRefresh)) {
            return false
        }

        var resetDisplay = false

        if (hasTimeDateOrTimeZoneChanged) {
            aapsLogger.info(TAG, "Refresh_PumpTime: hasTimeDateOrTimeZoneChanged")

            if (!statusRefresh.contains(PumpDataRefreshType.PumpTime)) {
                statusRefresh[PumpDataRefreshType.PumpTime] = System.currentTimeMillis()-2000
                aapsLogger.info(TAG, "Refresh_PumpTime: added PumpTime to change list")
            }
        }

        // execute
        val currentTimeMillis = System.currentTimeMillis()

        aapsLogger.debug("RefreshCheck: $statusRefresh  (currentTime=$currentTimeMillis)")

        for ((key, value) in statusRefresh) {
            //aapsLogger.error("RefreshCheck: $key = $value  (currentTime=$currentTimeMillis)")
            if (value!=null && value > 0 && currentTimeMillis > value) {
                var resetTime = false
                when (key) {
                    // PumpDataRefreshType.PumpHistory      -> {
                    //     aapsLogger.info(LTag.PUMP, "Refresh_PumpHistory")
                    //     readPumpHistory()
                    // }

                    PumpDataRefreshType.PumpTime         -> {
                        aapsLogger.info(LTag.PUMP, "Refresh_PumpTime")
                        if (checkTimeAndOptionallySetTime(readTime = true)) {
                            resetDisplay = true
                        }
                        resetTime = true
                    }

                    PumpDataRefreshType.GetTemporaryBasal -> {
                        resetTbrInDatabaseIfTbrCancelled()
                        resetTime = true
                    }

                    PumpDataRefreshType.BatteryStatus -> {
                        aapsLogger.info(LTag.PUMP, "Refresh_BatteryStatus")
                        pumpConnectionManager.getBatteryLevel()
                        resetTime = true
                    }

                    PumpDataRefreshType.PumpStatus -> {
                        getFullPumpStatus(readHistory = true)
                        resetTime = true
                    }

                    // this is for simple status refresh (only PumpStatus without Alerts/Alarms or history
                    PumpDataRefreshType.Custom_1 -> {
                        aapsLogger.info(LTag.PUMP, "Refresh_Custom_1 (simple pump status after UI)")
                        pumpConnectionManager.getPumpStatus()
                    }



                    PumpDataRefreshType.Custom_2 -> {
                        aapsLogger.error(LTag.PUMP, "Refresh_Custom_2 - Set QuickBolus settings on pump")

                        // A full read may have written the quick bolus already; then there is nothing to do.
                        val quickBolusType = this.newQuickBolusType
                        if (quickBolusType == null) {
                            aapsLogger.info(LTag.PUMP, "Refresh_Custom_2 - Quick bolus already written, nothing to do")
                        } else {
                            val (success, description) = setQuickBolus(quickBolusType)
                            if (success) {
                                tandemPumpUtil.sendNotification(notificationType = TandemNotificationType.TandemPumpSettingsUpdated,
                                                                description)
                            }
                            this.newQuickBolusType = null
                        }
                        resetTime = true
                    }


                    PumpDataRefreshType.Custom_3 -> {
                        aapsLogger.info(LTag.PUMP, "Refresh_Custom_3 (read Alarms)")
                        readNotificationsForSemaphoreAndAlarms()
                    }

                    PumpDataRefreshType.RemainingInsulin -> {
                        aapsLogger.info(LTag.PUMP, "Refresh_RemainingInsulin")
                        pumpConnectionManager.getRemainingInsulin()
                        resetTime = true
                    }

                    else -> {
                        aapsLogger.error(LTag.PUMP, "Refresh Unsupported action: $key")
                    }

                } // when

                if (resetTime) {
                    scheduleNextRefresh(key!!)
                }
            } // if
        }

        // we always reset time
        pumpStatus.setLastCommunicationToNow()

        return resetDisplay
    }


    private fun resetTbrInDatabaseIfTbrCancelled() {

        aapsLogger.error(LTag.PUMP, "Refresh_GetTemporaryBasal: ")

        // we had TBR previously running (if not we ignore)
        if (pumpStatus.currentTempBasalInternal!=null) {
            aapsLogger.error(LTag.PUMP, "TBR was Previously Running")

            val estimatedEnd = pumpStatus.currentTempBasalInternal!!.start!! + (pumpStatus.currentTempBasalInternal!!.durationMinutes * 60 * 1000)

            if (System.currentTimeMillis() > estimatedEnd) {
                aapsLogger.error(LTag.PUMP, "Previously Running TBR expired, exiting.")
                pumpStatus.currentTempBasalInternal = null
                return
            }

            val tbr = readTBR()

            if (tbr == TbrReadResult.Unknown) {
                aapsLogger.error(LTag.PUMP, "TBR could not be read, AAPS keeps what it has.")
                return
            }

            if (tbr == TbrReadResult.NotRunning) {
                aapsLogger.error(LTag.PUMP, "TBR is no longer running.")

                var tbrId : Long? = null

                if (pumpStatus.currentTempBasalInternal!!.id!=null) {
                    aapsLogger.error(LTag.PUMP, "Found id in currentTempBasalInternal")
                    tbrId = pumpStatus.currentTempBasalInternal!!.id
                } else {
                    val testTbrId = preferences.getIfExists(TandemLongNonPreferenceKey.LastTbrId)

                    if (testTbrId != null) {
                        aapsLogger.error(LTag.PUMP, "Found id in from Preferences")
                        tbrId = testTbrId
                    }
                }

                if (tbrId!=null) {
                    runBlocking {
                        pumpSync.syncStopTemporaryBasalWithPumpId(
                            timestamp = System.currentTimeMillis(),
                            pumpSerial = serialNumber(),
                            pumpType = TandemMobiPumpModel,
                            endPumpId = tandemPumpUtil.getPrefixedIdForDb(pumpEventId = tbrId, isBolus = false)
                        )
                    }

                    pumpStatus.currentTempBasalInternal = null
                    preferences.remove(TandemLongNonPreferenceKey.LastTbrId)
                }
            }
        }
    }


    private fun resetTbrInDatabaseWhenTbrCancelled(event: EventTBRCancelled) {
        aapsLogger.error(LTag.PUMP, "StopTempRateResponse event sent from UI")

        runBlocking {
            pumpSync.syncStopTemporaryBasalWithPumpId(
                timestamp = System.currentTimeMillis(),
                pumpSerial = serialNumber(),
                pumpType = TandemMobiPumpModel,
                endPumpId = tandemPumpUtil.getPrefixedIdForDb(pumpEventId = event.stopTempRateResponse.tempRateId.toLong(), isBolus = false)
            )
        }

        pumpStatus.currentTempBasalInternal = null
        preferences.remove(TandemLongNonPreferenceKey.LastTbrId)
    }



    private fun getFullPumpStatus(readHistory: Boolean) {
        aapsLogger.info(LTag.PUMP, "Refresh_PumpStatus")
        pumpConnectionManager.getPumpStatus()

        readNotificationsForSemaphoreAndAlarms()

        if (readHistory) {
            historyRetriever.downloadHistory()
        }
    }


    private fun readNotificationsForSemaphoreAndAlarms(alarmsOnly: Boolean=false) {

        val commandList = if (alarmsOnly)
                              listOf(TandemCustomCommand.GET_ALARMS)
                          else
                             listOf(TandemCustomCommand.GET_ALARMS,
                                    TandemCustomCommand.GET_ALERTS,
                                    TandemCustomCommand.GET_MALFUNCTIONS)

        var notificationFound = false

        for (command in commandList) {
            val customCommandResponse = pumpConnectionManager.executeCustomCommand(command)

            if (customCommandResponse.isSuccess) {
                when(val valueOfResponse = customCommandResponse.value) {
                    is AlarmStatusDto -> {
                        if (valueOfResponse.alarms.isNotEmpty()) {
                            notificationFound = true
                            tandemNotificationsProcessor.processAlarms(valueOfResponse.alarms)
                            break
                        }
                    }
                    is AlertStatusDto -> {
                        if (valueOfResponse.alerts.isNotEmpty()) {
                            notificationFound = true
                            break
                        }
                    }
                    is MalfunctionStatusDto -> {
                        if (valueOfResponse.hasMalfunction() && !valueOfResponse.malfunctionMatchesActiveAlertOrAlarm) {
                            notificationFound = true
                            break
                        }
                    }
                }
            }
        }

        if (notificationFound && alarmsOnly && !pumpStatus.semaphoreNotifications) {
            pumpStatus.semaphoreNotifications = true
        }
    }


    private fun initializePump(realInit: Boolean): Boolean {

        aapsLogger.info(LTag.PUMP, logPrefix + "initializePump - start")

        // time (6h) - setting time command not available
        aapsLogger.info(LTag.PUMP, "Refresh_PumpTime: onInitializePump")
        checkTimeAndOptionallySetTime(!realInit)  // we read time only if its refresh and not first init

        // read status of pump from Db
        getFullPumpStatus(readHistory = true)
        scheduleNextRefresh(PumpDataRefreshType.PumpStatus, 0)

        // remaining insulin (>50 = 4h; 50-20 = 1h; 15m) -
        pumpConnectionManager.getRemainingInsulin()
        scheduleNextRefresh(PumpDataRefreshType.RemainingInsulin, 1)

        // remaining power (1h) -
        pumpConnectionManager.getBatteryLevel()
        scheduleNextRefresh(PumpDataRefreshType.BatteryStatus, 2)

        // configuration (once and then if history shows config changes)
        pumpConnectionManager.getConfiguration()
        checkThatSettingsAreEnforced()

        // pump info
        pumpConnectionManager.executeCustomCommand(TandemCustomCommand.GET_PUMP_INFO)

        // get TBR (if needed)
        if (pumpStatus.pumpStatusMirror==null || pumpStatus.pumpStatusMirror!!.isTemporaryBasalRunning()) {
            val tbrRun = readTBR()

            if (tbrRun is TbrReadResult.Running && pumpStatus.currentTempBasalInternal==null) {
                pumpStatus.currentTempBasalInternal = tbrRun.tbr
            }
        }

        // get last bolus
        pumpConnectionManager.getBolus()

        // get basal profile
        pumpConnectionManager.getBasalProfile()

        pumpStatus.setLastCommunicationToNow()


        if (!isRefresh) {
            pumpState = PumpDriverState.Initialized
        }

        isDriverInitialized = true  // means that first data was read
        firstRun = false

        return true
    }


    private fun readTBR(): TbrReadResult {
        val temporaryBasalResponse = pumpConnectionManager.getTemporaryBasal()
        val tbr = temporaryBasalResponse.value

        val result = when {
            !temporaryBasalResponse.isSuccess -> TbrReadResult.Unknown
            tbr != null                       -> TbrReadResult.Running(tbr)
            else                              -> TbrReadResult.NotRunning
        }

        aapsLogger.info(LTag.PUMP, "TBR readTBR: $result (${temporaryBasalResponse.errorDescription})")

        return result
    }


    var runTestOnce: Boolean = true


    override fun isThisProfileSet(profile: PumpProfile): Boolean {

        aapsLogger.debug(TAG, "isThisProfileSet")

        if (!isDriverInitialized) {
            aapsLogger.warn(TAG, "Driver not initialized. Returning isThisProfileSet=true" )
            return true
        }

        // if (runTestOnce) {
        //     runTestOnce = false
        //     return false
        // }


        if (pumpStatus.basalsByHour == null) {
            aapsLogger.debug(TAG, "  Pump Profile:     null, returning false")
            return false
        } else {
            val profileAsString = TandemProfileUtil.basalsByHourAsString(profile, TandemMobiPumpModel)
            val profileDriver = TandemProfileUtil.basalsByHourAsString(pumpStatus.basalsByHour)

            aapsLogger.debug(TAG, "AAPS Profile:     $profileAsString")
            aapsLogger.debug(TAG, "Pump Profile:     $profileDriver")

            val areTheySame = profileAsString == profileDriver

            aapsLogger.debug(TAG, "Pump Profile is the same: $areTheySame")

            return areTheySame
        }
    }


    val baseBasalRateFlow = MutableStateFlow<PumpRate?>(null)
    override val baseBasalRate: PumpRate
        get() {
            val basal = if (pumpStatus.basalsByHour == null) {
                aapsLogger.debug(LTag.PUMP, "Profile is not set !")
                0.0
            } else {
                pumpStatus.basalProfileForHour.also {
                    aapsLogger.debug(LTag.PUMP, "Basal for this hour is: $it")
                }
            }

            pumpStatus.baseBasalRate = basal

            return PumpRate(basal).also {
                baseBasalRateFlow.value = it
            }
        }

    private var bolusDeliveryType = BolusDeliveryType.Idle

    /** True when the user asked to stop the running bolus. Then a bolus not given in full is not an error. */
    @Volatile private var bolusStopRequested = false

    private enum class BolusDeliveryType {
        Idle,  //
        DeliveryPrepared,  //
        Delivering,  //
        CancelDelivery
    }


    override fun deliveredBasal(): List<Profile.ProfileValue>? =
        if (!isDriverInitialized) null
        else pumpStatus.basalsByHour
            ?.mapIndexed { hour, rate ->
                Profile.ProfileValue(hour * 3600, rate)
            }

    private fun checkThatSettingsAreEnforced() {

        if (pumpStatus.settings!=null) {

            val changedItems = mutableListOf<String>()
            val failedToChangeItems = mutableListOf<String>()

            // The pump keeps its limits in milliunits, the preferences in whole units. Compare in milliunits: a cut
            // to whole units would take a pump at 10.5 U for 10 U and never write it again.
            val maxBolus = (pumpStatus.settings!![TandemPumpSettingType.MAX_BOLUS]) as Int
            val maxBolusRequired = tandemPumpUtil.getIntPreferenceOrDefault(TandemIntPreferenceKey.MaxBolus)

            aapsLogger.debug(TAG, "Current Max Bolus: ${InsulinUnit.from1000To1(maxBolus.toLong())}, Required: $maxBolusRequired")

            if (maxBolus != maxBolusRequired * 1000) {
                val executeCustomCommand = pumpConnectionManager.executeCustomCommand(TandemCustomCommand.SET_MAX_BOLUS, maxBolusRequired)
                if (executeCustomCommand.isSuccess) {
                    changedItems.add("Max Bolus")
                } else {
                    failedToChangeItems.add("Max Bolus")
                }
            }

            // milliunits (long) on the pump, whole units (int) in the preferences
            val maxBasal = (pumpStatus.settings!![TandemPumpSettingType.BASAL_LIMIT]) as Long
            val maxBasalRequired = tandemPumpUtil.getIntPreferenceOrDefault(TandemIntPreferenceKey.MaxBasal)

            aapsLogger.debug(TAG, "Current Max Basal: ${InsulinUnit.from1000To1(maxBasal)}, Required: $maxBasalRequired")

            if (maxBasal != maxBasalRequired * 1000L) {
                val executeCustomCommand = pumpConnectionManager.executeCustomCommand(TandemCustomCommand.SET_MAX_BASAL, maxBasalRequired)
                if (executeCustomCommand.isSuccess) {
                    changedItems.add("Max Basal")
                } else {
                    failedToChangeItems.add("Max Basal")
                }
            }

            val controlIQEnabled = (pumpStatus.settings!![TandemPumpSettingType.CONTROL_IQ_ENABLED]) as Boolean

            if (controlIQEnabled) {
                val executeCustomCommand = pumpConnectionManager.executeCustomCommand(TandemCustomCommand.SET_CONTROL_IQ, false)
                if (executeCustomCommand.isSuccess) {
                    changedItems.add("Disable Control IQ")
                } else {
                    failedToChangeItems.add("Disable Control IQ")
                }

            }

            val pumpGlobalsResponse = (pumpStatus.settings!![TandemPumpSettingType.QUICK_BOLUS]) as PumpGlobalsResponse

            val quickBolusType = if (isQuickBolusIncorrectlySet(pumpGlobalsResponse)) this.newQuickBolusType else null
            if (quickBolusType != null) {
                val (success, description) = setQuickBolus(quickBolusType)
                if (success) {
                    changedItems.add(description)
                } else {
                    failedToChangeItems.add(description)
                }
                this.newQuickBolusType = null
            }

            if (changedItems.isNotEmpty()) {
                val changedItemsString = changedItems.joinToString(", ")

                tandemPumpUtil.sendNotification(notificationType = TandemNotificationType.TandemPumpSettingsUpdated,
                                                changedItemsString)
            }

            if (failedToChangeItems.isNotEmpty()) {
                val changedItemsString = failedToChangeItems.joinToString(", ")

                tandemPumpUtil.sendNotification(notificationType = TandemNotificationType.TandemPumpSettingsFailedToUpdate,
                                                changedItemsString)
            }
        }
    }


    private fun isQuickBolusIncorrectlySet(pumpGlobalsResponse: PumpGlobalsResponse): Boolean {

        if (preferences.getIfExists(TandemStringPreferenceKey.QuickBolusTypePref) != null) {
            val preferenceQBString = preferences.get(TandemStringPreferenceKey.QuickBolusTypePref)

            val quickBolusType = QuickBolusType.valueOf(preferenceQBString)
            val quickBolusIncrementPump = pumpGlobalsResponse.quickBolusIncrement

            aapsLogger.info(TAG, "Quick Bolus in Settings=${quickBolusType.name} and on Pump=${quickBolusIncrementPump.name}")

            if (quickBolusType.quickBolusIncrement != quickBolusIncrementPump) {
                newQuickBolusType = quickBolusType
                return true
            } else {
                return false
            }

        } else {
            return false
        }
    }


    private fun setQuickBolus(quickBolusType: QuickBolusType): Pair<Boolean,String> {

        val executeCustomCommand = pumpConnectionManager.executeCustomCommand(
            command = TandemCustomCommand.SET_QUICK_BOLUS,
            data = quickBolusType
        )

        val stringQuickBolus = rh.gs(TextRef.AndroidRes(quickBolusType.friendlyName))

        return executeCustomCommand.isSuccess to "Quick Bolus (${stringQuickBolus})"

    }


    private fun checkTimeAndOptionallySetTime(readTime: Boolean): Boolean {
        aapsLogger.info(LTag.PUMP, logPrefix + "checkTimeAndOptionallySetTime - Start")

        if (readTime) {
            pumpConnectionManager.getTime()
        }

        try {

            if (pumpStatus.pumpTime != null) {

                val diff = abs(pumpStatus.pumpTime!!.timeDifference)

                pumpStatus.pumpTime!!.displayTime(gson = tandemPumpUtil.gson,
                                                  aapsLogger = aapsLogger)

                if (diff > 60) {
                    aapsLogger.error(TAG, "Time difference between phone and pump is more than 60s ($diff)")

                    if (!pumpStatus.tandemPumpFirmware.isMobi()) {
                        tandemPumpUtil.sendNotification(TandemNotificationType.TimeDifferenceTooBig, 60, diff)
                    } else {

                        val time = pumpConnectionManager.setTime()

                        if (time.isSuccess) {
                            tandemPumpUtil.sendNotification(TandemNotificationType.DateTimeUpdated)
                        } else {
                            aapsLogger.error(LTag.PUMP, "Setting time on pump failed.")
                        }
                    }
                }
            }
        } catch (ex: Exception) {
            aapsLogger.error(TAG, "Setting time on pump failed.")
        } finally {
            scheduleNextRefresh(PumpDataRefreshType.PumpTime, 0)
        }

        return true
    }


    override fun deliverBolus(detailedBolusInfo: DetailedBolusInfo): PumpEnactResult {
        aapsLogger.info(LTag.PUMP, logPrefix + "deliverBolus - " + BolusDeliveryType.DeliveryPrepared)
        // Null: the reservoir was not read yet. The pump itself refuses a bolus that it cannot give.
        val reservoir = pumpStatus.reservoirRemainingUnits
        return if (reservoir != null && detailedBolusInfo.insulin > reservoir) {
            pumpEnactResultProvider() //
                .success(false) //
                .enacted(false) //
                .comment(
                    rh.gs(
                        TextRef.AndroidRes(R.string.pump_cmd_err_bolus_could_not_be_delivered_no_insulin),
                        reservoir,
                        detailedBolusInfo.insulin
                    )
                )
        } else {

            bolusProgressData.enableStopDelivery(enabled = false)  // bolus cancel gets enabled once we start delivering insulin, before delivery is started we can't cancel it

            aapsLogger.debug(TAG, "Bolus initiation: ${detailedBolusInfo.insulin} U")

            bolusDeliveryType = BolusDeliveryType.DeliveryPrepared
            bolusStopRequested = false

            val requestedInsulin = detailedBolusInfo.insulin

            val commandResponse = pumpConnectionManager.deliverBolus(detailedBolusInfo)

            if (commandResponse.isSuccess) {
                val now = System.currentTimeMillis()

                val bolusData = commandResponse.value!!

                aapsLogger.debug(TAG, "Bolus Data after Bolus: ${tandemPumpUtil.gson.toJson(bolusData)}")

                detailedBolusInfo.bolusTimestamp = now

                if (!bolusData.fullyDelivered) {
                    detailedBolusInfo.insulin = bolusData.amountImmediateDelivered!!
                }

                pumpStatus.lastBolusData = bolusData

                // we subtract insulin, exact amount will be visible with next remainingInsulin update.
                pumpStatus.reservoirRemainingUnits = pumpStatus.reservoirRemainingUnits?.let { it - detailedBolusInfo.insulin }

                incrementStatistics(if (detailedBolusInfo.bolusType == BS.Type.SMB)
                                        TandemLongNonPreferenceKey.SmbBoluses
                                    else
                                        TandemLongNonPreferenceKey.StandardBoluses)

                if (detailedBolusInfo.carbs > 0.0) {
                    runBlocking {
                        pumpSync.syncCarbsWithTimestamp(
                            timestamp = now,
                            amount = detailedBolusInfo.carbs,
                            pumpId = tandemPumpUtil.getPrefixedIdForDb(pumpEventId = bolusData.bolusId!!, isBolus = true),
                            pumpType = pumpType,
                            pumpSerial = serialNumber()
                        )
                    }
                }

                if (detailedBolusInfo.insulin > 0.0) {
                    runBlocking {
                        pumpSync.syncBolusWithPumpId(
                            timestamp = now,
                            amount = PumpInsulin(detailedBolusInfo.insulin),
                            pumpId = tandemPumpUtil.getPrefixedIdForDb(pumpEventId = bolusData.bolusId!!, isBolus = true),
                            pumpType = pumpType,
                            pumpSerial = serialNumber(),
                            type = detailedBolusInfo.bolusType
                        )
                    }
                }

                bolusDeliveryType = BolusDeliveryType.Idle

                // A bolus the pump stopped (an occlusion, for example) is stored with what was given, but must
                // come back as not given, so the user is told. A stop by the user is not an error.
                if (!bolusData.fullyDelivered && !bolusStopRequested) {
                    aapsLogger.error(TAG, "Bolus stopped by the pump: ${detailedBolusInfo.insulin} U of $requestedInsulin U given")
                    pumpEnactResultProvider().success(false) //
                        .enacted(true) //
                        .bolusDelivered(detailedBolusInfo.insulin)
                        .comment(rh.gs(TextRef.AndroidRes(R.string.tandem_bolus_stopped_by_pump), detailedBolusInfo.insulin, requestedInsulin))
                } else if (bolusData.fullyDelivered && bolusStopRequested) {
                    // The user pressed stop, but the pump gave the whole bolus: the stop or its answer was lost, or it
                    // came too late. The queue raises no alarm once stop was pressed, so the driver tells the user.
                    aapsLogger.error(TAG, "Bolus could not be stopped: ${detailedBolusInfo.insulin} U of $requestedInsulin U given")
                    val text = rh.gs(TextRef.AndroidRes(R.string.tandem_bolus_not_stopped), detailedBolusInfo.insulin, requestedInsulin)
                    notificationManager.post(NotificationId.TANDEM_BOLUS_DELIVERY_FAILED, text, sound = AlarmSound.BOLUS_ERROR)
                    pumpEnactResultProvider().success(false) //
                        .enacted(true) //
                        .bolusDelivered(detailedBolusInfo.insulin)
                        .comment(text)
                } else {
                    pumpEnactResultProvider().success(true) //
                        .enacted(true) //
                        .bolusDelivered(detailedBolusInfo.insulin)
                }
            } else {
                bolusDeliveryType = BolusDeliveryType.Idle
                pumpEnactResultProvider() //
                    .success(false) //
                    .enacted(false) //
                    .comment(rh.gs(TextRef.AndroidRes(R.string.pump_cmd_err_bolus_could_not_be_delivered)))
            }
        }
    }


    override fun stopBolusDelivering() {
        aapsLogger.debug(TAG, "stopBolusDelivering")

        if (bolusDeliveryType==BolusDeliveryType.Delivering ||
            bolusDeliveryType==BolusDeliveryType.DeliveryPrepared) {

            bolusDeliveryType = BolusDeliveryType.CancelDelivery // we don't want to come here twice
            bolusStopRequested = true

            aapsLogger.info(TAG, "Cancelling Bolus")
            val cancelBolusResponse = pumpConnectionManager.cancelBolus(BolusData())

            if (cancelBolusResponse.isSuccess) {
                bolusDeliveryType = BolusDeliveryType.Idle
            } else {
                aapsLogger.warn(TAG, "Bolus couldn't be cancelled")
            }

        } else {
            aapsLogger.debug(TAG, "Bolus delivery Type is $bolusDeliveryType, cancelBolus will be skipped.")
        }
    }


    //setTempBasalPercent(percent: Int, durationInMinutes: Int, enforceNew: Boolean, tbrType: TemporaryBasalType)
    // if enforceNew===true current temp basal is canceled and new TBR set (duration is prolonged),
    // if false and the same rate is requested enacted=false and success=true is returned and TBR is not changed
    override suspend fun setTempBasalPercent(percent: Int, durationInMinutes: Int,
                                             enforceNew: Boolean, tbrType: TemporaryBasalType
    ): PumpEnactResult {


        aapsLogger.info(LTag.PUMP, "TBR setTempBasalPercent: rate: $percent %, duration=$durationInMinutes [enforce=$enforceNew,tbrType=${tbrType.name}]"  )

        // read current TBR
        val tbrRead = readTBR()
        if (tbrRead == TbrReadResult.Unknown) {
            // A running TBR would have to be cancelled first, so a new one must not be sent blind.
            aapsLogger.error(logPrefix + "setTempBasalPercent - TBR could not be read. Not setting a new one.")
            return pumpEnactResultProvider().success(false).enacted(false)
                .comment(rh.gs(TextRef.AndroidRes(R.string.pump_cmd_err_tbr_could_not_be_delivered)))
        }
        val tbrCurrent = (tbrRead as? TbrReadResult.Running)?.tbr  // null: no TBR running
        if (tbrCurrent != null) {
            aapsLogger.info(LTag.PUMP, "TBR Current Basal: $tbrCurrent")
        }

        if (!enforceNew && tbrCurrent!=null) {
            aapsLogger.info(LTag.PUMP, "enforceNEW = false")
            if (tandemPumpUtil.isSame(tbrCurrent.insulinRate, percent)) {
                aapsLogger.info(LTag.PUMP, "enforceNEW = false, same = true")
                aapsLogger.info(LTag.PUMP, logPrefix + "TBR setTempBasalPercent - No enforceNew and same rate. Exiting.")
                return pumpEnactResultProvider().success(true).enacted(false)
            }
            // if not the same rate, we continue to next step
        }

        // if TBR is running we will cancel it.
        if (tbrCurrent!=null) {
            aapsLogger.info(LTag.PUMP, "setTempBasalPercent - TBR running - so canceling it.")

            if (!sendCancelTbrToPump()) {
                aapsLogger.error(logPrefix + "setTempBasalPercent - Cancel TBR failed.")
                return pumpEnactResultProvider().success(false).enacted(false)
                    .comment(rh.gs(TextRef.AndroidRes(R.string.pump_cmd_err_cant_cancel_tbr_stop_op)))
            }
        }

        // now start new TBR
        val commandResponse  = pumpConnectionManager.setTemporaryBasal(percent, durationInMinutes)

        aapsLogger.info(LTag.PUMP, logPrefix + "setTempBasalPercent - setTBR. Response: " + commandResponse)
        if (commandResponse.isSuccess) {

            storeStartedTbr(commandResponse.value as TempBasalPair, percent, tbrType)

            return pumpEnactResultProvider().success(true).enacted(true) //
                .percent(percent).duration(durationInMinutes)
        } else if (commandResponse.value == null && tbrStartedWithLostAnswer(percent, tbrType)) {
            return pumpEnactResultProvider().success(true).enacted(true) //
                .percent(percent).duration(durationInMinutes)
        } else {
            return pumpEnactResultProvider().success(false).enacted(false) //
                .comment(rh.gs(TextRef.AndroidRes(R.string.pump_cmd_err_tbr_could_not_be_delivered)))
        }

    }

    /** A TBR the pump started, with its `tempRateId`: kept in the driver and stored in AAPS with its pump id. */
    private suspend fun storeStartedTbr(tbr: TempBasalPair, percent: Int, tbrType: TemporaryBasalType) {
        val tempRateId = tbr.id!!

        pumpStatus.currentTempBasalInternal = tbr

        preferences.put(key = TandemLongNonPreferenceKey.LastTbrId, value = tempRateId)

        pumpSync.syncTemporaryBasalWithPumpId(
            timestamp = tbr.start!!,
            isAbsolute = false,
            pumpSerial = serialNumber(),
            pumpType = TandemMobiPumpModel,
            type = tbrType,
            duration = (tbr.durationMinutes * 60 * 1000).toLong(),
            rate = PumpRate(percent.toDouble()),
            pumpId = tandemPumpUtil.getPrefixedIdForDb(pumpEventId = tempRateId, isBolus = false)
        )

        incrementStatistics(statsKey = TandemLongNonPreferenceKey.TbrsSet)
    }

    /**
     * The answer to a new TBR was lost (no answer at all, not a refusal). One read of the pump tells whether it runs the
     * TBR. The read (`TempRateStatusRequest`) gives the `tempRateId`, so the TBR is stored in AAPS at once, as after a
     * normal answer; the history record later has the same pump id and updates it. A TBR with the id of the TBR before
     * is not ours. When only `TempRateRequest` answered (no id), nothing goes to PumpSync and the pump history adds the
     * TBR later (10 to 15 minutes after, see `HistoryPostProcessor`).
     */
    private suspend fun tbrStartedWithLostAnswer(percent: Int, tbrType: TemporaryBasalType): Boolean {
        val previousTbrId = preferences.getIfExists(TandemLongNonPreferenceKey.LastTbrId)
        val tbrRead = readTBR()
        val tbr = (tbrRead as? TbrReadResult.Running)?.tbr
        val started = tbr != null && tandemPumpUtil.isSame(tbr.insulinRate, percent) &&
            (tbr.id == null || tbr.id != previousTbrId)
        aapsLogger.warn(LTag.PUMP, "setTempBasalPercent - answer lost, the pump runs the TBR: $started ($tbrRead, id=${tbr?.id}, previous id=$previousTbrId).")
        if (!started) return false

        if (tbr.id != null) {
            storeStartedTbr(tbr, percent, tbrType)
        } else {
            aapsLogger.warn(LTag.PUMP, "setTempBasalPercent - the TBR has no id, AAPS record follows from the pump history.")
            pumpStatus.currentTempBasalInternal = tbr
        }
        return true
    }

    override suspend fun setTempBasalAbsolute(absoluteRate: Double, durationInMinutes: Int,
                                      enforceNew: Boolean, tbrType: TemporaryBasalType
    ): PumpEnactResult {
        aapsLogger.info(LTag.PUMP, "TBR setTempBasalAbsolute called with a rate of $absoluteRate for $durationInMinutes min [enforce=$enforceNew,tbrType=${tbrType.name}].")
        // Multiply first, then round: 0.6 / 0.4 * 100 is 149.99999..., which must be 150, not 149 (a cut) or 200.
        val roundedPercentage = (absoluteRate / baseBasalRate.cU * 100).roundToInt()
        aapsLogger.info(LTag.PUMP, "TBR abs=$absoluteRate,base=${pumpStatus.basalProfileForHour},percent: $roundedPercentage")
        // Already inside a queued op — call body directly to avoid nested submit (deadlock).
        return setTempBasalPercent(roundedPercentage, durationInMinutes, enforceNew, tbrType)
    }


    /** Nothing to do: the screens of this driver observe the flows of the pump status. */
    override fun triggerUIChange() {}


    override suspend fun cancelTempBasal(enforceNew: Boolean): PumpEnactResult {
        aapsLogger.info(TAG, "TBR cancelTempBasal - started")
        val tbrRead = readTBR()

        if (tbrRead == TbrReadResult.Unknown) {
            // The pump may still run the TBR: AAPS must keep it, and the cancel fails.
            aapsLogger.info(TAG, "cancelTempBasal - TBR could not be read, cancel failed.")
            return pumpEnactResultProvider().success(false).enacted(false) //
                .comment(rh.gs(TextRef.AndroidRes(R.string.pump_cmd_err_cant_cancel_tbr)))
        }

        if (tbrRead == TbrReadResult.NotRunning) {
            aapsLogger.info(TAG, "cancelTempBasal - TBR is not running exiting.")
            pumpStatus.clearTbr()
            return pumpEnactResultProvider().success(true).enacted(false)
        }

        if (sendCancelTbrToPump()) {
            aapsLogger.info(TAG, "cancelTempBasal - Cancel TBR successful.")

            return pumpEnactResultProvider().success(true).enacted(true) //
                .isTempCancel(true)
        } else {
            aapsLogger.info(TAG, "cancelTempBasal - Cancel TBR failed.")
            return pumpEnactResultProvider().success(false).enacted(false) //
                .comment(rh.gs(TextRef.AndroidRes(R.string.pump_cmd_err_cant_cancel_tbr)))
        }

    }


    private fun sendCancelTbrToPump(): Boolean {

        val commandResponseCancel = pumpConnectionManager.cancelTemporaryBasal()

        if (commandResponseCancel.isSuccess) {
            aapsLogger.info(TAG, "cancelTempBasal - Cancel TBR successful.")

            pumpStatus.clearTbr()

            val controlCommandResponse = commandResponseCancel.value as ControlCommandResponse

            runBlocking {
                pumpSync.syncStopTemporaryBasalWithPumpId(
                    timestamp = System.currentTimeMillis(),
                    pumpSerial = serialNumber(),
                    pumpType = TandemMobiPumpModel,
                    endPumpId = tandemPumpUtil.getPrefixedIdForDb(pumpEventId = controlCommandResponse.id.toLong(), isBolus = false)
                )
            }

            pumpStatus.currentTempBasalInternal = null
            preferences.remove(TandemLongNonPreferenceKey.LastTbrId)
        } else if (commandResponseCancel.value == null) {
            // The answer was lost (no answer at all, not a refusal). One read of the pump tells whether the TBR still
            // runs. Nothing goes to PumpSync here: the pump history ends the TBR in AAPS later
            // (`TempRateCompletedHistoryLog`, 10 to 15 minutes after, see `HistoryPostProcessor`).
            val tbrRead = readTBR()
            aapsLogger.warn(TAG, "cancelTempBasal - answer lost, the pump shows: $tbrRead. AAPS record follows from the pump history.")
            if (tbrRead == TbrReadResult.NotRunning) {
                pumpStatus.clearTbr()
                pumpStatus.currentTempBasalInternal = null
                preferences.remove(TandemLongNonPreferenceKey.LastTbrId)
                return true
            }
        }

        return commandResponseCancel.isSuccess
    }


    override fun serialNumber(): String {
        return pumpStatus.serialNumber.toString()
    }


    override fun generateTempId(objectA: Any): Long {
        return 0L
    }


    override suspend fun setNewBasalProfile(profile: PumpProfile): PumpEnactResult {
        aapsLogger.info(LTag.PUMP, "setNewBasalProfile - start")

        val resultCommandResponse: DataCommandResponse<Boolean?> = pumpConnectionManager.setBasalProfile(profile)

        aapsLogger.info(LTag.PUMP, logPrefix + "Basal Profile was set: " + resultCommandResponse)

        return if (resultCommandResponse.isSuccess) {
            pumpConnectionManager.getBasalProfile()
            pumpEnactResultProvider()
                .success(true).enacted(true)
        } else {
            pumpEnactResultProvider()
                .success(false).enacted(false)
                .comment(rh.gs(TextRef.AndroidRes(R.string.pump_cmd_err_basal_profile_could_not_be_set)))
        }

    }


    override fun getRefreshTime(pumpDataRefreshType: PumpDataRefreshType): Int {
        return (
            when(pumpDataRefreshType) {
                PumpDataRefreshType.RemainingInsulin -> {
                    val remaining = pumpStatus.reservoirRemainingUnits
                    if (remaining == null) 15 else if (remaining > 50) 60 else if (remaining > 20) 30 else 15
                }
                PumpDataRefreshType.BatteryStatus    -> {
                    val power = pumpStatus.batteryRemaining ?: 0
                    if (power > 30) 55 else if (power > 20) 30 else 15
                }
                PumpDataRefreshType.PumpTime         -> 300
                PumpDataRefreshType.PumpStatus       -> 5
                else                                 -> -1
        })
    }


    override fun isInPreventConnectMode(): Boolean {
        val prevented = tandemPumpUtil.preventReconnect || pumpStatus.preventQueueExecution
        if (prevented) {
            val now = System.currentTimeMillis()
            val latchAgeMs = if (pumpStatus.preventQueueExecution) now - pumpStatus.preventQueueExecutionSinceMs else -1L
            aapsLogger.warn(
                LTag.PUMP,
                "isInPreventConnectMode=true [preventReconnect=${tandemPumpUtil.preventReconnect}, " +
                    "preventQueueExecution=${pumpStatus.preventQueueExecution}, latchAgeMs=$latchAgeMs] " +
                    "- scheduled status refresh suppressed"
            )
        }
        return prevented
    }


    override suspend fun timezoneOrDSTChanged(timeChangeType: TimeChangeType) {
        aapsLogger.warn(LTag.PUMP, logPrefix + "Time or TimeZone changed (type=$timeChangeType). ")
        this.timeChangeType = timeChangeType
        this.hasTimeDateOrTimeZoneChanged = true
        val timeRefresh = System.currentTimeMillis() + (20*1000)  // 20s in future
        scheduleNextRefreshWithSpecifiedTime(PumpDataRefreshType.PumpTime, timeRefresh)
    }


    // TODO Preferences:
    //    - add MIN_RESERVOIR2 confirmation not implemented yet, but might be needed

    override fun getPreferenceScreenContent(): PreferenceSubScreenDef =
        PreferenceSubScreenDef(
            key = "tandem_tmobi_settings",
            titleResId = R.string.tandem_mobi_pump_settings,
            icon = pluginDescription.icon,
            items = listOf(
                TandemBooleanPreferenceKey.UseSharedConnection,
                TandemStringPreferenceKey.SharedConnectionData,
                TandemBooleanPreferenceKey.HidePumpPairButton,
                TandemIntPreferenceKey.MaxBolus,
                TandemIntPreferenceKey.MaxBasal,
                TandemStringPreferenceKey.QualifyingEventsFilterPref,
                TandemStringPreferenceKey.QualifyingEventsRangePref,
                TandemBooleanPreferenceKey.DisplayDriverVersion,
                TandemBooleanPreferenceKey.ShowCargoOfUnknownEntries,
                TandemBooleanPreferenceKey.AutoConfirmLowBasalDelivery,
                TandemStringPreferenceKey.QuickBolusTypePref
            )
        )


    companion object {
        const val MIN_BOLUS = 0.05
        val TAG = LTag.PUMP
    }

}