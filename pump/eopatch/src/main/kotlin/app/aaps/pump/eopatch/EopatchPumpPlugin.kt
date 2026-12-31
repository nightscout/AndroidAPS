package app.aaps.pump.eopatch

import android.os.SystemClock
import app.aaps.core.data.plugin.PluginType
import app.aaps.core.data.pump.defs.ManufacturerType
import app.aaps.core.data.pump.defs.PumpDescription
import app.aaps.core.data.pump.defs.PumpType
import app.aaps.core.data.pump.defs.TimeChangeType
import app.aaps.core.data.time.T
import app.aaps.core.data.ue.DriverLogSource
import app.aaps.core.data.ue.LogSource
import app.aaps.core.interfaces.InterfacesStrings
import app.aaps.core.interfaces.di.PumpDriver
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.interfaces.notifications.NotificationManager
import app.aaps.core.interfaces.plugin.PluginBase
import app.aaps.core.interfaces.plugin.PluginDescription
import app.aaps.core.interfaces.profile.Profile
import app.aaps.core.interfaces.protection.ProtectionCheck
import app.aaps.core.interfaces.pump.BlePreCheck
import app.aaps.core.interfaces.pump.BolusProgressData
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
import app.aaps.core.interfaces.pump.actions.CustomAction
import app.aaps.core.interfaces.pump.actions.CustomActionType
import app.aaps.core.interfaces.pump.comment
import app.aaps.core.interfaces.pump.defs.fillFor
import app.aaps.core.interfaces.queue.CommandQueue
import app.aaps.core.interfaces.queue.CustomCommand
import app.aaps.core.interfaces.resources.ResourceHelper
import app.aaps.core.interfaces.rx.AapsSchedulers
import app.aaps.core.interfaces.utils.DateUtil
import app.aaps.core.interfaces.utils.Round
import app.aaps.core.interfaces.utils.fabric.FabricPrivacy
import app.aaps.core.keys.interfaces.Preferences
import app.aaps.core.keys.interfaces.TextRef
import app.aaps.core.keys.interfaces.TextRef.Companion.withArgs
import app.aaps.core.keys.interfaces.withEntries
import app.aaps.core.ui.compose.icons.IcPluginEopatch
import app.aaps.core.ui.compose.preference.PreferenceSubScreenDef
import app.aaps.pump.eopatch.alarm.IAlarmManager
import app.aaps.pump.eopatch.ble.IPatchManager
import app.aaps.pump.eopatch.ble.PatchManagerExecutor
import app.aaps.pump.eopatch.ble.PreferenceManager
import app.aaps.pump.eopatch.code.BolusExDuration
import app.aaps.pump.eopatch.compose.EopatchComposeContent
import app.aaps.pump.eopatch.keys.EopatchBooleanKey
import app.aaps.pump.eopatch.keys.EopatchIntKey
import app.aaps.pump.eopatch.keys.EopatchStringNonKey
import app.aaps.pump.eopatch.vo.NormalBasalManager
import app.aaps.pump.eopatch.vo.PatchConfig
import app.aaps.pump.eopatch.vo.TempBasal
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.functions.Consumer
import io.reactivex.rxjava3.kotlin.plusAssign
import io.reactivex.rxjava3.subjects.BehaviorSubject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import app.aaps.core.ui.R as CoreUiR
import dev.zacsweers.metro.IntKey as MetroIntKey

/** The name of this driver in the user log. */
internal val EOPatch2LogSource = DriverLogSource("EOPatch2")

