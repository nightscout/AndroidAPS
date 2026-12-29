package app.aaps.pump.equil

import android.content.Context
import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.pump.defs.ManufacturerType
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.pump.defs.TimeChangeType
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.configuration.Config
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.di.PumpDriver
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.AlarmSound
import app.aaps.core.interfaces.notifications.NotificationId
import app.aaps.core.interfaces.notifications.NotificationLevel
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.pump.BlePreCheck
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpPluginBase
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.PumpSync.TemporaryBasalType
import app.aaps.core.interfaces.pump.comment
import app.aaps.core.interfaces.pump.defs.fillFor
import app.aaps.core.interfaces.pump.mapState
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.queue.CustomCommand
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventShowSnackbar
import app.aaps.core.keys.DoubleKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.ui.compose.icons.IcPluginEquil
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.pump.equil.compose.EquilComposeContent
import app.aaps.pump.equil.data.BolusProfile
import app.aaps.pump.equil.data.RunMode
import app.aaps.pump.equil.driver.definition.ActivationProgress
import app.aaps.pump.equil.driver.definition.BasalSchedule
import app.aaps.pump.equil.driver.definition.BluetoothConnectionState
import app.aaps.pump.equil.events.EventEquilAlarm
import app.aaps.pump.equil.events.EventEquilDataChanged
import app.aaps.pump.equil.events.EventEquilResumed
import app.aaps.pump.equil.keys.EquilBooleanKey
import app.aaps.pump.equil.keys.EquilBooleanPreferenceKey
import app.aaps.pump.equil.keys.EquilIntPreferenceKey
import app.aaps.pump.equil.keys.EquilStringKey
import app.aaps.pump.equil.manager.EquilManager
import app.aaps.pump.equil.manager.command.BaseCmd
import app.aaps.pump.equil.manager.command.CmdAlarmSet
import app.aaps.pump.equil.manager.command.CmdBasalGet
import app.aaps.pump.equil.manager.command.CmdBasalSet
import app.aaps.pump.equil.manager.command.CmdDevicesGet
import app.aaps.pump.equil.manager.command.CmdSettingSet
import app.aaps.pump.equil.manager.command.CmdTimeSet
import app.aaps.pump.equil.manager.customCommands.CmdCancelStaleTempBasal
import app.aaps.pump.equil.manager.customCommands.CmdModeAndHistoryGet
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.joda.time.DateTime
import org.joda.time.Duration
import kotlin.math.max
import dev.zacsweers.metro.IntKey as MetroIntKey

