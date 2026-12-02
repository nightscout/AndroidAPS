package app.aaps.pump.danars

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
import app.aaps.core.interfaces.pump.Dana
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.DetailedBolusInfoStorage
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpPluginBase
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.TemporaryBasalStorage
import app.aaps.core.interfaces.pump.comment
import app.aaps.core.interfaces.pump.defs.fillFor
import app.aaps.core.interfaces.pump.mapState
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventAppExit
import app.aaps.core.interfaces.rx.events.EventConfigBuilderChange
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.DecimalFormatter
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.icons.IcPluginDanaI
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.pump.dana.DanaPump
import app.aaps.pump.dana.alerts.DanaAlerts
import app.aaps.pump.dana.comm.RecordTypes
import app.aaps.pump.dana.database.DanaHistoryDatabase
import app.aaps.pump.dana.keys.DanaBooleanKey
import app.aaps.pump.dana.keys.DanaIntKey
import app.aaps.pump.dana.keys.DanaIntentKey
import app.aaps.pump.dana.keys.DanaLongKey
import app.aaps.pump.dana.keys.DanaStringComposedKey
import app.aaps.pump.dana.keys.DanaStringNonKey
import app.aaps.pump.danars.compose.DanaRSComposeContent
import app.aaps.pump.danars.services.DanaRSService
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
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import dev.zacsweers.metro.IntKey as MetroIntKey

