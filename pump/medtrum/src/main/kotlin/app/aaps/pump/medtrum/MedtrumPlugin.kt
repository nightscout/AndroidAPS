package app.aaps.pump.medtrum

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.pump.defs.ManufacturerType
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.pump.defs.TimeChangeType
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.DriverLogSource
import app.aaps.core.data.ue.LogSource
import app.aaps.core.interfaces.di.PumpDriver
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.pump.BlePreCheck
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.Medtrum
import app.aaps.core.interfaces.pump.PatchPump
import app.aaps.core.interfaces.pump.PendingPatchChange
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
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.keys.BooleanKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.withEntriesProvider
import app.aaps.core.ui.compose.icons.IcPluginMedtrum
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.pump.medtrum.comm.enums.MedtrumPumpState
import app.aaps.pump.medtrum.compose.MedtrumComposeContent
import app.aaps.pump.medtrum.keys.MedtrumBooleanKey
import app.aaps.pump.medtrum.keys.MedtrumBooleanNonKey
import app.aaps.pump.medtrum.keys.MedtrumDoubleNonKey
import app.aaps.pump.medtrum.keys.MedtrumIntKey
import app.aaps.pump.medtrum.keys.MedtrumIntNonKey
import app.aaps.pump.medtrum.keys.MedtrumLongNonKey
import app.aaps.pump.medtrum.keys.MedtrumStringKey
import app.aaps.pump.medtrum.keys.MedtrumStringNonKey
import app.aaps.pump.medtrum.services.MedtrumService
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
import kotlinx.coroutines.flow.drop
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import dev.zacsweers.metro.IntKey as MetroIntKey

/** The name of this driver in the user log. */
internal val MedtrumLogSource = DriverLogSource("Medtrum")

