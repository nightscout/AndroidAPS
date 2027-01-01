package app.aaps.pump.equil

import androidx.annotation.VisibleForTesting
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.PumpModel
import app.aaps.core.data.pump.defs.TimeChangeType
import app.aaps.core.data.time.SystemTimeZone
import app.aaps.core.data.ue.LogSource
import app.aaps.core.interfaces.concurrent.sleepBlocking
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.insulin.ConcentrationHelper
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.OwnDatabasePlugin
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.pump.DetailedBolusInfo
import app.aaps.core.interfaces.pump.PatchPump
import app.aaps.core.interfaces.pump.PendingPatchChange
import app.aaps.core.interfaces.pump.Pump
import app.aaps.core.interfaces.pump.PumpEnactResult
import app.aaps.core.interfaces.pump.PumpInsulin
import app.aaps.core.interfaces.pump.PumpPluginBase
import app.aaps.core.interfaces.pump.PumpProfile
import app.aaps.core.interfaces.pump.PumpRate
import app.aaps.core.interfaces.pump.PumpSync
import app.aaps.core.interfaces.pump.PumpSync.TemporaryBasalType
import app.aaps.core.interfaces.pump.defs.fillFor
import app.aaps.core.interfaces.pump.mapState
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.queue.CustomCommand
import app.aaps.core.interfaces.resources.TextResolver
import app.aaps.core.interfaces.rx.bus.RxBus
import app.aaps.core.interfaces.rx.collectResilient
import app.aaps.core.interfaces.rx.events.EventShowSnackbar
import app.aaps.core.keys.DoubleKey
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.core.ui.compose.pump.BleReadyCheck
import app.aaps.pump.equil.alerts.EquilAlerts
import app.aaps.pump.equil.compose.EquilComposeContent
import app.aaps.pump.equil.compose.IcPluginEquil
import app.aaps.pump.equil.data.BolusProfile
import app.aaps.pump.equil.data.RunMode
import app.aaps.pump.equil.database.EquilHistoryPumpDao
import app.aaps.pump.equil.database.EquilHistoryRecordDao
import app.aaps.pump.equil.driver.definition.ActivationProgress
import app.aaps.pump.equil.driver.definition.BasalSchedule
import app.aaps.pump.equil.driver.definition.BluetoothConnectionState
import app.aaps.pump.equil.events.EventEquilDataChanged
import app.aaps.pump.equil.events.EventEquilResumed
import app.aaps.pump.equil.keys.EquilBooleanKey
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
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.max
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@SingleIn(AppScope::class)
@Inject
class EquilPumpPlugin(
    aapsLogger: AAPSLogger,
    override val rh: TextResolver,
    preferences: Preferences,
    commandQueue: CommandQueue,
    private val rxBus: RxBus,
    private val pumpSync: PumpSync,
    private val equilManager: EquilManager,
    private val pumpEnactResultProvider: () -> PumpEnactResult,
    private val constraintsChecker: ConstraintsChecker,
    private val ch: ConcentrationHelper,
    notificationManager: NotificationManager,
    private val protectionCheck: ProtectionCheck,
    private val bleReadyCheck: BleReadyCheck,
    private val equilAlerts: EquilAlerts,
    private val equilHistoryRecordDao: EquilHistoryRecordDao,
    private val equilHistoryPumpDao: EquilHistoryPumpDao
) : PumpPluginBase(
    pluginDescription = PluginDescription()
        .mainType(PluginType.PUMP)
        .composeContent { plugin ->
            EquilComposeContent(
                pluginName = rh.gs(EquilStrings.equil_name),
                protectionCheck = protectionCheck,
                bleReadyCheck = bleReadyCheck,
                pendingPatchChange = (plugin as EquilPumpPlugin).pendingPatchChange
            )
        }
        .icon(IcPluginEquil)
        .pluginName(EquilStrings.equil_name)
        .description(EquilStrings.equil_pump_description),
    ownPreferences = EquilBooleanKey.entries + EquilIntPreferenceKey.entries + EquilStringKey.entries,
    aapsLogger, rh, preferences, commandQueue, notificationManager
), Pump, PatchPump, OwnDatabasePlugin {

    override val logSources: List<LogSource> = listOf(EquilLogSource)

    internal val pendingPatchChange = PendingPatchChange()

    override fun requestPatchChange() = pendingPatchChange.request()

    override val pumpDescription: PumpDescription
    private val pumpType = EquilPumpModel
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
            .collectResilient(newScope, aapsLogger, LTag.PUMP) { checkLevels() }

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

        preferences.observe(EquilIntPreferenceKey.EquilTone).drop(1).collectResilient(newScope, aapsLogger, LTag.PUMP) {
            val mode = preferences.get(EquilIntPreferenceKey.EquilTone)
            val r = commandQueue.customCommand(CmdAlarmSet(mode, aapsLogger, preferences, equilManager))
            if (r.success) rxBus.send(EventShowSnackbar(rh.gs(EquilStrings.equil_pump_updated), EventShowSnackbar.Type.Info))
            else rxBus.send(EventShowSnackbar(rh.gs(EquilStrings.equil_error), EventShowSnackbar.Type.Error))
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
        if (r.success) rxBus.send(EventShowSnackbar(rh.gs(EquilStrings.equil_pump_updated), EventShowSnackbar.Type.Info))
        else rxBus.send(EventShowSnackbar(rh.gs(EquilStrings.equil_error), EventShowSnackbar.Type.Error))
    }

    var tempActivationProgress = ActivationProgress.NONE
    var indexEquilReadStatus = 5

    init {
        pumpDescription = PumpDescription().fillFor(pumpType)
    }

    override suspend fun onStop() {
        super.onStop()
        aapsLogger.debug(LTag.PUMPCOMM, "EquilPumpPlugin.onStop()")
        equilAlerts.resolveAll()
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
            // The pump keeps its own clock and stamps its history with it. A clock that drifted, or stayed behind after a
            // battery change, gives records at a wrong time; the advertisement of this link says where it stands.
            equilManager.pumpClockToSet(Clock.System.now().toEpochMilliseconds())?.let { off ->
                aapsLogger.info(LTag.PUMPCOMM, "The pump clock is ${off / 1000} s off the phone clock: setting it")
                pluginScope.launch(start = CoroutineStart.UNDISPATCHED) { commandQueue.customCommand(CmdTimeSet(aapsLogger, preferences, equilManager)) }
            }
        }
    }

    override suspend fun setNewBasalProfile(profile: PumpProfile): PumpEnactResult {
        aapsLogger.debug(LTag.PUMPCOMM, "setNewBasalProfile")
        if (!equilManager.isActivationCompleted()) {
            // No Equil is paired, so there is nothing to write yet: the pairing writes the profile that runs then. Not
            // enacted, so AAPS says nothing about a profile in the pump. A refusal here rang the "Profile not set in the
            // pump" alarm for each user who chose a profile before the first pairing. Omnipod Dash answers the same.
            return pumpEnactResultProvider().success(true).enacted(false)
        }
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
            sleepBlocking(EquilConst.EQUIL_BLE_NEXT_CMD)
            val pumpEnactResult = equilManager.executeCmd(CmdBasalSet(basalSchedule, profile, aapsLogger, preferences, equilManager))
            if (pumpEnactResult.success) equilManager.setBasalSchedule(basalSchedule, readBasalFromPump())
            return pumpEnactResult
        }
        return pumpEnactResultProvider().enacted(false).success(false).comment(rh.gs(EquilStrings.equil_pump_not_run))
    }

    override suspend fun isThisProfileSet(profile: PumpProfile): Boolean {
        return if (!equilManager.isActivationCompleted()) {
            // When no Pod is active, return true here in order to prevent AAPS from setting a profile
            // When we activate a new Pod, we just use ProfileFunction to set the currently active profile
            true
        } else equilManager.equilState?.basalSchedule == BasalSchedule.mapProfileToBasalSchedule(profile)
    }

    /** The hourly rates the pump reports it runs, read right after a set (#2454). null when the read failed. */
    private fun readBasalFromPump(): List<Double>? {
        sleepBlocking(EquilConst.EQUIL_BLE_NEXT_CMD)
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
        return schedule.getEntries().map { Profile.ProfileValue(it.startTime.inWholeSeconds.toInt(), CmdBasalSet.deliveredRate(it.rate)) }
    }

    override val lastDataTime: StateFlow<Long> = equilManager.lastConnectionFlow
    override val lastBolusTime: StateFlow<Long?> = equilManager.lastBolusTimeFlow
    override val lastBolusAmount: StateFlow<PumpInsulin?> = equilManager.lastBolusAmountFlow.mapState { it?.let(::PumpInsulin) }

    // What the pump really gives in this hour, as the running profile holds it - not the rate it was asked for (#2454).
    override val baseBasalRate: PumpRate
        get() {
            if (isSuspended()) return PumpRate(0.0)
            val now = timeOfDay(Clock.System.now().toEpochMilliseconds())
            val delivered = deliveredBasal()?.lastOrNull { it.timeAsSeconds <= now.inWholeSeconds }?.value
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
                .bolusDelivered(0.0).comment(rh.gs(EquilStrings.equil_pump_not_run))
        }
        val lastInsulin = equilManager.equilState?.currentInsulin ?: 0
        return if (detailedBolusInfo.insulin > lastInsulin) {
            pumpEnactResultProvider().success(false).enacted(false).bolusDelivered(0.0)
                .comment(EquilStrings.equil_not_enough_insulin)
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
        if (durationInMinutes <= 0 || durationInMinutes % BASAL_STEP_DURATION.inWholeMinutes != 0L) {
            return pumpEnactResultProvider().success(false)
                .comment(rh.gs(EquilStrings.equil_error_set_temp_basal_failed_validation, BASAL_STEP_DURATION.inWholeMinutes))
        }
        val mode = equilManager.equilState?.runMode
        if (mode !== RunMode.RUN) {
            return pumpEnactResultProvider().enacted(false).success(false)
                .comment(rh.gs(EquilStrings.equil_pump_not_run))
        }
        var pumpEnactResult = pumpEnactResultProvider()
        pumpEnactResult.success(false)
        pumpEnactResult = equilManager.getTempBasalPump()
        if (pumpEnactResult.success) {
            if (pumpEnactResult.enacted) {
                pumpEnactResult = cancelTempBasal(true)
            }
            if (pumpEnactResult.success) {
                sleepBlocking(EquilConst.EQUIL_BLE_NEXT_CMD)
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

    override fun model(): PumpModel = EquilPumpModel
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
            delay((bolus.readAfter - Clock.System.now().toEpochMilliseconds()).coerceAtLeast(0) + UNCERTAIN_BOLUS_READ_DELAY_MS)
            repeat(UNCERTAIN_BOLUS_READS) {
                if (equilManager.uncertainBolus !== bolus) return@launch
                commandQueue.customCommand(CmdModeAndHistoryGet())
                delay(UNCERTAIN_BOLUS_READ_DELAY_MS)
            }
        }
    }

    fun resetData() {
        equilAlerts.reservoirChanged()
        preferences.put(EquilBooleanKey.BasalSet, false)
    }

    fun clearData() {
        resetData()
        equilAlerts.pumpRemoved()
        equilManager.clearPodState()
        preferences.put(EquilStringKey.Device, "")
        preferences.put(EquilStringKey.Password, "")
    }

    /**
     * The low battery and low reservoir alerts, from the levels the pump sent. This runs on every Equil data update -
     * several times per loop cycle - and [EquilAlerts] raises each step once (#3837: the 2 U alarm rang again on every
     * update, so it could not be snoozed).
     */
    @VisibleForTesting
    internal fun checkLevels() {
        val state = equilManager.equilState ?: return
        val serial = equilManager.getSerialNumber()
        // null = not known yet after a reservoir change. That is not a low battery.
        state.battery?.let { equilAlerts.battery(it, serial) }
        // Only while the pump gives insulin: during a reservoir change the level says nothing.
        val running = state.runMode === RunMode.RUN && equilManager.isActivationCompleted()
        equilAlerts.reservoir(state.currentInsulin, running, serial)
    }

    companion object {

        private val BASAL_STEP_DURATION: Duration = 30.minutes
        private const val SECONDS_PER_HOUR = 3600

        /** Longer than the queue keeps an idle link (5 s) plus the time the pump keeps it (about 9.5 s). */
        private const val UNCERTAIN_BOLUS_READ_DELAY_MS = 20_000L
        private const val UNCERTAIN_BOLUS_READS = 5
        /** The local wall clock time of [millis] in [zone], from midnight. */
        fun timeOfDay(millis: Long, zone: TimeZone = SystemTimeZone.current()): Duration =
            Instant.fromEpochMilliseconds(millis).toLocalDateTime(zone).time.toMillisecondOfDay().milliseconds
    }

    /** Called on the IO dispatcher (`MaintenanceViewModel.resetDatabases`). Room on iOS has no clearAllTables of the database. */
    override fun clearAllTables() = runBlocking {
        equilHistoryRecordDao.deleteAll()
        equilHistoryPumpDao.deleteAll()
    }

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "equil_settings",
        title = EquilStrings.equil_name,
        items = listOf(
            EquilIntPreferenceKey.EquilTone,
            EquilIntPreferenceKey.EquilBolusSpeed
        ),
        icon = pluginDescription.icon
    )

}