@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@PumpDriver
@MetroIntKey(1130)
@SingleIn(AppScope::class)
@Inject
class EquilPumpPlugin(
    aapsLogger: AAPSLogger,
    override val rh: ResourceHelper,
    preferences: Preferences,
    commandQueue: CommandQueue,
    private val rxBus: RxBus,
    private val context: Context,
    private val pumpSync: PumpSync,
    private val equilManager: EquilManager,
    private val pumpEnactResultProvider: () -> PumpEnactResult,
    private val constraintsChecker: ConstraintsChecker,
    private val ch: ConcentrationHelper,
    notificationManager: NotificationManager,
    private val protectionCheck: ProtectionCheck,
    private val blePreCheck: BlePreCheck,
    private val config: Config
) : PumpPluginBase(
    pluginDescription = PluginDescription()
        .mainType(PluginType.PUMP)
        .composeContent { _ ->
            EquilComposeContent(
                pluginName = rh.gs(R.string.equil_name),
                protectionCheck = protectionCheck,
                blePreCheck = blePreCheck,
                config = config
            )
        }
        .icon(IcPluginEquil)
        .pluginName(TextRef.AndroidRes(R.string.equil_name))
        .description(TextRef.AndroidRes(R.string.equil_pump_description)),
    ownPreferences = EquilBooleanKey.entries + EquilBooleanPreferenceKey.entries + EquilIntPreferenceKey.entries + EquilStringKey.entries,
    aapsLogger, rh, preferences, commandQueue, notificationManager
), Pump {

    override val pumpDescription: PumpDescription
    private val pumpType = PumpType.EQUIL
    private val bolusProfile: BolusProfile = BolusProfile()

    private var scope: CoroutineScope? = null

    override suspend fun onStart() {
        limitStoredBolusSpeed()
        // Before super.onStart, which asks for the first status read.
        equilManager.startLink()
        super.onStart()
        equilManager.init()

        val newScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        scope = newScope

        rxBus.toFlow(EventEquilDataChanged::class)
            .collectResilient(newScope, aapsLogger, LTag.PUMP) { playAlarm() }

        // After a resume the pump runs again the temp basal it had before the suspend, but AAPS ended
        // that temp basal at the suspend (#3830). Cancel it, so the pump and AAPS agree; the loop sets
        // a new one on its next run. A custom command, not a plain cancel: see cancelStaleTempBasal.
        // The resume command reports success before its last BLE writes are done, so wait a moment,
        // or the cancel overlaps them and gets no answer.
        rxBus.toFlow(EventEquilResumed::class)
            .collectResilient(newScope, aapsLogger, LTag.PUMP) {
                delay(EquilConst.EQUIL_BLE_NEXT_CMD)
                aapsLogger.debug(LTag.PUMPCOMM, "Pump resumed, cancelling the old temp basal")
                commandQueue.customCommand(CmdCancelStaleTempBasal())
            }

        rxBus.toFlow(EventEquilAlarm::class)
            .collectResilient(newScope, aapsLogger, LTag.PUMP) { eventEquilError ->
                aapsLogger.info(LTag.PUMPCOMM, "eventEquilError.tips====${eventEquilError.tips} sound=${eventEquilError.sound}")
                // Alarms come from the pump history, which is read once per record after every connection,
                // so each pump alarm arrives here exactly once (#5077). An old one read late gets no sound.
                // The history is read only after a bolus has ended (EquilManager.bolus corrects the amount),
                // so do not stop the bolus here: that sent a stop command while the history read was running.
                notificationManager.dismiss(NotificationId.EQUIL_ALARM)
                notificationManager.post(NotificationId.EQUIL_ALARM, eventEquilError.tips, sound = if (eventEquilError.sound) AlarmSound.ALARM else null)
            }
        preferences.observe(EquilIntPreferenceKey.EquilTone).drop(1).collectResilient(newScope, aapsLogger, LTag.PUMP) {
            val mode = preferences.get(EquilIntPreferenceKey.EquilTone)
            val r = commandQueue.customCommand(CmdAlarmSet(mode, aapsLogger, preferences, equilManager))
            if (r.success) rxBus.send(EventShowSnackbar(rh.gs(R.string.equil_pump_updated), EventShowSnackbar.Type.Info))
            else rxBus.send(EventShowSnackbar(rh.gs(R.string.equil_error), EventShowSnackbar.Type.Error))
        }
        // Re-program the pod thresholds whenever the max bolus or the max basal changes (and on profile
        // set — see setNewBasalProfile). The pod enforces the basal threshold (see CmdSettingSet) as a
        // hard limit, so it must stay in sync — otherwise a raised max basal won't take effect until the
        // next pod activation.
        preferences.observe(DoubleKey.SafetyMaxBolus).drop(1).collectResilient(newScope, aapsLogger, LTag.PUMP) { resendPumpSettings() }
        preferences.observe(DoubleKey.ApsMaxBasal).drop(1).collectResilient(newScope, aapsLogger, LTag.PUMP) { resendPumpSettings() }
    }

    /** Faster speeds were offered before (#5869). The setting must show the speed the driver uses. */
    @VisibleForTesting
    internal fun limitStoredBolusSpeed() {
        val key = EquilIntPreferenceKey.EquilBolusSpeed
        if (preferences.get(key) < key.min) preferences.put(key, key.min)
    }

    private suspend fun resendPumpSettings() {
        val profile = pumpSync.expectedPumpState().profile ?: return
        // The pod stores its bolus/basal thresholds in pump units (cU) and enforces them against the cU
        // basal schedule, so convert the IU limits to cU first (no-op at U100). Use the STABLE
        // max(ApsMaxBasal, maxDailyBasal) for basal — the same ceiling OpenAPS caps temp basals to — not
        // the time-of-day-dependent getMaxBasalAllowed (4x current basal), which can dip below the
        // profile's own peak and starve the threshold.
        val maxBolus = ch.toPump(constraintsChecker.getMaxBolusAllowed().value()).cU
        val maxBasal = ch.toPumpRate(max(preferences.get(DoubleKey.ApsMaxBasal), profile.getMaxDailyBasal())).cU
        val r = commandQueue.customCommand(
            CmdSettingSet(maxBolus, maxBasal, aapsLogger, preferences, equilManager)
        )
        if (r.success) rxBus.send(EventShowSnackbar(rh.gs(R.string.equil_pump_updated), EventShowSnackbar.Type.Info))
        else rxBus.send(EventShowSnackbar(rh.gs(R.string.equil_error), EventShowSnackbar.Type.Error))
    }

    var tempActivationProgress = ActivationProgress.NONE
    var indexEquilReadStatus = 5

    init {
        pumpDescription = PumpDescription().fillFor(pumpType)
    }

    override suspend fun onStop() {
        super.onStop()
        aapsLogger.debug(LTag.PUMPCOMM, "EquilPumpPlugin.onStop()")
        scope?.cancel()
        scope = null
        // A command that still runs in the queue would connect again for a stopped driver.
        equilManager.stopLink()
    }

    override fun isConfigured(): Boolean = true
    override fun isInitialized(): Boolean = equilManager.isActivationCompleted()
    override fun isConnected(): Boolean {
        if (!equilManager.isActivationCompleted()) return true
        if (equilManager.equilState?.address.isNullOrEmpty()) return true
        return equilManager.equilState?.bluetoothConnectionState == BluetoothConnectionState.CONNECTED
    }

    override fun isConnecting(): Boolean {
        if (!equilManager.isActivationCompleted()) return false
        return equilManager.equilState?.bluetoothConnectionState == BluetoothConnectionState.CONNECTING
    }

    override fun isBusy(): Boolean = false

    override fun isHandshakeInProgress(): Boolean = false
    override fun connect(reason: String) {
        equilManager.connect()
    }

    override fun isSuspended(): Boolean {
        val runMode = equilManager.equilState?.runMode
        return if (equilManager.isActivationCompleted()) {
            runMode == RunMode.SUSPEND || runMode == RunMode.STOP
        } else true
    }

    override suspend fun getPumpStatus(reason: String) {
        if (equilManager.isActivationCompleted()) {
            // Runs here, on the queue worker, as the commands of the driver do.
            equilManager.endTempBasalThePumpDoesNotRun()
            // Queue-worker deadlock guard — don't unwrap the .launch. See CommandQueue kdoc.
            pluginScope.launch(start = CoroutineStart.UNDISPATCHED) { commandQueue.customCommand(CmdModeAndHistoryGet()) }
            pluginScope.launch(start = CoroutineStart.UNDISPATCHED) { commandQueue.customCommand(CmdDevicesGet(aapsLogger, preferences, equilManager)) }
        }
    }

    override suspend fun setNewBasalProfile(profile: PumpProfile): PumpEnactResult {
        aapsLogger.debug(LTag.PUMPCOMM, "setNewBasalProfile")
        val mode = equilManager.equilState?.runMode
        if (mode === RunMode.RUN || mode === RunMode.SUSPEND) {
            val basalSchedule = BasalSchedule.mapProfileToBasalSchedule(profile)
            // Raise the pod's max-basal threshold BEFORE programming the schedule, so the pod accepts both
            // the base schedule and later temp basals. Use the STABLE max(ApsMaxBasal, maxDailyBasal) — the
            // same ceiling OpenAPS caps temp basals to — NOT getMaxBasalAllowed, which is time-of-day
            // dependent (4x current basal) and can dip below the profile's own peak, wrongly starving the
            // threshold. Convert IU limits to pump units (cU) (no-op at U100). Sent directly (we're already
            // inside a queued command — don't re-queue), gated on success (don't program the schedule on a
            // stale threshold), and paced by EQUIL_BLE_NEXT_CMD like every other chained-command site.
            val maxBolus = ch.toPump(constraintsChecker.getMaxBolusAllowed().value()).cU
            val maxBasal = ch.toPumpRate(max(preferences.get(DoubleKey.ApsMaxBasal), profile.getMaxDailyBasal())).cU
            val settingResult = equilManager.executeCmd(CmdSettingSet(maxBolus, maxBasal, aapsLogger, preferences, equilManager))
            if (!settingResult.success) return settingResult
            SystemClock.sleep(EquilConst.EQUIL_BLE_NEXT_CMD)
            val pumpEnactResult = equilManager.executeCmd(CmdBasalSet(basalSchedule, profile, aapsLogger, preferences, equilManager))
            if (pumpEnactResult.success) equilManager.setBasalSchedule(basalSchedule, readBasalFromPump())
            return pumpEnactResult
        }
        return pumpEnactResultProvider().enacted(false).success(false).comment(rh.gs(R.string.equil_pump_not_run))
    }

    override fun isThisProfileSet(profile: PumpProfile): Boolean {
        return if (!equilManager.isActivationCompleted()) {
            // When no Pod is active, return true here in order to prevent AAPS from setting a profile
            // When we activate a new Pod, we just use ProfileFunction to set the currently active profile
            true
        } else equilManager.equilState?.basalSchedule == BasalSchedule.mapProfileToBasalSchedule(profile)
    }

    /** The hourly rates the pump reports it runs, read right after a set (#2454). null when the read failed. */
    private fun readBasalFromPump(): List<Double>? {
        SystemClock.sleep(EquilConst.EQUIL_BLE_NEXT_CMD)
        val basalGet = CmdBasalGet(aapsLogger, preferences, equilManager)
        val result = equilManager.executeCmd(basalGet)
        if (!result.success) aapsLogger.warn(LTag.PUMPCOMM, "The basal could not be read after it was set: ${result.comment}")
        return if (result.success) basalGet.hourlyRates else null
    }

    /**
     * The 24 hourly rates the pump runs (#2454): as it reported them after the last set. If that read failed, the
     * schedule it accepted, each rate cut down to a 0.0125 U/h step as it is sent. null without an activated pump or
     * before it accepted a schedule: the profile counts as it was sent.
     */
    override fun deliveredBasal(): List<Profile.ProfileValue>? {
        if (!equilManager.isActivationCompleted()) return null
        val state = equilManager.equilState ?: return null
        state.reportedBasal?.let { rates -> return rates.mapIndexed { hour, rate -> Profile.ProfileValue(hour * SECONDS_PER_HOUR, rate) } }
        val schedule = state.basalSchedule ?: return null
        return schedule.getEntries().map { Profile.ProfileValue(it.startTime.standardSeconds.toInt(), CmdBasalSet.deliveredRate(it.rate)) }
    }

    override val lastDataTime: StateFlow<Long> = equilManager.lastConnectionFlow
    override val lastBolusTime: StateFlow<Long?> = equilManager.lastBolusTimeFlow
    override val lastBolusAmount: StateFlow<PumpInsulin?> = equilManager.lastBolusAmountFlow.mapState { it?.let(::PumpInsulin) }

    // What the pump really gives in this hour, as the running profile holds it - not the rate it was asked for (#2454).
    override val baseBasalRate: PumpRate
        get() {
            if (isSuspended()) return PumpRate(0.0)
            val now = toDuration(DateTime.now())
            val delivered = deliveredBasal()?.lastOrNull { it.timeAsSeconds <= now.standardSeconds }?.value
            return PumpRate(delivered ?: equilManager.equilState?.basalSchedule?.rateAt(now) ?: 0.0)
        }

    override val reservoirLevel: StateFlow<PumpInsulin?> = equilManager.reservoirFlow.mapState { it?.let(::PumpInsulin) }
    override val batteryLevel: StateFlow<Int?> = equilManager.batteryFlow

    override suspend fun deliverTreatment(detailedBolusInfo: DetailedBolusInfo): PumpEnactResult {
        if (detailedBolusInfo.insulin == 0.0) {
            // bolus requested
            aapsLogger.error("deliverTreatment: Invalid input: neither carbs nor insulin are set in treatment")
            return pumpEnactResultProvider().success(false).enacted(false)
                .bolusDelivered(0.0).comment("Invalid input")
        }
        val mode = equilManager.equilState?.runMode
        if (mode !== RunMode.RUN) {
            return pumpEnactResultProvider().enacted(false).success(false)
                .bolusDelivered(0.0).comment(rh.gs(R.string.equil_pump_not_run))
        }
        val lastInsulin = equilManager.equilState?.currentInsulin ?: 0
        return if (detailedBolusInfo.insulin > lastInsulin) {
            pumpEnactResultProvider().success(false).enacted(false).bolusDelivered(0.0)
                .comment(R.string.equil_not_enough_insulin)
        } else deliverBolus(detailedBolusInfo)
    }

    override fun stopBolusDelivering() {
        equilManager.stopBolus(bolusProfile)
        aapsLogger.debug(LTag.PUMPCOMM, "stopBolusDelivering=====")
    }

    override suspend fun setTempBasalAbsolute(
        absoluteRate: Double,
        durationInMinutes: Int,
        enforceNew: Boolean,
        tbrType: TemporaryBasalType
    ): PumpEnactResult {
        aapsLogger.debug(LTag.PUMPCOMM, "setTempBasalAbsolute=====$absoluteRate====$durationInMinutes===$enforceNew")
        if (durationInMinutes <= 0 || durationInMinutes % BASAL_STEP_DURATION.standardMinutes != 0L) {
            return pumpEnactResultProvider().success(false)
                .comment(rh.gs(R.string.equil_error_set_temp_basal_failed_validation, BASAL_STEP_DURATION.standardMinutes))
        }
        val mode = equilManager.equilState?.runMode
        if (mode !== RunMode.RUN) {
            return pumpEnactResultProvider().enacted(false).success(false)
                .comment(rh.gs(R.string.equil_pump_not_run))
        }
        var pumpEnactResult = pumpEnactResultProvider()
        pumpEnactResult.success(false)
        pumpEnactResult = equilManager.getTempBasalPump()
        if (pumpEnactResult.success) {
            if (pumpEnactResult.enacted) {
                pumpEnactResult = cancelTempBasal(true)
            }
            if (pumpEnactResult.success) {
                SystemClock.sleep(EquilConst.EQUIL_BLE_NEXT_CMD)
                pumpEnactResult = equilManager.setTempBasal(absoluteRate, durationInMinutes, false)
                if (pumpEnactResult.success) {
                    pumpEnactResult.isTempCancel = false
                    pumpEnactResult.duration = durationInMinutes
                    pumpEnactResult.isPercent = false
                    pumpEnactResult.absolute = absoluteRate
                }
            }
        }
        return pumpEnactResult
    }

    override suspend fun cancelTempBasal(enforceNew: Boolean): PumpEnactResult {
        aapsLogger.debug(LTag.PUMPCOMM, "cancelTempBasal=====$enforceNew")
        if (!isInitialized()) return pumpEnactResultProvider().success(false).enacted(false)
        val pumpEnactResult = equilManager.setTempBasal(0.0, 0, true)
        if (pumpEnactResult.success) {
            pumpEnactResult.isTempCancel = true
        }
        return pumpEnactResult
    }

    override fun manufacturer(): ManufacturerType = ManufacturerType.Equil
    override fun model(): PumpType = PumpType.EQUIL
    override fun serialNumber(): String = equilManager.equilState?.serialNumber ?: ""

    override fun executeCustomCommand(customCommand: CustomCommand): PumpEnactResult? {
        aapsLogger.debug(LTag.PUMPCOMM, "executeCustomCommand $customCommand")
        var pumpEnactResult: PumpEnactResult? = null

        if (customCommand is BaseCmd) pumpEnactResult = equilManager.executeCmd(customCommand)
        else if (customCommand is CmdModeAndHistoryGet) pumpEnactResult = equilManager.readModeAndHistory()
        else if (customCommand is CmdCancelStaleTempBasal) pumpEnactResult = runBlocking { cancelStaleTempBasal() }
        return pumpEnactResult
    }

    /**
     * After a resume the pump runs again the temp basal it had before the suspend, but AAPS ended that
     * temp basal at the suspend (#3830). Cancel it - but only if AAPS has no temp basal running now. A
     * running mode like "Disconnect pump" sets its zero temp basal again right after the resume, and a
     * plain cancel queued after it would take it away again: the pump then gave basal while AAPS showed
     * it disconnected (#4486). Run in the queue, so the check sees the result of a temp basal queued first.
     */
    private suspend fun cancelStaleTempBasal(): PumpEnactResult {
        // A PUMP_SUSPEND record still running is the one this resume ends; it is not a new temp basal.
        val setAgain = pumpSync.expectedPumpState().temporaryBasal?.takeIf { it.type != PumpSync.TemporaryBasalType.PUMP_SUSPEND }
        if (setAgain != null) {
            aapsLogger.debug(LTag.PUMPCOMM, "Pump resumed: a temp basal is set again already, not cancelling it")
            return pumpEnactResultProvider().success(true).enacted(false)
        }
        return cancelTempBasal(enforceNew = true)
    }

    override suspend fun timezoneOrDSTChanged(timeChangeType: TimeChangeType) {
        aapsLogger.debug(LTag.PUMP, "DST and/or TimeZone changed event will be consumed by driver")
        commandQueue.customCommand(CmdTimeSet(aapsLogger, preferences, equilManager))
    }

    override val isFakingTempsByExtendedBoluses: Boolean = false
    override fun canHandleDST(): Boolean = false
    override fun disconnect(reason: String) {
        aapsLogger.info(LTag.PUMPCOMM, "disconnect reason=$reason")
        equilManager.closeBleAuto()
    }

    override fun stopConnecting() {}

    override suspend fun setTempBasalPercent(percent: Int, durationInMinutes: Int, enforceNew: Boolean, tbrType: TemporaryBasalType): PumpEnactResult =
        error("Pump doesn't support percent basal rate")

    override suspend fun setExtendedBolus(insulin: Double, durationInMinutes: Int): PumpEnactResult {
        aapsLogger.debug(LTag.PUMPCOMM, "setExtendedBolus $insulin, $durationInMinutes")
        val pumpEnactResult = equilManager.setExtendedBolus(insulin, durationInMinutes, false)
        if (pumpEnactResult.success) {
            pumpEnactResult.isTempCancel = false
            pumpEnactResult.duration = durationInMinutes
            pumpEnactResult.isPercent = false
            pumpEnactResult.absolute = insulin
        }
        return pumpEnactResult
    }

    override suspend fun cancelExtendedBolus(): PumpEnactResult {
        aapsLogger.debug(LTag.PUMPCOMM, "cancelExtendedBolus")
        return equilManager.setExtendedBolus(0.0, 0, true)
    }

    override suspend fun loadTDDs(): PumpEnactResult {
        aapsLogger.debug(LTag.PUMPCOMM, "loadTDDs")
        return pumpEnactResultProvider().success(false).enacted(false)
    }

    override fun isBatteryChangeLoggingEnabled(): Boolean = false

    private suspend fun deliverBolus(detailedBolusInfo: DetailedBolusInfo): PumpEnactResult {
        aapsLogger.debug(LTag.PUMPCOMM, "deliverBolus")
        bolusProfile.insulin = detailedBolusInfo.insulin
        return equilManager.bolus(detailedBolusInfo, bolusProfile).also { readLogForUncertainBolus() }
    }

    /**
     * A bolus whose start or stop got no answer is decided from the pump log, read on a connection made after the bolus
     * was over (`EquilManager.decideUncertainBolus`). Ask for such reads now instead of waiting for the next loop run.
     * The queue closes an idle link, so a read some time after the last command comes on a new connection.
     * On the scope of this start: a stopped driver asks for nothing more.
     */
    private fun readLogForUncertainBolus() {
        val bolus = equilManager.uncertainBolus ?: return
        val startedScope = scope ?: return
        startedScope.launch {
            delay((bolus.readAfter - System.currentTimeMillis()).coerceAtLeast(0) + UNCERTAIN_BOLUS_READ_DELAY_MS)
            repeat(UNCERTAIN_BOLUS_READS) {
                if (equilManager.uncertainBolus !== bolus) return@launch
                commandQueue.customCommand(CmdModeAndHistoryGet())
                delay(UNCERTAIN_BOLUS_READ_DELAY_MS)
            }
        }
    }

    fun resetData() {
        preferences.put(EquilBooleanKey.AlarmBattery10, false)
        preferences.put(EquilBooleanKey.AlarmBattery5, false)
        preferences.put(EquilBooleanKey.AlarmInsulin10, false)
        preferences.put(EquilBooleanKey.AlarmInsulin5, false)
        preferences.put(EquilBooleanKey.AlarmInsulin2, false)
        preferences.put(EquilBooleanKey.AlarmInsulin0, false)
        preferences.put(EquilBooleanKey.BasalSet, false)
    }

    fun clearData() {
        resetData()
        equilManager.clearPodState()
        preferences.put(EquilStringKey.Device, "")
        preferences.put(EquilStringKey.Password, "")
    }

    /**
     * Low battery and low insulin alarms.
     *
     * This runs on every Equil data update - several times per loop cycle. So each level alarms
     * once and remembers that in its own flag until the next reservoir change ([resetData]).
     * Issue #3837: the 2 U level had no flag and was posted again with sound on every update, so
     * the alarm could not be snoozed. (Battery under 5 % had the same problem.)
     */
    @VisibleForTesting
    internal fun playAlarm() {
        val state = equilManager.equilState
        // null = not known yet after a reservoir change. That is not a low battery.
        val battery = state?.battery
        val insulin = state?.currentInsulin ?: 0
        if (battery != null && preferences.get(EquilBooleanPreferenceKey.EquilAlarmBattery)) {
            val text = rh.gs(R.string.equil_low_battery_level, battery)
            when {
                battery < 5   -> alarmOnce(EquilBooleanKey.AlarmBattery5, NotificationId.EQUIL_LOW_BATTERY, text, NotificationLevel.IMPORTANT)
                battery <= 10 -> alarmOnce(EquilBooleanKey.AlarmBattery10, NotificationId.EQUIL_LOW_BATTERY, text)
            }
        }
        if (state?.runMode === RunMode.RUN && preferences.get(EquilBooleanPreferenceKey.EquilAlarmInsulin) && equilManager.isActivationCompleted()) {
            val text = rh.gs(R.string.equil_low_insulin_level, rh.gs(InterfacesStrings.format_insulin_units, insulin.toDouble()))
            when {
                // Empty: the pump has stopped delivering, so this gets its own alarm after the 2 U one.
                insulin <= 0     -> alarmOnce(EquilBooleanKey.AlarmInsulin0, NotificationId.EQUIL_ALARM_INSULIN, rh.gs(R.string.equil_reservoir_empty))
                insulin <= 2     -> alarmOnce(EquilBooleanKey.AlarmInsulin2, NotificationId.EQUIL_ALARM_INSULIN, text)
                insulin in 3..5  -> alarmOnce(EquilBooleanKey.AlarmInsulin5, NotificationId.EQUIL_ALARM_INSULIN, text)
                insulin in 6..10 -> alarmOnce(EquilBooleanKey.AlarmInsulin10, NotificationId.EQUIL_ALARM_INSULIN, text)
            }
        }
    }

    /** Posts the alarm unless [flag] says this level has already alarmed since the last reservoir change. */
    private fun alarmOnce(flag: EquilBooleanKey, id: NotificationId, text: String, level: NotificationLevel = id.defaultLevel) {
        if (preferences.get(flag)) return
        // Posting the same id replaces the previous alarm, so no dismiss is needed first.
        notificationManager.post(id, text, level, sound = AlarmSound.ALARM)
        preferences.put(flag, true)
    }

    companion object {

        private val BASAL_STEP_DURATION: Duration = Duration.standardMinutes(30)
        private const val SECONDS_PER_HOUR = 3600

        /** Longer than the queue keeps an idle link (5 s) plus the time the pump keeps it (about 9.5 s). */
        private const val UNCERTAIN_BOLUS_READ_DELAY_MS = 20_000L
        private const val UNCERTAIN_BOLUS_READS = 5
        fun toDuration(dateTime: DateTime): Duration = Duration(dateTime.toLocalTime().millisOfDay.toLong())
    }

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "equil_settings",
        titleResId = R.string.equil_name,
        items = listOf(
            EquilBooleanPreferenceKey.EquilAlarmBattery,
            EquilBooleanPreferenceKey.EquilAlarmInsulin,
            EquilIntPreferenceKey.EquilTone,
            EquilIntPreferenceKey.EquilBolusSpeed
        ),
        icon = pluginDescription.icon
    )

}
