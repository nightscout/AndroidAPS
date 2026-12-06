package app.aaps.pump.diaconn

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.pump.defs.ManufacturerType
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.time.T
import app.aaps.core.interfaces.constraints.PumpPluginConstraints
import app.aaps.core.interfaces.di.PumpDriver
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.OwnDatabasePlugin
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.pump.BlePreCheck
import app.aaps.core.interfaces.pump.BolusProgressData
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.DetailedBolusInfoStorage
import app.aaps.core.interfaces.pump.Diaconn
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpPluginBase
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.TemporaryBasalStorage
import app.aaps.core.interfaces.pump.actions.CustomAction
import app.aaps.core.interfaces.pump.actions.CustomActionType
import app.aaps.core.interfaces.pump.defs.fillFor
import app.aaps.core.interfaces.pump.mapState
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventAppExit
import app.aaps.core.interfaces.rx.events.EventConfigBuilderChange
import app.aaps.core.interfaces.rx.events.EventShowSnackbar
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.icons.IcPluginDiaconn
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.pump.diaconn.alerts.DiaconnAlerts
import app.aaps.pump.diaconn.compose.DiaconnComposeContent
import app.aaps.pump.diaconn.database.DiaconnHistoryDatabase
import app.aaps.pump.diaconn.events.EventDiaconnG8DeviceChange
import app.aaps.pump.diaconn.keys.DiaconnBooleanKey
import app.aaps.pump.diaconn.keys.DiaconnIntKey
import app.aaps.pump.diaconn.keys.DiaconnIntNonKey
import app.aaps.pump.diaconn.keys.DiaconnIntentKey
import app.aaps.pump.diaconn.keys.DiaconnStringNonKey
import app.aaps.pump.diaconn.service.DiaconnG8Service
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.IntKey
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@PumpDriver
@IntKey(1100)
@SingleIn(AppScope::class)
@Inject
class DiaconnG8Plugin(
    aapsLogger: AAPSLogger,
    override val rh: ResourceHelper,
    preferences: Preferences,
    commandQueue: CommandQueue,
    private val rxBus: RxBus,
    private val context: Context,
    private val diaconnG8Pump: DiaconnG8Pump,
    private val pumpSync: PumpSync,
    private val detailedBolusInfoStorage: DetailedBolusInfoStorage,
    private val temporaryBasalStorage: TemporaryBasalStorage,
    private val dateUtil: DateUtil,
    private val diaconnHistoryDatabase: DiaconnHistoryDatabase,
    private val pumpEnactResultProvider: () -> PumpEnactResult,
    private val bolusProgressData: BolusProgressData,
    private val blePreCheck: BlePreCheck,
    private val diaconnAlerts: DiaconnAlerts,
    notificationManager: NotificationManager
) : PumpPluginBase(
    pluginDescription = PluginDescription()
        .mainType(PluginType.PUMP)
        .composeContent { _ ->
            DiaconnComposeContent(
                pluginName = rh.gs(R.string.diaconn_g8_pump),
                context = context,
                blePreCheck = blePreCheck
            )
        }
        .icon(IcPluginDiaconn)
        .pluginName(TextRef.AndroidRes(R.string.diaconn_g8_pump))
        .description(TextRef.AndroidRes(R.string.description_pump_diaconn_g8)),
    ownPreferences = DiaconnIntentKey.entries + DiaconnIntKey.entries + DiaconnBooleanKey.entries + DiaconnStringNonKey.entries +
        DiaconnIntNonKey.entries,
    aapsLogger, rh, preferences, commandQueue, notificationManager
), Pump, Diaconn, PumpPluginConstraints, OwnDatabasePlugin {

    private var scope: CoroutineScope? = null
    private var diaconnG8Service: DiaconnG8Service? = null
    private var mDeviceAddress = ""
    var mDeviceName = ""
    override val pumpDescription = PumpDescription().fillFor(PumpType.DIACONN_G8)

    override suspend fun onStart() {
        super.onStart()
        val intent = Intent(context, DiaconnG8Service::class.java)
        context.bindService(intent, mConnection, Context.BIND_AUTO_CREATE)
        // Own scope on IO, like the io scheduler used before, cancelled in onStop like the
        // CompositeDisposable was cleared. UNDISPATCHED because RxBus has no replay, so a scheduled
        // collector could miss an event sent before it starts.
        val newScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        scope = newScope
        rxBus.toFlow(EventAppExit::class)
            .collectResilient(newScope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { context.unbindService(mConnection) }
        rxBus.toFlow(EventConfigBuilderChange::class)
            .collectResilient(newScope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { diaconnG8Pump.reset() }
        rxBus.toFlow(EventDiaconnG8DeviceChange::class)
            .collectResilient(newScope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) {
                pumpSync.connectNewPump()
                changePump()
            }
        changePump() // load device name on app start
    }

    override suspend fun onStop() {
        scope?.cancel()
        scope = null
        context.unbindService(mConnection)
        // onServiceDisconnected is not called after unbindService, so drop the reference here.
        // Otherwise the destroyed service stays alive after a pump switch or config change.
        diaconnG8Service = null
        // No alert of a pump that AAPS does not use. The states come back with the first status after a start.
        diaconnAlerts.resolveAll()
        super.onStop()
    }

    private val mConnection: ServiceConnection = object : ServiceConnection {
        override fun onServiceDisconnected(name: ComponentName) {
            aapsLogger.debug(LTag.PUMP, "Service is disconnected")
            diaconnG8Service = null
        }

        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            aapsLogger.debug(LTag.PUMP, "Service is connected")
            val mLocalBinder = service as DiaconnG8Service.LocalBinder
            diaconnG8Service = mLocalBinder.serviceInstance
        }
    }

    fun changePump() {
        val newAddress = preferences.get(DiaconnStringNonKey.Address)
        val newName = preferences.get(DiaconnStringNonKey.Name)

        // Check if device actually changed by comparing addresses
        val isDeviceChanged = mDeviceAddress.isNotEmpty() && mDeviceAddress != newAddress
        // Unpaired, or another pump paired: nothing of the old pump is left. The same pump paired again keeps its alerts.
        if (isDeviceChanged) diaconnAlerts.pumpRemoved()

        // Firmware 3.58+: force disconnect since disconnect() is skipped for permanent connection
        if (isDeviceChanged && diaconnG8Pump.isPumpVersionGe3_58) {
            diaconnG8Service?.disconnect("Pump changed")
        }

        mDeviceAddress = newAddress
        mDeviceName = newName
        diaconnG8Pump.reset()

        // Use different message for app start vs actual device change
        val reason = if (isDeviceChanged)
            rh.gs(app.aaps.core.ui.R.string.device_changed)
        else
            rh.gs(R.string.gettingpumpsettings)
        pluginScope.launch { commandQueue.readStatus(reason) }
    }

    override fun connect(reason: String) {
        aapsLogger.debug(LTag.PUMP, "Diaconn G8 connect from: $reason")
        if (diaconnG8Service != null && mDeviceAddress != "" && mDeviceName != "") {
            val success = diaconnG8Service?.connect(reason, mDeviceAddress) == true
            if (!success) rxBus.send(EventShowSnackbar(rh.gs(app.aaps.core.ui.R.string.ble_not_supported), EventShowSnackbar.Type.Error))
        }
    }

    override fun isConnected(): Boolean = diaconnG8Service?.isConnected == true
    override fun isConnecting(): Boolean = diaconnG8Service?.isConnecting == true
    override fun isHandshakeInProgress(): Boolean = false

    override fun disconnect(reason: String) {
        aapsLogger.debug(LTag.PUMP, "Diaconn G8 disconnect from: $reason")
        // Firmware 3.58+: permanent BLE connection, skip actual disconnect
        if (diaconnG8Pump.isPumpVersionGe3_58) {
            aapsLogger.debug(LTag.PUMP, "Skipping disconnect for firmware 3.58+ (permanent connection)")
            return
        }
        diaconnG8Service?.disconnect(reason)
    }

    override fun stopConnecting() {
        diaconnG8Service?.stopConnecting()
    }

    override suspend fun getPumpStatus(reason: String) {
        diaconnG8Service?.readPumpStatus()
        // Only once the pump reported it: before that it is 0, and a max basal of 0 makes every profile invalid.
        if (diaconnG8Pump.maxBasalPerHours > 0) pumpDescription.basalMaximumRate = diaconnG8Pump.maxBasalPerHours
    }

    // Diaconn Pump Interface
    override fun loadHistory(): PumpEnactResult {
        return diaconnG8Service?.loadHistory() ?: pumpEnactResultProvider().success(false)
    }

    override fun setUserOptions(): PumpEnactResult {
        return diaconnG8Service?.setUserSettings() ?: pumpEnactResultProvider().success(false)
    }

    // Constraints interface
    // cU-domain pump limit (PumpPluginConstraints): folded into the IU scan by ConstraintsChecker.
    override fun applyBasalConstraints(absoluteRate: PumpRate): PumpRate =
        PumpRate(absoluteRate.cU.coerceAtMost(diaconnG8Pump.maxBasal))

    // cU-domain pump limit (PumpPluginConstraints): folded into the IU scan by ConstraintsChecker.
    override fun applyBolusConstraints(insulin: PumpInsulin): PumpInsulin =
        PumpInsulin(insulin.cU.coerceAtMost(diaconnG8Pump.maxBolus))

    override fun applyExtendedBolusConstraints(insulin: PumpInsulin): PumpInsulin = applyBolusConstraints(insulin)

    // Pump interface
    override fun isConfigured(): Boolean =
        mDeviceAddress.isNotEmpty() && mDeviceName.isNotEmpty()

    override fun isInitialized(): Boolean =
        isConfigured() && diaconnG8Pump.lastConnection > 0 && diaconnG8Pump.maxBasal > 0

    override fun isSuspended(): Boolean =
        diaconnG8Pump.basePauseStatus == 1

    override fun isBusy(): Boolean = false

    override suspend fun setNewBasalProfile(profile: PumpProfile): PumpEnactResult {
        val result = pumpEnactResultProvider()
        // Not read since the app start: read the pump first, the queue has connected for this write. Refused without a
        // read, the write saved no EffectiveProfileSwitch, KeepAlive then asked only for the profile again and never for
        // a status read, and the pump was never read.
        if (!isInitialized()) diaconnG8Service?.readPumpStatus()
        if (!isInitialized()) {
            // Still not initialized after the read: nothing was written. success=false, so no EffectiveProfileSwitch is
            // saved for a profile the pump does not run (#5487). cancelled=true keeps it quiet: it is not a failed write,
            // and KeepAlive sends the profile again while the requested switch is not running. Profile-set notifications
            // (OK / clear-failed) are owned centrally by CommandQueueImplementation.onProfileChanged.
            result.success = false
            result.cancelled = true
            result.comment = rh.gs(app.aaps.core.ui.R.string.pump_not_initialized_profile_not_set)
            return result
        }
        return if (diaconnG8Service?.updateBasalsInPump(profile) != true) {
            // FAILED_UPDATE_PROFILE posted centrally (onProfileChanged) from success=false; comment carries the reason.
            result.comment = rh.gs(app.aaps.core.ui.R.string.failed_update_basal_profile)
            result
        } else {
            result.success = true
            result.enacted = true
            result.comment = "OK"
            result
        }
    }

    override fun isThisProfileSet(profile: PumpProfile): Boolean {
        if (!isInitialized()) return true
        if (diaconnG8Pump.pumpProfiles == null) return true
        val basalValues = 24
        val basalIncrement = 60 * 60
        for (h in 0 until basalValues) {
            val pumpValue = diaconnG8Pump.pumpProfiles!![diaconnG8Pump.activeProfile][h]
            val profileValue = profile.getBasalTimeFromMidnight(h * basalIncrement)
            if (abs(pumpValue - profileValue) > pumpDescription.basalStep) {
                aapsLogger.debug(LTag.PUMP, "Diff found. Hour: $h Pump: $pumpValue Profile: $profileValue")
                return false
            }
        }
        return true
    }

    /**
     * The 24 hourly rates the pump itself reports: it is read again after each set (#2454). If that read failed, they
     * are still the old ones; then [isThisProfileSet] fails too, and the profile is set again. null before the pump
     * was read: the profile counts as it was sent.
     */
    override fun deliveredBasal(): List<Profile.ProfileValue>? =
        if (!isInitialized()) null
        else diaconnG8Pump.pumpProfiles?.get(diaconnG8Pump.activeProfile)?.take(24)?.mapIndexed { hour, rate -> Profile.ProfileValue(T.hours(hour.toLong()).secs().toInt(), rate) }

    override val lastDataTime: StateFlow<Long> = diaconnG8Pump.lastConnectionFlow
    override val lastBolusTime: StateFlow<Long?> = diaconnG8Pump.lastBolusTimeFlow
    override val lastBolusAmount: StateFlow<PumpInsulin?> = diaconnG8Pump.lastBolusAmountFlow.mapState { it?.let(::PumpInsulin) }
    override val reservoirLevel: StateFlow<PumpInsulin> = diaconnG8Pump.systemRemainInsulinFlow.mapState(::PumpInsulin)
    override val batteryLevel: StateFlow<Int?> = diaconnG8Pump.systemRemainBatteryFlow

    override val baseBasalRate: PumpRate get() = PumpRate(diaconnG8Pump.baseAmount)

    override suspend fun deliverTreatment(detailedBolusInfo: DetailedBolusInfo): PumpEnactResult {
        // Insulin value must be greater than 0
        require(detailedBolusInfo.carbs == 0.0) { detailedBolusInfo.toString() }
        require(detailedBolusInfo.insulin > 0) { detailedBolusInfo.toString() }

        // Already constrained in IU (queue) and in cU (PumpWithConcentration boundary); no re-apply here.
        detailedBolusInfoStorage.add(detailedBolusInfo) // will be picked up on reading history
        var connectionOK = false
        if (detailedBolusInfo.insulin > 0) connectionOK = diaconnG8Service?.bolus(detailedBolusInfo) == true
        val result = pumpEnactResultProvider()
        result.success = connectionOK
        result.bolusDelivered = bolusProgressData.state.value?.delivered?.cU ?: 0.0

        if (result.success) result.enacted = true
        if (!result.success) {
            if (diaconnG8Pump.bolusStoppedByPump)
                result.comment = rh.gs(app.aaps.core.ui.R.string.pump_stopped_bolus, rh.gs(app.aaps.core.interfaces.R.string.format_insulin_units, diaconnG8Pump.lastBolusAmount))
            else setErrorMsg(diaconnG8Pump.resultErrorCode, result)
        } else result.comment = rh.gs(app.aaps.core.ui.R.string.ok)
        aapsLogger.debug(LTag.PUMP, "deliverTreatment: OK. Asked: " + detailedBolusInfo.insulin + " Delivered: " + result.bolusDelivered)
        return result
    }

    override fun stopBolusDelivering() {
        diaconnG8Service?.bolusStop()
    }

    // This is called from APS
    override suspend fun setTempBasalAbsolute(absoluteRate: Double, durationInMinutes: Int, enforceNew: Boolean, tbrType: PumpSync.TemporaryBasalType): PumpEnactResult {
        val result = pumpEnactResultProvider()
        val doTempOff = baseBasalRate.cU - absoluteRate == 0.0
        val doLowTemp = absoluteRate < baseBasalRate.cU
        val doHighTemp = absoluteRate > baseBasalRate.cU
        if (doTempOff) {
            // If temp in progress
            if (diaconnG8Pump.isTempBasalInProgress) {
                aapsLogger.debug(LTag.PUMP, "setTempBasalAbsolute: Stopping temp basal (doTempOff)")
                return cancelTempBasal(false)
            }
            result.success = true
            result.enacted = false
            result.absolute = baseBasalRate.cU
            result.isPercent = false
            result.isTempCancel = true
            aapsLogger.debug(LTag.PUMP, "setTempBasalAbsolute: doTempOff OK")
            return result
        }

        if (doLowTemp || doHighTemp) {
            // Check if some temp is already in progress
            //if(absoluteAfterConstrain > 6.0) absoluteAfterConstrain = 6.0  // pumpLimit
            //val activeTemp = activePluginProvider.activeTreatments.getTempBasalFromHistory(System.currentTimeMillis())
            if (diaconnG8Pump.isTempBasalInProgress) {
                aapsLogger.debug(LTag.PUMP, "setTempBasalAbsolute: currently running")
                // Correct basal already set ?
                if (diaconnG8Pump.tempBasalAbsoluteRate == absoluteRate && diaconnG8Pump.tempBasalRemainingMin > 4) {
                    if (!enforceNew) {
                        result.success = true
                        result.absolute = absoluteRate
                        result.enacted = false
                        result.duration = diaconnG8Pump.tempBasalRemainingMin
                        result.isPercent = false
                        result.isTempCancel = false
                        aapsLogger.debug(LTag.PUMP, "setTempBasalAbsolute: Correct temp basal already set (doLowTemp || doHighTemp)")
                        return result
                    }
                }
            }
            // The G8 runs a temp basal in whole 30-minute steps (2..96 quarters of an hour in its log). A 15-minute one
            // was sent as 30 minutes and a 45-minute one as 60, but stored as asked: AAPS counted the base rate while the
            // pump still gave the temp basal. It is sent and stored as the pump runs it.
            val pumpMinutes = max(ceil(durationInMinutes / TBR_STEP_MINUTES).toInt(), 1) * TBR_STEP_MINUTES.toInt()
            temporaryBasalStorage.add(PumpSync.PumpState.TemporaryBasal(dateUtil.now(), T.mins(pumpMinutes.toLong()).msecs(), absoluteRate, true, tbrType, 0L, 0L))
            aapsLogger.debug(LTag.PUMP, "setTempBasalAbsolute: Setting temp basal $absoluteRate U for $pumpMinutes mins, asked $durationInMinutes (doLowTemp || doHighTemp)")
            val connectionOK = diaconnG8Service?.tempBasal(absoluteRate, pumpMinutes / 60.0) == true

            if (connectionOK && diaconnG8Pump.isTempBasalInProgress && diaconnG8Pump.tempBasalAbsoluteRate == absoluteRate) {
                result.enacted = true
                result.success = true
                result.comment = rh.gs(app.aaps.core.ui.R.string.ok)
                result.isTempCancel = false
                result.duration = diaconnG8Pump.tempBasalRemainingMin
                result.absolute = diaconnG8Pump.tempBasalAbsoluteRate
                result.isPercent = false
                aapsLogger.debug(LTag.PUMP, "setTempBasalAbsolute: OK")
                return result
            }
        }

        result.enacted = false
        result.success = false
        result.comment = rh.gs(app.aaps.core.ui.R.string.temp_basal_delivery_error)
        aapsLogger.error("setTempBasalAbsolute: Failed to set temp basal")
        return result
    }

    override suspend fun setTempBasalPercent(percent: Int, durationInMinutes: Int, enforceNew: Boolean, tbrType: PumpSync.TemporaryBasalType): PumpEnactResult =
        error("Pump doesn't support percent basal rate")

    override suspend fun setExtendedBolus(insulin: Double, durationInMinutes: Int): PumpEnactResult {
        // Already constrained in IU (queue) and in cU (PumpWithConcentration boundary); no re-apply here.
        // round to the pump's native extended-bolus step (cU)
        val insulinAfterConstraint = Round.roundTo(insulin, pumpDescription.extendedBolusStep)
        val result = pumpEnactResultProvider()

        if (diaconnG8Pump.isExtendedInProgress && abs(diaconnG8Pump.extendedBolusAmount - insulinAfterConstraint) < pumpDescription.extendedBolusStep) {
            result.enacted = false
            result.success = true
            result.comment = rh.gs(app.aaps.core.ui.R.string.ok)
            result.duration = diaconnG8Pump.extendedBolusRemainingMinutes
            result.absolute = diaconnG8Pump.extendedBolusAbsoluteRate
            result.isPercent = false
            result.isTempCancel = false
            aapsLogger.debug(LTag.PUMP, "setExtendedBolus: Correct extended bolus already set. Current: " + diaconnG8Pump.extendedBolusAmount + " Asked: " + insulinAfterConstraint)
            return result
        }
        val connectionOK = diaconnG8Service?.extendedBolus(insulinAfterConstraint, durationInMinutes) == true

        if (connectionOK) {
            result.enacted = true
            result.success = true
            result.comment = rh.gs(app.aaps.core.ui.R.string.ok)
            result.isTempCancel = false
            result.duration = diaconnG8Pump.extendedBolusRemainingMinutes
            result.absolute = diaconnG8Pump.extendedBolusAbsoluteRate
            result.bolusDelivered = diaconnG8Pump.extendedBolusAmount
            result.isPercent = false
            aapsLogger.debug(LTag.PUMP, "setExtendedBolus: OK")
            return result
        }

        result.enacted = false
        result.success = false
        setErrorMsg(diaconnG8Pump.resultErrorCode, result)
        aapsLogger.error("setExtendedBolus: Failed to extended bolus")
        return result
    }

    override suspend fun cancelTempBasal(enforceNew: Boolean): PumpEnactResult {
        val result = pumpEnactResultProvider()
        if (diaconnG8Pump.isTempBasalInProgress) {
            diaconnG8Service?.tempBasalStop()
            result.success = !diaconnG8Pump.isTempBasalInProgress
            result.enacted = true
            result.isTempCancel = true
            if (!result.success) setErrorMsg(diaconnG8Pump.resultErrorCode, result)
        } else {
            result.success = true
            result.enacted = false
            result.isTempCancel = true
            result.comment = rh.gs(app.aaps.core.ui.R.string.ok)
            aapsLogger.debug(LTag.PUMP, "cancelRealTempBasal: OK")
        }
        return result
    }

    override suspend fun cancelExtendedBolus(): PumpEnactResult {
        val result = pumpEnactResultProvider()
        if (diaconnG8Pump.isExtendedInProgress) {
            diaconnG8Service?.extendedBolusStop()
            result.success = !diaconnG8Pump.isExtendedInProgress
            result.enacted = true
            if (!result.success) {
                setErrorMsg(diaconnG8Pump.resultErrorCode, result)
                diaconnG8Service?.readPumpStatus()
            }

        } else {
            result.success = true
            result.enacted = false
            result.comment = rh.gs(app.aaps.core.ui.R.string.ok)
            aapsLogger.debug(LTag.PUMP, "cancelExtendedBolus: OK")
        }
        return result
    }

    override fun manufacturer(): ManufacturerType = ManufacturerType.G2e
    override fun model(): PumpType = PumpType.DIACONN_G8
    // `serialNo` is 0 until the pump has been connected to and asked, so "0" is not a serial, it is
    // "not read yet". Reporting it as text made callers compare a real stored serial against "0" and
    // conclude the pump had been swapped. Only this driver knows what its own unset value looks like,
    // so it is translated here into the blank that means unknown everywhere else.
    override fun serialNumber(): String = if (diaconnG8Pump.serialNo == 0) "" else diaconnG8Pump.serialNo.toString()
    override val isFakingTempsByExtendedBoluses: Boolean = false
    override suspend fun loadTDDs(): PumpEnactResult = loadHistory()
    override fun getCustomActions(): List<CustomAction>? = null
    override fun executeCustomAction(customActionType: CustomActionType) {}
    override fun canHandleDST(): Boolean = false

    override fun isBatteryChangeLoggingEnabled(): Boolean {
        return preferences.get(DiaconnBooleanKey.LogBatteryChange)
    }

    @Synchronized
    fun setErrorMsg(errorCode: Int, result: PumpEnactResult) {
        when (errorCode) {
            1    -> result.comment = rh.gs(R.string.diaconn_g8_errorcode_1)
            2    -> result.comment = rh.gs(R.string.diaconn_g8_errorcode_2)
            3    -> result.comment = rh.gs(R.string.diaconn_g8_errorcode_3)
            4    -> result.comment = rh.gs(R.string.diaconn_g8_errorcode_4)
            6    -> result.comment = rh.gs(R.string.diaconn_g8_errorcode_6)
            7    -> result.comment = rh.gs(R.string.diaconn_g8_errorcode_7)
            8    -> result.comment = rh.gs(R.string.diaconn_g8_errorcode_8)
            9    -> result.comment = rh.gs(R.string.diaconn_g8_errorcode_9)
            10   -> result.comment = rh.gs(R.string.diaconn_g8_errorcode_10)
            11   -> result.comment = rh.gs(R.string.diaconn_g8_errorcode_11)
            12   -> result.comment = rh.gs(R.string.diaconn_g8_errorcode_12)
            13   -> result.comment = rh.gs(R.string.diaconn_g8_errorcode_13)
            14   -> result.comment = rh.gs(R.string.diaconn_g8_errorcode_14)
            15   -> result.comment = rh.gs(R.string.diaconn_g8_errorcode_15)
            32   -> result.comment = rh.gs(R.string.diaconn_g8_errorcode_32)
            33   -> result.comment = rh.gs(R.string.diaconn_g8_errorcode_33)
            34   -> result.comment = rh.gs(R.string.diaconn_g8_errorcode_34)
            35   -> result.comment = rh.gs(R.string.diaconn_g8_errorcode_35)
            36   -> result.comment = rh.gs(R.string.diaconn_g8_errorcode_36)
            else -> result.comment = "not defined Error code: $errorCode"
        }
    }

    override fun clearAllTables() = diaconnHistoryDatabase.clearAllTables()

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "diaconn_settings",
        titleResId = R.string.diaconn_g8_pump,
        items = listOf(
            DiaconnIntKey.BolusSpeed,
            DiaconnBooleanKey.LogInsulinChange,
            DiaconnBooleanKey.LogCannulaChange,
            DiaconnBooleanKey.LogTubeChange,
            DiaconnBooleanKey.LogBatteryChange,
            DiaconnBooleanKey.SendLogsToCloud
        ),
        icon = pluginDescription.icon
    )

    private companion object {

        /** The temp basal step of the G8, in minutes. */
        const val TBR_STEP_MINUTES = 30.0
    }
}
