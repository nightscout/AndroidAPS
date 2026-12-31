package app.aaps.pump.danarv2

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.time.T.Companion.mins
import app.aaps.core.data.ue.LogSource
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.di.PumpDriver
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.ActivePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.DetailedBolusInfoStorage
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.PumpSync.TemporaryBasalType
import app.aaps.core.interfaces.pump.TemporaryBasalStorage
import app.aaps.core.interfaces.pump.comment
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventAppExit
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.Round.ceilTo
import app.aaps.core.interfaces.utils.Round.floorTo
import app.aaps.core.interfaces.utils.Round.roundTo
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.pump.dana.DanaLogSources
import app.aaps.pump.dana.DanaPump
import app.aaps.pump.dana.alerts.DanaAlerts
import app.aaps.pump.dana.R
import app.aaps.pump.dana.database.DanaHistoryDatabase
import app.aaps.pump.dana.keys.DanaBooleanKey
import app.aaps.pump.dana.keys.DanaIntKey
import app.aaps.pump.danar.AbstractDanaRPlugin
import app.aaps.pump.danarv2.services.DanaRv2ExecutionService
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.math.abs
import kotlin.math.max
import dev.zacsweers.metro.IntKey as MetroIntKey

@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@PumpDriver
@MetroIntKey(1030)
@SingleIn(AppScope::class)
@Inject
class DanaRv2Plugin(
    aapsLogger: AAPSLogger,
    rxBus: RxBus,
    private val context: Context,
    override val rh: ResourceHelper,
    activePlugin: ActivePlugin,
    commandQueue: CommandQueue,
    danaPump: DanaPump,
    private val detailedBolusInfoStorage: DetailedBolusInfoStorage,
    private val temporaryBasalStorage: TemporaryBasalStorage,
    dateUtil: DateUtil,
    pumpSync: PumpSync,
    preferences: Preferences,
    config: Config,
    notificationManager: NotificationManager,
    danaHistoryDatabase: DanaHistoryDatabase,
    decimalFormatter: DecimalFormatter,
    private val bolusProgressData: BolusProgressData,
    pumpEnactResultProvider: () -> PumpEnactResult,
    danaAlerts: DanaAlerts
) : AbstractDanaRPlugin(
    danaPump,
    aapsLogger,
    rh,
    preferences,
    config,
    commandQueue,
    rxBus,
    activePlugin,
    dateUtil,
    pumpSync,
    notificationManager,
    danaHistoryDatabase,
    decimalFormatter,
    pumpEnactResultProvider,
    danaAlerts
) {

    override val logSources: List<LogSource> = listOf(DanaLogSources.Dana, DanaLogSources.DanaRv2)

    private val mConnection: ServiceConnection = object : ServiceConnection {
        override fun onServiceDisconnected(name: ComponentName) {
            aapsLogger.debug(LTag.PUMP, "Service is disconnected")
            executionService = null
        }

        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            aapsLogger.debug(LTag.PUMP, "Service is connected")
            val mLocalBinder = service as DanaRv2ExecutionService.LocalBinder
            executionService = mLocalBinder.serviceInstance
        }
    }

    // The parent keeps its own private scope, so this one only covers what this plugin starts.
    private var scope: CoroutineScope? = null

    init {
        pluginDescription.description(TextRef.AndroidRes(R.string.description_pump_dana_r_v2))
    }

    override suspend fun onStart() {
        val intent = Intent(context, DanaRv2ExecutionService::class.java)
        context.bindService(intent, mConnection, Context.BIND_AUTO_CREATE)
        // Own scope on IO, like the io scheduler used before, cancelled in onStop like the
        // CompositeDisposable was cleared. UNDISPATCHED because RxBus has no replay, so a scheduled
        // collector could miss an exit sent before it starts.
        val newScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        scope = newScope
        rxBus.toFlow(EventAppExit::class)
            .collectResilient(newScope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { context.unbindService(mConnection) }
        super.onStart()
    }

    override suspend fun onStop() {
        scope?.cancel()
        scope = null
        context.unbindService(mConnection)
        // onServiceDisconnected is not called after unbindService, so drop the reference here.
        // Otherwise the destroyed service stays alive after a pump switch or config change.
        executionService = null
        super.onStop()
    }

    override val name: String
        // Plugin base interface
        get() = rh.gs(R.string.danarv2pump)
    override val isFakingTempsByExtendedBoluses: Boolean
        get() = false

    override fun isInitialized(): Boolean {
        return isConfigured() && danaPump.lastConnection > 0 && danaPump.maxBasal > 0 && danaPump.isPasswordOK
    }

    override fun isHandshakeInProgress(): Boolean =
        executionService?.isHandshakeInProgress == true

    override fun finishHandshaking() {
        executionService?.finishHandshaking()
    }

    // Pump interface
    override suspend fun deliverTreatment(detailedBolusInfo: DetailedBolusInfo): PumpEnactResult {
        if (detailedBolusInfo.insulin == 0.0 || detailedBolusInfo.carbs > 0) {
            throw IllegalArgumentException(detailedBolusInfo.toString(), Exception())
        }
        // Already constrained in IU (queue) and in cU (PumpWithConcentration boundary); no re-apply here.
        // v2 stores end time for bolus, we need to adjust time
        // default delivery speed is 12 sec/U
        val preferencesSpeed = preferences.get(DanaIntKey.BolusSpeed)
        var speed = 12
        when (preferencesSpeed) {
            0 -> speed = 12
            1 -> speed = 30
            2 -> speed = 60
        }
        detailedBolusInfo.timestamp = dateUtil.now() + (speed * detailedBolusInfo.insulin * 1000).toLong()
        detailedBolusInfoStorage.add(detailedBolusInfo) // will be picked up on reading history
        var connectionOK = false
        if (detailedBolusInfo.insulin > 0) connectionOK = executionService?.bolus(detailedBolusInfo) == true
        val result = pumpEnactResultProvider()
        val delivered = bolusProgressData.state.value?.delivered ?: PumpInsulin(0.0)
        val givenInFull = abs(detailedBolusInfo.insulin - delivered.cU) < pumpDescription.bolusStep
        // The pump's own end of a bolus sets bolusStopped too, so a stop counts as done. One the pump stopped itself (an
        // occlusion, a shutdown, a battery error) was counted as given in the same way, and the user was not told.
        result.success(connectionOK && (givenInFull || danaPump.bolusStopped && !danaPump.bolusStoppedByPump))
            .bolusDelivered(delivered.cU)
        // Enacted = the pump really gave insulin. A stopped bolus can be a success with nothing given.
        result.enacted(result.success && delivered.cU > 0)
        if (!result.success) result.comment(danaPump.bolusFailure(rh, detailedBolusInfo.insulin, delivered.cU))
        else result.comment(app.aaps.core.ui.R.string.ok)
        aapsLogger.debug(LTag.PUMP, "deliverTreatment: OK. Asked: " + detailedBolusInfo.insulin + " Delivered: " + result.bolusDelivered)
        // remove carbs because it's get from history separately
        return result
    }

    override fun stopBolusDelivering() {
        executionService?.bolusStop() ?: error("stopBolusDelivering sExecutionService is null")
    }

    // This is called from APS
    override suspend fun setTempBasalAbsolute(absoluteRate: Double, durationInMinutes: Int, enforceNew: Boolean, tbrType: TemporaryBasalType): PumpEnactResult {
        var result = pumpEnactResultProvider()
        var doTempOff = baseBasalRate.cU - absoluteRate == 0.0 && absoluteRate >= 0.10
        val doLowTemp = absoluteRate < baseBasalRate.cU || absoluteRate < 0.10
        val doHighTemp = absoluteRate > baseBasalRate.cU
        var percentRate = DanaPump.tempBasalPercent(absoluteRate, baseBasalRate.cU)
        // Any basal less than 0.10u/h will be dumped once per hour, not every 4 minutes. So if it's less than .10u/h, set a zero temp.
        if (absoluteRate < 0.10) percentRate = 0
        percentRate =
            if (percentRate < 100) ceilTo(percentRate.toDouble(), 10.0).toInt() else floorTo(percentRate.toDouble(), 10.0).toInt()
        if (percentRate > 500) // Special high temp 500/15min
            percentRate = 500
        aapsLogger.debug(LTag.PUMP, "setTempBasalAbsolute: Calculated percent rate: $percentRate")
        if (percentRate == 100) doTempOff = true
        if (doTempOff) {
            // If temp in progress
            if (danaPump.isTempBasalInProgress) {
                aapsLogger.debug(LTag.PUMP, "setTempBasalAbsolute: Stopping temp basal (doTempOff)")
                return cancelTempBasal(false)
            }
            result.success(true).enacted(false).percent(100).isPercent(true).isTempCancel(true)
            aapsLogger.debug(LTag.PUMP, "setTempBasalAbsolute: doTempOff OK")
            return result
        }
        if (doLowTemp || doHighTemp) {
            // Check if some temp is already in progress
            if (danaPump.isTempBasalInProgress) {
                // Correct basal already set ?
                if (danaPump.tempBasalPercent == percentRate && danaPump.tempBasalRemainingMin > 4) {
                    if (!enforceNew) {
                        result.success(true).percent(percentRate).enacted(false).duration(danaPump.tempBasalRemainingMin).isPercent(true).isTempCancel(false)
                        aapsLogger.debug(LTag.PUMP, "setTempBasalAbsolute: Correct temp basal already set (doLowTemp || doHighTemp)")
                        return result
                    }
                }
            }
            temporaryBasalStorage.add(PumpSync.PumpState.TemporaryBasal(dateUtil.now(), mins(durationInMinutes.toLong()).msecs(), percentRate.toDouble(), false, tbrType, 0L, 0L))
            // Convert duration from minutes to hours
            aapsLogger.debug(LTag.PUMP, "setTempBasalAbsolute: Setting temp basal $percentRate% for $durationInMinutes minutes (doLowTemp || doHighTemp)")
            result = if (percentRate == 0 && durationInMinutes > 30) {
                setTempBasalPercent(percentRate, durationInMinutes, enforceNew, tbrType)
            } else {
                // use special APS temp basal call ... 100+/15min .... 100-/30min
                setHighTempBasalPercent(percentRate, durationInMinutes)
            }
            if (!result.success) {
                aapsLogger.error("setTempBasalAbsolute: Failed to set high temp basal")
                return result
            }
            aapsLogger.debug(LTag.PUMP, "setTempBasalAbsolute: high temp basal set ok")
            return result
        }
        // We should never end here
        aapsLogger.error("setTempBasalAbsolute: Internal error")
        result.success(false).comment("Internal error")
        return result
    }

    override suspend fun setTempBasalPercent(percent: Int, durationInMinutes: Int, enforceNew: Boolean, tbrType: TemporaryBasalType): PumpEnactResult {
        var percentReq = percent
        val pump = danaPump
        val result = pumpEnactResultProvider()
        if (percentReq < 0) {
            result.isTempCancel(false).enacted(false).success(false).comment(app.aaps.core.ui.R.string.invalid_input)
            aapsLogger.error("setTempBasalPercent: Invalid input")
            return result
        }
        if (percentReq > pumpDescription.maxTempPercent) percentReq = pumpDescription.maxTempPercent
        if (danaPump.isTempBasalInProgress && danaPump.tempBasalPercent == percentReq && danaPump.tempBasalRemainingMin > 4 && !enforceNew) {
            result.enacted(false).success(true).isTempCancel(false).comment(app.aaps.core.ui.R.string.ok).duration(pump.tempBasalRemainingMin).percent(pump.tempBasalPercent).isPercent(true)
            aapsLogger.debug(LTag.PUMP, "setTempBasalPercent: Correct value already set")
            return result
        }
        temporaryBasalStorage.add(PumpSync.PumpState.TemporaryBasal(dateUtil.now(), mins(durationInMinutes.toLong()).msecs(), percentReq.toDouble(), false, tbrType, 0L, 0L))
        val connectionOK: Boolean = if (durationInMinutes == 15 || durationInMinutes == 30) {
            executionService?.tempBasalShortDuration(percentReq, durationInMinutes) == true
        } else {
            val durationInHours = max(durationInMinutes / 60, 1)
            executionService?.tempBasal(percentReq, durationInHours) == true
        }
        if (connectionOK && pump.isTempBasalInProgress && pump.tempBasalPercent == percentReq) {
            result.enacted(true).success(true).comment(app.aaps.core.ui.R.string.ok).isTempCancel(false).duration(pump.tempBasalRemainingMin).percent(pump.tempBasalPercent).isPercent(true)
            aapsLogger.debug(LTag.PUMP, "setTempBasalPercent: OK")
            return result
        }
        result.enacted(false).success(false).comment(app.aaps.core.ui.R.string.temp_basal_delivery_error)
        aapsLogger.error("setTempBasalPercent: Failed to set temp basal")
        return result
    }

    private fun setHighTempBasalPercent(percent: Int, durationInMinutes: Int): PumpEnactResult {
        val pump = danaPump
        val result = pumpEnactResultProvider()
        val connectionOK = executionService?.highTempBasal(percent, durationInMinutes) == true
        if (connectionOK && pump.isTempBasalInProgress && pump.tempBasalPercent == percent) {
            result.enacted(true).success(true).comment(app.aaps.core.ui.R.string.ok).isTempCancel(false).duration(pump.tempBasalRemainingMin).percent(pump.tempBasalPercent).isPercent(true)
            aapsLogger.debug(LTag.PUMP, "setHighTempBasalPercent: OK")
            return result
        }
        result.enacted(false).success(false).comment(R.string.danar_valuenotsetproperly)
        aapsLogger.error("setHighTempBasalPercent: Failed to set temp basal")
        return result
    }

    override suspend fun cancelTempBasal(enforceNew: Boolean): PumpEnactResult {
        val result = pumpEnactResultProvider()
        if (danaPump.isTempBasalInProgress) {
            executionService?.tempBasalStop()
            result.success(true).enacted(true).isTempCancel(true)
        } else {
            result.success(true).isTempCancel(true).comment(app.aaps.core.ui.R.string.ok)
            aapsLogger.debug(LTag.PUMP, "cancelRealTempBasal: OK")
        }
        return result
    }

    override suspend fun setExtendedBolus(insulin: Double, durationInMinutes: Int): PumpEnactResult {
        val pump = danaPump
        // Already constrained in IU (queue) and in cU (PumpWithConcentration boundary); no re-apply here.
        val durationInHalfHours = max(durationInMinutes / 30, 1)
        // round to the pump's native extended-bolus step (cU)
        var insulinReq = roundTo(insulin, pumpDescription.extendedBolusStep)
        val result = pumpEnactResultProvider()
        if (danaPump.isExtendedInProgress && abs(danaPump.extendedBolusAmount - insulinReq) < pumpDescription.extendedBolusStep) {
            result.enacted(false)
                .success(true)
                .comment(app.aaps.core.ui.R.string.ok)
                .duration(pump.extendedBolusRemainingMinutes)
                .absolute(pump.extendedBolusAbsoluteRate)
                .isPercent(false)
                .isTempCancel(false)
            aapsLogger.debug(LTag.PUMP, "setExtendedBolus: Correct extended bolus already set. Current: " + pump.extendedBolusAmount + " Asked: " + insulinReq)
            return result
        }
        val connectionOK = executionService?.extendedBolus(insulinReq, durationInHalfHours) == true
        if (connectionOK && pump.isExtendedInProgress && abs(pump.extendedBolusAmount - insulinReq) < pumpDescription.extendedBolusStep) {
            result.enacted(true)
                .success(true)
                .comment(app.aaps.core.ui.R.string.ok)
                .isTempCancel(false)
                .duration(pump.extendedBolusRemainingMinutes)
                .absolute(pump.extendedBolusAbsoluteRate)
                .isPercent(false)
            if (!preferences.get(DanaBooleanKey.UseExtended)) result.bolusDelivered(pump.extendedBolusAmount)
            aapsLogger.debug(LTag.PUMP, "setExtendedBolus: OK")
            return result
        }
        result.enacted(false).success(false).comment(R.string.danar_valuenotsetproperly)
        aapsLogger.error("setExtendedBolus: Failed to extended bolus")
        return result
    }

    override suspend fun cancelExtendedBolus(): PumpEnactResult {
        val result = pumpEnactResultProvider()
        if (danaPump.isExtendedInProgress) {
            executionService?.extendedBolusStop()
            result.enacted(true).success(!danaPump.isExtendedInProgress).isTempCancel(true)
        } else {
            result.success(true).enacted(false).comment(app.aaps.core.ui.R.string.ok)
            aapsLogger.debug(LTag.PUMP, "cancelExtendedBolus: OK")
        }
        return result
    }

    override fun model(): PumpType {
        return PumpType.DANA_RV2
    }

    override fun loadEvents(): PumpEnactResult =
        executionService?.loadEvents() ?: error("Execution service is null")

    override fun setUserOptions(): PumpEnactResult =
        executionService?.setUserOptions() ?: error("Execution service is null")

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "danar_v2_settings",
        titleResId = R.string.danar_pump_settings,
        items = listOf(
            DanaIntKey.BolusSpeed
        ),
        icon = pluginDescription.icon
    )

}