@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@PumpDriver
@MetroIntKey(1040)
@SingleIn(AppScope::class)
@Inject
class DanaRSPlugin(
    aapsLogger: AAPSLogger,
    override val rh: ResourceHelper,
    preferences: Preferences,
    commandQueue: CommandQueue,
    private val rxBus: RxBus,
    private val context: Context,
    private val danaPump: DanaPump,
    private val detailedBolusInfoStorage: DetailedBolusInfoStorage,
    private val temporaryBasalStorage: TemporaryBasalStorage,
    private val dateUtil: DateUtil,
    private val danaHistoryDatabase: DanaHistoryDatabase,
    private val decimalFormatter: DecimalFormatter,
    private val pumpEnactResultProvider: () -> PumpEnactResult,
    private val blePreCheck: BlePreCheck,
    private val bolusProgressData: BolusProgressData,
    private val pumpSync: PumpSync,
    notificationManager: NotificationManager,
    private val danaAlerts: DanaAlerts
) : PumpPluginBase(
    pluginDescription = PluginDescription()
        .mainType(PluginType.PUMP)
        .composeContent { _ ->
            DanaRSComposeContent(
                pluginName = rh.gs(app.aaps.pump.dana.R.string.danarspump),
                context = context,
                danaPump = danaPump,
                blePreCheck = blePreCheck
            )
        }
        .icon(IcPluginDanaI)
        .pluginName(TextRef.AndroidRes(app.aaps.pump.dana.R.string.danarspump))
        .description(TextRef.AndroidRes(app.aaps.pump.dana.R.string.description_pump_dana_rs)),
    ownPreferences = DanaStringNonKey.entries + DanaIntKey.entries + DanaBooleanKey.entries + DanaIntentKey.entries + DanaStringComposedKey.entries +
        DanaLongKey.entries,
    aapsLogger, rh, preferences, commandQueue, notificationManager
), Pump, Dana, PumpPluginConstraints, OwnDatabasePlugin {

    private var danaRSService: DanaRSService? = null
    private var mDeviceAddress = ""
    var mDeviceName = ""

    override val lastDataTime: StateFlow<Long> = danaPump.lastConnectionFlow
    override val lastBolusTime: StateFlow<Long?> = danaPump.lastBolusTimeFlow
    override val batteryLevel: StateFlow<Int?> = danaPump.batteryRemainingFlow

    override val lastBolusAmount: StateFlow<PumpInsulin?> = danaPump.lastBolusAmountFlow.mapState { it?.let(::PumpInsulin) }
    override val reservoirLevel: StateFlow<PumpInsulin> = danaPump.reservoirRemainingUnitsFlow.mapState(::PumpInsulin)

    private var scope: CoroutineScope? = null

    /**
     * Built on every read, because the pump type is only known after connecting (RS, i or i2), with the
     * bolus and basal steps the pump is set to (see [DanaPump.applyReadSteps]).
     *
     * The steps used to be written into this description from [getPumpStatus], but a getter hands out a
     * new object each time, so they were lost and a bolus of 1.55 U was refused by a pump set to 0.1 U (#946).
     */
    override val pumpDescription: PumpDescription
        get() = danaPump.applyReadSteps(PumpDescription().fillFor(danaPump.pumpType()))

    override suspend fun onStart() {
        super.onStart()
        val intent = Intent(context, DanaRSService::class.java)
        context.bindService(intent, mConnection, Context.BIND_AUTO_CREATE)
        // Own scope on IO, like the io scheduler used before, cancelled in onStop like the
        // CompositeDisposable was cleared. UNDISPATCHED because RxBus has no replay, so a scheduled
        // collector could miss an event sent before it starts.
        val newScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        scope = newScope
        rxBus.toFlow(EventAppExit::class)
            .collectResilient(newScope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { context.unbindService(mConnection) }
        rxBus.toFlow(EventConfigBuilderChange::class)
            .collectResilient(newScope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { danaPump.reset() }
        changePump() // load device name
    }

    override suspend fun onStop() {
        scope?.cancel()
        scope = null
        context.unbindService(mConnection)
        // onServiceDisconnected is only called when the service process dies, never after
        // unbindService, so the reference must be dropped here. It kept the destroyed service alive
        // after every pump switch, settings import or config change (LeakCanary).
        danaRSService = null
        // Acceptance A6: the driver stops, so none of its alerts is left
        danaAlerts.resolveAll()
        super.onStop()
    }

    private val mConnection: ServiceConnection = object : ServiceConnection {
        override fun onServiceDisconnected(name: ComponentName) {
            aapsLogger.debug(LTag.PUMP, "Service is disconnected")
            danaRSService = null
        }

        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            aapsLogger.debug(LTag.PUMP, "Service is connected")
            val mLocalBinder = service as DanaRSService.LocalBinder
            danaRSService = mLocalBinder.serviceInstance
        }
    }

    fun changePump() {
        val previousName = mDeviceName
        val wasPaired = previousName.isNotEmpty()
        mDeviceAddress = preferences.get(DanaStringNonKey.MacAddress)
        mDeviceName = preferences.get(DanaStringNonKey.RsName)
        danaPump.serialNumber = preferences.get(DanaStringNonKey.RsName)
        danaPump.reset()
        // The pump was removed or another one paired: no alert of the old pump is left. Not at the first start, when
        // nothing was loaded yet: the states it had are raised again with the same time.
        if (wasPaired && mDeviceName != previousName) danaAlerts.pumpRemoved()
        if (isConfigured())
            pluginScope.launch { commandQueue.readStatus(rh.gs(app.aaps.core.ui.R.string.device_changed)) }
        // The pump was removed: AAPS counts nothing more from it, also when it could not be reached (D9). Off the main
        // thread, as connectNewPump waits for the database.
        else if (wasPaired)
            pluginScope.launch { pumpSync.connectNewPump() }
    }

    override fun connect(reason: String) {
        aapsLogger.debug(LTag.PUMP, "RS connect from: $reason")
        if (danaRSService != null && mDeviceAddress != "" && mDeviceName != "") {
            danaRSService?.connect(reason, mDeviceAddress)
        }
    }

    override fun isConnected(): Boolean = danaRSService?.isConnected == true
    override fun isConnecting(): Boolean = danaRSService?.isConnecting == true
    override fun isHandshakeInProgress(): Boolean = false

    override fun disconnect(reason: String) {
        aapsLogger.debug(LTag.PUMP, "RS disconnect from: $reason")
        danaRSService?.disconnect(reason)
    }

    override fun stopConnecting() {
        danaRSService?.stopConnecting()
    }

    override suspend fun getPumpStatus(reason: String) {
        danaRSService?.readPumpStatus()
    }

    // DanaR interface
    override fun loadHistory(type: Byte): PumpEnactResult {
        return danaRSService?.loadHistory(type) ?: pumpEnactResultProvider().success(false)
    }

    override fun loadEvents(): PumpEnactResult {
        return danaRSService?.loadEvents() ?: pumpEnactResultProvider().success(false)
    }

    override fun setUserOptions(): PumpEnactResult {
        return danaRSService?.setUserSettings() ?: pumpEnactResultProvider().success(false)
    }

    // Constraints interface
    // cU-domain pump limit (PumpPluginConstraints): folded into the IU scan by ConstraintsChecker.
    override fun applyBasalConstraints(absoluteRate: PumpRate): PumpRate =
        PumpRate(absoluteRate.cU.coerceAtMost(danaPump.maxBasal))

    // cU-domain pump limit (PumpPluginConstraints): folded into the IU scan by ConstraintsChecker.
    override fun applyBolusConstraints(insulin: PumpInsulin): PumpInsulin =
        PumpInsulin(insulin.cU.coerceAtMost(danaPump.maxBolus))

    override fun applyExtendedBolusConstraints(insulin: PumpInsulin): PumpInsulin = applyBolusConstraints(insulin)

    // Pump interface
    override fun isConfigured(): Boolean =
        mDeviceAddress.isNotEmpty() && mDeviceName.isNotEmpty()

    override fun isInitialized(): Boolean =
        isConfigured() && danaPump.lastConnection > 0 && danaPump.maxBasal > 0 && danaPump.isRSPasswordOK

    override fun isSuspended(): Boolean =
        danaPump.pumpSuspended || danaPump.errorState != DanaPump.ErrorState.NONE

    override fun isBusy(): Boolean = false

    override suspend fun setNewBasalProfile(profile: PumpProfile): PumpEnactResult {
        val result = pumpEnactResultProvider()
        // Not read since the app start: read the pump first, the queue has connected for this write. Refused without a
        // read, the write saved no EffectiveProfileSwitch, KeepAlive then asked only for the profile again and never for
        // a status read, and the pump was never read.
        if (!isInitialized()) danaRSService?.readPumpStatus()
        if (!isInitialized()) {
            aapsLogger.error("setNewBasalProfile not initialized")
            // Still not initialized after the read: nothing was written. success=false, so no EffectiveProfileSwitch is
            // saved for a profile the pump does not run (#5487). cancelled=true keeps it quiet: it is not a failed write,
            // and KeepAlive sends the profile again while the requested switch is not running. Profile-set notifications
            // (OK / clear-failed) are owned centrally by CommandQueueImplementation.onProfileChanged.
            result.success = false
            result.cancelled = true
            result.comment = rh.gs(app.aaps.core.ui.R.string.pump_not_initialized_profile_not_set)
            return result
        }
        return if (danaRSService?.updateBasalsInPump(profile) != true) {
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
        if (danaPump.pumpProfiles == null) return true
        val basalValues = if (danaPump.basal48Enable) 48 else 24
        val basalIncrement = if (danaPump.basal48Enable) 30 * 60 else 60 * 60
        for (h in 0 until basalValues) {
            val pumpValue = danaPump.pumpProfiles!![danaPump.activeProfile][h]
            val profileValue = profile.getBasalTimeFromMidnight(h * basalIncrement)
            if (abs(pumpValue - profileValue) > pumpDescription.basalStep) {
                aapsLogger.debug(LTag.PUMP, "Diff found. Hour: $h Pump: $pumpValue Profile: $profileValue")
                return false
            }
        }
        return true
    }

    /**
     * The 24 hourly rates the pump itself reports: it keeps them in 0.01 U/h steps and is read again after each set
     * (#2454). If that read failed, they are still the old ones; then [isThisProfileSet] fails too, and KeepAlive
     * sets the profile again. null before the pump was read: the profile counts as it was sent.
     */
    override fun deliveredBasal(): List<Profile.ProfileValue>? =
        if (!isInitialized()) null
        else danaPump.pumpProfiles?.get(danaPump.activeProfile)?.take(24)?.mapIndexed { hour, rate -> Profile.ProfileValue(T.hours(hour.toLong()).secs().toInt(), rate) }

    override val baseBasalRate get() = PumpRate(danaPump.currentBasal)

    override suspend fun deliverTreatment(detailedBolusInfo: DetailedBolusInfo): PumpEnactResult {
        // Insulin value must be greater than 0
        require(detailedBolusInfo.carbs == 0.0) { detailedBolusInfo.toString() }
        require(detailedBolusInfo.insulin > 0) { detailedBolusInfo.toString() }

        // Already constrained in IU (queue) and in cU (PumpWithConcentration boundary); no re-apply here.
        val preferencesSpeed = preferences.get(DanaIntKey.BolusSpeed)
        var speed = 12
        when (preferencesSpeed) {
            0 -> speed = 12
            1 -> speed = 30
            2 -> speed = 60
        }
        // RS stores end time for bolus, we need to adjust time
        // default delivery speed is 12 sec/U
        detailedBolusInfo.timestamp = dateUtil.now() + (speed * detailedBolusInfo.insulin * 1000).toLong()
        // clean carbs to prevent counting them as twice because they will picked up as another record
        // I don't think it's necessary to copy DetailedBolusInfo right now for carbs records
        detailedBolusInfoStorage.add(detailedBolusInfo) // will be picked up on reading history
        var connectionOK = false
        if (detailedBolusInfo.insulin > 0) connectionOK = danaRSService?.bolus(detailedBolusInfo) == true
        val result = pumpEnactResultProvider()
        val delivered = bolusProgressData.state.value?.delivered ?: PumpInsulin(0.0)
        result.success = connectionOK && (abs(detailedBolusInfo.insulin - delivered.cU) < pumpDescription.bolusStep || danaPump.bolusStopped)
        // Enacted = the pump really gave insulin. Was never set, so a delivered bolus reported
        // enacted = false and the Loop screen showed no SMB amount, unlike other pumps. A stopped
        // bolus can be a success with nothing given, so it needs delivered > 0 too.
        result.enacted = result.success && delivered.cU > 0
        result.bolusDelivered = delivered.cU
        if (!result.success) {
            val error = bolusStartErrorText(danaPump.bolusStartErrorCode)
            result.comment = rh.gs(app.aaps.pump.dana.R.string.boluserrorcode, detailedBolusInfo.insulin, delivered.cU, error)
        } else result.comment = rh.gs(app.aaps.core.ui.R.string.ok)
        aapsLogger.debug(LTag.PUMP, "deliverTreatment: OK. Asked: " + detailedBolusInfo.insulin + " Delivered: " + result.bolusDelivered)
        return result
    }

    /**
     * Text for the error of step bolus start (0x4A).
     * Older pumps send one error value. Dana-i2 sends 2 bytes of flags. More than one flag can be set,
     * then the first one in this list is shown.
     */
    private fun bolusStartErrorText(code: Int): String =
        if (danaPump.isDanaI2)
            when {
                code and 0x0001 != 0 -> rh.gs(app.aaps.core.ui.R.string.pump_suspended)
                code and 0x0002 != 0 -> rh.gs(app.aaps.pump.dana.R.string.dailymax)
                code and 0x0004 != 0 -> rh.gs(app.aaps.pump.dana.R.string.danar_disablebolusblock)
                code and 0x0008 != 0 -> rh.gs(app.aaps.core.ui.R.string.pump_busy)
                code and 0x0010 != 0 -> rh.gs(app.aaps.pump.dana.R.string.danai2_bolus_error_no_prime)
                code and 0x0020 != 0 -> rh.gs(app.aaps.pump.dana.R.string.commanderror)
                code and 0x0040 != 0 -> rh.gs(app.aaps.pump.dana.R.string.speederror)
                code and 0x0080 != 0 -> rh.gs(app.aaps.pump.dana.R.string.insulinlimitviolation)
                code and 0x0100 != 0 -> rh.gs(app.aaps.pump.dana.R.string.maxbolusviolation)
                code and 0x0200 != 0 -> rh.gs(app.aaps.pump.dana.R.string.danai2_bolus_error_not_enough_insulin)
                code and 0x0400 != 0 -> rh.gs(app.aaps.pump.dana.R.string.danai2_bolus_error_easy_sleep)
                else                 -> "0x%04X".format(code)
            }
        else
            when (code) {
                0x10 -> rh.gs(app.aaps.pump.dana.R.string.maxbolusviolation)
                0x20 -> rh.gs(app.aaps.pump.dana.R.string.commanderror)
                0x40 -> rh.gs(app.aaps.pump.dana.R.string.speederror)
                0x80 -> rh.gs(app.aaps.pump.dana.R.string.insulinlimitviolation)
                else -> code.toString()
            }

    override fun stopBolusDelivering() {
        danaRSService?.bolusStop()
    }

    // This is called from APS
    override suspend fun setTempBasalAbsolute(absoluteRate: Double, durationInMinutes: Int, enforceNew: Boolean, tbrType: PumpSync.TemporaryBasalType): PumpEnactResult {
        var doTempOff = baseBasalRate.cU - absoluteRate == 0.0
        val doLowTemp = absoluteRate < baseBasalRate.cU
        val doHighTemp = absoluteRate > baseBasalRate.cU

        var percentRate = 0
        // Any basal less than 0.10u/h will be dumped once per hour, not every 4 minutes. So if it's less than .10u/h, set a zero temp.
        if (absoluteRate >= 0.10) {
            percentRate = DanaPump.tempBasalPercent(absoluteRate, baseBasalRate.cU)
        } else {
            aapsLogger.debug(LTag.PUMP, "setTempBasalAbsolute: Requested basal < 0.10u/h. Setting 0u/h (doLowTemp || doHighTemp)")
        }
        percentRate = if (percentRate < 100) Round.ceilTo(percentRate.toDouble(), 10.0).toInt() else Round.floorTo(percentRate.toDouble(), 10.0).toInt()
        if (percentRate > 500) // Special high temp 500/15min
            percentRate = 500

        if (percentRate == 100) doTempOff = true

        if (doTempOff) {
            // If temp in progress
            if (danaPump.isTempBasalInProgress) {
                aapsLogger.debug(LTag.PUMP, "setTempBasalAbsolute: Stopping temp basal (doTempOff)")
                return cancelTempBasal(false)
            }
            aapsLogger.debug(LTag.PUMP, "setTempBasalAbsolute: doTempOff OK")
            return pumpEnactResultProvider()
                .success(true)
                .enacted(false)
                .percent(100)
                .isPercent(true)
                .isTempCancel(true)
        }
        if (doLowTemp || doHighTemp) {
            // Check if some temp is already in progress
            if (danaPump.isTempBasalInProgress) {
                aapsLogger.debug(LTag.PUMP, "setTempBasalAbsolute: currently running")
                // Correct basal already set ?
                if (danaPump.tempBasalPercent == percentRate && danaPump.tempBasalRemainingMin > 4) {
                    if (!enforceNew) {
                        aapsLogger.debug(LTag.PUMP, "setTempBasalAbsolute: Correct temp basal already set (doLowTemp || doHighTemp)")
                        return pumpEnactResultProvider()
                            .success(true)
                            .percent(percentRate)
                            .enacted(false)
                            .duration(danaPump.tempBasalRemainingMin)
                            .isPercent(true)
                            .isTempCancel(false)
                    }
                }
            }
            temporaryBasalStorage.add(PumpSync.PumpState.TemporaryBasal(dateUtil.now(), T.mins(durationInMinutes.toLong()).msecs(), percentRate.toDouble(), false, tbrType, 0L, 0L))
            // Convert duration from minutes to hours
            aapsLogger.debug(LTag.PUMP, "setTempBasalAbsolute: Setting temp basal $percentRate% for $durationInMinutes minutes (doLowTemp || doHighTemp)")
            val result = if (percentRate == 0 && durationInMinutes > 30) {
                setTempBasalPercent(percentRate, durationInMinutes, enforceNew, tbrType)
            } else {
                // use special APS temp basal call ... 100+/15min .... 100-/30min
                setHighTempBasalPercent(percentRate)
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
        return pumpEnactResultProvider()
            .success(false)
            .comment("Internal error")
    }

    override suspend fun setTempBasalPercent(percent: Int, durationInMinutes: Int, enforceNew: Boolean, tbrType: PumpSync.TemporaryBasalType): PumpEnactResult {
        var percent = percent
        val result = pumpEnactResultProvider()
        if (percent < 0) {
            result.isTempCancel = false
            result.enacted = false
            result.success = false
            result.comment = rh.gs(app.aaps.core.ui.R.string.invalid_input)
            aapsLogger.error("setTempBasalPercent: Invalid input")
            return result
        }
        if (percent > pumpDescription.maxTempPercent) percent = pumpDescription.maxTempPercent
        if (danaPump.isTempBasalInProgress && danaPump.tempBasalPercent == percent && danaPump.tempBasalRemainingMin > 4 && !enforceNew) {
            result.enacted = false
            result.success = true
            result.isTempCancel = false
            result.comment = rh.gs(app.aaps.core.ui.R.string.ok)
            result.duration = danaPump.tempBasalRemainingMin
            result.percent = danaPump.tempBasalPercent
            result.isPercent = true
            aapsLogger.debug(LTag.PUMP, "setTempBasalPercent: Correct value already set")
            return result
        }
        temporaryBasalStorage.add(PumpSync.PumpState.TemporaryBasal(dateUtil.now(), T.mins(durationInMinutes.toLong()).msecs(), percent.toDouble(), false, tbrType, 0L, 0L))
        val connectionOK: Boolean = if (durationInMinutes == 15 || durationInMinutes == 30) {
            danaRSService?.tempBasalShortDuration(percent, durationInMinutes) == true
        } else {
            val durationInHours = max(durationInMinutes / 60, 1)
            danaRSService?.tempBasal(percent, durationInHours) == true
        }
        if (connectionOK && danaPump.isTempBasalInProgress && danaPump.tempBasalPercent == percent) {
            result.enacted = true
            result.success = true
            result.comment = rh.gs(app.aaps.core.ui.R.string.ok)
            result.isTempCancel = false
            result.duration = danaPump.tempBasalRemainingMin
            result.percent = danaPump.tempBasalPercent
            result.isPercent = true
            aapsLogger.debug(LTag.PUMP, "setTempBasalPercent: OK")
            return result
        }
        result.enacted = false
        result.success = false
        result.comment = rh.gs(app.aaps.core.ui.R.string.temp_basal_delivery_error)
        aapsLogger.error("setTempBasalPercent: Failed to set temp basal. connectionOK: $connectionOK isTempBasalInProgress: ${danaPump.isTempBasalInProgress} tempBasalPercent: ${danaPump.tempBasalPercent}")
        return result
    }

    private suspend fun setHighTempBasalPercent(percent: Int): PumpEnactResult {
        val result = pumpEnactResultProvider()
        val connectionOK = danaRSService?.highTempBasal(percent) == true
        if (connectionOK && danaPump.isTempBasalInProgress && danaPump.tempBasalPercent == percent) {
            result.enacted = true
            result.success = true
            result.comment = rh.gs(app.aaps.core.ui.R.string.ok)
            result.isTempCancel = false
            result.duration = danaPump.tempBasalRemainingMin
            result.percent = danaPump.tempBasalPercent
            result.isPercent = true
            aapsLogger.debug(LTag.PUMP, "setHighTempBasalPercent: OK")
            return result
        }
        result.enacted = false
        result.success = false
        result.comment = rh.gs(app.aaps.pump.dana.R.string.danar_valuenotsetproperly)
        aapsLogger.error("setHighTempBasalPercent: Failed to set temp basal. connectionOK: $connectionOK isTempBasalInProgress: ${danaPump.isTempBasalInProgress} tempBasalPercent: ${danaPump.tempBasalPercent}")
        return result
    }

    override suspend fun setExtendedBolus(insulin: Double, durationInMinutes: Int): PumpEnactResult {
        // Already constrained in IU (queue) and in cU (PumpWithConcentration boundary); no re-apply here.
        val durationInHalfHours = max(durationInMinutes / 30, 1)
        // round to the pump's native extended-bolus step (cU)
        val insulinAfterConstraint = Round.roundTo(insulin, pumpDescription.extendedBolusStep)
        val result = pumpEnactResultProvider()
        if (danaPump.isExtendedInProgress && abs(danaPump.extendedBolusAmount - insulinAfterConstraint) < pumpDescription.extendedBolusStep) {
            result.enacted = false
            result.success = true
            result.comment = rh.gs(app.aaps.core.ui.R.string.ok)
            result.duration = danaPump.extendedBolusRemainingMinutes
            result.absolute = danaPump.extendedBolusAbsoluteRate
            result.isPercent = false
            result.isTempCancel = false
            aapsLogger.debug(LTag.PUMP, "setExtendedBolus: Correct extended bolus already set. Current: " + danaPump.extendedBolusAmount + " Asked: " + insulinAfterConstraint)
            return result
        }
        val connectionOK = danaRSService?.extendedBolus(insulinAfterConstraint, durationInHalfHours) == true
        if (connectionOK && danaPump.isExtendedInProgress && abs(danaPump.extendedBolusAmount - insulinAfterConstraint) < pumpDescription.extendedBolusStep) {
            result.enacted = true
            result.success = true
            result.comment = rh.gs(app.aaps.core.ui.R.string.ok)
            result.isTempCancel = false
            result.duration = danaPump.extendedBolusRemainingMinutes
            result.absolute = danaPump.extendedBolusAbsoluteRate
            result.bolusDelivered = danaPump.extendedBolusAmount
            result.isPercent = false
            aapsLogger.debug(LTag.PUMP, "setExtendedBolus: OK")
            return result
        }
        result.enacted = false
        result.success = false
        result.comment = rh.gs(app.aaps.pump.dana.R.string.danar_valuenotsetproperly)
        aapsLogger.error("setExtendedBolus: Failed to extended bolus")
        return result
    }

    override suspend fun cancelTempBasal(enforceNew: Boolean): PumpEnactResult {
        if (danaPump.isTempBasalInProgress) {
            aapsLogger.debug(LTag.PUMP, "cancelRealTempBasal: Failed")
            danaRSService?.tempBasalStop()
            return pumpEnactResultProvider()
                .success(!danaPump.isTempBasalInProgress)
                .enacted(true)
                .isTempCancel(true)
                .comment(app.aaps.core.ui.R.string.canceling_tbr_failed)
        } else {
            aapsLogger.debug(LTag.PUMP, "cancelRealTempBasal: OK")
            return pumpEnactResultProvider()
                .success(true)
                .enacted(false)
                .isTempCancel(true)
                .comment(app.aaps.core.ui.R.string.ok)
        }
    }

    override suspend fun cancelExtendedBolus(): PumpEnactResult {
        if (danaPump.isExtendedInProgress) {
            danaRSService?.extendedBolusStop()
            // It said "Failed" and gave the text of a failed cancel also when the pump had stopped it.
            val stopped = !danaPump.isExtendedInProgress
            aapsLogger.debug(LTag.PUMP, "cancelExtendedBolus: ${if (stopped) "OK" else "Failed"}")
            return pumpEnactResultProvider()
                .success(stopped)
                .enacted(true)
                .comment(if (stopped) app.aaps.core.ui.R.string.ok else app.aaps.core.ui.R.string.canceling_eb_failed)
        } else {
            aapsLogger.debug(LTag.PUMP, "cancelExtendedBolus: OK")
            return pumpEnactResultProvider()
                .success(true)
                .enacted(false)
                .isTempCancel(true)
                .comment(app.aaps.core.ui.R.string.ok)
        }
    }

    override fun manufacturer(): ManufacturerType = ManufacturerType.Sooil
    override fun model(): PumpType = danaPump.pumpType()
    override fun serialNumber(): String = danaPump.serialNumber

    override fun pumpSpecificShortStatus(veryShort: Boolean): String {
        if (!veryShort)
            return rh.gs(app.aaps.core.interfaces.R.string.confirmation_line, "TDD", rh.gs(app.aaps.core.interfaces.R.string.values_with_slash, decimalFormatter.to0Decimal(danaPump.dailyTotalUnits), rh.gs(app.aaps.core.ui.R.string.units_format_insulin_int, danaPump.maxDailyTotalUnits)))
        return ""
    }

    override val isFakingTempsByExtendedBoluses: Boolean = false
    override suspend fun loadTDDs(): PumpEnactResult = loadHistory(RecordTypes.RECORD_TYPE_DAILY)
    override fun canHandleDST(): Boolean = danaPump.usingUTC
    override fun clearPairing() {
        aapsLogger.debug(LTag.PUMPCOMM, "Pairing keys cleared")
        preferences.remove(DanaStringComposedKey.ParingKey, mDeviceName)
        preferences.remove(DanaStringComposedKey.V3RandomParingKey, mDeviceName)
        preferences.remove(DanaStringComposedKey.V3ParingKey, mDeviceName)
        preferences.remove(DanaStringComposedKey.V3RandomSyncKey, mDeviceName)
        preferences.remove(DanaStringComposedKey.Ble5PairingKey, mDeviceName)
    }

    override fun clearAllTables() = danaHistoryDatabase.clearAllTables()

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "danars_settings",
        titleResId = app.aaps.pump.dana.R.string.danarspump,
        items = listOf(
            DanaIntKey.BolusSpeed,
            DanaBooleanKey.LogInsulinChange,
            DanaBooleanKey.LogCannulaChange
        ),
        icon = pluginDescription.icon
    )

}