@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@PumpDriver
@MetroIntKey(1120)
@SingleIn(AppScope::class)
@Inject
class MedtrumPlugin(
    aapsLogger: AAPSLogger,
    override val rh: ResourceHelper,
    preferences: Preferences,
    commandQueue: CommandQueue,
    private val rxBus: RxBus,
    private val context: Context,
    private val dateUtil: DateUtil,
    private val medtrumPump: MedtrumPump,
    private val temporaryBasalStorage: TemporaryBasalStorage,
    private val pumpEnactResultProvider: () -> PumpEnactResult,
    private val protectionCheck: ProtectionCheck,
    private val blePreCheck: BlePreCheck,
    notificationManager: NotificationManager,
    private val ch: ConcentrationHelper
) : PumpPluginBase(
    pluginDescription = PluginDescription()
        .mainType(PluginType.PUMP)
        .icon(IcPluginMedtrum)
        .pluginName(TextRef.AndroidRes(R.string.medtrum))
        .description(TextRef.AndroidRes(R.string.medtrum_pump_description))
        .composeContent { plugin ->
            MedtrumComposeContent(
                pluginName = rh.gs(R.string.medtrum),
                protectionCheck = protectionCheck,
                blePreCheck = blePreCheck,
                pendingPatchChange = (plugin as MedtrumPlugin).pendingPatchChange
            )
        },
    ownPreferences = MedtrumStringKey.entries + MedtrumIntKey.entries + MedtrumBooleanKey.entries + MedtrumIntNonKey.entries +
        MedtrumLongNonKey.entries + MedtrumStringNonKey.entries + MedtrumDoubleNonKey.entries + MedtrumBooleanNonKey.entries,
    aapsLogger, rh, preferences, commandQueue, notificationManager
), Pump, Medtrum, PatchPump {

    override val logSources: List<LogSource> = listOf(MedtrumLogSource)

    internal val pendingPatchChange = PendingPatchChange()

    override fun requestPatchChange() = pendingPatchChange.request()

    private var scope: CoroutineScope? = null
    private var medtrumService: MedtrumService? = null

    override suspend fun onStart() {
        super.onStart()
        aapsLogger.debug(LTag.PUMP, "MedtrumPlugin onStart()")
        medtrumPump.loadVarsFromSP()
        val intent = Intent(context, MedtrumService::class.java)
        context.bindService(intent, mConnection, Context.BIND_AUTO_CREATE)
        // Same scope as the preference observer below: IO, like the io scheduler used before, and
        // cancelled in onStop like the CompositeDisposable was cleared. UNDISPATCHED because RxBus
        // has no replay, so a scheduled collector could miss an exit sent before it starts.
        val newScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        scope = newScope
        rxBus.toFlow(EventAppExit::class)
            .collectResilient(newScope, aapsLogger, LTag.PUMP, start = CoroutineStart.UNDISPATCHED) { context.unbindService(mConnection) }
        preferences.observe(MedtrumStringNonKey.SnInput).drop(1).collectResilient(newScope, aapsLogger, LTag.PUMP) {
            updateMaxInsulinLimitsForPumpType()
        }

        // Force enable pump unreachable alert due to some failure modes of Medtrum pump
        preferences.put(BooleanKey.AlertPumpUnreachable, true)
    }

    override suspend fun onStop() {
        aapsLogger.debug(LTag.PUMP, "MedtrumPlugin onStop()")
        scope?.cancel()
        scope = null
        context.unbindService(mConnection)
        // onServiceDisconnected is not called after unbindService, so drop the reference here.
        // Otherwise the destroyed service stays alive after a pump switch or config change.
        medtrumService = null
        super.onStop()
    }

    private val mConnection: ServiceConnection = object : ServiceConnection {
        override fun onServiceDisconnected(name: ComponentName) {
            aapsLogger.debug(LTag.PUMP, "Service is disconnected")
            medtrumService = null
        }

        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            aapsLogger.debug(LTag.PUMP, "Service is connected")
            val mLocalBinder = service as MedtrumService.LocalBinder
            medtrumService = mLocalBinder.serviceInstance
        }
    }

    fun getService(): MedtrumService? {
        return medtrumService
    }

    override fun isConfigured(): Boolean =
        medtrumPump.pumpSNFromSP != 0L && medtrumPump.pumpState > MedtrumPumpState.EJECTED

    override fun isInitialized(): Boolean {
        return isConfigured() && medtrumPump.pumpState < MedtrumPumpState.STOPPED
    }

    override fun isSuspended(): Boolean {
        return medtrumPump.pumpState < MedtrumPumpState.ACTIVE || medtrumPump.pumpState > MedtrumPumpState.ACTIVE_ALT
    }

    override fun isBusy(): Boolean {
        return false
    }

    override fun isConnected(): Boolean {
        // This is a workaround to prevent AAPS to trigger connects when we have no patch activated
        return if (!isInitialized()) {
            true
        } else {
            medtrumService?.isConnected == true
        }
    }

    override fun isConnecting(): Boolean = medtrumService?.isConnecting == true
    override fun isHandshakeInProgress(): Boolean = false

    override fun finishHandshaking() {
        // Unused
    }

    override fun connect(reason: String) {
        if (isInitialized()) {
            aapsLogger.debug(LTag.PUMP, "Medtrum connect - reason:$reason")
            if (medtrumService != null) {
                aapsLogger.debug(LTag.PUMP, "Medtrum connect - Attempt connection!")
                // No message from here. A refused connect means either a missing permission or no
                // Bluetooth adapter, and the transport says which one, or it means the service is
                // already connecting, which is normal and only worth a log line. This used to post
                // "BLE not supported or device not paired" for all three, and Medtrum never pairs -
                // it looks for the serial number - so that reason could not be true at all.
                medtrumService?.connect(reason)
            }
        }
    }

    override fun disconnect(reason: String) {
        if (isInitialized()) {
            aapsLogger.debug(LTag.PUMP, "Medtrum disconnect from: $reason")
            medtrumService?.disconnect(reason)
        }
    }

    override fun stopConnecting() {
        if (isInitialized()) {
            aapsLogger.debug(LTag.PUMP, "Medtrum stopConnecting")
            medtrumService?.stopConnecting()
        }
    }

    override suspend fun getPumpStatus(reason: String) {
        aapsLogger.debug(LTag.PUMP, "Medtrum getPumpStatus - reason:$reason")
        if (isInitialized()) {
            val connectionOK = medtrumService?.readPumpStatus() ?: false
            if (connectionOK == false) {
                aapsLogger.error(LTag.PUMP, "Medtrum getPumpStatus failed")
            }
        }
    }

    override suspend fun setNewBasalProfile(profile: PumpProfile): PumpEnactResult {
        // New profile will be set when patch is activated — a deferred write, not an actual change yet,
        // so enacted=false (no PROFILE_SET_OK); success=true keeps the not-ready case out of the failure alarm.
        if (!isInitialized()) return pumpEnactResultProvider().success(true).enacted(false)

        // Pump only stores basal bytes; iCfg/ISF/IC differences don't require a packet.
        // Avoids a spurious failure right after activation when an insulin-only profile switch
        // races with post-activation pump traffic.
        if (isThisProfileSet(profile)) {
            // Already set (no basal change) → enacted=false; central logic posts no PROFILE_SET_OK.
            return pumpEnactResultProvider().success(true).enacted(false)
        }

        return if (medtrumService?.updateBasalsInPump(profile) == true) {
            // PROFILE_SET_OK posted (and FAILED cleared) centrally on the return value.
            pumpEnactResultProvider().success(true).enacted(true)
        } else {
            // FAILED_UPDATE_PROFILE posted centrally (onProfileChanged) from success=false; comment carries the reason.
            pumpEnactResultProvider().success(false).enacted(false).comment(app.aaps.core.ui.R.string.failed_update_basal_profile)
        }
    }

    override fun isThisProfileSet(profile: PumpProfile): Boolean {
        if (!isInitialized()) return true
        var result = false
        val profileBytes = medtrumPump.buildMedtrumProfileArray(profile)
        if (profileBytes?.size == medtrumPump.actualBasalProfile.size) {
            result = true
            for (i in profileBytes.indices) {
                if (profileBytes[i] != medtrumPump.actualBasalProfile[i]) {
                    result = false
                    break
                }
            }
        }
        return result
    }

    /**
     * The 24 hourly rates the patch runs: the profile it accepted, each rate rounded to the nearest 0.05 U/h (#2454).
     * null without an active patch: the profile counts as it was sent.
     */
    override fun deliveredBasal(): List<Profile.ProfileValue>? =
        if (!isInitialized()) null
        else medtrumPump.hourlyBasalFromMedtrumProfileArray(medtrumPump.actualBasalProfile)
            ?.mapIndexed { hour, rate -> Profile.ProfileValue(T.hours(hour.toLong()).secs().toInt(), rate) }

    override val lastDataTime: StateFlow<Long> = medtrumPump.lastConnectionFlow
    override val lastBolusTime: StateFlow<Long?> = medtrumPump.lastBolusTimeFlow
    override val lastBolusAmount: StateFlow<PumpInsulin?> = medtrumPump.lastBolusAmountFlow.mapState { it?.let(::PumpInsulin) }
    override val baseBasalRate: PumpRate get() = PumpRate(medtrumPump.baseBasalRate)
    override val reservoirLevel: StateFlow<PumpInsulin?> = medtrumPump.reservoirFlow.mapState { it?.let(::PumpInsulin) }
    override val batteryLevel: StateFlow<Int?> = medtrumPump.batteryFlow

    override suspend fun deliverTreatment(detailedBolusInfo: DetailedBolusInfo): PumpEnactResult {
        // Insulin value must be greater than 0
        require(detailedBolusInfo.carbs == 0.0) { detailedBolusInfo.toString() }
        require(detailedBolusInfo.insulin > 0) { detailedBolusInfo.toString() }

        aapsLogger.debug(LTag.PUMP, "deliverTreatment: " + detailedBolusInfo.insulin + "U")
        if (!isInitialized()) return pumpEnactResultProvider().success(false).enacted(false)
        // Already constrained in IU (queue) and in cU (PumpWithConcentration boundary); no re-apply here.
        aapsLogger.debug(LTag.PUMP, "deliverTreatment: Delivering bolus: " + detailedBolusInfo.insulin + "U")
        val connectionOK = medtrumService?.setBolus(detailedBolusInfo) == true
        val result = pumpEnactResultProvider()
        // Verdict from the PUMP-TRACKED per-bolus amount, NOT the shared BolusProgressData UI state: a concurrent
        // SMB completing can null the shared singleton mid-bolus, which previously made this read 0.0 → false alarm.
        val delivered = PumpInsulin(medtrumPump.bolusAmountDelivered)
        result.success = (connectionOK && abs(detailedBolusInfo.insulin - delivered.cU) < pumpDescription.bolusStep) || medtrumPump.bolusStopped
        result.bolusDelivered = delivered.cU
        if (result.success && result.bolusDelivered > 0.0) {
            medtrumPump.lastBolusAmount = result.bolusDelivered
            medtrumPump.lastBolusTime = detailedBolusInfo.timestamp
        }
        if (!result.success) {
            result.comment(medtrumPump.bolusErrorReason ?: rh.gs(R.string.bolus_error_reason_pump_error))
        } else {
            result.comment(app.aaps.core.ui.R.string.ok)
        }
        aapsLogger.debug(LTag.PUMP, "deliverTreatment: OK. Success: ${result.success} Asked: ${detailedBolusInfo.insulin} Delivered: ${result.bolusDelivered}")
        return result
    }

    override fun stopBolusDelivering() {
        if (!isInitialized()) return

        aapsLogger.info(LTag.PUMP, "stopBolusDelivering")
        medtrumService?.stopBolus()
    }

    override suspend fun setTempBasalAbsolute(absoluteRate: Double, durationInMinutes: Int, enforceNew: Boolean, tbrType: PumpSync.TemporaryBasalType): PumpEnactResult {
        if (!isInitialized()) return pumpEnactResultProvider().success(false).enacted(false)

        aapsLogger.info(LTag.PUMP, "setTempBasalAbsolute - absoluteRate: $absoluteRate, durationInMinutes: $durationInMinutes, enforceNew: $enforceNew")
        // round rate to pump rate
        val pumpRate = absoluteRate
        temporaryBasalStorage.add(PumpSync.PumpState.TemporaryBasal(dateUtil.now(), T.mins(durationInMinutes.toLong()).msecs(), pumpRate, true, tbrType, 0L, 0L))
        val connectionOK = medtrumService?.setTempBasal(pumpRate, durationInMinutes) == true
        return if (connectionOK
            && medtrumPump.tempBasalInProgress
            && abs(medtrumPump.tempBasalAbsoluteRate - pumpRate) <= 0.05
        ) {

            pumpEnactResultProvider().success(true).enacted(true).duration(durationInMinutes).absolute(medtrumPump.tempBasalAbsoluteRate)
                .isPercent(false)
                .isTempCancel(false)
        } else {
            aapsLogger.error(
                LTag.PUMP,
                "setTempBasalAbsolute failed, connectionOK: $connectionOK, tempBasalInProgress: ${medtrumPump.tempBasalInProgress}, tempBasalAbsoluteRate: ${medtrumPump.tempBasalAbsoluteRate}"
            )
            pumpEnactResultProvider().success(false).enacted(false).comment("Medtrum setTempBasalAbsolute failed")
        }
    }

    override suspend fun setTempBasalPercent(percent: Int, durationInMinutes: Int, enforceNew: Boolean, tbrType: PumpSync.TemporaryBasalType): PumpEnactResult {
        aapsLogger.info(LTag.PUMP, "setTempBasalPercent - percent: $percent, durationInMinutes: $durationInMinutes, enforceNew: $enforceNew")
        return pumpEnactResultProvider().success(false).enacted(false).comment("Medtrum driver does not support percentage temp basals")
    }

    override suspend fun setExtendedBolus(insulin: Double, durationInMinutes: Int): PumpEnactResult {
        aapsLogger.info(LTag.PUMP, "setExtendedBolus - insulin: $insulin, durationInMinutes: $durationInMinutes")
        return pumpEnactResultProvider().success(false).enacted(false).comment("Medtrum driver does not support extended boluses")
    }

    override suspend fun cancelTempBasal(enforceNew: Boolean): PumpEnactResult {
        if (!isInitialized()) return pumpEnactResultProvider().success(false).enacted(false)

        aapsLogger.info(LTag.PUMP, "cancelTempBasal - enforceNew: $enforceNew")
        val connectionOK = medtrumService?.cancelTempBasal() == true
        return if (connectionOK && !medtrumPump.tempBasalInProgress) {
            pumpEnactResultProvider().success(true).enacted(true).isTempCancel(true)
        } else {
            aapsLogger.error(LTag.PUMP, "cancelTempBasal failed, connectionOK: $connectionOK, tempBasalInProgress: ${medtrumPump.tempBasalInProgress}")
            pumpEnactResultProvider().success(false).enacted(false).comment("Medtrum cancelTempBasal failed")
        }
    }

    override suspend fun cancelExtendedBolus(): PumpEnactResult {
        return pumpEnactResultProvider()
    }

    override fun manufacturer(): ManufacturerType = ManufacturerType.Medtrum
    override fun model(): PumpType = medtrumPump.pumpType()
    override fun serialNumber(): String = medtrumPump.pumpSNFromSP.toString(radix = 16).uppercase()
    override val pumpDescription: PumpDescription get() = PumpDescription().fillFor(medtrumPump.pumpType())
    override val isFakingTempsByExtendedBoluses: Boolean = false
    override suspend fun loadTDDs(): PumpEnactResult = pumpEnactResultProvider() // Note: Can implement this if we implement history fully (no priority)
    override fun canHandleDST(): Boolean = true

    override suspend fun timezoneOrDSTChanged(timeChangeType: TimeChangeType) {
        medtrumPump.needCheckTimeUpdate = true
        if (isInitialized()) {
            val result = commandQueue.updateTime()
            if (!result.success) {
                aapsLogger.error(LTag.PUMP, "Medtrum time update failed")
                // Only notify here on failure (connection may be failed), service will handle success
                medtrumService?.timeUpdateNotification(false)
            }
        }
    }

    // Medtrum interface
    override fun loadEvents(): PumpEnactResult {
        if (!isInitialized()) return pumpEnactResultProvider().success(false).enacted(false)
        val connectionOK = medtrumService?.loadEvents() == true
        return pumpEnactResultProvider().success(connectionOK)
    }

    override fun setUserOptions(): PumpEnactResult {
        if (!isInitialized()) return pumpEnactResultProvider().success(false).enacted(false)
        val connectionOK = medtrumService?.setUserSettings() == true
        return pumpEnactResultProvider().success(connectionOK)
    }

    override fun clearAlarms(): PumpEnactResult {
        if (!isInitialized()) return pumpEnactResultProvider().success(false).enacted(false)
        val connectionOK = medtrumService?.clearAlarms() == true
        return pumpEnactResultProvider().success(connectionOK)
    }

    override fun deactivate(): PumpEnactResult {
        val connectionOK = medtrumService?.deactivatePatch() == true
        return pumpEnactResultProvider().success(connectionOK)
    }

    override fun updateTime(): PumpEnactResult {
        if (!isInitialized()) return pumpEnactResultProvider().success(false).enacted(false)
        val connectionOK = medtrumService?.updateTimeIfNeeded() == true
        return pumpEnactResultProvider().success(connectionOK)
    }

    // getPreferenceScreenContent() has a side effect (updateMaxInsulinLimitsForPumpType) we don't want
    // triggered by hasPreferences() caching. Override to skip calling the builder for the existence check.
    override fun hasPreferences(): Boolean = true

    override fun getPreferenceScreenContent(): PreferenceSubScreenDef {
        updateMaxInsulinLimitsForPumpType()

        return PreferenceSubScreenDef(
            key = "medtrum_settings",
            titleResId = R.string.medtrum_pump_setting,
            items = listOf(
                MedtrumStringKey.MedtrumAlarmSettings.withEntriesProvider(
                    provider = { getAlarmEntriesForPumpType() }
                ),
                MedtrumBooleanKey.MedtrumWarningNotification,
                MedtrumBooleanKey.MedtrumPatchExpiration,
                MedtrumIntKey.MedtrumPumpExpiryWarningHours,
                MedtrumIntKey.MedtrumHourlyMaxInsulin,
                MedtrumIntKey.MedtrumDailyMaxInsulin,
                PreferenceSubScreenDef(
                    key = "medtrum_advanced",
                    titleResId = app.aaps.core.ui.R.string.advanced_settings_title,
                    items = listOf(
                        MedtrumBooleanKey.MedtrumScanOnConnectionErrors
                    )
                )
            ),
            icon = pluginDescription.icon
        )
    }

    /**
     * The settings are in U. The limits of the patch are in patch units, so in U they grow with the
     * concentration: with U200 the Nano takes up to 360 U a day.
     */
    internal fun updateMaxInsulinLimitsForPumpType() {
        MedtrumIntKey.MedtrumHourlyMaxInsulin.max = floor(medtrumPump.patchHourlyMaxLimit() * ch.concentration).toInt()
        MedtrumIntKey.MedtrumDailyMaxInsulin.max = floor(medtrumPump.patchDailyMaxLimit() * ch.concentration).toInt()
        // Clamp current values to new max limits
        preferences.put(MedtrumIntKey.MedtrumHourlyMaxInsulin, min(preferences.get(MedtrumIntKey.MedtrumHourlyMaxInsulin), MedtrumIntKey.MedtrumHourlyMaxInsulin.max))
        preferences.put(MedtrumIntKey.MedtrumDailyMaxInsulin, min(preferences.get(MedtrumIntKey.MedtrumDailyMaxInsulin), MedtrumIntKey.MedtrumDailyMaxInsulin.max))
    }

    private fun getAlarmEntriesForPumpType(): Map<String, TextRef> {
        // For NANO and 300U pumps, only Beep and Silent options are available
        return when (medtrumPump.pumpType()) {
            PumpType.MEDTRUM_NANO, PumpType.MEDTRUM_300U -> mapOf(
                "6" to TextRef.AndroidRes(R.string.alarm_setting_beep),
                "7" to TextRef.AndroidRes(R.string.alarm_setting_silent)
            )

            else                                         -> mapOf(
                "0" to TextRef.AndroidRes(R.string.alarm_setting_light_vibrate_beep),
                "1" to TextRef.AndroidRes(R.string.alarm_setting_light_vibrate),
                "2" to TextRef.AndroidRes(R.string.alarm_setting_light_beep),
                "3" to TextRef.AndroidRes(R.string.alarm_setting_light),
                "4" to TextRef.AndroidRes(R.string.alarm_setting_vibrate_beep),
                "5" to TextRef.AndroidRes(R.string.alarm_setting_vibrate),
                "6" to TextRef.AndroidRes(R.string.alarm_setting_beep),
                "7" to TextRef.AndroidRes(R.string.alarm_setting_silent)
            )
        }
    }

}