@ContributesIntoMap(AppScope::class, binding = binding<PluginBase>())
@PumpDriver
@MetroIntKey(1110)
@SingleIn(AppScope::class)
@Inject
class EopatchPumpPlugin(
    aapsLogger: AAPSLogger,
    override val rh: ResourceHelper,
    preferences: Preferences,
    commandQueue: CommandQueue,
    private val aapsSchedulers: AapsSchedulers,
    private val fabricPrivacy: FabricPrivacy,
    private val dateUtil: DateUtil,
    private val pumpSync: PumpSync,
    private val patchManager: IPatchManager,
    private val patchManagerExecutor: PatchManagerExecutor,
    private val alarmManager: IAlarmManager,
    private val preferenceManager: PreferenceManager,
    private val pumpEnactResultProvider: () -> PumpEnactResult,
    private val patchConfig: PatchConfig,
    private val normalBasalManager: NormalBasalManager,
    private val protectionCheck: ProtectionCheck,
    private val blePreCheck: BlePreCheck,
    private val bolusProgressData: BolusProgressData,
    notificationManager: NotificationManager
) : PumpPluginBase(
    pluginDescription = PluginDescription()
        .mainType(PluginType.PUMP)
        .composeContent { plugin ->
            EopatchComposeContent(
                protectionCheck = protectionCheck,
                blePreCheck = blePreCheck,
                pendingPatchChange = (plugin as EopatchPumpPlugin).pendingPatchChange
            )
        }
        .icon(IcPluginEopatch)
        .pluginName(TextRef.AndroidRes(R.string.eopatch))
        .description(TextRef.AndroidRes(R.string.eopatch_pump_description)),
    ownPreferences = EopatchIntKey.entries + EopatchBooleanKey.entries + EopatchStringNonKey.entries,
    aapsLogger, rh, preferences, commandQueue, notificationManager
), Pump, PatchPump {

    override val logSources: List<LogSource> = listOf(EOPatch2LogSource)

    internal val pendingPatchChange = PendingPatchChange()

    override fun requestPatchChange() = pendingPatchChange.request()

    private val mDisposables = CompositeDisposable()
    private var scope: CoroutineScope? = null

    private var mPumpType: PumpType = PumpType.EOFLOW_EOPATCH2
    private var mLastDataTime: Long
        get() = _lastDataTime.value
        set(value) {
            _lastDataTime.value = value
        }
    private val mPumpDescription = PumpDescription().fillFor(mPumpType)

    override suspend fun onStart() {
        super.onStart()
        val newScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        scope = newScope

        // Restore persisted patch state synchronously on start. Other pump plugins (e.g. Medtrum)
        // load their state directly in onStart() instead of waiting for EventAppInitialized; none of
        // these calls depend on other plugins being started, and deferring them to the one-shot
        // event was racy under the suspend onStart() migration (the event could fire before the
        // subscription was registered), causing the patch to appear deactivated after an app update.
        preferenceManager.init()
        // Opens the patch BLE client and its observers. Was an `init` block on the class, so it ran for
        // every user at construction; on this lifecycle it runs only when eopatch is the enabled pump.
        patchManagerExecutor.init()
        patchManager.init()
        alarmManager.init()

        merge(
            preferences.observe(EopatchIntKey.LowReservoirReminder).drop(1).map {},
            preferences.observe(EopatchIntKey.ExpirationReminder).drop(1).map {},
        ).onEach { patchManager.changeReminderSetting() }.launchIn(newScope)
        preferences.observe(EopatchBooleanKey.BuzzerReminder).drop(1).onEach {
            patchManager.changeBuzzerSetting()
        }.launchIn(newScope)

        // Subscribe after preferenceManager.init() so we observe the restored patchState instance.
        mDisposables += preferenceManager.patchState.observe()
            .observeOn(aapsSchedulers.io)
            .subscribe({
                           _reservoirLevel.value = PumpInsulin(if (!patchConfig.isActivated) 0.0 else it.remainedInsulin.toDouble())
                           _batteryLevel.value = if (patchConfig.isActivated) it.batteryLevel() else null
                       }, fabricPrivacy::logException)

        // This is a required code for maintaining the patch activation phase and maintaining the alarm. It should not be deleted.
        //BG -> FG, restart patch activation and trigger unhandled alarm
        if (preferenceManager.isInitDone()) {
            patchManager.checkActivationProcess()
            alarmManager.restartAll()
        }
    }

    override suspend fun onStop() {
        super.onStop()
        aapsLogger.debug(LTag.PUMP, "EOPatchPumpPlugin onStop()")
        scope?.cancel()
        scope = null
        mDisposables.clear()
    }

    override fun isConfigured(): Boolean = patchConfig.isActivated

    override fun isInitialized(): Boolean {
        return isConfigured() && isConnected()
    }

    /**
     * No active patch gives no insulin, so it is suspended, as Omnipod, Equil and Medtrum report it. It was "not
     * suspended" between two patches: the loop kept running and AAPS counted the scheduled basal as given (#2552).
     */
    override fun isSuspended(): Boolean {
        return !patchConfig.isActivated || preferenceManager.patchState.isNormalBasalPaused
    }

    override fun isBusy(): Boolean {
        return false
    }

    override fun isConnected(): Boolean {
        return if (patchConfig.isDeactivated) true else patchManagerExecutor.patchConnectionState.isConnected
    }

    override fun isConnecting(): Boolean {
        return patchManagerExecutor.patchConnectionState.isConnecting
    }

    override fun isHandshakeInProgress(): Boolean {
        return false
    }

    override fun finishHandshaking() {
    }

    override fun connect(reason: String) {
        aapsLogger.debug(LTag.PUMP, "EOPatch connect - reason:$reason")
        mLastDataTime = System.currentTimeMillis()
    }

    override fun disconnect(reason: String) {
        aapsLogger.debug(LTag.PUMP, "EOPatch disconnect - reason:$reason")
    }

    override fun stopConnecting() {
    }

    override suspend fun getPumpStatus(reason: String) {
        if (patchConfig.isActivated) {
            if ("SMS" == reason) {
                aapsLogger.debug("Acknowledged AAPS getPumpStatus request it was requested through an SMS")
            } else {
                aapsLogger.debug("Acknowledged AAPS getPumpStatus request")
            }
            mDisposables.add(
                patchManagerExecutor.updateConnection()
                    .subscribe(Consumer {
                        mLastDataTime = System.currentTimeMillis()
                    })
            )
        }
    }

    override suspend fun setNewBasalProfile(profile: PumpProfile): PumpEnactResult {
        mLastDataTime = System.currentTimeMillis()
        if (patchConfig.isActivated) {
            if (preferenceManager.patchState.isTempBasalActive) {
                val cancelResult = cancelTempBasal(true)
                if (!cancelResult.success) return pumpEnactResultProvider().isTempCancel(true).comment(app.aaps.core.ui.R.string.canceling_tbr_failed)
            }

            if (preferenceManager.patchState.isExtBolusActive) {
                val cancelResult = cancelExtendedBolus()
                if (!cancelResult.success) return pumpEnactResultProvider().comment(app.aaps.core.ui.R.string.canceling_eb_failed)
            }
            var isSuccess: Boolean? = null
            val result: BehaviorSubject<Boolean> = BehaviorSubject.create()
            val disposable = result.hide()
                .subscribe {
                    isSuccess = it
                }

            val nb = normalBasalManager.convertProfileToNormalBasal(profile)
            mDisposables.add(
                patchManagerExecutor.startBasal(nb)
                    .observeOn(aapsSchedulers.main)
                    .subscribe({ response ->
                                   result.onNext(response.isSuccess)
                               }, {
                                   result.onNext(false)
                               })
            )

            do {
                SystemClock.sleep(100)
            } while (isSuccess == null)

            disposable.dispose()
            aapsLogger.info(LTag.PUMP, "Basal Profile was set: $isSuccess")
            return if (isSuccess) {
                // PROFILE_SET_OK posted centrally (onProfileChanged) on success && enacted.
                pumpEnactResultProvider().success(true).enacted(true)
            } else {
                pumpEnactResultProvider().success(false).enacted(false).comment(app.aaps.core.ui.R.string.failed_update_basal_profile)
            }
        } else {
            // Patch not activated — the basal is stored now and written when the patch is activated. Deferred,
            // not an actual change: enacted=false => no PROFILE_SET_OK.
            normalBasalManager.setNormalBasal(profile)
            preferenceManager.flushNormalBasalManager()
            return pumpEnactResultProvider().success(true).enacted(false)
        }
    }

    override fun isThisProfileSet(profile: PumpProfile): Boolean {
        // if (!patchManager.isActivated) {
        //     return true
        // }

        // An active patch must also run this basal as it is rounded now. After an update that changed the rounding
        // it still runs the old program, and AAPS would report doses it does not give (#2454).
        val sent = !patchConfig.isActivated || normalBasalManager.normalBasal.isSentWithCurrentRounding
        val ret = normalBasalManager.isEqual(profile) && sent
        aapsLogger.info(LTag.PUMP, "Is this profile set? $ret (sent with current rounding: $sent)")
        return ret
    }

    /** The patch rounds each rate to the nearest 0.05 U/h (#2454), see [app.aaps.pump.eopatch.vo.NormalBasal.doseUnitPerSegmentArray]. */
    override fun deliveredBasal(): List<Profile.ProfileValue> =
        normalBasalManager.normalBasal.deliveredDoseUnitPerHour.mapIndexed { hour, rate -> Profile.ProfileValue(T.hours(hour.toLong()).secs().toInt(), rate) }

    private val _lastDataTime = MutableStateFlow(0L)
    override val lastDataTime: StateFlow<Long> = _lastDataTime

    // EOPatch doesn't track last bolus
    override val lastBolusTime: StateFlow<Long?> = MutableStateFlow(null)
    override val lastBolusAmount: StateFlow<PumpInsulin?> = MutableStateFlow(null)

    // Null until the stored patch state was read: that is no empty reservoir (#5768)
    private val _reservoirLevel = MutableStateFlow<PumpInsulin?>(null)
    override val reservoirLevel: StateFlow<PumpInsulin?> = _reservoirLevel

    private val _batteryLevel = MutableStateFlow<Int?>(null)
    override val batteryLevel: StateFlow<Int?> = _batteryLevel

    override val baseBasalRate: PumpRate
        get() = PumpRate(
            if (!patchConfig.isActivated || preferenceManager.patchState.isNormalBasalPaused) 0.0
            // What the patch really gives, as the running profile holds it - not the rate it was asked for.
            else normalBasalManager.normalBasal.currentDeliveredDoseUnitPerHour
        )

    override suspend fun deliverTreatment(detailedBolusInfo: DetailedBolusInfo): PumpEnactResult {
        // Insulin value must be greater than 0
        require(detailedBolusInfo.carbs == 0.0) { detailedBolusInfo.toString() }
        require(detailedBolusInfo.insulin > 0) { detailedBolusInfo.toString() }

        val askedInsulin = detailedBolusInfo.insulin
        var isSuccess = true
        val result = BehaviorSubject.createDefault(true)
        val disposable = result.hide()
            .subscribe {
                isSuccess = it
            }

        mDisposables.add(
            patchManagerExecutor.startCalculatorBolus(detailedBolusInfo)
                .doOnSuccess { mLastDataTime = System.currentTimeMillis() }
                .subscribe({ result.onNext(it.isSuccess) }, { result.onNext(false) })
        )

        // The end is only known from a patch state notification. If it never comes, this loop used to
        // wait forever and stall the whole command queue (#5209) - and if the user then restarted AAPS,
        // the bolus was never recorded at all. Give up 10 minutes after the expected end (or after the
        // call, if the start was never confirmed: endTimestamp is set only then). That is long enough
        // for the patch to reconnect after a normal BLE drop, so a short drop does not decide the dose.
        val callStart = System.currentTimeMillis()
        var endNotConfirmed = false
        do {
            delay(100)
            if (patchManagerExecutor.patchConnectionState.isConnected) {
                val delivered = PumpInsulin(preferenceManager.bolusCurrent.nowBolus.injected.toDouble())
                bolusProgressData.updateProgress(delivered = delivered)
            }
            val expectedEnd = preferenceManager.bolusCurrent.nowBolus.endTimestamp.coerceAtLeast(callStart)
            if (System.currentTimeMillis() > expectedEnd + T.mins(10).msecs()) {
                aapsLogger.error(LTag.PUMP, "Bolus end not reported by the patch, giving up. ${preferenceManager.bolusCurrent.nowBolus}")
                endNotConfirmed = true
                break
            }
        } while (!preferenceManager.bolusCurrent.nowBolus.endTimeSynced && isSuccess)

        bolusProgressData.updateProgress(100)

        // Without a confirmed end this is the last amount the patch reported, which can be lower than
        // what it gave. It is still recorded - nothing would record it later - but the result fails
        // with a text that tells the user to check the patch before giving more insulin.
        detailedBolusInfo.insulin = preferenceManager.bolusCurrent.nowBolus.injected.toDouble()
        patchManager.addBolusToHistory(detailedBolusInfo)

        disposable.dispose()

        return if (endNotConfirmed)
            pumpEnactResultProvider().success(false).bolusDelivered(Round.roundTo(detailedBolusInfo.insulin, 0.01))
                .comment(rh.gs(R.string.eopatch_bolus_end_not_confirmed, rh.gs(InterfacesStrings.format_insulin_units, detailedBolusInfo.insulin)))
        else if (isSuccess && abs(askedInsulin - detailedBolusInfo.insulin) < pumpDescription.bolusStep)
            pumpEnactResultProvider().success(true).enacted(true).bolusDelivered(askedInsulin)
        else
            pumpEnactResultProvider().success(false)/*.enacted(false)*/.bolusDelivered(Round.roundTo(detailedBolusInfo.insulin, 0.01))
    }

    override fun stopBolusDelivering() {
        mDisposables.add(
            patchManagerExecutor.stopNowBolus()
                .subscribeOn(aapsSchedulers.io)
                .observeOn(aapsSchedulers.main)
                .subscribe {
                    val status = InterfacesStrings.bolus_delivered_successfully.withArgs(it.injectedBolusAmount * 0.05f)
                    bolusProgressData.updateProgress(bolusProgressData.state.value?.percent ?: 100, status)
                }
        )
    }

    override suspend fun setTempBasalAbsolute(absoluteRate: Double, durationInMinutes: Int, enforceNew: Boolean, tbrType: PumpSync.TemporaryBasalType): PumpEnactResult {
        aapsLogger.info(LTag.PUMP, "setTempBasalAbsolute - absoluteRate: ${absoluteRate.toFloat()}, durationInMinutes: ${durationInMinutes.toLong()}, enforceNew: $enforceNew")
        if (preferenceManager.patchState.isNormalBasalAct) {
            mLastDataTime = System.currentTimeMillis()
            val tb = TempBasal.createAbsolute(durationInMinutes.toLong(), absoluteRate.toFloat())
            return patchManagerExecutor.startTempBasal(tb)
                .subscribeOn(aapsSchedulers.io)
                .observeOn(aapsSchedulers.main)
                .doOnSuccess {
                    runBlocking {
                        pumpSync.syncTemporaryBasalWithPumpId(
                            timestamp = dateUtil.now(),
                            rate = PumpRate(absoluteRate),
                            duration = T.mins(durationInMinutes.toLong()).msecs(),
                            isAbsolute = true,
                            type = tbrType,
                            pumpId = dateUtil.now(),
                            pumpType = PumpType.EOFLOW_EOPATCH2,
                            pumpSerial = serialNumber()
                        )
                    }
                    aapsLogger.info(LTag.PUMP, "setTempBasalAbsolute - tbrCurrent:${readTBR()}")
                }
                .map { pumpEnactResultProvider().success(true).enacted(true).duration(durationInMinutes).absolute(absoluteRate).isPercent(false).isTempCancel(false) }
                .onErrorReturnItem(
                    pumpEnactResultProvider().success(false).enacted(false)
                        .comment("Internal error")
                )
                .blockingGet()
        } else {
            aapsLogger.info(LTag.PUMP, "setTempBasalAbsolute - normal basal is not active")
            return pumpEnactResultProvider().success(false).enacted(false)
        }
    }

    override suspend fun setTempBasalPercent(percent: Int, durationInMinutes: Int, enforceNew: Boolean, tbrType: PumpSync.TemporaryBasalType): PumpEnactResult {
        aapsLogger.info(LTag.PUMP, "setTempBasalPercent - percent: $percent, durationInMinutes: $durationInMinutes, enforceNew: $enforceNew")
        if (preferenceManager.patchState.isNormalBasalAct && percent != 0) {
            mLastDataTime = System.currentTimeMillis()
            val tb = TempBasal.createPercent(durationInMinutes.toLong(), percent)
            return patchManagerExecutor.startTempBasal(tb)
                .subscribeOn(aapsSchedulers.io)
                .observeOn(aapsSchedulers.main)
                .doOnSuccess {
                    runBlocking {
                        pumpSync.syncTemporaryBasalWithPumpId(
                            timestamp = dateUtil.now(),
                            rate = PumpRate(percent.toDouble()),
                            duration = T.mins(durationInMinutes.toLong()).msecs(),
                            isAbsolute = false,
                            type = tbrType,
                            pumpId = dateUtil.now(),
                            pumpType = PumpType.EOFLOW_EOPATCH2,
                            pumpSerial = serialNumber()
                        )
                    }
                    aapsLogger.info(LTag.PUMP, "setTempBasalPercent - tbrCurrent:${readTBR()}")
                }
                .map { pumpEnactResultProvider().success(true).enacted(true).duration(durationInMinutes).percent(percent).isPercent(true).isTempCancel(false) }
                .onErrorReturnItem(
                    pumpEnactResultProvider().success(false).enacted(false)
                        .comment("Internal error")
                )
                .blockingGet()
        } else {
            aapsLogger.info(LTag.PUMP, "setTempBasalPercent - normal basal is not active")
            return pumpEnactResultProvider().success(false).enacted(false)
        }
    }

    override suspend fun setExtendedBolus(insulin: Double, durationInMinutes: Int): PumpEnactResult {
        aapsLogger.info(LTag.PUMP, "setExtendedBolus - insulin: $insulin, durationInMinutes: $durationInMinutes")

        return patchManagerExecutor.startQuickBolus(0f, insulin.toFloat(), BolusExDuration.ofRaw(durationInMinutes))
            .doOnSuccess {
                mLastDataTime = System.currentTimeMillis()
                runBlocking {
                    pumpSync.syncExtendedBolusWithPumpId(
                        timestamp = dateUtil.now(),
                        rate = PumpRate(insulin),
                        duration = T.mins(durationInMinutes.toLong()).msecs(),
                        isEmulatingTB = false,
                        pumpId = dateUtil.now(),
                        pumpType = PumpType.EOFLOW_EOPATCH2,
                        pumpSerial = serialNumber()
                    )
                }
            }
            .map { pumpEnactResultProvider().success(true).enacted(true) }
            .onErrorReturnItem(
                pumpEnactResultProvider().success(false).enacted(false).bolusDelivered(0.0)
                    .comment(rh.gs(app.aaps.core.ui.R.string.error))
            )
            .blockingGet()
    }

    override suspend fun cancelTempBasal(enforceNew: Boolean): PumpEnactResult {
        val tbrCurrent = readTBR()

        if (tbrCurrent == null) {
            aapsLogger.debug(LTag.PUMP, "cancelTempBasal - TBR already false.")
            return pumpEnactResultProvider().success(true).enacted(false)
        }

        if (!preferenceManager.patchState.isTempBasalActive) {
            return if (pumpSync.expectedPumpState().temporaryBasal != null) {
                pumpEnactResultProvider().success(true).enacted(true).isTempCancel(true)
            } else
                pumpEnactResultProvider().success(true).isTempCancel(true)
        }

        return patchManagerExecutor.stopTempBasal()
            .doOnSuccess {
                mLastDataTime = System.currentTimeMillis()
                aapsLogger.debug(LTag.PUMP, "cancelTempBasal - $it")
                runBlocking {
                    pumpSync.syncStopTemporaryBasalWithPumpId(
                        timestamp = dateUtil.now(),
                        endPumpId = dateUtil.now(),
                        pumpType = PumpType.EOFLOW_EOPATCH2,
                        pumpSerial = serialNumber()
                    )
                }
            }
            .doOnError {
                aapsLogger.error(LTag.PUMP, "cancelTempBasal() - $it")
            }
            .map { pumpEnactResultProvider().success(true).enacted(true).isTempCancel(true) }
            .onErrorReturnItem(
                pumpEnactResultProvider().success(false).enacted(false)
                    .comment(rh.gs(app.aaps.core.ui.R.string.error))
            )
            .blockingGet()
    }

    override suspend fun cancelExtendedBolus(): PumpEnactResult {
        if (preferenceManager.patchState.isExtBolusActive) {
            return patchManagerExecutor.stopExtBolus()
                .doOnSuccess {
                    aapsLogger.debug(LTag.PUMP, "cancelExtendedBolus - success")
                    mLastDataTime = System.currentTimeMillis()
                    runBlocking {
                        pumpSync.syncStopExtendedBolusWithPumpId(
                            timestamp = dateUtil.now(),
                            endPumpId = dateUtil.now(),
                            pumpType = PumpType.EOFLOW_EOPATCH2,
                            pumpSerial = serialNumber()
                        )
                    }
                }
                .map { pumpEnactResultProvider().success(true).enacted(true).isTempCancel(true) }
                .onErrorReturnItem(
                    pumpEnactResultProvider().success(false).enacted(false)
                        .comment(rh.gs(app.aaps.core.ui.R.string.canceling_eb_failed))
                )
                .blockingGet()
        } else {
            aapsLogger.debug(LTag.PUMP, "cancelExtendedBolus - nothing stops")
            return if (pumpSync.expectedPumpState().extendedBolus != null) {
                pumpSync.syncStopExtendedBolusWithPumpId(
                    timestamp = dateUtil.now(),
                    endPumpId = dateUtil.now(),
                    pumpType = PumpType.EOFLOW_EOPATCH2,
                    pumpSerial = serialNumber()
                )
                pumpEnactResultProvider().success(true).enacted(true).isTempCancel(true)
            } else
                pumpEnactResultProvider()
        }
    }

    override fun manufacturer(): ManufacturerType = ManufacturerType.Eoflow
    override fun model(): PumpType = PumpType.EOFLOW_EOPATCH2
    override fun serialNumber(): String = patchConfig.patchSerialNumber
    override val pumpDescription: PumpDescription get() = mPumpDescription
    override val isFakingTempsByExtendedBoluses: Boolean = false

    override suspend fun loadTDDs(): PumpEnactResult {
        return pumpEnactResultProvider()
    }

    override fun canHandleDST(): Boolean {
        return false
    }

    override fun getCustomActions(): List<CustomAction>? {
        return null
    }

    override fun executeCustomAction(customActionType: CustomActionType) {

    }

    override fun executeCustomCommand(customCommand: CustomCommand): PumpEnactResult? {
        return null
    }

    override suspend fun timezoneOrDSTChanged(timeChangeType: TimeChangeType) {

    }

    private fun readTBR(): PumpSync.PumpState.TemporaryBasal? {
        return runBlocking { pumpSync.expectedPumpState() }.temporaryBasal
    }

    override fun getPreferenceScreenContent() = PreferenceSubScreenDef(
        key = "eopatch_settings",
        titleResId = R.string.eopatch,
        items = listOf(
            // Labels come from the translated unit format templates. Building them as "$it U" or
            // "$it hr" in code would put text where no translator can reach it.
            EopatchIntKey.LowReservoirReminder.withEntries(
                (10..50 step 5).associateWith { TextRef.AndroidRes(CoreUiR.string.units_format_insulin_int, listOf(it)) }
            ),
            EopatchIntKey.ExpirationReminder.withEntries(
                (1..24).associateWith { TextRef.AndroidRes(CoreUiR.string.units_format_hours, listOf(it)) }
            ),
            EopatchBooleanKey.BuzzerReminder
        ),
        icon = pluginDescription.icon
    )

}
